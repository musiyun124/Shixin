package app.shixin.mail

import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.URI
import java.net.URISyntaxException
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction
import java.util.Locale

internal object UpdateTransportPolicy {
    const val MAX_REDIRECTS = 5
    const val MAX_METADATA_BYTES = 256L * 1024L
    const val CACHE_MAX_AGE_MS = 24L * 60L * 60L * 1000L
    const val DOWNLOAD_PROGRESS_INTERVAL_MS = 150L

    val REDIRECT_CODES: Set<Int> = setOf(301, 302, 303, 307, 308)

    // Exact official GitHub hosts; no wildcard subdomains are accepted.
    // raw.githubusercontent.com is intentionally omitted: release metadata and
    // assets are served from the API, github.com and release asset CDN hosts.
    val METADATA_HOSTS: Set<String> = setOf(
        "api.github.com",
        "github.com",
        "release-assets.githubusercontent.com",
        "objects.githubusercontent.com",
    )

    val DOWNLOAD_HOSTS: Set<String> = setOf(
        "github.com",
        "release-assets.githubusercontent.com",
        "objects.githubusercontent.com",
    )

    fun validateHttpsUri(raw: String, allowedHosts: Set<String>, errorMessage: String): URI {
        val uri = try {
            URI(raw)
        } catch (_: URISyntaxException) {
            throw AppUpdateException(errorMessage)
        }
        return validateHttpsUri(uri, allowedHosts, errorMessage)
    }

    fun validateHttpsUri(uri: URI, allowedHosts: Set<String>, errorMessage: String): URI {
        if (!"https".equals(uri.scheme, ignoreCase = true)) {
            throw AppUpdateException(errorMessage)
        }
        if (uri.isOpaque) {
            throw AppUpdateException(errorMessage)
        }
        if (uri.rawFragment != null || uri.fragment != null) {
            throw AppUpdateException(errorMessage)
        }
        if (uri.rawUserInfo != null ||
            uri.userInfo != null ||
            uri.rawAuthority?.contains("@") == true
        ) {
            throw AppUpdateException(errorMessage)
        }
        val host = uri.host?.lowercase(Locale.ROOT) ?: throw AppUpdateException(errorMessage)
        if (host.isEmpty() || host.endsWith(".")) {
            throw AppUpdateException(errorMessage)
        }
        if (uri.port != -1 && uri.port != 443) {
            throw AppUpdateException(errorMessage)
        }
        if (host !in allowedHosts) {
            throw AppUpdateException(errorMessage)
        }
        return uri
    }

    fun normalizeUriKey(uri: URI): String {
        val normalized = uri.normalize()
        val scheme = normalized.scheme?.lowercase(Locale.ROOT) ?: ""
        val host = normalized.host?.lowercase(Locale.ROOT) ?: ""
        val rawPath = normalized.rawPath ?: ""
        val rawQuery = normalized.rawQuery?.let { "?$it" } ?: ""
        return "$scheme://$host$rawPath$rawQuery"
    }

    fun remainingTimeoutMs(deadlineNanos: Long, nowNanos: Long): Long? {
        val remaining = deadlineNanos - nowNanos
        if (remaining <= 0L) return null
        return (remaining + 999_999L) / 1_000_000L
    }

    fun validateDeclaredDownloadLength(declaredLength: Long, expectedBytes: Long, maxBytes: Long) {
        if (declaredLength < 0L) return
        if (declaredLength > maxBytes) {
            throw AppUpdateException("更新包大小超出限制，已取消下载")
        }
        if (declaredLength != expectedBytes) {
            throw AppUpdateException("更新包大小与更新信息不一致，请重新检查更新")
        }
    }

    fun validateDeclaredMetadataLength(declaredLength: Long, maxBytes: Long) {
        if (declaredLength > maxBytes) {
            throw AppUpdateException("更新信息过大，请前往发布页查看")
        }
    }

    fun isStaleCacheApk(name: String, lastModifiedMs: Long, nowMs: Long): Boolean {
        if (!name.startsWith("shixin-") || !name.endsWith(".apk")) return false
        if (lastModifiedMs <= 0L) return true
        return nowMs - lastModifiedMs > CACHE_MAX_AGE_MS
    }

    fun isLeftoverPartFile(name: String): Boolean =
        name.startsWith("shixin-") && name.endsWith(".part")

    fun readMetadataUtf8(
        input: InputStream,
        maxBytes: Long,
        deadlineNanos: Long,
        timeoutMessage: String,
        nowNanos: () -> Long,
        checkActive: () -> Unit,
    ): String {
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(8 * 1024)
        var total = 0L
        while (true) {
            checkActive()
            if (nowNanos() >= deadlineNanos) throw AppUpdateException(timeoutMessage)
            val read = input.read(buffer)
            checkActive()
            if (nowNanos() >= deadlineNanos) throw AppUpdateException(timeoutMessage)
            if (read < 0) break
            if (read == 0) continue
            total += read.toLong()
            if (total > maxBytes) {
                throw AppUpdateException("更新信息过大，请前往发布页查看")
            }
            output.write(buffer, 0, read)
        }
        checkActive()
        if (nowNanos() >= deadlineNanos) throw AppUpdateException(timeoutMessage)
        return decodeStrictUtf8(output.toByteArray())
    }

    fun copyDownloadBody(
        input: InputStream,
        output: OutputStream,
        expectedBytes: Long,
        maxBytes: Long,
        deadlineNanos: Long,
        timeoutMessage: String,
        nowNanos: () -> Long,
        checkActive: () -> Unit,
        onProgress: (Long, Long) -> Unit,
        progressIntervalMs: Long = DOWNLOAD_PROGRESS_INTERVAL_MS,
    ): Long {
        onProgress(0L, expectedBytes)
        val buffer = ByteArray(64 * 1024)
        var written = 0L
        var lastProgressAt = nowNanos()
        var lastProgressBytes = -1L
        val progressIntervalNanos = progressIntervalMs.coerceAtLeast(0L) * 1_000_000L
        while (true) {
            checkActive()
            if (nowNanos() >= deadlineNanos) throw AppUpdateException(timeoutMessage)
            val read = input.read(buffer)
            checkActive()
            if (nowNanos() >= deadlineNanos) throw AppUpdateException(timeoutMessage)
            if (read < 0) break
            if (read == 0) continue
            written += read.toLong()
            if (written > expectedBytes || written > maxBytes) {
                throw AppUpdateException("更新包大小超出预期，已中止下载")
            }
            output.write(buffer, 0, read)
            val now = nowNanos()
            if (lastProgressBytes < 0L ||
                now - lastProgressAt >= progressIntervalNanos ||
                written == expectedBytes
            ) {
                lastProgressAt = now
                lastProgressBytes = written
                onProgress(written, expectedBytes)
            }
        }
        checkActive()
        if (nowNanos() >= deadlineNanos) throw AppUpdateException(timeoutMessage)
        if (written != expectedBytes) {
            throw AppUpdateException("更新包下载不完整，请重新下载")
        }
        return written
    }

    private fun decodeStrictUtf8(bytes: ByteArray): String {
        val decoder = Charsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
        return try {
            decoder.decode(ByteBuffer.wrap(bytes)).toString()
        } catch (_: CharacterCodingException) {
            throw AppUpdateException("更新信息编码无效，请前往发布页查看")
        }
    }
}

internal class RedirectTracker(
    private val allowedHosts: Set<String>,
    private val maxRedirects: Int,
    private val untrustedMessage: String,
    private val invalidRedirectMessage: String = "服务器返回了无效的重定向",
    private val tooManyRedirectsMessage: String = "更新地址重定向次数过多",
    private val loopMessage: String = "更新地址发生重定向环路",
) {
    private val visited = HashSet<String>()
    private var redirects = 0

    fun start(rawUrl: String): URI {
        val uri = UpdateTransportPolicy.validateHttpsUri(rawUrl, allowedHosts, untrustedMessage)
        visited.add(UpdateTransportPolicy.normalizeUriKey(uri))
        return uri
    }

    fun follow(current: URI, location: String?): URI {
        if (location.isNullOrBlank()) {
            throw AppUpdateException(invalidRedirectMessage)
        }
        val resolved = try {
            current.resolve(location)
        } catch (_: IllegalArgumentException) {
            throw AppUpdateException(invalidRedirectMessage)
        }
        val next = UpdateTransportPolicy.validateHttpsUri(resolved, allowedHosts, untrustedMessage)
        redirects += 1
        if (redirects > maxRedirects) {
            throw AppUpdateException(tooManyRedirectsMessage)
        }
        val key = UpdateTransportPolicy.normalizeUriKey(next)
        if (!visited.add(key)) {
            throw AppUpdateException(loopMessage)
        }
        return next
    }
}
