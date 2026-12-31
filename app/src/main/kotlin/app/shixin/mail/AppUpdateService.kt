package app.shixin.mail

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.content.pm.Signature
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.nio.file.Files
import java.security.MessageDigest
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.util.Locale
import java.util.UUID
import java.util.concurrent.atomic.AtomicReference
import java.util.zip.ZipFile

internal class AppUpdateException(message: String) : Exception(message)

internal class AppUpdateService(private val context: Context) {

    /**
     * Only called after an explicit user click. Fetches the latest release and
     * its in-app update manifest from official GitHub endpoints.
     */
    suspend fun check(): UpdateCheckResult = withContext(Dispatchers.IO) {
        mutex.withLock {
            val ctx = currentCoroutineContext()
            ctx.ensureActive()
            val latestJson = fetchMetadata(UpdatePolicy.LATEST_URL)
            ctx.ensureActive()
            val release = try {
                UpdatePolicy.parseRelease(latestJson)
            } catch (e: CancellationException) {
                throw e
            } catch (e: AppUpdateException) {
                throw e
            } catch (_: Exception) {
                throw AppUpdateException("更新信息解析失败，请前往发布页查看")
            }
            val manifestUrl = release.manifestUrl?.takeIf { it.isNotBlank() }
                ?: throw AppUpdateException("该发布版本暂未提供应用内更新信息，请前往发布页")
            if (!UpdatePolicy.trustedDownloadUrl(manifestUrl)) {
                throw AppUpdateException("更新清单地址不受信任，请前往发布页查看")
            }
            UpdateTransportPolicy.validateHttpsUri(
                manifestUrl,
                UpdateTransportPolicy.METADATA_HOSTS,
                "更新清单地址不受信任，请前往发布页查看"
            )
            val manifestJson = fetchMetadata(manifestUrl)
            ctx.ensureActive()
            try {
                UpdatePolicy.parseManifest(
                    manifestJson,
                    release,
                    BuildConfig.VERSION_CODE.toLong(),
                    BuildConfig.VERSION_NAME
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: AppUpdateException) {
                throw e
            } catch (_: Exception) {
                throw AppUpdateException("更新信息解析失败，请前往发布页查看")
            }
        }
    }

    /**
     * Downloads the APK into the private cache/updates directory. Progress is
     * delivered on the IO thread and throttled. A unique part file is used for
     * each attempt and removed on failure or cancellation.
     */
    suspend fun download(update: AppUpdate, onProgress: (Long, Long) -> Unit): File {
        val completed = AtomicReference<File?>(null)
        try {
            val result = withContext(Dispatchers.IO) {
                mutex.withLock {
                    val ctx = currentCoroutineContext()
                    ctx.ensureActive()
                    val maxApkBytes = UpdatePolicy.MAX_APK_BYTES
                    if (update.apkBytes <= 0L || update.apkBytes > maxApkBytes) {
                        throw AppUpdateException("更新包大小异常，无法下载")
                    }
                    if (!UpdatePolicy.trustedDownloadUrl(update.apkUrl)) {
                        throw AppUpdateException("更新包下载地址不受信任，已取消下载")
                    }
                    UpdateTransportPolicy.validateHttpsUri(
                        update.apkUrl,
                        UpdateTransportPolicy.DOWNLOAD_HOSTS,
                        "更新包下载地址不受信任，已取消下载"
                    )
                    normalizeSha256(update.sha256)
                        ?: throw AppUpdateException("更新包校验信息无效，请前往发布页查看")
                    val dir = try {
                        updatesDirectory().canonicalFile
                    } catch (_: IOException) {
                        throw AppUpdateException("更新缓存目录不可用")
                    }
                    if (!dir.exists() && !dir.mkdirs()) {
                        throw AppUpdateException("无法创建更新缓存目录")
                    }
                    if (!dir.isDirectory) {
                        throw AppUpdateException("更新缓存目录不可用")
                    }
                    cleanupCachedUpdates(dir)
                    val token = UUID.randomUUID().toString()
                    val finalFile = File(dir, "shixin-${update.versionCode}-$token.apk")
                    val partFile = File(dir, "${finalFile.name}.part")
                    var finalCreated = false
                    var success = false
                    try {
                        withTimeout(DOWNLOAD_TOTAL_TIMEOUT_MS) {
                            val opCtx = currentCoroutineContext()
                            val deadline = System.nanoTime() + DOWNLOAD_TOTAL_TIMEOUT_MS * 1_000_000L
                            executeWithRedirects(
                                url = update.apkUrl,
                                allowedHosts = UpdateTransportPolicy.DOWNLOAD_HOSTS,
                                maxRedirects = UpdateTransportPolicy.MAX_REDIRECTS,
                                accept = "application/octet-stream",
                                connectTimeoutMs = DOWNLOAD_CONNECT_TIMEOUT_MS,
                                readTimeoutMs = DOWNLOAD_READ_TIMEOUT_MS,
                                deadlineNanos = deadline,
                                untrustedMessage = "更新包下载地址不受信任，已取消下载",
                                timeoutMessage = "下载超时，请检查网络后重试"
                            ) { connection, code ->
                                when (code) {
                                    HttpURLConnection.HTTP_OK -> Unit
                                    HttpURLConnection.HTTP_NOT_FOUND ->
                                        throw AppUpdateException("更新包不存在或已被移除，请前往发布页查看")
                                    HttpURLConnection.HTTP_FORBIDDEN ->
                                        throw AppUpdateException("更新包下载被拒绝（可能已触发限流），请稍后重试")
                                    429 ->
                                        throw AppUpdateException("下载请求过于频繁，请稍后重试")
                                    in 500..599 ->
                                        throw AppUpdateException("下载服务暂时不可用，请稍后重试")
                                    else ->
                                        throw AppUpdateException("下载失败（HTTP $code），请稍后重试")
                                }
                                UpdateTransportPolicy.validateDeclaredDownloadLength(
                                    connection.contentLengthLong,
                                    update.apkBytes,
                                    maxApkBytes
                                )
                                FileOutputStream(partFile).use { output ->
                                    connection.inputStream.use { input ->
                                        UpdateTransportPolicy.copyDownloadBody(
                                            input = input,
                                            output = output,
                                            expectedBytes = update.apkBytes,
                                            maxBytes = maxApkBytes,
                                            deadlineNanos = deadline,
                                            timeoutMessage = "下载超时，请检查网络后重试",
                                            nowNanos = { System.nanoTime() },
                                            checkActive = { opCtx.ensureActive() },
                                            onProgress = onProgress
                                        )
                                    }
                                    output.flush()
                                }
                                opCtx.ensureActive()
                                if (!partFile.isFile || partFile.length() != update.apkBytes) {
                                    throw AppUpdateException("更新包写入不完整，请重新下载")
                                }
                                if (!partFile.renameTo(finalFile)) {
                                    throw AppUpdateException("保存更新包失败，请重新下载")
                                }
                                finalCreated = true
                                opCtx.ensureActive()
                                success = true
                                completed.set(finalFile)
                                finalFile
                            }
                        }
                    } catch (e: TimeoutCancellationException) {
                        ctx.ensureActive()
                        throw AppUpdateException("下载超时，请检查网络后重试")
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: AppUpdateException) {
                        throw e
                    } catch (e: SocketTimeoutException) {
                        ctx.ensureActive()
                        throw AppUpdateException("下载超时，请检查网络后重试")
                    } catch (e: IOException) {
                        ctx.ensureActive()
                        throw AppUpdateException("下载失败，请检查网络后重试")
                    } catch (_: Exception) {
                        ctx.ensureActive()
                        throw AppUpdateException("下载失败，请稍后重试")
                    } finally {
                        if (!success) {
                            val _ = runCatching { partFile.delete() }
                            if (finalCreated) {
                                val _ = runCatching { finalFile.delete() }
                            }
                        }
                    }
                }
            }
            completed.set(null)
            return result
        } catch (t: Throwable) {
            val leaked = completed.getAndSet(null)
            if (leaked != null) {
                try {
                    withContext(NonCancellable + Dispatchers.IO) {
                        mutex.withLock { deleteOwnedUpdateFile(leaked) }
                    }
                } catch (_: Throwable) {
                    // Best effort cleanup; never mask the original failure.
                }
            }
            throw t
        }
    }

    /**
     * Verifies the downloaded APK: SHA-256, package identity, monotonic version,
     * minSdk, arm64-v8a native libraries and the current platform signing
     * certificate array. Does not use hashes as a substitute for signatures.
     * On failure or cancellation the current attempt's private cached APK is
     * removed so failed files do not accumulate.
     */
    suspend fun verify(file: File, update: AppUpdate) {
        try {
            withContext(Dispatchers.IO) {
                mutex.withLock {
                    verifyLocked(file, update)
                }
            }
        } catch (t: Throwable) {
            try {
                withContext(NonCancellable + Dispatchers.IO) {
                    mutex.withLock { deleteOwnedUpdateFile(file) }
                }
            } catch (_: Throwable) {
                // Best effort cleanup; never mask the original failure.
            }
            throw t
        }
    }

    fun canInstall(): Boolean {
        return try {
            context.packageManager.canRequestPackageInstalls()
        } catch (_: Exception) {
            false
        }
    }

    fun openInstallSettings() {
        val packageUri = Uri.parse("package:${context.packageName}")
        val primary = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, packageUri)
        if (context !is Activity) primary.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try {
            context.startActivity(primary)
        } catch (_: ActivityNotFoundException) {
            val fallback = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, packageUri)
            if (context !is Activity) fallback.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            try {
                context.startActivity(fallback)
            } catch (_: ActivityNotFoundException) {
                throw AppUpdateException("无法打开安装权限设置，请手动前往系统设置授权")
            } catch (_: SecurityException) {
                throw AppUpdateException("无法打开安装权限设置，请手动前往系统设置授权")
            }
        } catch (_: SecurityException) {
            throw AppUpdateException("无法打开安装权限设置，请手动前往系统设置授权")
        }
    }

    /**
     * Re-verifies on IO, then launches the system package installer on the main
     * thread with a narrow FileProvider URI. Never installs silently or requests
     * root; the user must grant unknown-source installation explicitly.
     */
    suspend fun launchInstaller(file: File, update: AppUpdate) {
        mutex.withLock {
            withContext(Dispatchers.IO) {
                verifyLocked(file, update)
            }
            withContext(Dispatchers.Main.immediate) {
                val ctx = currentCoroutineContext()
                ctx.ensureActive()
                if (!canInstall()) {
                    throw AppUpdateException("请先允许“拾信”安装未知应用，再重试安装")
                }
                val uri = try {
                    FileProvider.getUriForFile(context, "${context.packageName}.updates", file)
                } catch (_: IllegalArgumentException) {
                    throw AppUpdateException("更新包路径无效，请重新下载")
                } catch (_: SecurityException) {
                    throw AppUpdateException("无法读取更新包，请重新下载")
                }
                val intent = Intent(Intent.ACTION_VIEW).apply {
                    setDataAndType(uri, APK_MIME_TYPE)
                    clipData = ClipData.newUri(context.contentResolver, "update", uri)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    if (context !is Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                ctx.ensureActive()
                try {
                    context.startActivity(intent)
                } catch (_: ActivityNotFoundException) {
                    throw AppUpdateException("无法打开系统安装程序，请检查系统设置或前往发布页手动下载")
                } catch (_: SecurityException) {
                    throw AppUpdateException("系统拒绝了安装请求，请检查安装权限或前往发布页手动下载")
                }
            }
        }
    }

    private suspend fun verifyLocked(file: File, update: AppUpdate) {
        val ctx = currentCoroutineContext()
        ctx.ensureActive()
        val maxApkBytes = UpdatePolicy.MAX_APK_BYTES
        if (update.apkBytes <= 0L || update.apkBytes > maxApkBytes) {
            throw AppUpdateException("更新包大小异常")
        }
        val expectedSha = normalizeSha256(update.sha256)
            ?: throw AppUpdateException("更新包校验信息无效")
        val dir = try {
            updatesDirectory().canonicalFile
        } catch (_: IOException) {
            throw AppUpdateException("更新缓存目录不可用")
        }
        if (!file.exists() || !file.isFile) {
            throw AppUpdateException("更新包不存在，请重新下载")
        }
        val canonical = try {
            file.canonicalFile
        } catch (_: IOException) {
            throw AppUpdateException("更新包路径无效")
        }
        if (canonical.parentFile != dir) {
            throw AppUpdateException("更新包路径无效")
        }
        if (file.length() != update.apkBytes) {
            throw AppUpdateException("更新包大小不匹配，请重新下载")
        }
        val digest = MessageDigest.getInstance("SHA-256")
        FileInputStream(file).use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                ctx.ensureActive()
                val read = input.read(buffer)
                if (read < 0) break
                if (read == 0) continue
                digest.update(buffer, 0, read)
            }
        }
        ctx.ensureActive()
        val actualSha = digest.digest().joinToString("") { byte ->
            "%02x".format(Locale.ROOT, byte.toInt() and 0xff)
        }
        if (!MessageDigest.isEqual(
                expectedSha.toByteArray(Charsets.US_ASCII),
                actualSha.toByteArray(Charsets.US_ASCII)
            )
        ) {
            throw AppUpdateException("更新包完整性校验失败，请重新下载")
        }

        val pm = context.packageManager
        val archiveInfo = try {
            pm.getPackageArchiveInfo(file.absolutePath, PackageManager.GET_SIGNING_CERTIFICATES)
        } catch (_: Exception) {
            null
        } ?: throw AppUpdateException("更新包无法解析，请重新下载")
        if (archiveInfo.packageName != context.packageName) {
            throw AppUpdateException("更新包包名与当前应用不一致")
        }
        val installedInfo = try {
            pm.getPackageInfo(context.packageName, PackageManager.GET_SIGNING_CERTIFICATES)
        } catch (_: PackageManager.NameNotFoundException) {
            throw AppUpdateException("无法读取当前应用信息")
        }
        val installedCode = installedInfo.longVersionCode
        if (update.versionCode <= installedCode) {
            throw AppUpdateException("该更新版本不高于当前已安装版本")
        }
        if (archiveInfo.longVersionCode != update.versionCode) {
            throw AppUpdateException("更新包版本号与更新信息不一致")
        }
        if (archiveInfo.longVersionCode <= installedCode) {
            throw AppUpdateException("该更新包版本不高于当前已安装版本")
        }
        if (update.versionName.isBlank() || archiveInfo.versionName != update.versionName) {
            throw AppUpdateException("更新包版本名称与更新信息不一致")
        }
        val appInfo = archiveInfo.applicationInfo
            ?: throw AppUpdateException("更新包缺少应用信息")
        if (appInfo.packageName != context.packageName) {
            throw AppUpdateException("更新包包名与当前应用不一致")
        }
        if ((appInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0) {
            throw AppUpdateException("不接受可调试的更新包")
        }
        if (appInfo.minSdkVersion > Build.VERSION.SDK_INT) {
            throw AppUpdateException("更新包要求更高的 Android 系统版本")
        }
        ctx.ensureActive()
        verifyNativeAbi(file)
        ctx.ensureActive()
        verifySignatures(installedInfo, archiveInfo)
        ctx.ensureActive()
    }

    private suspend fun verifyNativeAbi(file: File) {
        val ctx = currentCoroutineContext()
        try {
            ZipFile(file).use { zip ->
                if (zip.getEntry("AndroidManifest.xml") == null) {
                    throw AppUpdateException("更新包格式无效")
                }
                val abis = HashSet<String>()
                val entries = zip.entries()
                while (entries.hasMoreElements()) {
                    ctx.ensureActive()
                    val name = entries.nextElement().name
                    if (name.startsWith("lib/")) {
                        val rest = name.substring(4)
                        val slash = rest.indexOf('/')
                        if (slash > 0) {
                            abis.add(rest.substring(0, slash))
                        }
                    }
                }
                if ("arm64-v8a" !in abis) {
                    throw AppUpdateException("更新包不包含 arm64-v8a 原生库支持")
                }
                if (abis.any { it != "arm64-v8a" }) {
                    throw AppUpdateException("更新包包含不支持的处理器架构")
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: AppUpdateException) {
            throw e
        } catch (_: IOException) {
            ctx.ensureActive()
            throw AppUpdateException("更新包格式无效，请重新下载")
        } catch (_: Exception) {
            ctx.ensureActive()
            throw AppUpdateException("更新包格式无效，请重新下载")
        }
    }

    private fun verifySignatures(installedInfo: PackageInfo, archiveInfo: PackageInfo) {
        val installedSigning = installedInfo.signingInfo
            ?: throw AppUpdateException("无法读取当前应用签名信息")
        val archiveSigning = archiveInfo.signingInfo
            ?: throw AppUpdateException("更新包签名信息无效")
        // Compare only current signers (apkContentsSigners), never the rotation
        // history, so an older certificate cannot be used to downgrade.
        val installedSigners = installedSigning.apkContentsSigners ?: emptyArray<Signature>()
        val archiveSigners = archiveSigning.apkContentsSigners ?: emptyArray<Signature>()
        if (installedSigners.isEmpty() || archiveSigners.isEmpty()) {
            throw AppUpdateException("更新包签名信息无效")
        }
        if (archiveSigners.size != installedSigners.size) {
            throw AppUpdateException("更新包签名与当前应用不一致")
        }
        val installedBytes = installedSigners.map { it.toByteArray() }
        val archiveBytes = archiveSigners.map { it.toByteArray() }
        if (archiveBytes.any { isDebugCertificate(it) }) {
            throw AppUpdateException("不接受调试签名的更新包")
        }
        for (installed in installedBytes) {
            if (archiveBytes.none { candidate -> MessageDigest.isEqual(installed, candidate) }) {
                throw AppUpdateException("更新包签名与当前应用不一致")
            }
        }
        for (archive in archiveBytes) {
            if (installedBytes.none { candidate -> MessageDigest.isEqual(archive, candidate) }) {
                throw AppUpdateException("更新包签名与当前应用不一致")
            }
        }
    }

    private fun isDebugCertificate(der: ByteArray): Boolean {
        return try {
            val cert = CertificateFactory.getInstance("X.509")
                .generateCertificate(ByteArrayInputStream(der)) as? X509Certificate
                ?: return false
            cert.subjectX500Principal.name.contains("CN=Android Debug", ignoreCase = true) ||
                cert.issuerX500Principal.name.contains("CN=Android Debug", ignoreCase = true)
        } catch (_: Exception) {
            false
        }
    }

    private suspend fun fetchMetadata(url: String): String {
        val ctx = currentCoroutineContext()
        ctx.ensureActive()
        return try {
            withTimeout(METADATA_TOTAL_TIMEOUT_MS) {
                val opCtx = currentCoroutineContext()
                val deadline = System.nanoTime() + METADATA_TOTAL_TIMEOUT_MS * 1_000_000L
                executeWithRedirects(
                    url = url,
                    allowedHosts = UpdateTransportPolicy.METADATA_HOSTS,
                    maxRedirects = UpdateTransportPolicy.MAX_REDIRECTS,
                    accept = "application/vnd.github+json",
                    connectTimeoutMs = METADATA_CONNECT_TIMEOUT_MS,
                    readTimeoutMs = METADATA_READ_TIMEOUT_MS,
                    deadlineNanos = deadline,
                    untrustedMessage = "更新地址不受信任",
                    timeoutMessage = "检查更新超时，请稍后重试"
                ) { connection, code ->
                    when {
                        code == HttpURLConnection.HTTP_OK -> Unit
                        code == HttpURLConnection.HTTP_NOT_FOUND ->
                            throw AppUpdateException("未找到可用的发布版本，请前往发布页查看")
                        code == HttpURLConnection.HTTP_FORBIDDEN ->
                            throw AppUpdateException("GitHub 访问受限（可能已触发限流），请稍后重试")
                        code == 429 ->
                            throw AppUpdateException("请求过于频繁，请稍后重试")
                        code in 500..599 ->
                            throw AppUpdateException("GitHub 服务暂时不可用，请稍后重试")
                        else ->
                            throw AppUpdateException("检查更新失败（HTTP $code），请稍后重试")
                    }
                    UpdateTransportPolicy.validateDeclaredMetadataLength(
                        connection.contentLengthLong,
                        UpdateTransportPolicy.MAX_METADATA_BYTES
                    )
                    connection.inputStream.use { input ->
                        UpdateTransportPolicy.readMetadataUtf8(
                            input = input,
                            maxBytes = UpdateTransportPolicy.MAX_METADATA_BYTES,
                            deadlineNanos = deadline,
                            timeoutMessage = "检查更新超时，请稍后重试",
                            nowNanos = { System.nanoTime() },
                            checkActive = { opCtx.ensureActive() }
                        )
                    }
                }
            }
        } catch (e: TimeoutCancellationException) {
            ctx.ensureActive()
            throw AppUpdateException("检查更新超时，请稍后重试")
        } catch (e: CancellationException) {
            throw e
        } catch (e: AppUpdateException) {
            throw e
        } catch (_: SocketTimeoutException) {
            ctx.ensureActive()
            throw AppUpdateException("请求超时，请检查网络后重试")
        } catch (_: IOException) {
            ctx.ensureActive()
            throw AppUpdateException("网络连接失败，请检查网络后重试")
        } catch (_: Exception) {
            ctx.ensureActive()
            throw AppUpdateException("检查更新失败，请稍后重试")
        }
    }

    private class RedirectSignal(val location: String?) : Exception()

    /**
     * Opens each redirect hop and runs [onResponse] for the final connection
     * while the same cancellation registration stays active from before
     * response headers are requested until the caller finishes reading the
     * body. The connection is disconnected only after [onResponse] returns.
     */
    private suspend fun <T> executeWithRedirects(
        url: String,
        allowedHosts: Set<String>,
        maxRedirects: Int,
        accept: String,
        connectTimeoutMs: Int,
        readTimeoutMs: Int,
        deadlineNanos: Long,
        untrustedMessage: String,
        timeoutMessage: String,
        onResponse: (HttpURLConnection, Int) -> T
    ): T {
        val ctx = currentCoroutineContext()
        val tracker = RedirectTracker(
            allowedHosts = allowedHosts,
            maxRedirects = maxRedirects,
            untrustedMessage = untrustedMessage
        )
        var current = tracker.start(url)
        while (true) {
            ctx.ensureActive()
            val remainingMs = UpdateTransportPolicy.remainingTimeoutMs(deadlineNanos, System.nanoTime())
                ?: throw AppUpdateException(timeoutMessage)
            val connection = try {
                current.toURL().openConnection() as? HttpURLConnection
                    ?: throw AppUpdateException("更新地址不受支持")
            } catch (e: AppUpdateException) {
                throw e
            } catch (_: Exception) {
                throw AppUpdateException("更新地址无效")
            }
            val value: T = try {
                withCancellationDisconnect(connection) {
                    connection.instanceFollowRedirects = false
                    connection.connectTimeout =
                        minOf(connectTimeoutMs.toLong(), remainingMs).coerceAtLeast(1L).toInt()
                    connection.readTimeout =
                        minOf(readTimeoutMs.toLong(), remainingMs).coerceAtLeast(1L).toInt()
                    connection.useCaches = false
                    connection.requestMethod = "GET"
                    connection.setRequestProperty("Accept", accept)
                    connection.setRequestProperty("User-Agent", "Shixin/${BuildConfig.VERSION_NAME}")
                    connection.setRequestProperty("Accept-Encoding", "identity")
                    val code = connection.responseCode
                    if (code in UpdateTransportPolicy.REDIRECT_CODES) {
                        throw RedirectSignal(connection.getHeaderField("Location"))
                    }
                    onResponse(connection, code)
                }
            } catch (e: RedirectSignal) {
                current = tracker.follow(current, e.location)
                continue
            }
            return value
        }
    }

    private suspend fun <T> withCancellationDisconnect(
        connection: HttpURLConnection,
        block: () -> T
    ): T = suspendCancellableCoroutine { cont ->
        cont.invokeOnCancellation {
            val _ = runCatching { connection.disconnect() }
        }
        try {
            if (!cont.isActive) throw CancellationException("更新已取消")
            val value = block()
            if (cont.isActive) {
                cont.resume(value)
            }
        } catch (t: Throwable) {
            if (t is CancellationException) {
                cont.cancel(t)
            } else if (cont.isActive) {
                cont.resumeWithException(t)
            }
        } finally {
            val _ = runCatching { connection.disconnect() }
        }
    }

    private fun cleanupCachedUpdates(dir: File) {
        val nowMs = System.currentTimeMillis()
        val files = dir.listFiles() ?: return
        for (candidate in files) {
            if (!candidate.isFile) continue
            val name = candidate.name
            val shouldDelete = UpdateTransportPolicy.isLeftoverPartFile(name) ||
                UpdateTransportPolicy.isStaleCacheApk(name, candidate.lastModified(), nowMs)
            if (shouldDelete) {
                val _ = runCatching { candidate.delete() }
            }
        }
    }

    private fun deleteOwnedUpdateFile(file: File) {
        try {
            val dir = updatesDirectory().canonicalFile
            val canonical = file.canonicalFile
            if (canonical.parentFile != dir) return
            if (!canonical.isFile) return
            val name = canonical.name
            if (!name.startsWith("shixin-") || !name.endsWith(".apk")) return
            if (Files.isSymbolicLink(file.toPath())) return
            canonical.delete()
        } catch (_: Exception) {
            // Best effort cleanup; never mask the original failure.
        }
    }

    private fun normalizeSha256(raw: String): String? {
        val value = raw.trim().lowercase(Locale.ROOT)
        if (value.length != 64) return null
        if (value.any { it !in '0'..'9' && it !in 'a'..'f' }) return null
        return value
    }

    private fun updatesDirectory(): File = File(context.cacheDir, "updates")

    companion object {
        private val mutex = Mutex()

        private const val METADATA_CONNECT_TIMEOUT_MS = 10_000
        private const val METADATA_READ_TIMEOUT_MS = 15_000
        private const val METADATA_TOTAL_TIMEOUT_MS = 30_000L
        private const val DOWNLOAD_CONNECT_TIMEOUT_MS = 15_000
        private const val DOWNLOAD_READ_TIMEOUT_MS = 20_000
        private const val DOWNLOAD_TOTAL_TIMEOUT_MS = 15L * 60L * 1000L
        private const val APK_MIME_TYPE = "application/vnd.android.package-archive"
    }
}
