package app.shixin.mail

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.itos.coui.button.Button
import com.itos.coui.button.CouiButtonStyle
import com.itos.coui.dialog.CouiDialogDefaults
import com.itos.coui.layout.Divider
import com.itos.coui.layout.Group
import com.itos.coui.sheet.BottomSheet
import com.itos.coui.text.CouiTextKind
import com.itos.coui.text.Text as CouiText
import com.itos.coui.text.rememberCouiTextStyle
import com.itos.coui.theme.CouiTheme
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private tailrec fun Context.exportFindActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.exportFindActivity()
    else -> null
}

private fun exportRemoteImagesAllowed(ctx: Context): Boolean {
    val app = ctx.applicationContext ?: ctx
    val policy = app.getSharedPreferences("sample", 0).getInt("remoteImages", 2)
    if (policy == 2) return true
    if (policy != 1) return false
    return runCatching {
        val cm = requireNotNull(app.getSystemService(ConnectivityManager::class.java))
        cm.getNetworkCapabilities(cm.activeNetwork)
            ?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
    }.getOrDefault(false)
}

private fun exportSenderDisplay(raw: String): String {
    val name = senderLabel(raw).ifBlank { raw.trim() }.ifBlank { "未知发件人" }
    val address = contactFrom(raw)?.address.orEmpty()
    return when {
        address.isBlank() -> name
        address.equals(name, ignoreCase = true) -> address
        else -> "$name <$address>"
    }
}

private fun sampleExportBitmap(file: File): Bitmap? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(file.absolutePath, bounds)
    val srcW = bounds.outWidth
    val srcH = bounds.outHeight
    if (srcW <= 0 || srcH <= 0) return null
    var sample = 1
    while (sample < 64 && (srcW / sample > 1080 || srcH / sample > 4096)) {
        sample *= 2
    }
    val opts = BitmapFactory.Options().apply {
        inSampleSize = sample
        inPreferredConfig = Bitmap.Config.ARGB_8888
    }
    return runCatching { BitmapFactory.decodeFile(file.absolutePath, opts) }.getOrNull()
}

private class ExportPreviewResult(val bitmap: Bitmap?, val failed: Boolean)

@Composable
private fun ExportPreviewImage(
    file: File,
    index: Int,
    total: Int,
    modifier: Modifier = Modifier,
) {
    val preview by produceState<ExportPreviewResult?>(
        initialValue = null,
        file.absolutePath,
        file.length(),
        file.lastModified(),
    ) {
        val decoded = withContext(Dispatchers.IO) { sampleExportBitmap(file) }
        value = if (decoded != null) ExportPreviewResult(decoded, false)
        else ExportPreviewResult(null, true)
    }
    DisposableEffect(preview?.bitmap) {
        val owned = preview?.bitmap
        onDispose {
            if (owned != null && !owned.isRecycled) owned.recycle()
        }
    }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        if (total > 1) {
            BasicText(
                text = "第 ${index + 1} / $total 张",
                style = compactExportTextStyle(CouiTheme.colorScheme.onSurfaceVariant, 11, 15),
            )
        }
        val bmp = preview?.bitmap
        when {
            bmp != null && !bmp.isRecycled -> Image(
                bitmap = bmp.asImageBitmap(),
                contentDescription = if (total > 1) "长图预览第 ${index + 1} 张，共 $total 张" else "长图预览",
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(bmp.width.toFloat() / bmp.height.coerceAtLeast(1).toFloat())
                    .clip(RoundedCornerShape(10.dp))
                    .background(CouiTheme.colorScheme.surface),
                contentScale = ContentScale.Fit,
            )

            preview?.failed == true -> Box(
                modifier = Modifier.fillMaxWidth().heightIn(min = 120.dp)
                    .clip(RoundedCornerShape(10.dp)).background(CouiTheme.colorScheme.card),
                contentAlignment = Alignment.Center,
            ) {
                BasicText(
                    text = "预览加载失败，可尝试保存或分享",
                    style = compactExportTextStyle(CouiTheme.colorScheme.onSurfaceVariant, 12, 16),
                    modifier = Modifier.padding(14.dp),
                )
            }

            else -> Box(
                modifier = Modifier.fillMaxWidth().heightIn(min = 120.dp)
                    .clip(RoundedCornerShape(10.dp)).background(CouiTheme.colorScheme.card),
                contentAlignment = Alignment.Center,
            ) {
                CircularProgressIndicator(
                    modifier = Modifier.size(24.dp),
                    strokeWidth = 2.dp,
                    color = CouiTheme.colorScheme.accent,
                    trackColor = Color.Transparent,
                )
            }
        }
    }
}

@Composable
private fun ExportPrimaryButton(
    text: String,
    enabled: Boolean = true,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    ExportCompactPrimaryButton(text = text, enabled = enabled, onClick = onClick, modifier = modifier, icon = null)
}

@Composable
private fun ExportSecondaryButton(
    text: String,
    enabled: Boolean = true,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    ExportCompactPrimaryButton(
        text = text,
        enabled = enabled,
        onClick = onClick,
        modifier = modifier,
        icon = null,
        style = CouiButtonStyle.Secondary,
    )
}

@Composable
private fun ExportWorkingCard(
    title: String,
    step: String,
    progress: Float?,
    onCancel: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val palette = CouiTheme.colorScheme
    Group(modifier = modifier, title = title) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            BasicText(
                text = step.ifBlank { "正在处理…" },
                style = compactExportTextStyle(palette.onSurface, 14, 20, FontWeight.Medium),
                maxLines = 4,
            )
            val p = progress?.takeIf { it.isFinite() }?.coerceIn(0f, 1f)
            if (p != null) {
                LinearProgressIndicator(
                    progress = { p },
                    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(50)),
                    color = palette.accent,
                    trackColor = palette.outlineVariant,
                )
                CouiText(
                    text = "${(p * 100).toInt()}%",
                    kind = CouiTextKind.ItemSummary,
                    color = palette.onSurfaceVariant,
                )
            } else {
                LinearProgressIndicator(
                    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(50)),
                    color = palette.accent,
                    trackColor = palette.outlineVariant,
                )
            }
        }
    }
    if (onCancel != null) {
        ExportSecondaryButton(
            text = "取消",
            modifier = Modifier.padding(horizontal = 14.dp),
            onClick = onCancel,
        )
        Spacer(Modifier.height(8.dp))
    }
}

@Composable
private fun ExportEmlInfoCard(
    info: EmlInfo,
    phase: EmlPhase,
    sizeLoading: Boolean = false,
) {
    val palette = CouiTheme.colorScheme
    val errorColor = CouiDialogDefaults.colors(CouiTheme.isDark).destructive

    Column(
        modifier = Modifier.fillMaxWidth().padding(bottom = 6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        ExportCompactSectionLabel("原始邮件信息", Modifier.padding(horizontal = 14.dp))
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(if (CouiTheme.isDark) palette.onSurface.copy(alpha = .05f) else palette.card)
                .padding(horizontal = 12.dp, vertical = 9.dp),
            verticalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            emlInfoRows(info, sizeLoading).forEach { (label, value) ->
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
                    BasicText(
                        text = label,
                        style = compactExportTextStyle(palette.onSurfaceVariant, 12, 16),
                        modifier = Modifier.width(66.dp),
                    )
                    BasicText(
                        text = value,
                        style = compactExportTextStyle(palette.onSurface, 12, 16, FontWeight.Medium),
                        modifier = Modifier.weight(1f),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        BasicText(
            text = EML_MAX_SIZE_INFO_NOTICE,
            style = compactExportTextStyle(palette.onSurfaceVariant, 11, 15),
            modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp),
            maxLines = 2,
        )

        when (phase) {
            EmlPhase.IDLE -> {
                BasicText(
                    text = EML_MANUAL_SAVE_INFO_NOTICE,
                    style = compactExportTextStyle(palette.accentOnSurface, 11, 15),
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp),
                    maxLines = 2,
                )
            }

            EmlPhase.WORKING -> {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    BasicText(
                        text = "正在下载完整原始邮件（上限 16 MiB）…",
                        style = compactExportTextStyle(palette.onSurface, 12, 16, FontWeight.Medium),
                        maxLines = 2,
                    )
                    LinearProgressIndicator(
                        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(50)),
                        color = palette.accent,
                        trackColor = palette.outlineVariant,
                    )
                }
            }

            else -> Unit
        }
    }
}

@Composable
private fun ExportEmlActionFooter(
    state: EmlSaveUiState,
    savedItem: EmlSaved?,
    onSaveClick: () -> Unit,
    onCancel: () -> Unit,
    onRetry: () -> Unit,
    onShare: (EmlSaved) -> Unit,
    footerPull: Dp = 0.dp,
    onFooterHeightPx: (Int) -> Unit = {},
) {
    val palette = CouiTheme.colorScheme
    val errorColor = CouiDialogDefaults.colors(CouiTheme.isDark).destructive
    val scope = rememberCoroutineScope()
    var manualShareNotice by remember(state.phase, state.savedName) { mutableStateOf<String?>(null) }
    var manualSharing by remember(state.phase, state.savedName) { mutableStateOf(false) }

    Column(
        modifier = Modifier
            // Measured outside the pull: reported height + footerPull is the real footer height.
            .onSizeChanged { onFooterHeightPx(it.height) }
            // Sits in COUI BottomSheet's reserved navigation-bar strip, ~8dp above the screen edge.
            .exportFooterPull(footerPull)
            .fillMaxWidth()
            .background(palette.surface)
            .padding(horizontal = 14.dp)
            .padding(top = 4.dp, bottom = 8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        when (state.phase) {
            EmlPhase.IDLE, EmlPhase.WORKING -> Unit
            EmlPhase.DONE -> {
                BasicText(
                    text = "已下载到 Download/拾信：" + (state.savedName ?: savedItem?.name.orEmpty()) +
                        (state.savedBytes?.let { "（${formatExportFileSize(it)}）" } ?: ""),
                    style = compactExportTextStyle(palette.accentOnSurface, 11, 15, FontWeight.Medium),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            EmlPhase.FAILED, EmlPhase.CANCELLED -> {
                BasicText(
                    text = state.error?.takeIf { it.isNotBlank() }
                        ?: if (state.phase == EmlPhase.CANCELLED) "已取消下载，可点击重试下载" else "原始邮件下载失败，请稍后重试",
                    style = compactExportTextStyle(
                        if (state.phase == EmlPhase.CANCELLED) palette.onSurface else errorColor,
                        11,
                        15,
                    ),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }

        if (!manualShareNotice.isNullOrBlank()) {
            BasicText(
                text = manualShareNotice.orEmpty(),
                style = compactExportTextStyle(errorColor, 11, 15),
                maxLines = 2,
                modifier = Modifier.fillMaxWidth(),
            )
        }

        // One primary action per phase. Everything the old secondary buttons did is already
        // reachable without a button: tapping outside the sheet dismisses it
        // (onDismissRequest = dismissSheet) and tapping the 「长图导出」 card above returns to the
        // long-image panel (selectEmlMethod / backToImageKeepingConfig).
        when (state.phase) {
            EmlPhase.IDLE -> ExportCompactPrimaryButton(text = "下载", enabled = true, onClick = onSaveClick)

            EmlPhase.WORKING -> ExportSecondaryButton(text = "取消下载", onClick = onCancel)

            EmlPhase.DONE -> {
                ExportCompactPrimaryButton(
                    text = if (manualSharing) "正在打开分享…" else "分享",
                    enabled = savedItem != null && !manualSharing,
                    onClick = {
                        val item = savedItem ?: return@ExportCompactPrimaryButton
                        if (manualSharing || state.phase != EmlPhase.DONE) return@ExportCompactPrimaryButton
                        manualSharing = true
                        manualShareNotice = null
                        scope.launch {
                            try {
                                withContext(Dispatchers.Main) { onShare(item) }
                            } catch (ce: CancellationException) {
                                throw ce
                            } catch (e: Exception) {
                                manualShareNotice = "分享失败：" + emlFailureMessage(e)
                            }
                            delay(1200L)
                            manualSharing = false
                        }
                    },
                )
            }

            EmlPhase.FAILED, EmlPhase.CANCELLED ->
                ExportCompactPrimaryButton(text = "重试下载", enabled = true, onClick = onRetry)
        }
    }
}

@Composable
private fun compactPreviewDownloadIcon(): androidx.compose.ui.graphics.vector.ImageVector {
    return exportDownloadActionIcon
}

@Composable
private fun ExportDoneContent(
    done: ExportState.Done,
    manager: ExportManager,
    onClose: () -> Unit,
    onRegenerate: () -> Unit,
    modifier: Modifier = Modifier,
    footerPull: Dp = 0.dp,
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val palette = CouiTheme.colorScheme
    val errorColor = CouiDialogDefaults.colors(CouiTheme.isDark).destructive
    val warningColor = if (CouiTheme.isDark) Color(0xFFFFC069) else Color(0xFF9A5B00)
    var saving by remember(done.files) { mutableStateOf(false) }
    var sharing by remember(done.files) { mutableStateOf(false) }
    var regenerating by remember(done.files) { mutableStateOf(false) }
    var actionError by remember(done.files) { mutableStateOf<String?>(null) }
    var actionNotice by remember(done.files) { mutableStateOf<String?>(null) }
    val scrollState = rememberScrollState()

    LaunchedEffect(regenerating, manager.state) {
        if (regenerating && manager.state !is ExportState.Done) regenerating = false
    }

    Column(modifier = modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f, fill = true)
                .verticalScroll(scrollState)
                .padding(horizontal = 14.dp, vertical = 4.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            BasicText(
                text = if (done.files.size > 1) "共生成 ${done.files.size} 张长图，可保存到相册或分享"
                else "长图已生成，可保存到相册或分享",
                style = compactExportTextStyle(palette.onSurfaceVariant, 12, 16),
                modifier = Modifier.fillMaxWidth(),
                maxLines = 2,
            )
            if (!done.warning.isNullOrBlank()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(warningColor.copy(alpha = .13f))
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.Top,
                ) {
                    BasicText(
                        text = "提示：" + done.warning!!,
                        style = compactExportTextStyle(warningColor, 11, 15),
                        maxLines = 4,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
            if (done.files.isEmpty()) {
                BasicText(
                    text = "没有可预览的图片，可点击下方「重新生成」或「关闭」。",
                    style = compactExportTextStyle(palette.onSurfaceVariant, 12, 16),
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 14.dp),
                )
            }
            done.files.forEachIndexed { index, file ->
                key(file.absolutePath, index) {
                    ExportPreviewImage(file = file, index = index, total = done.files.size)
                }
            }
        }

        Column(
            modifier = Modifier
                // Sits in COUI BottomSheet's reserved navigation-bar strip, ~8dp above the screen edge.
                .exportFooterPull(footerPull)
                .fillMaxWidth()
                .background(palette.surface)
                .padding(horizontal = 14.dp)
                .padding(top = 4.dp, bottom = 8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            actionError?.let { err ->
                BasicText(
                    text = err,
                    style = compactExportTextStyle(errorColor, 11, 15),
                    modifier = Modifier.fillMaxWidth(),
                    maxLines = 3,
                )
            }
            actionNotice?.let { notice ->
                BasicText(
                    text = notice,
                    style = compactExportTextStyle(palette.accentOnSurface, 11, 15),
                    modifier = Modifier.fillMaxWidth(),
                    maxLines = 2,
                )
            }

            ExportCompactPrimaryButton(
                text = if (saving) "正在保存…" else "保存到相册",
                enabled = !saving && !sharing && done.files.isNotEmpty(),
                icon = compactPreviewDownloadIcon(),
                onClick = {
                    if (saving || sharing) return@ExportCompactPrimaryButton
                    saving = true
                    actionError = null
                    actionNotice = null
                    scope.launch {
                        val result = runCatching { manager.saveToGallery() }
                        saving = false
                        result.onSuccess {
                            actionNotice = "已保存到相册"
                            Toast.makeText(ctx, "已保存到相册", Toast.LENGTH_SHORT).show()
                        }.onFailure { e ->
                            if (e is CancellationException) return@onFailure
                            val msg = e.message?.takeIf { it.isNotBlank() } ?: "请检查存储空间后重试"
                            actionError = "无法保存到相册：$msg"
                        }
                    }
                },
            )
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ExportSecondaryButton(
                    text = "分享",
                    modifier = Modifier.weight(1f),
                    enabled = !saving && !sharing && done.files.isNotEmpty(),
                    onClick = {
                        if (saving || sharing) return@ExportSecondaryButton
                        sharing = true
                        actionError = null
                        actionNotice = null
                        scope.launch {
                            try {
                                withContext(Dispatchers.Main) { manager.share() }
                            } catch (ce: CancellationException) {
                                throw ce
                            } catch (e: Exception) {
                                actionError = "无法分享：${e.message ?: "没有可用的分享应用"}"
                            }
                            delay(1200L)
                            sharing = false
                        }
                    },
                )
                ExportSecondaryButton(
                    text = "重新生成",
                    modifier = Modifier.weight(1f),
                    enabled = !saving && !sharing && !regenerating,
                    onClick = {
                        if (saving || sharing || regenerating) return@ExportSecondaryButton
                        regenerating = true
                        actionError = null
                        actionNotice = null
                        onRegenerate()
                    },
                )
                ExportSecondaryButton(
                    text = "完成",
                    modifier = Modifier.weight(1f),
                    enabled = !saving,
                    onClick = onClose,
                )
            }
        }
    }
}



@Composable
private fun ExportImageOptionsBody(
    sheetState: ExportSheetUiState,
    selectionUsable: Boolean,
    managerState: ExportState,
    mailBodyLoaded: Boolean,
    checkingTranslation: Boolean,
    translationAvailable: Boolean,
    translationReason: String?,
    startBlockReason: String?,
    onContentChange: (ExportContent) -> Unit,
    onFixedScope: (ExportScope) -> Unit,
    onCustomClick: () -> Unit,
    onQualityChange: (ExportQuality) -> Unit,
    onShowLogoChange: (Boolean) -> Unit,
    onStartImage: () -> Unit,
    onCancelImage: () -> Unit,
    onRetryImage: () -> Unit,
    onBackToEdit: () -> Unit,
    footerPull: Dp = 0.dp,
    onBodyHeightPx: (Int) -> Unit = {},
    onFooterHeightPx: (Int) -> Unit = {},
) {
    val palette = CouiTheme.colorScheme
    val errorColor = CouiDialogDefaults.colors(CouiTheme.isDark).destructive

    when (managerState) {
        is ExportState.Working -> {
            Column(
                modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(top = 6.dp, bottom = 12.dp),
            ) {
                ExportWorkingCard(
                    title = "正在生成长图",
                    step = managerState.step,
                    progress = managerState.progress,
                    onCancel = onCancelImage,
                    modifier = Modifier.padding(horizontal = 14.dp),
                )
            }
            return
        }

        is ExportState.Failed -> {
            Column(
                modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Group(modifier = Modifier.padding(horizontal = 14.dp), title = "生成失败") {
                    Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        BasicText(
                            text = managerState.message.ifBlank { "长图生成失败，请稍后重试" },
                            style = compactExportTextStyle(errorColor, 13, 18, FontWeight.Medium),
                            maxLines = 6,
                        )
                        if (managerState.message.contains("重新选择") || managerState.message.contains("范围")) {
                            BasicText(
                                text = "若导出内容或语言已变化，请返回修改重新选择范围。",
                                style = compactExportTextStyle(palette.onSurfaceVariant, 11, 15),
                                maxLines = 3,
                            )
                        }
                    }
                }
                Column(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    ExportPrimaryButton(text = "重试", onClick = onRetryImage)
                    ExportSecondaryButton(text = "返回修改", onClick = onBackToEdit)
                }
            }
            return
        }

        is ExportState.Done -> return
        ExportState.Idle, ExportState.Cancelled -> Unit
    }

    // Compact fixed footer outside scroll; body falls back to verticalScroll on small/large-font/landscape.
    Column(modifier = Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                // fill = true: the footer pull reports less height, so the scrollable body above
                // absorbs the freed space instead of leaving a gap under the buttons.
                .weight(1f, fill = true)
                .verticalScroll(rememberScrollState())
                .onSizeChanged { onBodyHeightPx(it.height) }
                .padding(horizontal = 14.dp),
            verticalArrangement = Arrangement.spacedBy(0.dp),
        ) {
            ExportSectionLabel("导出内容", Modifier.padding(top = 4.dp))
            ExportContentSelector(
                content = sheetState.config.content,
                translationAvailable = translationAvailable,
                checkingTranslation = checkingTranslation,
                enabled = true,
                onSelect = onContentChange,
            )
            // Always reserve one compact hint line so untranslated state fits without shifting layout.
            val contentHint = when {
                checkingTranslation -> "正在检查已有译文（不会重新发起翻译）…"
                !translationAvailable -> (translationReason ?: EXPORT_NO_TRANSLATION_REASON)
                sheetState.config.content == ExportContent.BILINGUAL -> "双语按段配对，失败会提示，不回退原文"
                else -> "可切换原文、译文或双语导出"
            }
            BasicText(
                text = contentHint,
                style = compactExportTextStyle(palette.onSurfaceVariant, 11, 15),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 3.dp),
            )

            Divider(modifier = Modifier.padding(top = 4.dp, bottom = 6.dp), color = palette.outlineVariant)

            ExportSectionLabel("导出范围")
            val customBlockReason = exportCustomContentBlockReason(
                mailBodyLoaded = mailBodyLoaded,
                content = sheetState.config.content,
                checkingTranslation = checkingTranslation,
                translationAvailable = translationAvailable,
                translationReason = translationReason.orEmpty(),
            )
            ExportScopeOptions(
                config = sheetState.config,
                selectionValid = selectionUsable,
                selectionNotice = sheetState.selectionNotice,
                enabled = true,
                customEnabled = customBlockReason == null,
                onFixedScope = onFixedScope,
                onCustomClick = onCustomClick,
            )
            if (customBlockReason != null && customBlockReason != sheetState.selectionNotice) {
                BasicText(
                    text = customBlockReason,
                    style = compactExportTextStyle(palette.onSurfaceVariant, 11, 15),
                    maxLines = 2,
                    modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                )
            }

            Divider(modifier = Modifier.padding(top = 4.dp, bottom = 6.dp), color = palette.outlineVariant)

            ExportSectionLabel("图片质量")
            ExportQualitySelector(
                quality = sheetState.config.quality,
                enabled = true,
                onQualityChange = onQualityChange,
            )

            ExportLogoSwitchRow(
                showLogo = sheetState.config.showLogo,
                enabled = true,
                onShowLogoChange = onShowLogoChange,
            )

            if (managerState is ExportState.Cancelled) {
                BasicText(
                    text = "已取消上次导出，可调整配置后重新生成",
                    style = compactExportTextStyle(palette.onSurfaceVariant, 11, 15),
                    maxLines = 2,
                    modifier = Modifier.fillMaxWidth().padding(top = 2.dp, bottom = 4.dp),
                )
            }
            Spacer(Modifier.height(4.dp))
        }

        Column(
            modifier = Modifier
                // Measured outside the pull: reported height + footerPull is the real footer height.
                .onSizeChanged { onFooterHeightPx(it.height) }
                // Sits in COUI BottomSheet's reserved navigation-bar strip, ~8dp above the screen edge.
                .exportFooterPull(footerPull)
                .fillMaxWidth()
                .background(palette.surface)
                .padding(horizontal = 14.dp)
                .padding(top = 4.dp, bottom = 8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (startBlockReason != null && startBlockReason != sheetState.selectionNotice) {
                BasicText(
                    text = startBlockReason,
                    style = compactExportTextStyle(
                        if (startBlockReason == EXPORT_NO_TRANSLATION_REASON ||
                            startBlockReason == translationReason ||
                            startBlockReason == "正在检查译文…") palette.onSurfaceVariant else errorColor,
                        11,
                        15,
                    ),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            ExportSummaryBanner(exportDynamicSummary(sheetState.config, selectionUsable))
            ExportGenerateButton(
                text = "生成长图",
                enabled = startBlockReason == null,
                onClick = onStartImage,
            )
        }
    }
}

private data class RangeDraftRequest(
    val request: ExportRequest,
    val context: ExportSelectionContext,
    val initial: ExportSelection?,
)

private fun exportTranslationVersionOf(data: ExportTranslationData?): String = when (data) {
    null -> "none"
    is ExportTranslationData.Google -> buildString {
        append("g:")
        append(googlePlanSignature(data.plan))
        append(':')
        append(data.result.signature)
        append(':')
        append(data.result.completed)
        append('/')
        append(data.result.total)
        append(':')
        data.result.chunks.toSortedMap().forEach { (index, text) ->
            append(index)
            append('=')
            append(text.length)
            append(':')
            append(text.hashCode())
            append(';')
        }
    }
    is ExportTranslationData.Ai -> buildString {
        append("a:")
        append(data.plan.incrementalNodeIndices.hashCode())
        append(':')
        append(data.values.size)
        append(':')
        data.values.forEach { v ->
            append(v.length)
            append(':')
            append(v.hashCode())
            append(';')
        }
    }
}

private class EmlJobHolder(var job: Job? = null)

private data class LoadedTranslation(
    val key: String,
    val language: String,
    val engine: String,
    val availability: ExportTranslationAvailability,
)

@Composable
internal fun MailExportSheet(
    visible: MutableState<Boolean>,
    mail: Letter,
    account: Account,
    vault: LocalVault,
    language: String,
    engine: String,
    translationMemory: ExportTranslationMemory?,
    stores: Accounts? = null,
    contentVersion: String = "",
    onDismiss: () -> Unit = { visible.value = false },
) {
    val ctx = LocalContext.current
    val activity = remember(ctx) { ctx.exportFindActivity() } ?: return
    val appContext = remember(ctx) { ctx.applicationContext ?: ctx }
    val scope = rememberCoroutineScope()

    // Single ExportManager per mail identity: kept alive across range draft open/cancel/confirm,
    // EML <-> image switches, and option changes. Released when composable leaves composition.
    val manager = remember(mail.identity, account.generation, activity) { ExportManager(activity) }
    DisposableEffect(manager) {
        onDispose { manager.release() }
    }

    val accounts = remember(stores, appContext) { stores ?: Accounts(appContext) }

    var sheetState by remember(mail.identity, account.generation) { mutableStateOf(ExportSheetUiState()) }
    var draft by remember(mail.identity, account.generation) { mutableStateOf<RangeDraftRequest?>(null) }

    // O(1) amortized per recomposition (String caches hashCode); never joins/traverses body or html on Main.
    val sourceStamp = exportSourceStamp(mail, account.generation)
    val sourceVersionToken = "${sourceStamp.uid}:${sourceStamp.slot}:${sourceStamp.accountGeneration}:" +
        "${sourceStamp.bodyLength}:${sourceStamp.bodyHash}:${sourceStamp.htmlLength}:${sourceStamp.htmlHash}"
    val contentEffectToken = if (sheetState.config.content == ExportContent.ORIGINAL) "ORIGINAL" else contentVersion

    // Single atomic state holding the request key + loaded result: stale results for a previous
    // (accountGeneration, body/html, language, engine, contentVersion) are NEVER mistaken for current availability.
    val loadKeyString = listOf(
        mail.identity.toString(),
        mail.slot.toString(),
        account.generation,
        sourceStamp.bodyLength.toString(),
        sourceStamp.bodyHash.toString(),
        sourceStamp.htmlLength.toString(),
        sourceStamp.htmlHash.toString(),
        language,
        engine,
        contentVersion,
        translationMemory?.aiComplete.toString(),
        translationMemory?.aiValues?.size.toString(),
        translationMemory?.language.orEmpty(),
    ).joinToString("\u0000")
    var loadedBundle by remember(mail.identity, account.generation) { mutableStateOf<LoadedTranslation?>(null) }

    val currentMemory by rememberUpdatedState(translationMemory)
    val latestMail by rememberUpdatedState(mail)
    val latestAccount by rememberUpdatedState(account)
    LaunchedEffect(visible.value, mail.identity, account.generation, loadKeyString) {
        if (!visible.value) return@LaunchedEffect
        val keySnapshot = loadKeyString
        val langSnapshot = language
        val engineSnapshot = engine
        val mailSnapshot = latestMail
        val accountSnapshot = latestAccount
        val result = withContext(Dispatchers.IO) {
            runCatching {
                loadExportTranslation(vault, accountSnapshot, mailSnapshot, langSnapshot, engineSnapshot, currentMemory)
            }.getOrNull()
        } ?: ExportTranslationAvailability(null, EXPORT_NO_TRANSLATION_REASON)
        loadedBundle = LoadedTranslation(keySnapshot, langSnapshot, engineSnapshot, result)
    }

    val availabilityMatchesCurrent = loadedBundle?.key == loadKeyString
    val checkingNow = !availabilityMatchesCurrent
    val effectiveAvailability = if (availabilityMatchesCurrent) loadedBundle?.availability else null
    val translationAvailable = effectiveAvailability?.data != null
    val translationReason = effectiveAvailability?.reason?.takeIf { it.isNotBlank() } ?: EXPORT_NO_TRANSLATION_REASON

    // ORIGINAL selections never depend on translation progress / translation availability.
    // For translated content, only adopt boundData when not mid-check or on ORIGINAL transitions.
    val sameLangEngineBundle = loadedBundle?.takeIf { it.language == language && it.engine == engine }
    val boundData = if (availabilityMatchesCurrent) effectiveAvailability?.data else sameLangEngineBundle?.availability?.data
    val translationVersionToken = remember(boundData, contentEffectToken, sheetState.config.content) {
        if (sheetState.config.content == ExportContent.ORIGINAL) "original"
        else exportTranslationVersionOf(boundData)
    }
    val currentContext = remember(
        mail.identity,
        account.generation,
        language,
        engine,
        sheetState.config.content,
        sourceVersionToken,
        translationVersionToken,
    ) {
        ExportSelectionContext(
            mailIdentity = mail.identity,
            accountGeneration = account.generation,
            language = language,
            engine = engine,
            content = sheetState.config.content,
            sourceVersion = sourceVersionToken,
            translationVersion = translationVersionToken,
        )
    }
    val latestContext by rememberUpdatedState(currentContext)

    // Reconcile custom selection when context changes; ORIGINAL selections ignore translation progress.
    // Pure function is idempotent: never loops and never silently reverts scope to FULL.
    LaunchedEffect(currentContext, checkingNow, draft?.context) {
        if (!checkingNow || sheetState.config.content == ExportContent.ORIGINAL) {
            val next = exportSheetContextChanged(sheetState, currentContext)
            if (next != sheetState) sheetState = next
        }
        val activeDraft = draft
        if (activeDraft != null && !exportDraftContextStillValid(activeDraft.context, currentContext)) {
            // Draft belongs to an invalidated snapshot (e.g. changed original body/html): close without writing.
            draft = null
            Toast.makeText(ctx, EXPORT_SELECTION_INVALID_NOTICE, Toast.LENGTH_LONG).show()
        }
    }

    val selectionUsable = exportCustomSelectionUsable(sheetState, currentContext)

    // EML export state: explicit-save only. Selecting EML never downloads or writes files.
    val emlController = remember(mail.identity, account.generation) { EmlSaveController() }
    var emlUi by remember(mail.identity, account.generation) { mutableStateOf(EmlSaveUiState()) }
    var emlSavedItem by remember(mail.identity, account.generation) { mutableStateOf<EmlSaved?>(null) }
    val emlHolder = remember(mail.identity, account.generation) { EmlJobHolder() }
    val emlStores by rememberUpdatedState(accounts)

    fun syncEmlState() {
        emlUi = emlController.state
    }

    fun cancelEmlJobOnly() {
        emlHolder.job?.cancel()
        emlHolder.job = null
    }

    fun cancelEmlRequest(userRequested: Boolean) {
        cancelEmlJobOnly()
        emlController.cancel(userRequested = userRequested)
        if (!userRequested) emlSavedItem = null
        syncEmlState()
    }

    fun leaveEmlState() {
        cancelEmlJobOnly()
        emlController.leaveEml()
        emlSavedItem = null
        syncEmlState()
    }

    DisposableEffect(mail.identity, account.generation, emlController) {
        onDispose {
            cancelEmlJobOnly()
            emlController.leaveEml()
        }
    }

    // Metadata-only size probe for the original-mail panel. Opening the panel for a mail whose
    // cached rawSize is still null asks the server once (IMAP RFC822.SIZE / Gmail sizeEstimate);
    // it never downloads the EML, never writes a file and never shares anything.
    val emlSizeController = remember(mail.identity, account.generation) { EmlSizeController() }
    var emlSizeUi by remember(mail.identity, account.generation) { mutableStateOf(EmlSizeUiState()) }

    fun syncEmlSizeState() {
        emlSizeUi = emlSizeController.state
    }

    LaunchedEffect(
        mail.identity, account.generation, sheetState.method, visible.value, mail.rawSize,
    ) {
        if (!visible.value || sheetState.method != ExportMethod.EML || mail.rawSize != null) {
            return@LaunchedEffect
        }
        val token = emlSizeController.begin(alreadyKnown = false) ?: return@LaunchedEffect
        syncEmlSizeState()
        val targetMail = mail
        val targetAccount = account
        val targetStores = emlStores
        val reading = try {
            withContext(Dispatchers.IO) {
                queryOriginalEmlSize(appContext, targetStores, targetAccount, targetMail)
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            null
        }
        if (reading == null) {
            if (emlSizeController.onFailed(token)) syncEmlSizeState()
            return@LaunchedEffect
        }
        if (emlSizeController.onLoaded(token, reading.bytes, reading.approx)) {
            syncEmlSizeState()
            // Write the size back so the next open or sync shows it without probing again.
            runCatching {
                withContext(Dispatchers.IO) {
                    targetStores.db(targetAccount.slot).saveRawSize(targetMail, reading.bytes, reading.approx)
                    updateFolderCacheRawSize(vault, targetAccount, targetMail.uid, reading.bytes, reading.approx)
                }
            }
        } else {
            syncEmlSizeState()
        }
    }

    // Only selects the EML method and shows local metadata info. NEVER fetches or saves EML here.
    fun selectEmlMethod() {
        if (draft != null) return
        if (sheetState.method != ExportMethod.EML) {
            leaveEmlState()
            sheetState = sheetState.copy(method = ExportMethod.EML)
        }
    }

    // The ONLY entry point that fetches and writes original EML to Download/拾信. Requires explicit button click.
    fun startExplicitEmlSave() {
        if (!visible.value || draft != null || sheetState.method != ExportMethod.EML) return
        if (emlHolder.job?.isActive == true) return
        val token = emlController.beginExplicitSave(explicitSaveClicked = true) ?: return
        emlSavedItem = null
        syncEmlState()
        val targetMail = mail
        val targetAccount = account
        val targetIdentity = mail.identity
        val targetGeneration = account.generation
        emlHolder.job = scope.launch {
            val myJob = kotlinx.coroutines.currentCoroutineContext().job
            try {
                val savedResult = exportOriginalEml(appContext, emlStores, targetAccount, targetMail)
                val stillHere = isActive && emlController.state.token == token
                if (!emlController.onSuccess(token, savedResult.name, savedResult.bytes)) return@launch
                val canDeliver = stillHere && visible.value &&
                    sheetState.method == ExportMethod.EML && draft == null &&
                    latestMail.identity == targetIdentity && latestAccount.generation == targetGeneration
                if (canDeliver) {
                    // Save completed: NEVER auto-share. Sharing only happens from explicit manual Share click.
                    emlSavedItem = savedResult
                    syncEmlState()
                }
            } catch (ce: CancellationException) {
                if (emlController.onFailure(token, "已取消下载，可点击重试下载", cancelled = true)) {
                    emlSavedItem = null
                    syncEmlState()
                }
                throw ce
            } catch (e: Exception) {
                if (emlController.onFailure(token, emlFailureMessage(e), cancelled = false)) {
                    emlSavedItem = null
                    syncEmlState()
                }
            } finally {
                if (emlHolder.job === myJob) emlHolder.job = null
            }
        }
    }

    fun backToImageKeepingConfig() {
        // Switching back preserves long-image config/selection and cancels any in-flight EML cleanly.
        leaveEmlState()
        sheetState = sheetState.copy(method = ExportMethod.IMAGE)
    }

    fun buildImageRequest(config: ExportConfig): ExportRequest = ExportRequest(
        owner = account.owner,
        accountAddress = account.address,
        mail = mail,
        header = ExportHeader(
            subject = mail.title.ifBlank { "（无主题）" },
            sender = exportSenderDisplay(mail.from),
            time = stamp(mail.time),
        ),
        config = config,
        language = if (config.content == ExportContent.ORIGINAL && config.scope == ExportScope.CUSTOM) {
            config.selection?.language?.takeIf { it.isNotBlank() } ?: language
        } else language,
        translation = if (config.content != ExportContent.ORIGINAL &&
            loadedBundle?.key == loadKeyString
        ) loadedBundle?.availability?.data else null,
        remoteImages = exportRemoteImagesAllowed(ctx),
    )

    val contentWarning: String? = if (sheetState.config.content == ExportContent.ORIGINAL) {
        null
    } else {
        when {
            checkingNow -> "正在检查译文…"
            !translationAvailable -> translationReason.ifBlank { EXPORT_NO_TRANSLATION_REASON }
            else -> null
        }
    }
    // On confirm, caller passes a selection bound to the activeDraft.context; store under current
    // context when language/mode unchanged so subsequent checks match.
    val startBlockReason = exportImageStartBlockReason(
        state = sheetState,
        currentContext = currentContext,
        mailBodyLoaded = mail.body != null,
        checkingTranslation = checkingNow,
        contentWarning = contentWarning,
    )

    // Single close lifecycle: hide sheet immediately; cancel in-flight jobs immediately; defer
    // manager.reset() and option-state reset until exit animation ends, auto-cancelled on re-open.
    LaunchedEffect(visible.value, manager, mail.identity) {
        if (visible.value) {
            return@LaunchedEffect
        }
        cancelEmlRequest(userRequested = false)
        if (manager.state is ExportState.Working) manager.cancel()
        draft = null
        delay(380L)
        if (!visible.value) {
            manager.reset()
            sheetState = ExportSheetUiState()
            emlSavedItem = null
            emlController.reset()
            emlUi = EmlSaveUiState()
            emlSizeController.reset()
            emlSizeUi = EmlSizeUiState()
        }
    }

    val dismissSheet: () -> Unit = {
        cancelEmlRequest(userRequested = false)
        onDismiss()
        visible.value = false
    }

    // Mutual exclusion with full-screen range page: while draft != null BottomSheet is NOT composed,
    // but reader underneath and this state holder + single ExportManager stay alive.
    if (draft == null) {
        val managerState = manager.state
        val doneState = managerState as? ExportState.Done
        val previewMode = doneState != null && sheetState.method != ExportMethod.EML
        val dark = CouiTheme.isDark
        val configuration = LocalConfiguration.current
        val screenHeight = configuration.screenHeightDp
        val isLandscape = configuration.screenWidthDp > configuration.screenHeightDp
        val hasBlockNotice = !previewMode && sheetState.method == ExportMethod.IMAGE &&
            startBlockReason != null && startBlockReason != sheetState.selectionNotice
        val budget = exportCompactBudget(
            screenHeightDp = screenHeight.toFloat(),
            fontScale = configuration.fontScale,
            hasBlockNotice = hasBlockNotice,
        )
        // COUI BottomSheet pads its content column with WindowInsets.navigationBars.only(Bottom).
        // Read here (outside that content lambda) the inset is unconsumed: gesture navigation is
        // ~24dp and three-button navigation is 40dp+, so only the gesture strip is pulled into by
        // the pinned footers, landing the lowest button ~8dp above the screen bottom.
        // Read before targetHeight: a pulled footer reports that much less height, so the
        // content-adaptive panels must shrink by the same amount or the freed strip shows up as a
        // gap between the content and the buttons.
        val density = LocalDensity.current
        val navBottomDp = with(density) { WindowInsets.navigationBars.getBottom(density).toDp().value }
        val footerPull = exportFooterPullDp(navBottomDp).dp
        // Runtime measurements of the content-adaptive panels (header+cards block, natural body
        // height inside verticalScroll, true pinned footer height). 0 until the first layout, so the
        // static budget above is used for the first frame and the sheet then snaps to the real
        // content height instead of leaving the weight(1f) body stretched with dead space.
        var measuredTopDp by remember(mail.identity, sheetState.method) { mutableStateOf(0f) }
        var measuredBodyDp by remember(mail.identity, sheetState.method) { mutableStateOf(0f) }
        var measuredFooterDp by remember(mail.identity, sheetState.method) { mutableStateOf(0f) }
        val measuredHeightDp = exportMeasuredSheetHeightDp(
            measuredTopDp = measuredTopDp,
            measuredBodyDp = measuredBodyDp,
            measuredFooterDp = measuredFooterDp,
            navBarInsetDp = navBottomDp,
            screenHeightDp = screenHeight.toFloat(),
            footerPullDp = footerPull.value,
        )
        val targetHeight = when {
            // Fixed-fraction panels: no pulled footer (landscape) or a weight(1f, fill = true) body
            // that already fills the panel (preview / working / failed) -> keep the fraction as is.
            isLandscape -> (screenHeight.coerceAtLeast(1) * 0.92f).coerceAtMost(1200f).dp
            previewMode || (sheetState.method == ExportMethod.IMAGE && managerState !is ExportState.Idle && managerState !is ExportState.Cancelled) ->
                maxOf(screenHeight * 0.88f, budget.sheetHeightDp).coerceAtMost(screenHeight * 0.92f).dp
            // Content-adaptive panels with a pinned footer: shrink by the pull so the panel stays
            // compact and the buttons still end ~8dp above the screen bottom. Once the real content
            // has been measured the measured height wins over the static budget.
            sheetState.method == ExportMethod.EML ->
                (if (measuredHeightDp > 0f) measuredHeightDp
                else exportSheetHeightDp(exportEmlCompactHeightDp(screenHeight.toFloat(), configuration.fontScale, emlUi.phase), footerPull.value)).dp
            screenHeight < 680 -> (if (measuredHeightDp > 0f) measuredHeightDp
                else exportSheetHeightDp((screenHeight.coerceAtLeast(1) * 0.92f).coerceAtMost(1200f), footerPull.value)).dp
            else -> (if (measuredHeightDp > 0f) measuredHeightDp
                else exportSheetHeightDp(budget.sheetHeightDp, footerPull.value)).dp
        }
        val palette = CouiTheme.colorScheme
        val sheetColors = CouiDialogDefaults.themeColors(dark).let { base ->
            base.copy(surface = palette.surface)
        }

        BottomSheet(
            visible = visible,
            onDismissRequest = dismissSheet,
            dismissDescription = "关闭导出面板",
            dark = dark,
            sheetHeight = targetHeight,
            showDragHandle = true,
            colors = sheetColors,
            backdrop = null,
            material = null,
            nestedScrollEnabled = true,
            scrollableContent = false,
            leadingButton = null,
            trailingButton = null,
            titleContent = null,
        ) {
            // Custom compact header in content: avoids COUI SheetToolbar 50dp + 11dp top + 24dp vpad.
            Column(modifier = Modifier.fillMaxWidth().weight(1f, fill = true)) {
                // Measured header + method-cards block; exportMeasuredSheetHeightDp() needs its real height.
                Column(modifier = Modifier.fillMaxWidth().onSizeChanged { measuredTopDp = with(density) { it.height.toDp().value } }) {
                ExportCompactHeader(
                    title = when {
                        previewMode -> "长图预览"
                        sheetState.method == ExportMethod.EML -> "原始邮件"
                        managerState is ExportState.Working -> "生成长图"
                        else -> "导出邮件"
                    },
                    subtitle = when {
                        previewMode -> null
                        sheetState.method == ExportMethod.EML -> "先查看邮件信息，确认后再下载"
                        managerState is ExportState.Working -> null
                        else -> "选择导出方式"
                    },
                    onClose = dismissSheet,
                )
                if (!previewMode && managerState !is ExportState.Working) {
                    ExportMethodCards(
                        method = sheetState.method,
                        enabled = true,
                        onMethodChange = { target ->
                            when (target) {
                                ExportMethod.EML -> selectEmlMethod()
                                ExportMethod.IMAGE -> {
                                    if (sheetState.method != ExportMethod.IMAGE) backToImageKeepingConfig()
                                }
                            }
                        },
                    )
                    Spacer(Modifier.height(4.dp))
                }
                }
                Box(modifier = Modifier.fillMaxWidth().weight(1f, fill = true)) {
                    when {
                        previewMode && doneState != null -> {
                            ExportDoneContent(
                                done = doneState,
                                manager = manager,
                                onClose = dismissSheet,
                                onRegenerate = {
                                    val cfg = sheetState.config
                                    val currentContentWarning = if (cfg.content == ExportContent.ORIGINAL) null else contentWarning
                                    val fresh = exportFreshImageStartRequest(
                                        config = cfg,
                                        state = sheetState,
                                        currentContext = currentContext,
                                        mailBodyLoaded = mail.body != null,
                                        checkingTranslation = checkingNow && cfg.content != ExportContent.ORIGINAL,
                                        contentWarning = currentContentWarning,
                                    ) { buildImageRequest(it) }
                                    if (fresh == null) {
                                        val block = exportImageStartBlockReason(
                                            state = sheetState.copy(config = cfg),
                                            currentContext = currentContext,
                                            mailBodyLoaded = mail.body != null,
                                            checkingTranslation = checkingNow && cfg.content != ExportContent.ORIGINAL,
                                            contentWarning = currentContentWarning,
                                        ) ?: EXPORT_SELECTION_MISSING_NOTICE
                                        manager.reset()
                                        if (cfg.scope == ExportScope.CUSTOM) {
                                            sheetState = sheetState.copy(
                                                config = sheetState.config.copy(selection = null),
                                                selectionInvalid = true,
                                                selectionNotice = block,
                                                selectionContext = null,
                                            )
                                        }
                                        Toast.makeText(ctx, block, Toast.LENGTH_LONG).show()
                                    } else {
                                        manager.start(fresh)
                                    }
                                },
                                modifier = Modifier.fillMaxSize(),
                                footerPull = footerPull,
                            )
                        }

                        sheetState.method == ExportMethod.EML -> {
                            // A metadata-only probe result (IMAP RFC822.SIZE / Gmail sizeEstimate) is
                            // merged in while the cached rawSize is still unknown.
                            val knownSize = mail.rawSize?.takeIf { it > 0L } ?: emlSizeUi.bytes
                            val knownApprox = if (mail.rawSize != null) mail.rawSizeApprox else emlSizeUi.approx
                            val emlInfo = remember(mail.uid, mail.slot, mail.title, mail.from, mail.time, mail.rawSize, mail.rawSizeApprox, knownSize, knownApprox) {
                                buildEmlInfo(
                                    subjectRaw = mail.title,
                                    senderDisplay = exportSenderDisplay(mail.from),
                                    timeText = stamp(mail.time),
                                    sizeBytes = knownSize,
                                    sizeApprox = knownApprox,
                                )
                            }
                            Column(modifier = Modifier.fillMaxSize()) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        // fill = true: the footer pull reports less height, so the info
                                        // body above absorbs the freed space instead of leaving a gap.
                                        .weight(1f, fill = true)
                                        .verticalScroll(rememberScrollState())
                                        // Natural info-card height for exportMeasuredSheetHeightDp().
                                        .onSizeChanged { measuredBodyDp = with(density) { it.height.toDp().value } }
                                        .padding(top = 2.dp),
                                ) {
                                    ExportEmlInfoCard(info = emlInfo, phase = emlUi.phase, sizeLoading = emlSizeUi.loading)
                                }
                                ExportEmlActionFooter(
                                    state = emlUi,
                                    savedItem = emlSavedItem,
                                    onSaveClick = { startExplicitEmlSave() },
                                    onCancel = { cancelEmlRequest(userRequested = true) },
                                    onRetry = { startExplicitEmlSave() },
                                    onShare = { saved -> shareOriginalEml(ctx, saved) },
                                    footerPull = footerPull,
                                    onFooterHeightPx = { px ->
                                        measuredFooterDp = with(density) { px.toDp().value } + footerPull.value
                                    },
                                )
                            }
                        }

                        else -> {
                            ExportImageOptionsBody(
                                sheetState = sheetState,
                                selectionUsable = selectionUsable,
                                managerState = managerState,
                                mailBodyLoaded = mail.body != null,
                                checkingTranslation = checkingNow,
                                translationAvailable = translationAvailable,
                                translationReason = translationReason,
                                startBlockReason = startBlockReason,
                                onContentChange = { nextContent ->
                                    sheetState = exportSheetChangeContent(sheetState, nextContent)
                                },
                                onFixedScope = { scopeValue ->
                                    sheetState = exportSheetChooseFixedScope(sheetState, scopeValue)
                                },
                                onCustomClick = {
                                    val customBlock = exportCustomContentBlockReason(
                                        mailBodyLoaded = mail.body != null,
                                        content = sheetState.config.content,
                                        checkingTranslation = checkingNow,
                                        translationAvailable = translationAvailable,
                                        translationReason = translationReason,
                                    )
                                    if (customBlock == null) {
                                        val cfgForDraft = sheetState.config.copy(scope = ExportScope.FULL, selection = null)
                                        draft = RangeDraftRequest(
                                            request = buildImageRequest(cfgForDraft),
                                            context = currentContext,
                                            initial = if (exportCustomSelectionUsable(sheetState, currentContext)) sheetState.config.selection else null,
                                        )
                                    } else {
                                        Toast.makeText(ctx, customBlock, Toast.LENGTH_LONG).show()
                                    }
                                },
                                onQualityChange = { q -> sheetState = exportSheetChangeQuality(sheetState, q) },
                                onShowLogoChange = { logo -> sheetState = exportSheetChangeShowLogo(sheetState, logo) },
                                onStartImage = {
                                    val cfg = sheetState.config
                                    val fresh = exportFreshImageStartRequest(
                                        config = cfg,
                                        state = sheetState,
                                        currentContext = currentContext,
                                        mailBodyLoaded = mail.body != null,
                                        checkingTranslation = checkingNow && cfg.content != ExportContent.ORIGINAL,
                                        contentWarning = if (cfg.content == ExportContent.ORIGINAL) null else contentWarning,
                                    ) { buildImageRequest(it) }
                                    if (fresh != null) {
                                        manager.start(fresh)
                                    } else {
                                        Toast.makeText(ctx, startBlockReason ?: EXPORT_SELECTION_MISSING_NOTICE, Toast.LENGTH_LONG).show()
                                    }
                                },
                                onCancelImage = { manager.cancel() },
                                onRetryImage = {
                                    val cfg = sheetState.config
                                    val fresh = exportFreshImageStartRequest(
                                        config = cfg,
                                        state = sheetState,
                                        currentContext = currentContext,
                                        mailBodyLoaded = mail.body != null,
                                        checkingTranslation = checkingNow && cfg.content != ExportContent.ORIGINAL,
                                        contentWarning = if (cfg.content == ExportContent.ORIGINAL) null else contentWarning,
                                    ) { buildImageRequest(it) }
                                    if (fresh == null) {
                                        val block = exportImageStartBlockReason(
                                            state = sheetState.copy(config = cfg),
                                            currentContext = currentContext,
                                            mailBodyLoaded = mail.body != null,
                                            checkingTranslation = checkingNow && cfg.content != ExportContent.ORIGINAL,
                                            contentWarning = if (cfg.content == ExportContent.ORIGINAL) null else contentWarning,
                                        ) ?: EXPORT_SELECTION_MISSING_NOTICE
                                        manager.reset()
                                        if (cfg.scope == ExportScope.CUSTOM) {
                                            sheetState = sheetState.copy(
                                                config = sheetState.config.copy(selection = null),
                                                selectionInvalid = true,
                                                selectionNotice = block,
                                                selectionContext = null,
                                            )
                                        }
                                        Toast.makeText(ctx, block, Toast.LENGTH_LONG).show()
                                    } else {
                                        manager.start(fresh)
                                    }
                                },
                                onBackToEdit = { manager.reset() },
                                footerPull = footerPull,
                                onBodyHeightPx = { px ->
                                    measuredBodyDp = with(density) { px.toDp().value }
                                },
                                onFooterHeightPx = { px ->
                                    measuredFooterDp = with(density) { px.toDp().value } + footerPull.value
                                },
                            )
                        }
                    }
                }
            }
        }
    }

    // Full-screen custom range page (E). Owns its own Dialog & back handling; sheet is hidden.
    val activeDraft = draft
    if (activeDraft != null) {
        key(mail.identity, account.generation, activeDraft.context.content) {
            ExportRangePage(
                manager = manager,
                request = activeDraft.request,
                initial = activeDraft.initial,
                onCancel = {
                    draft = null
                    sheetState = exportSheetCancelCustomDraft(sheetState)
                },
                onConfirm = { confirmed: ExportSelection ->
                    draft = null
                    if (exportDraftContextStillValid(activeDraft.context, latestContext)) {
                        sheetState = exportSheetConfirmCustomSelection(
                            state = sheetState,
                            selection = confirmed,
                            currentContext = latestContext,
                        )
                    } else {
                        Toast.makeText(ctx, EXPORT_SELECTION_INVALID_NOTICE, Toast.LENGTH_LONG).show()
                    }
                },
            )
        }
    }
}
