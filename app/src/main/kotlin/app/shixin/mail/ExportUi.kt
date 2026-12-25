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
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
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
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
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
        verticalArrangement = Arrangement.spacedBy(6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        if (total > 1) {
            CouiText(
                text = "第 ${index + 1} / $total 张",
                kind = CouiTextKind.ItemSummary,
                color = CouiTheme.colorScheme.onSurfaceVariant,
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
                    .clip(RoundedCornerShape(12.dp))
                    .background(CouiTheme.colorScheme.surface),
                contentScale = ContentScale.Fit,
            )

            preview?.failed == true -> Box(
                modifier = Modifier.fillMaxWidth().heightIn(min = 140.dp)
                    .clip(RoundedCornerShape(12.dp)).background(CouiTheme.colorScheme.card),
                contentAlignment = Alignment.Center,
            ) {
                CouiText(
                    text = "预览加载失败，可尝试保存或分享",
                    kind = CouiTextKind.ItemSummary,
                    color = CouiTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(16.dp),
                )
            }

            else -> Box(
                modifier = Modifier.fillMaxWidth().heightIn(min = 140.dp)
                    .clip(RoundedCornerShape(12.dp)).background(CouiTheme.colorScheme.card),
                contentAlignment = Alignment.Center,
            ) {
                CircularProgressIndicator(
                    modifier = Modifier.size(28.dp),
                    strokeWidth = 2.5.dp,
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
    Button(
        modifier = modifier.fillMaxWidth().heightIn(min = 48.dp),
        onClick = onClick,
        enabled = enabled,
        style = CouiButtonStyle.Primary,
    ) {
        CouiText(text = text, kind = CouiTextKind.Button)
    }
}

@Composable
private fun ExportSecondaryButton(
    text: String,
    enabled: Boolean = true,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Button(
        modifier = modifier.fillMaxWidth().heightIn(min = 48.dp),
        onClick = onClick,
        enabled = enabled,
        style = CouiButtonStyle.Secondary,
    ) {
        CouiText(text = text, kind = CouiTextKind.Button)
    }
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
            modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            CouiText(
                text = step.ifBlank { "正在处理…" },
                kind = CouiTextKind.ItemTitle,
                color = palette.onSurface,
                textAlign = TextAlign.Center,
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
            modifier = Modifier.padding(horizontal = 16.dp),
            onClick = onCancel,
        )
        Spacer(Modifier.height(10.dp))
    }
}

@Composable
private fun ExportEmlContent(
    phase: EmlPhase,
    saved: EmlSaved?,
    failure: String?,
    onCancel: () -> Unit,
    onRetry: () -> Unit,
    onShare: (EmlSaved) -> Unit,
    onClose: () -> Unit,
    onBackToImage: () -> Unit,
) {
    val palette = CouiTheme.colorScheme
    val errorColor = CouiDialogDefaults.colors(CouiTheme.isDark).destructive
    val scope = rememberCoroutineScope()
    var actionNotice by remember(phase, saved) { mutableStateOf<String?>(null) }
    var sharingBusy by remember(phase, saved) { mutableStateOf(false) }

    Column(
        modifier = Modifier.fillMaxWidth().padding(bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        when (phase) {
            EmlPhase.WORKING -> {
                ExportWorkingCard(
                    title = "正在导出原始邮件",
                    step = "正在获取服务器完整 RFC822 原始邮件并保存到 Download/拾信（上限 16 MiB）…",
                    progress = null,
                    onCancel = onCancel,
                    modifier = Modifier.padding(horizontal = 16.dp),
                )
                ExportSecondaryButton(
                    text = "返回长图（保留配置）",
                    modifier = Modifier.padding(horizontal = 16.dp),
                    onClick = onBackToImage,
                )
            }

            EmlPhase.DONE -> {
                Group(modifier = Modifier.padding(horizontal = 16.dp), title = "原始邮件已保存") {
                    Column(Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        CouiText(text = saved?.name.orEmpty(), kind = CouiTextKind.ItemTitle, color = palette.onSurface, maxLines = 3)
                        CouiText(
                            text = "大小：${formatExportFileSize(saved?.bytes ?: 0L)} · 位置：Download/拾信",
                            kind = CouiTextKind.ItemSummary,
                            color = palette.onSurfaceVariant,
                            maxLines = 3,
                        )
                    }
                }
                actionNotice?.let {
                    CouiText(
                        text = it,
                        kind = CouiTextKind.ItemSummary,
                        color = errorColor,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp),
                        maxLines = 3,
                    )
                }
                Column(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    ExportPrimaryButton(
                        text = if (sharingBusy) "正在打开分享…" else "分享",
                        enabled = !sharingBusy && saved != null,
                        onClick = {
                            val item = saved ?: return@ExportPrimaryButton
                            if (sharingBusy) return@ExportPrimaryButton
                            sharingBusy = true
                            actionNotice = null
                            scope.launch {
                                try {
                                    withContext(Dispatchers.Main) { onShare(item) }
                                } catch (ce: CancellationException) {
                                    throw ce
                                } catch (e: Exception) {
                                    actionNotice = "分享失败：" + emlFailureMessage(e)
                                }
                                delay(1200L)
                                sharingBusy = false
                            }
                        },
                    )
                    ExportSecondaryButton(text = "返回长图（保留配置）", onClick = onBackToImage)
                    ExportSecondaryButton(text = "完成并关闭", onClick = onClose)
                }
            }

            EmlPhase.FAILED, EmlPhase.CANCELLED -> {
                Group(
                    modifier = Modifier.padding(horizontal = 16.dp),
                    title = if (phase == EmlPhase.CANCELLED) "已取消下载" else "下载失败",
                ) {
                    Column(Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        CouiText(
                            text = failure?.takeIf { it.isNotBlank() } ?: "原始邮件下载失败，请稍后重试",
                            kind = CouiTextKind.ItemTitle,
                            color = if (phase == EmlPhase.CANCELLED) palette.onSurface else errorColor,
                            maxLines = 6,
                        )
                        CouiText(
                            text = "提示：单封原始邮件大小上限为 16 MiB，超大附件邮件请前往网页邮箱下载。",
                            kind = CouiTextKind.ItemSummary,
                            color = palette.onSurfaceVariant,
                            maxLines = 3,
                        )
                    }
                }
                Column(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    ExportPrimaryButton(text = "重试", onClick = onRetry)
                    ExportSecondaryButton(text = "返回长图（保留配置）", onClick = onBackToImage)
                    ExportSecondaryButton(text = "关闭", onClick = onClose)
                }
            }

            EmlPhase.IDLE -> Unit
        }
    }
}

@Composable
private fun ExportDoneContent(
    done: ExportState.Done,
    manager: ExportManager,
    onClose: () -> Unit,
    onRegenerate: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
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

    Column(modifier = modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f, fill = true)
                .verticalScroll(scrollState)
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            CouiText(
                text = if (done.files.size > 1) "共生成 ${done.files.size} 张长图，可保存到相册或分享"
                else "长图已生成，可保存到相册或分享",
                kind = CouiTextKind.ItemSummary,
                color = CouiTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth(),
                maxLines = 3,
            )
            if (!done.warning.isNullOrBlank()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(warningColor.copy(alpha = .13f))
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.Top,
                ) {
                    CouiText(
                        text = "提示：" + done.warning!!,
                        kind = CouiTextKind.ItemSummary,
                        color = warningColor,
                        maxLines = 5,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
            if (done.files.isEmpty()) {
                CouiText(
                    text = "没有可预览的图片",
                    kind = CouiTextKind.ItemSummary,
                    color = CouiTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.fillMaxWidth().padding(24.dp),
                )
            }
            done.files.forEachIndexed { index, file ->
                key(file.absolutePath, index) {
                    ExportPreviewImage(file = file, index = index, total = done.files.size)
                }
            }
        }

        actionError?.let { err ->
            CouiText(
                text = err,
                kind = CouiTextKind.ItemSummary,
                color = errorColor,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 4.dp),
                maxLines = 4,
            )
        }
        actionNotice?.let { notice ->
            CouiText(
                text = notice,
                kind = CouiTextKind.ItemSummary,
                color = CouiTheme.colorScheme.accentOnSurface,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 4.dp),
                maxLines = 3,
            )
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .padding(top = 6.dp, bottom = 18.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            ExportPrimaryButton(
                text = if (saving) "正在保存…" else "保存到相册",
                enabled = !saving && !sharing && done.files.isNotEmpty(),
                onClick = {
                    if (saving || sharing) return@ExportPrimaryButton
                    saving = true
                    actionError = null
                    actionNotice = null
                    scope.launch {
                        val result = runCatching {
                            withContext(Dispatchers.IO) { manager.saveToGallery() }
                        }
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
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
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
            }
            ExportSecondaryButton(text = "关闭", enabled = !saving, onClick = onClose)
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
    onMethodEml: () -> Unit,
    onContentChange: (ExportContent) -> Unit,
    onFixedScope: (ExportScope) -> Unit,
    onCustomClick: () -> Unit,
    onQualityChange: (ExportQuality) -> Unit,
    onShowLogoChange: (Boolean) -> Unit,
    onStartImage: () -> Unit,
    onCancelImage: () -> Unit,
    onRetryImage: () -> Unit,
    onBackToEdit: () -> Unit,
) {
    val palette = CouiTheme.colorScheme
    val errorColor = CouiDialogDefaults.colors(CouiTheme.isDark).destructive

    when (managerState) {
        is ExportState.Working -> {
            Column(
                modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(top = 8.dp, bottom = 24.dp),
            ) {
                ExportWorkingCard(
                    title = "正在生成长图",
                    step = managerState.step,
                    progress = managerState.progress,
                    onCancel = onCancelImage,
                    modifier = Modifier.padding(horizontal = 16.dp),
                )
            }
            return
        }

        is ExportState.Failed -> {
            Column(
                modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 22.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Group(modifier = Modifier.padding(horizontal = 16.dp), title = "生成失败") {
                    Column(Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        CouiText(
                            text = managerState.message.ifBlank { "长图生成失败，请稍后重试" },
                            kind = CouiTextKind.ItemTitle,
                            color = errorColor,
                            maxLines = 6,
                        )
                        if (managerState.message.contains("重新选择") || managerState.message.contains("范围")) {
                            CouiText(
                                text = "若导出内容或语言已变化，请返回修改重新选择范围。",
                                kind = CouiTextKind.ItemSummary,
                                color = palette.onSurfaceVariant,
                                maxLines = 3,
                            )
                        }
                    }
                }
                Column(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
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

    // Fixed header/footer layout: middle scrolls; summary banner + CTA always pinned outside scroll.
    Column(modifier = Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f, fill = true)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp),
        ) {
            Spacer(Modifier.height(6.dp))
            ExportMethodCards(
                method = sheetState.method,
                enabled = true,
                onMethodChange = { target ->
                    if (target == ExportMethod.EML) onMethodEml()
                },
            )

            Divider(modifier = Modifier.padding(top = 16.dp, bottom = 14.dp), color = palette.outlineVariant)

            ExportSectionLabel("导出内容")
            ExportContentSelector(
                content = sheetState.config.content,
                translationAvailable = translationAvailable,
                checkingTranslation = checkingTranslation,
                enabled = true,
                onSelect = onContentChange,
            )
            val contentHint = when {
                checkingTranslation -> "正在检查已有译文（不会重新发起翻译）…"
                !translationAvailable -> translationReason
                sheetState.config.content == ExportContent.BILINGUAL ->
                    "双语按段落配对原文与译文；若配对失败会提示，不会静默回退原文"
                else -> null
            }
            if (contentHint != null) {
                CouiText(
                    text = contentHint,
                    kind = CouiTextKind.ItemSummary,
                    color = palette.onSurfaceVariant,
                    maxLines = 4,
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                )
            }

            Divider(modifier = Modifier.padding(top = 14.dp, bottom = 14.dp), color = palette.outlineVariant)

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
                CouiText(
                    text = customBlockReason,
                    kind = CouiTextKind.ItemSummary,
                    color = palette.onSurfaceVariant,
                    maxLines = 3,
                    modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                )
            }

            Divider(modifier = Modifier.padding(top = 14.dp, bottom = 14.dp), color = palette.outlineVariant)

            ExportSectionLabel("图片质量")
            ExportQualitySelector(
                quality = sheetState.config.quality,
                enabled = true,
                onQualityChange = onQualityChange,
            )

            Divider(modifier = Modifier.padding(top = 14.dp, bottom = 6.dp), color = palette.outlineVariant)

            ExportLogoSwitchRow(
                showLogo = sheetState.config.showLogo,
                enabled = true,
                onShowLogoChange = onShowLogoChange,
            )

            if (managerState is ExportState.Cancelled) {
                CouiText(
                    text = "已取消上次导出，可调整配置后重新生成",
                    kind = CouiTextKind.ItemSummary,
                    color = palette.onSurfaceVariant,
                    maxLines = 2,
                    modifier = Modifier.fillMaxWidth().padding(top = 6.dp, bottom = 2.dp),
                )
            }
            Spacer(Modifier.height(8.dp))
        }

        // Fixed bottom summary + action bar (compact height, outside verticalScroll).
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(palette.surface)
                .padding(horizontal = 16.dp)
                .padding(top = 6.dp, bottom = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (startBlockReason != null && startBlockReason != sheetState.selectionNotice) {
                CouiText(
                    text = startBlockReason,
                    kind = CouiTextKind.ItemSummary,
                    color = if (startBlockReason == EXPORT_NO_TRANSLATION_REASON ||
                        startBlockReason == translationReason ||
                        startBlockReason == "正在检查译文…") palette.onSurfaceVariant else errorColor,
                    maxLines = 3,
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

    // EML export state (kept separate from image config; survives switching back to long-image panel).
    var emlPhase by remember(mail.identity, account.generation) { mutableStateOf(EmlPhase.IDLE) }
    var emlSaved by remember(mail.identity, account.generation) { mutableStateOf<EmlSaved?>(null) }
    var emlError by remember(mail.identity, account.generation) { mutableStateOf<String?>(null) }
    val emlHolder = remember(mail.identity, account.generation) { EmlJobHolder() }
    val emlGate = remember(mail.identity, account.generation) { ExportRequestGate() }
    val emlStores by rememberUpdatedState(accounts)

    fun cancelEmlRequest(resetToIdle: Boolean) {
        emlGate.invalidate()
        val activeJob = emlHolder.job?.isActive == true
        emlHolder.job?.cancel()
        emlHolder.job = null
        val nextPhase = exportEmlPhaseAfterCancel(emlPhase, resetToIdle, activeJob)
        emlPhase = nextPhase
        if (nextPhase == EmlPhase.CANCELLED) {
            emlError = "已取消下载"
        } else if (resetToIdle) {
            emlError = null
            emlSaved = null
        }
    }

    DisposableEffect(mail.identity, emlGate) {
        onDispose {
            emlGate.invalidate()
            emlHolder.job?.cancel()
            emlHolder.job = null
        }
    }

    fun startEmlExport() {
        if (emlHolder.job?.isActive == true) return
        val token = emlGate.next()
        emlSaved = null
        emlError = null
        emlPhase = EmlPhase.WORKING
        sheetState = sheetState.copy(method = ExportMethod.EML)
        val targetMail = mail
        val targetAccount = account
        emlHolder.job = scope.launch {
            try {
                val savedResult = exportOriginalEml(appContext, emlStores, targetAccount, targetMail)
                if (!emlGate.isCurrent(token) || !visible.value || !isActive) return@launch
                emlSaved = savedResult
                emlPhase = EmlPhase.DONE
            } catch (ce: CancellationException) {
                if (emlGate.isCurrent(token) && visible.value) {
                    emlPhase = EmlPhase.CANCELLED
                    emlError = "已取消下载"
                }
                throw ce
            } catch (e: Exception) {
                if (emlGate.isCurrent(token) && visible.value) {
                    emlPhase = EmlPhase.FAILED
                    emlError = emlFailureMessage(e)
                }
            } finally {
                if (emlGate.isCurrent(token)) emlHolder.job = null
            }
        }
    }

    fun backToImageKeepingConfig() {
        // Switching back preserves sheet config; any in-flight EML is cancelled cleanly with rollback.
        cancelEmlRequest(resetToIdle = true)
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
            // Sheet was reopened before exit finished: cancel nothing else, delayed reset never runs.
            return@LaunchedEffect
        }
        cancelEmlRequest(resetToIdle = false)
        if (manager.state is ExportState.Working) manager.cancel()
        draft = null
        delay(380L)
        if (!visible.value) {
            manager.reset()
            sheetState = ExportSheetUiState()
            emlPhase = EmlPhase.IDLE
            emlError = null
            emlSaved = null
        }
    }

    val dismissSheet: () -> Unit = {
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
        val screenHeight = LocalConfiguration.current.screenHeightDp
        val targetHeight = (screenHeight * 0.92f).coerceIn(340f, 1200f).dp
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
            titleContent = {
                if (previewMode) ExportDoneHeaderBar(onClose = dismissSheet)
                else ExportMethodHeaderBar(onClose = dismissSheet)
            },
        ) {
            // BottomSheet content lambda is a ColumnScope (verified against COUI 17.0.1 bytecode):
            // toolbar lives in a non-weighted sibling container, so weight(1f) stays inside content.
            Box(modifier = Modifier.fillMaxWidth().weight(1f, fill = true)) {
                when {
                    previewMode && doneState != null -> {
                        ExportDoneContent(
                            done = doneState,
                            manager = manager,
                            onClose = dismissSheet,
                            onRegenerate = {
                                // Always build from the latest config + current snapshot, never manager's old lastRequest.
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
                        )
                    }

                    else -> Unit
                }

                if (!previewMode && sheetState.method == ExportMethod.EML) {
                    // Render cards + EML body inside a single scroll container.
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState())
                            .padding(horizontal = 16.dp)
                            .padding(top = 6.dp, bottom = 8.dp),
                    ) {
                        ExportMethodCards(
                            method = ExportMethod.EML,
                            enabled = emlPhase != EmlPhase.WORKING,
                            onMethodChange = { target ->
                                if (target == ExportMethod.IMAGE) backToImageKeepingConfig()
                            },
                        )
                        Spacer(Modifier.height(12.dp))
                        ExportEmlContent(
                            phase = emlPhase,
                            saved = emlSaved,
                            failure = emlError,
                            onCancel = {
                                cancelEmlRequest(resetToIdle = false)
                                emlPhase = EmlPhase.CANCELLED
                                emlError = "已取消下载"
                            },
                            onRetry = { startEmlExport() },
                            onShare = { saved -> shareOriginalEml(ctx, saved) },
                            onClose = dismissSheet,
                            onBackToImage = { backToImageKeepingConfig() },
                        )
                    }
                } else if (!previewMode) {
                    ExportImageOptionsBody(
                        sheetState = sheetState,
                        selectionUsable = selectionUsable,
                        managerState = managerState,
                        mailBodyLoaded = mail.body != null,
                        checkingTranslation = checkingNow,
                        translationAvailable = translationAvailable,
                        translationReason = translationReason,
                        startBlockReason = startBlockReason,
                        onMethodEml = { startEmlExport() },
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
                    )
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

@Composable
private fun ExportMethodHeaderBar(onClose: () -> Unit) {
    val palette = CouiTheme.colorScheme
    // COUI SheetToolbar already applies toolbarHorizontalPadding=16dp and vertical=12dp around titleContent.
    Row(
        modifier = Modifier.fillMaxWidth().padding(start = 4.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            BasicText(
                text = "导出邮件",
                style = rememberCouiTextStyle(CouiTextKind.SheetTitle).copy(
                    fontSize = 26.sp,
                    lineHeight = 33.sp,
                    fontWeight = FontWeight.Bold,
                    color = palette.onSurface,
                ),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            CouiText(
                text = "选择导出方式",
                kind = CouiTextKind.ItemSummary,
                color = palette.onSurfaceVariant,
                maxLines = 2,
            )
        }
        Spacer(Modifier.width(8.dp))
        ExportCloseButton(onClick = onClose)
    }
}

@Composable
private fun ExportDoneHeaderBar(onClose: () -> Unit) {
    val palette = CouiTheme.colorScheme
    Row(
        modifier = Modifier.fillMaxWidth().padding(start = 4.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BasicText(
            text = "长图预览",
            style = rememberCouiTextStyle(CouiTextKind.SheetTitle).copy(
                fontSize = 22.sp,
                fontWeight = FontWeight.Bold,
                color = palette.onSurface,
            ),
            modifier = Modifier.weight(1f),
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        ExportCloseButton(onClick = onClose)
    }
}
