package app.shixin.mail

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.itos.coui.button.Button
import com.itos.coui.button.CouiButtonStyle
import com.itos.coui.dialog.CouiDialogDefaults
import com.itos.coui.layout.Divider
import com.itos.coui.layout.Group
import com.itos.coui.layout.Item
import com.itos.coui.radiobutton.CouiRadioButtonDefaults
import com.itos.coui.radiobutton.RadioButton
import com.itos.coui.sheet.BottomSheet
import com.itos.coui.sheet.CouiSheetButton
import com.itos.coui.switch.Switch
import com.itos.coui.text.CouiTextKind
import com.itos.coui.text.Text as CouiText
import com.itos.coui.theme.CouiTheme
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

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
    // Recycle synchronously in DisposableEffect onDispose (inside applyChanges) so no frame
    // can draw a bitmap already recycled on another thread.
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
                color = colors.onSurfaceVariant,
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
                    .background(colors.surface),
                contentScale = ContentScale.Fit,
            )

            preview?.failed == true -> Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 140.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(colors.card),
                contentAlignment = Alignment.Center,
            ) {
                CouiText(
                    text = "预览加载失败，可尝试保存或分享",
                    kind = CouiTextKind.ItemSummary,
                    color = colors.onSurfaceVariant,
                )
            }

            else -> Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 140.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(colors.card),
                contentAlignment = Alignment.Center,
            ) {
                CircularProgressIndicator(
                    modifier = Modifier.size(28.dp),
                    strokeWidth = 2.5.dp,
                    color = colors.accent,
                    trackColor = Color.Transparent,
                )
            }
        }
    }
}

@Composable
private fun ExportRadioRow(
    label: String,
    summary: String? = null,
    selected: Boolean,
    enabled: Boolean = true,
    showDivider: Boolean = false,
    modifier: Modifier = Modifier,
    onSelect: () -> Unit,
) {
    val dark = CouiTheme.isDark
    val palette = CouiTheme.colorSchemeFor(dark)
    val titleColor = if (enabled) palette.onSurface else palette.onSurface.copy(alpha = .38f)
    val summaryColor = if (enabled) palette.onSurfaceVariant else palette.onSurfaceVariant.copy(alpha = .5f)
    Column(modifier.fillMaxWidth()) {
        Item(
            modifier = Modifier
                .heightIn(min = 52.dp)
                .selectable(
                    selected = selected,
                    enabled = enabled,
                    role = Role.RadioButton,
                    onClick = { if (enabled) onSelect() },
                ),
            enabled = enabled,
            trailing = {
                RadioButton(
                    modifier = Modifier.padding(start = 16.dp),
                    selected = selected && enabled,
                    enabled = enabled,
                    colors = CouiRadioButtonDefaults.colors(palette.controlAccent, dark),
                )
            },
            summary = summary?.let { hint ->
                @Composable {
                    CouiText(text = hint, kind = CouiTextKind.ItemSummary, color = summaryColor)
                }
            },
            title = {
                CouiText(text = label, kind = CouiTextKind.ItemTitle, color = titleColor)
            },
        )
        if (showDivider) Divider(color = palette.outlineVariant)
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
        modifier = modifier.fillMaxWidth(),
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
        modifier = modifier.fillMaxWidth(),
        onClick = onClick,
        enabled = enabled,
        style = CouiButtonStyle.Secondary,
    ) {
        CouiText(text = text, kind = CouiTextKind.Button)
    }
}

@Composable
private fun ExportWorkingContent(
    state: ExportState.Working,
    modifier: Modifier = Modifier,
    onCancel: () -> Unit,
) {
    Group(modifier = modifier, title = "正在生成长图") {
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 22.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            val progress = state.progress?.takeIf { it.isFinite() }?.coerceIn(0f, 1f)
            CouiText(
                text = state.step.ifBlank { "正在生成…" },
                kind = CouiTextKind.ItemTitle,
                color = colors.onSurface,
                textAlign = TextAlign.Center,
            )
            if (progress != null) {
                LinearProgressIndicator(
                    progress = { progress },
                    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(50)),
                    color = colors.accent,
                    trackColor = colors.outlineVariant,
                )
                CouiText(
                    text = "${(progress * 100).toInt()}%",
                    kind = CouiTextKind.ItemSummary,
                    color = colors.onSurfaceVariant,
                )
            } else {
                LinearProgressIndicator(
                    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(50)),
                    color = colors.accent,
                    trackColor = colors.outlineVariant,
                )
            }
        }
    }
    ExportSecondaryButton(
        text = "取消",
        modifier = Modifier.padding(horizontal = 16.dp),
        onClick = onCancel,
    )
}

@Composable
private fun ExportConfigContent(
    manager: ExportManager,
    managerState: ExportState,
    mail: Letter,
    account: Account,
    language: String,
    availability: ExportTranslationAvailability?,
    checkingTranslation: Boolean,
    content: ExportContent,
    quality: ExportQuality,
    showLogo: Boolean,
    onContentChange: (ExportContent) -> Unit,
    onQualityChange: (ExportQuality) -> Unit,
    onShowLogoChange: (Boolean) -> Unit,
) {
    val ctx = LocalContext.current
    val translationAvailable = availability?.data != null
    val errorColor = CouiDialogDefaults.colors(CouiTheme.isDark).destructive

    Column(modifier = Modifier.fillMaxWidth().padding(bottom = 28.dp)) {
        when (managerState) {
            is ExportState.Working -> {
                ExportWorkingContent(
                    state = managerState,
                    modifier = Modifier.padding(horizontal = 16.dp),
                    onCancel = { manager.cancel() },
                )
            }

            is ExportState.Failed -> {
                Group(
                    modifier = Modifier.padding(horizontal = 16.dp),
                    title = "生成失败",
                ) {
                    Column(modifier = Modifier.fillMaxWidth().padding(20.dp)) {
                        CouiText(
                            text = managerState.message.ifBlank { "长图生成失败，请稍后重试" },
                            kind = CouiTextKind.ItemTitle,
                            color = errorColor,
                        )
                    }
                }
                Column(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    ExportPrimaryButton(text = "重试", onClick = { manager.retry() })
                    ExportSecondaryButton(text = "返回修改", onClick = { manager.reset() })
                }
            }

            ExportState.Idle, ExportState.Cancelled -> {
                if (managerState is ExportState.Cancelled) {
                    CouiText(
                        text = "已取消导出",
                        kind = CouiTextKind.ItemSummary,
                        color = colors.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 4.dp),
                    )
                }

                Group(
                    modifier = Modifier.padding(horizontal = 16.dp),
                    title = "导出内容",
                ) {
                    Column(Modifier.fillMaxWidth().selectableGroup()) {
                        ExportRadioRow(
                            label = "仅原文",
                            selected = content == ExportContent.ORIGINAL,
                            enabled = true,
                            onSelect = { onContentChange(ExportContent.ORIGINAL) },
                            showDivider = true,
                        )
                        ExportRadioRow(
                            label = "原文 + 翻译",
                            summary = if (checkingTranslation) "正在检查译文…" else null,
                            selected = content == ExportContent.BILINGUAL,
                            enabled = !checkingTranslation && translationAvailable,
                            onSelect = {
                                if (!checkingTranslation && translationAvailable) {
                                    onContentChange(ExportContent.BILINGUAL)
                                }
                            },
                            showDivider = true,
                        )
                        ExportRadioRow(
                            label = "仅翻译",
                            summary = if (checkingTranslation) "正在检查译文…" else null,
                            selected = content == ExportContent.TRANSLATED,
                            enabled = !checkingTranslation && translationAvailable,
                            onSelect = {
                                if (!checkingTranslation && translationAvailable) {
                                    onContentChange(ExportContent.TRANSLATED)
                                }
                            },
                        )
                    }
                }
                val reasonText = when {
                    checkingTranslation -> "正在检查译文…"
                    !translationAvailable -> availability?.reason?.takeIf { it.isNotBlank() }
                        ?: "此邮件尚无可用译文，请先在阅读页翻译"
                    else -> null
                }
                if (reasonText != null) {
                    CouiText(
                        text = reasonText,
                        kind = CouiTextKind.ItemSummary,
                        color = colors.onSurfaceVariant,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 32.dp)
                            .padding(top = 8.dp),
                    )
                }

                Group(
                    modifier = Modifier.padding(horizontal = 16.dp),
                    title = "图片质量",
                ) {
                    Column(Modifier.fillMaxWidth().selectableGroup()) {
                        ExportRadioRow(
                            label = "标准",
                            selected = quality == ExportQuality.STANDARD,
                            onSelect = { onQualityChange(ExportQuality.STANDARD) },
                            showDivider = true,
                        )
                        ExportRadioRow(
                            label = "高清",
                            selected = quality == ExportQuality.HD,
                            onSelect = { onQualityChange(ExportQuality.HD) },
                        )
                    }
                }

                CouiText(
                    text = "输出格式：PNG",
                    kind = CouiTextKind.ItemSummary,
                    color = colors.onSurfaceVariant,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 32.dp)
                        .padding(top = 10.dp),
                )

                Group(modifier = Modifier.padding(horizontal = 16.dp)) {
                    val dark = CouiTheme.isDark
                    val logoPalette = CouiTheme.colorSchemeFor(dark)
                    Item(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 52.dp)
                            .toggleable(
                                value = showLogo,
                                enabled = true,
                                role = Role.Switch,
                                onValueChange = { onShowLogoChange(it) },
                            ),
                        trailing = {
                            Switch(
                                modifier = Modifier.padding(start = 16.dp),
                                checked = showLogo,
                                onCheckedChange = null,
                                dark = dark,
                                onDragCheckedChange = onShowLogoChange,
                            )
                        },
                    ) {
                        CouiText(
                            text = "显示拾信标志",
                            kind = CouiTextKind.ItemTitle,
                            color = logoPalette.onSurface,
                        )
                    }
                }

                ExportPrimaryButton(
                    text = "生成长图",
                    modifier = Modifier.padding(horizontal = 16.dp).padding(top = 12.dp),
                    enabled = !checkingTranslation,
                    onClick = {
                        val safeContent = if (
                            content != ExportContent.ORIGINAL &&
                            (checkingTranslation || !translationAvailable)
                        ) ExportContent.ORIGINAL else content
                        val cfg = ExportConfig(safeContent, quality, showLogo)
                        val req = ExportRequest(
                            owner = account.owner,
                            accountAddress = account.address,
                            mail = mail,
                            header = ExportHeader(
                                subject = mail.title.ifBlank { "（无主题）" },
                                sender = exportSenderDisplay(mail.from),
                                time = stamp(mail.time),
                            ),
                            config = cfg,
                            language = language,
                            translation = if (cfg.content != ExportContent.ORIGINAL) {
                                availability?.data
                            } else null,
                            remoteImages = exportRemoteImagesAllowed(ctx),
                        )
                        manager.start(req)
                    },
                )
            }

            is ExportState.Done -> Unit
        }
    }
}

@Composable
private fun ExportDoneContent(
    done: ExportState.Done,
    manager: ExportManager,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val errorColor = CouiDialogDefaults.colors(CouiTheme.isDark).destructive
    var saving by remember(done.files) { mutableStateOf(false) }
    var sharing by remember(done.files) { mutableStateOf(false) }
    var regenerating by remember(done.files) { mutableStateOf(false) }
    var actionError by remember(done.files) { mutableStateOf<String?>(null) }
    var actionNotice by remember(done.files) { mutableStateOf<String?>(null) }
    val scrollState = rememberScrollState()

    Column(modifier = modifier.fillMaxWidth().fillMaxSize()) {
        CouiText(
            text = if (done.files.size > 1) "共生成 ${done.files.size} 张长图，可保存到相册或分享"
            else "长图已生成，可保存到相册或分享",
            kind = CouiTextKind.ItemSummary,
            color = colors.onSurfaceVariant,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 4.dp),
        )

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f, fill = true)
                .verticalScroll(scrollState)
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (done.files.isEmpty()) {
                CouiText(
                    text = "没有可预览的图片",
                    kind = CouiTextKind.ItemSummary,
                    color = colors.onSurfaceVariant,
                    modifier = Modifier.fillMaxWidth().padding(24.dp),
                )
            }
            done.files.forEachIndexed { index, file ->
                key(file.absolutePath, index) {
                    ExportPreviewImage(
                        file = file,
                        index = index,
                        total = done.files.size,
                    )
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
            )
        }

        actionNotice?.let { notice ->
            CouiText(
                text = notice,
                kind = CouiTextKind.ItemSummary,
                color = colors.accentOnSurface,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 4.dp),
            )
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .padding(top = 8.dp, bottom = 24.dp),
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

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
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
                            } catch (e: Exception) {
                                if (e is CancellationException) throw e
                                actionError = "无法分享：${e.message ?: "没有可用的分享应用"}"
                            }
                            kotlinx.coroutines.delay(1200L)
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
                        manager.regenerate(done.config)
                    },
                )
            }

            ExportSecondaryButton(
                text = "关闭",
                enabled = !saving,
                onClick = {
                    if (saving) return@ExportSecondaryButton
                    onClose()
                },
            )
        }
    }
}

@Composable
internal fun MailExportSheet(
    visible: MutableState<Boolean>,
    mail: Letter,
    account: Account,
    vault: LocalVault,
    language: String,
    engine: String,
    translationMemory: ExportTranslationMemory?,
    onDismiss: () -> Unit = { visible.value = false },
) {
    val ctx = LocalContext.current
    val activity = remember(ctx) { ctx.exportFindActivity() } ?: return
    val manager = remember(mail.identity, language, engine) { ExportManager(activity) }
    DisposableEffect(manager) {
        onDispose { manager.release() }
    }

    var content by remember(mail.identity) { mutableStateOf(ExportContent.ORIGINAL) }
    var quality by remember(mail.identity) { mutableStateOf(ExportQuality.HD) }
    var showLogo by remember(mail.identity) { mutableStateOf(false) }

    var availability by remember(mail.identity, language, engine) {
        mutableStateOf<ExportTranslationAvailability?>(null)
    }
    var checkingTranslation by remember(mail.identity, language, engine) { mutableStateOf(true) }

    val currentMemory by rememberUpdatedState(translationMemory)
    LaunchedEffect(visible.value, mail.identity, language, engine) {
        if (!visible.value) return@LaunchedEffect
        checkingTranslation = true
        val loaded = withContext(Dispatchers.IO) {
            runCatching {
                loadExportTranslation(vault, account, mail, language, engine, currentMemory)
            }.getOrNull()
        }
        availability = loaded
        checkingTranslation = false
    }

    val translationAvailable = availability?.data != null
    LaunchedEffect(checkingTranslation, translationAvailable) {
        if (!checkingTranslation && !translationAvailable && content != ExportContent.ORIGINAL) {
            content = ExportContent.ORIGINAL
        }
    }

    val managerState = manager.state
    val previewMode = managerState is ExportState.Done
    val dark = CouiTheme.isDark
    val screenHeight = LocalConfiguration.current.screenHeightDp
    val targetHeight = if (previewMode) (screenHeight * 0.92f).dp else null
    val sheetColors = CouiDialogDefaults.themeColors(dark).let { base ->
        base.copy(surface = CouiTheme.colorSchemeFor(dark).background)
    }

    val currentOnDismiss by rememberUpdatedState(onDismiss)
    val dismissHandler = remember { android.os.Handler(android.os.Looper.getMainLooper()) }
    DisposableEffect(dismissHandler) {
        onDispose { dismissHandler.removeCallbacksAndMessages(null) }
    }
    // Reset after COUI's exit transition finishes so the Done/Idle branch does not swap
    // mid-slide, and skip if the sheet was reopened in the meantime.
    val resetAfterExit: () -> Unit = {
        dismissHandler.postDelayed({ if (!visible.value) manager.reset() }, 320L)
    }
    val dismissSheet: () -> Unit = {
        if (managerState is ExportState.Working) manager.cancel() else resetAfterExit()
        currentOnDismiss()
        visible.value = false
    }

    // Always compose BottomSheet: COUI keeps itself mounted internally for the exit animation
    // once visible.value flips to false.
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
        nestedScrollEnabled = previewMode,
        scrollableContent = !previewMode,
        leadingButton = CouiSheetButton(
            label = "关闭",
            onClick = dismissSheet,
        ),
        titleContent = {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                CouiText(text = "导出邮件", kind = CouiTextKind.SheetTitle)
            }
        },
    ) {
        if (previewMode) {
            val done = managerState as ExportState.Done
            ExportDoneContent(
                done = done,
                manager = manager,
                onClose = {
                    resetAfterExit()
                    currentOnDismiss()
                    visible.value = false
                },
                modifier = Modifier.fillMaxWidth().weight(1f, fill = true),
            )
        } else {
            Column(modifier = Modifier.fillMaxWidth()) {
                CouiText(
                    text = "将完整邮件生成高清长图。",
                    kind = CouiTextKind.ItemSummary,
                    color = colors.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp),
                )
                ExportConfigContent(
                    manager = manager,
                    managerState = managerState,
                    mail = mail,
                    account = account,
                    language = language,
                    availability = availability,
                    checkingTranslation = checkingTranslation,
                    content = content,
                    quality = quality,
                    showLogo = showLogo,
                    onContentChange = { content = it },
                    onQualityChange = { quality = it },
                    onShowLogoChange = { showLogo = it },
                )
            }
        }
    }
}
