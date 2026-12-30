package app.shixin.mail

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.itos.coui.dialog.CouiDialogAction
import com.itos.coui.dialog.CouiDialogActionStyle
import com.itos.coui.dialog.CouiDialogDefaults
import com.itos.coui.dialog.Dialog
import com.itos.coui.layout.Item
import com.itos.coui.text.CouiTextKind
import com.itos.coui.text.Text
import com.itos.coui.theme.CouiTheme
import java.io.File
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private enum class UpdateFailureStage { CHECK, DOWNLOAD, VERIFY, INSTALL }

internal class UpdateTask {
    private var token: Long = 0L
    var job: Job? = null

    fun begin(): Long {
        token++
        job?.cancel()
        job = null
        return token
    }

    fun cancel() {
        token++
        job?.cancel()
        job = null
    }

    fun current(candidate: Long): Boolean = token == candidate

    fun acceptsDownloadProgress(candidate: Long, downloading: Boolean): Boolean =
        current(candidate) && downloading

    fun finish(candidate: Long) {
        if (current(candidate)) job = null
    }
}

internal enum class UpdatePermissionAction { SHOW_INSTALL, OPEN_SETTINGS }

internal fun updatePermissionAction(canInstall: Boolean): UpdatePermissionAction =
    if (canInstall) UpdatePermissionAction.SHOW_INSTALL else UpdatePermissionAction.OPEN_SETTINGS

internal class UpdateDownloadLease {
    var file: File? = null
        private set
    var verified: Boolean = false
        private set

    fun attach(downloaded: File) {
        file = downloaded
    }

    fun markVerified() {
        verified = true
    }

    fun pendingCleanup(): File? = if (verified) null else file
}

private sealed interface UpdatePhase {
    data object Idle : UpdatePhase
    data object Checking : UpdatePhase
    data object UpToDate : UpdatePhase
    data class Available(val update: AppUpdate) : UpdatePhase
    data class Downloading(val update: AppUpdate, val downloaded: Long, val total: Long) : UpdatePhase
    data class Verifying(val update: AppUpdate) : UpdatePhase
    data class Ready(val update: AppUpdate, val file: File) : UpdatePhase
    data class Installing(val update: AppUpdate, val file: File) : UpdatePhase
    data class Failed(
        val update: AppUpdate?,
        val message: String,
        val stage: UpdateFailureStage,
        val file: File? = null
    ) : UpdatePhase
}

private val UpdatePhase.updateOrNull: AppUpdate?
    get() = when (this) {
        is UpdatePhase.Available -> update
        is UpdatePhase.Downloading -> update
        is UpdatePhase.Verifying -> update
        is UpdatePhase.Ready -> update
        is UpdatePhase.Installing -> update
        is UpdatePhase.Failed -> update
        else -> null
    }

private fun formatUpdateSize(bytes: Long): String {
    if (bytes <= 0L) return "大小未知"
    return when {
        bytes >= 1024L * 1024L * 1024L ->
            String.format(Locale.US, "%.2f GB", bytes.toDouble() / (1024.0 * 1024.0 * 1024.0))
        bytes >= 1024L * 1024L ->
            String.format(Locale.US, "%.1f MB", bytes.toDouble() / (1024.0 * 1024.0))
        bytes >= 1024L ->
            String.format(Locale.US, "%.0f KB", bytes.toDouble() / 1024.0)
        else -> "$bytes B"
    }
}

private fun updateProgressPercent(downloaded: Long, total: Long): Int? {
    if (total <= 0L) return null
    val ratio = downloaded.toDouble() / total.toDouble()
    return (ratio.coerceIn(0.0, 1.0) * 100.0).toInt()
}

private fun safeUpdateMessage(e: Exception, fallback: String): String =
    (e as? AppUpdateException)?.message?.takeIf { it.isNotBlank() } ?: fallback

private fun checkFailureMessage(e: Exception): String = when (e) {
    is AppUpdateException -> safeUpdateMessage(e, "检查更新失败，请稍后重试")
    is SocketTimeoutException -> "网络请求超时，请稍后重试"
    is UnknownHostException, is ConnectException, is IOException -> "网络连接失败，请检查网络后重试"
    else -> "检查更新失败，请稍后重试"
}

private fun downloadFailureMessage(e: Exception): String = when (e) {
    is AppUpdateException -> safeUpdateMessage(e, "下载更新失败，请稍后重试")
    is SocketTimeoutException -> "下载超时，请检查网络后重试"
    is UnknownHostException, is ConnectException, is IOException -> "下载失败，请检查网络后重试"
    else -> "下载更新失败，请稍后重试"
}

private fun readInstallAllowed(service: AppUpdateService): Boolean =
    try {
        service.canInstall()
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        false
    }

private suspend fun deleteUnverifiedUpdateFile(file: File) {
    withContext(NonCancellable + Dispatchers.IO) {
        try {
            if (file.exists()) file.delete()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // 尽力清理；校验失败时服务侧也会处理，避免留下未验证的完整包。
        }
    }
}

@Composable
internal fun AppUpdateItem() {
    val ctx = LocalContext.current
    val toast = LocalShixinToast.current
    val scope = rememberCoroutineScope()
    val service = remember(ctx) { AppUpdateService(ctx.applicationContext) }
    val lifecycleOwner = LocalLifecycleOwner.current
    var phase by remember { mutableStateOf<UpdatePhase>(UpdatePhase.Idle) }
    var dialogVisible by remember { mutableStateOf(false) }
    var installAllowed by remember { mutableStateOf(readInstallAllowed(service)) }
    val task = remember { UpdateTask() }

    // 只刷新安装权限状态，绝不因返回页面而自动打开系统安装器。
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                installAllowed = readInstallAllowed(service)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    DisposableEffect(Unit) {
        onDispose {
            task.cancel()
            // 已下载完成的文件不在这里删除：系统安装器可能仍在读取。
        }
    }

    fun openReleasePage() {
        dialogVisible = false
        openExternalUrl(ctx, UpdatePolicy.RELEASES_URL) {
            toast.show("无法打开链接，请检查是否已安装浏览器或系统限制")
        }
    }

    fun openInstallSettingsSafely() {
        try {
            service.openInstallSettings()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val message = (e as? AppUpdateException)?.message?.takeIf { it.isNotBlank() }
                ?: "无法打开系统设置，请手动允许安装未知应用"
            toast.show(message)
        }
    }

    fun startCheck() {
        if (phase is UpdatePhase.Checking || phase is UpdatePhase.Downloading ||
            phase is UpdatePhase.Verifying || phase is UpdatePhase.Installing
        ) return
        val token = task.begin()
        phase = UpdatePhase.Checking
        dialogVisible = false
        task.job = scope.launch {
            try {
                val result = service.check()
                if (!task.current(token)) return@launch
                when (result) {
                    is UpdateCheckResult.Current -> {
                        phase = UpdatePhase.UpToDate
                        dialogVisible = false
                    }
                    is UpdateCheckResult.Available -> {
                        phase = UpdatePhase.Available(result.update)
                        dialogVisible = true
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (task.current(token)) {
                    val message = checkFailureMessage(e)
                    phase = UpdatePhase.Failed(null, message, UpdateFailureStage.CHECK)
                    dialogVisible = false
                    toast.show(message)
                }
            } finally {
                task.finish(token)
            }
        }
    }

    fun cancelDownload() {
        task.cancel()
        phase = UpdatePhase.Idle
        dialogVisible = false
    }

    fun startDownload(update: AppUpdate) {
        if (phase is UpdatePhase.Downloading || phase is UpdatePhase.Verifying || phase is UpdatePhase.Installing) return
        val token = task.begin()
        phase = UpdatePhase.Downloading(update, 0L, update.apkBytes.coerceAtLeast(0L))
        dialogVisible = true
        task.job = scope.launch {
            val lease = UpdateDownloadLease()
            try {
                val file = service.download(update) { downloaded, total ->
                    // 服务在 IO 线程回调；所有状态写入都切回 Compose 主线程并校验令牌。
                    scope.launch(Dispatchers.Main.immediate) {
                        if (task.acceptsDownloadProgress(token, phase is UpdatePhase.Downloading)) {
                            val totalBytes = total.takeIf { it > 0L } ?: update.apkBytes.coerceAtLeast(0L)
                            phase = UpdatePhase.Downloading(update, downloaded.coerceAtLeast(0L), totalBytes)
                        }
                    }
                }
                lease.attach(file)
                if (!task.current(token)) return@launch
                phase = UpdatePhase.Verifying(update)
                service.verify(file, update)
                lease.markVerified()
                if (!task.current(token)) return@launch
                phase = UpdatePhase.Ready(update, file)
                installAllowed = readInstallAllowed(service)
                dialogVisible = true
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (task.current(token)) {
                    val stage = if (lease.file == null) UpdateFailureStage.DOWNLOAD else UpdateFailureStage.VERIFY
                    val message = if (stage == UpdateFailureStage.VERIFY) {
                        safeUpdateMessage(e, "更新包校验失败，请重新下载")
                    } else {
                        downloadFailureMessage(e)
                    }
                    phase = UpdatePhase.Failed(update, message, stage)
                    dialogVisible = true
                }
            } finally {
                val leftover = lease.pendingCleanup()
                if (leftover != null) {
                    deleteUnverifiedUpdateFile(leftover)
                }
                task.finish(token)
            }
        }
    }

    fun startInstall(update: AppUpdate, file: File) {
        if (phase is UpdatePhase.Installing) return
        if (!readInstallAllowed(service)) {
            installAllowed = false
            openInstallSettingsSafely()
            return
        }
        installAllowed = true
        val token = task.begin()
        phase = UpdatePhase.Installing(update, file)
        dialogVisible = true
        task.job = scope.launch {
            try {
                service.launchInstaller(file, update)
                if (task.current(token)) {
                    phase = UpdatePhase.Ready(update, file)
                    dialogVisible = false
                    toast.show("已打开系统安装器")
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (task.current(token)) {
                    phase = UpdatePhase.Failed(
                        update,
                        safeUpdateMessage(e, "无法打开系统安装器，请检查安装权限后重试"),
                        UpdateFailureStage.INSTALL,
                        file
                    )
                    dialogVisible = true
                }
            } finally {
                task.finish(token)
            }
        }
    }

    fun retryFailed(failed: UpdatePhase.Failed) {
        val update = failed.update
        if (update == null) {
            startCheck()
            return
        }
        when (failed.stage) {
            UpdateFailureStage.DOWNLOAD, UpdateFailureStage.VERIFY -> startDownload(update)
            UpdateFailureStage.INSTALL -> {
                val file = failed.file
                if (file != null) startInstall(update, file) else startDownload(update)
            }
            UpdateFailureStage.CHECK -> startCheck()
        }
    }

    val summary = when (val current = phase) {
        UpdatePhase.Idle -> "当前版本 ${BuildConfig.VERSION_NAME}（${BuildConfig.VERSION_CODE}）"
        UpdatePhase.Checking -> "正在检查更新…"
        UpdatePhase.UpToDate -> "未发现比当前版本更新的正式版"
        is UpdatePhase.Available -> "发现新版本 ${current.update.versionName}"
        is UpdatePhase.Downloading -> {
            val pct = updateProgressPercent(current.downloaded, current.total)
            if (pct != null) "正在下载更新… $pct%" else "正在下载更新…"
        }
        is UpdatePhase.Verifying -> "正在校验更新包…"
        is UpdatePhase.Ready -> "更新 ${current.update.versionName} 已下载，点击安装"
        is UpdatePhase.Installing -> "正在打开系统安装器…"
        is UpdatePhase.Failed -> if (current.update == null) "检查更新失败，点击重试" else "更新失败，点击重试"
    }

    val itemEnabled = phase !is UpdatePhase.Checking
    val itemClick: () -> Unit = {
        when (val current = phase) {
            UpdatePhase.Idle, UpdatePhase.UpToDate -> startCheck()
            is UpdatePhase.Failed -> retryFailed(current)
            is UpdatePhase.Available, is UpdatePhase.Downloading, is UpdatePhase.Verifying, is UpdatePhase.Ready, is UpdatePhase.Installing -> dialogVisible = true
            UpdatePhase.Checking -> Unit
        }
    }

    Item(
        enabled = itemEnabled,
        onClick = itemClick,
        summary = {
            Text(
                text = summary,
                kind = CouiTextKind.ItemSummary,
                color = colors.onSurfaceVariant,
                maxLines = 3
            )
        },
        trailing = {
            when (val current = phase) {
                is UpdatePhase.Downloading -> {
                    val pct = updateProgressPercent(current.downloaded, current.total)
                    if (pct != null) {
                        Text(
                            text = "$pct%",
                            kind = CouiTextKind.ItemSummary,
                            color = colors.onSurfaceVariant,
                            maxLines = 1
                        )
                    } else PreferenceArrow()
                }
                else -> PreferenceArrow()
            }
        }
    ) {
        Text(text = "检查更新", kind = CouiTextKind.ItemTitle)
    }

    if (dialogVisible && phase !is UpdatePhase.Idle && phase !is UpdatePhase.Checking && phase !is UpdatePhase.UpToDate) {
        val current = phase
        val title = when (current) {
            is UpdatePhase.Failed -> if (current.update == null) "检查更新失败" else "更新失败"
            else -> current.updateOrNull?.let { "发现新版本 ${it.versionName.take(32)}" } ?: "检查更新"
        }
        val confirmAction: CouiDialogAction
        val dismissAction: CouiDialogAction
        when (current) {
            is UpdatePhase.Available -> {
                confirmAction = CouiDialogAction(
                    "下载",
                    style = CouiDialogActionStyle.Primary,
                    onClick = { startDownload(current.update) }
                )
                dismissAction = CouiDialogAction("稍后", onClick = { dialogVisible = false })
            }
            is UpdatePhase.Downloading -> {
                confirmAction = CouiDialogAction("取消下载", onClick = { cancelDownload() })
                dismissAction = CouiDialogAction("收起", onClick = { dialogVisible = false })
            }
            is UpdatePhase.Verifying -> {
                confirmAction = CouiDialogAction("取消", onClick = { cancelDownload() })
                dismissAction = CouiDialogAction("收起", onClick = { dialogVisible = false })
            }
            is UpdatePhase.Ready -> {
                confirmAction = if (installAllowed) {
                    CouiDialogAction(
                        "安装",
                        style = CouiDialogActionStyle.Primary,
                        onClick = { startInstall(current.update, current.file) }
                    )
                } else {
                    CouiDialogAction(
                        "允许安装更新",
                        style = CouiDialogActionStyle.Primary,
                        onClick = {
                            when (updatePermissionAction(readInstallAllowed(service))) {
                                UpdatePermissionAction.SHOW_INSTALL -> installAllowed = true
                                UpdatePermissionAction.OPEN_SETTINGS -> {
                                    installAllowed = false
                                    openInstallSettingsSafely()
                                }
                            }
                        }
                    )
                }
                dismissAction = CouiDialogAction("稍后", onClick = { dialogVisible = false })
            }
            is UpdatePhase.Installing -> {
                confirmAction = CouiDialogAction("正在打开…", onClick = {}, enabled = false)
                dismissAction = CouiDialogAction("收起", onClick = { dialogVisible = false })
            }
            is UpdatePhase.Failed -> {
                confirmAction = CouiDialogAction(
                    "前往发布页",
                    style = CouiDialogActionStyle.Primary,
                    onClick = { openReleasePage() }
                )
                dismissAction = CouiDialogAction("关闭", onClick = { dialogVisible = false })
            }
            else -> {
                confirmAction = CouiDialogAction("关闭", onClick = { dialogVisible = false })
                dismissAction = CouiDialogAction("关闭", onClick = { dialogVisible = false })
            }
        }
        Dialog(
            visible = true,
            title = title,
            material = CouiDialogDefaults.material(CouiTheme.isDark),
            onDismissRequest = { dialogVisible = false },
            confirmAction = confirmAction,
            dismissAction = dismissAction
        ) {
            UpdateDialogBody(phase = current, installAllowed = installAllowed)
        }
    }
}

@Composable
private fun UpdateDialogBody(phase: UpdatePhase, installAllowed: Boolean) {
    val c = colors
    Column(
        modifier = Modifier.fillMaxWidth()
            .padding(horizontal = CouiDialogDefaults.contentPadding)
            .padding(bottom = 18.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        when (phase) {
            is UpdatePhase.Available -> {
                val update = phase.update
                DialogBodyText("版本 ${update.versionName} · 安装包 ${formatUpdateSize(update.apkBytes)}", c.onSurfaceVariant)
                DialogSectionLabel("更新说明")
                UpdateNotes(update.notes)
            }
            is UpdatePhase.Downloading -> {
                val update = phase.update
                DialogBodyText("正在下载 ${update.versionName}…", c.onSurface)
                val pct = updateProgressPercent(phase.downloaded, phase.total)
                if (pct != null) {
                    LinearProgressIndicator(
                        progress = { pct / 100f },
                        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(50)),
                        color = c.accent,
                        trackColor = c.outlineVariant
                    )
                    DialogBodyText(
                        "$pct% · ${formatUpdateSize(phase.downloaded)} / ${formatUpdateSize(phase.total)}",
                        c.onSurfaceVariant
                    )
                } else {
                    LinearProgressIndicator(
                        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(50)),
                        color = c.accent,
                        trackColor = c.outlineVariant
                    )
                    DialogBodyText("已下载 ${formatUpdateSize(phase.downloaded)}", c.onSurfaceVariant)
                }
            }
            is UpdatePhase.Verifying -> {
                DialogBodyText("正在校验更新包…", c.onSurface)
                LinearProgressIndicator(
                    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(50)),
                    color = c.accent,
                    trackColor = c.outlineVariant
                )
                DialogBodyText("校验通过后即可安装。", c.onSurfaceVariant)
            }
            is UpdatePhase.Ready -> {
                val update = phase.update
                DialogBodyText("下载完成，更新包校验通过。", c.onSurface)
                DialogBodyText("版本 ${update.versionName} · ${formatUpdateSize(update.apkBytes)}", c.onSurfaceVariant)
                if (installAllowed) {
                    DialogBodyText("点击「安装」打开系统安装器。", c.onSurfaceVariant)
                } else {
                    DialogBodyText("需要允许安装未知应用。点击「允许安装更新」前往设置，返回后再次点击「安装」。", c.onSurfaceVariant)
                }
            }
            is UpdatePhase.Installing -> {
                DialogBodyText("正在打开系统安装器…", c.onSurface)
            }
            is UpdatePhase.Failed -> {
                DialogBodyText(phase.message, c.onSurface)
                DialogBodyText("可关闭后点击「检查更新」重试。", c.onSurfaceVariant)
            }
            else -> Unit
        }
    }
}

@Composable
private fun DialogSectionLabel(text: String) {
    BasicText(
        text = text,
        style = TextStyle(
            color = colors.onSurface,
            fontSize = 14.sp,
            lineHeight = 20.sp,
            fontWeight = FontWeight.SemiBold
        )
    )
}

@Composable
private fun DialogBodyText(text: String, color: Color) {
    BasicText(
        text = text,
        style = TextStyle(
            color = color,
            fontSize = 14.sp,
            lineHeight = 20.sp
        ),
        modifier = Modifier.fillMaxWidth()
    )
}

@Composable
private fun UpdateNotes(notes: String) {
    val c = colors
    val text = notes.trim().ifEmpty { "暂无版本说明" }
    key(text) {
        BasicText(
            text = text,
            style = TextStyle(
                color = if (notes.isBlank()) c.onSurfaceVariant else c.onSurface,
                fontSize = 14.sp,
                lineHeight = 20.sp
            ),
            modifier = Modifier.fillMaxWidth()
        )
    }
}
