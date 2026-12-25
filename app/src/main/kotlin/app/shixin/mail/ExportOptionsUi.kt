package app.shixin.mail

import androidx.compose.foundation.background
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.itos.coui.button.Button
import com.itos.coui.button.CouiButtonStyle
import com.itos.coui.effect.couiButtonFeedback
import com.itos.coui.icon.Icon
import com.itos.coui.radiobutton.CouiRadioButtonDefaults
import com.itos.coui.radiobutton.RadioButton
import com.itos.coui.switch.Switch
import com.itos.coui.text.CouiTextKind
import com.itos.coui.text.Text as CouiText
import com.itos.coui.text.rememberCouiTextStyle
import com.itos.coui.theme.CouiTheme

private fun exportStrokeIcon(name: String, path: String, width: Float = 1.85f): ImageVector =
    ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f)
        .addPath(
            pathData = PathParser().parsePathString(path).toNodes(),
            stroke = SolidColor(Color.Black),
            strokeLineWidth = width,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
        )
        .build()

private val exportImageModeIcon by lazy {
    ImageVector.Builder("ExportImage", 24.dp, 24.dp, 24f, 24f)
        .addPath(
            pathData = PathParser().parsePathString("M5 4.5H19Q20.5 4.5 20.5 6V18Q20.5 19.5 19 19.5H5Q3.5 19.5 3.5 18V6Q3.5 4.5 5 4.5Z M8.5 9.2A1.3 1.3 0 1 0 8.5 6.6A1.3 1.3 0 1 0 8.5 9.2Z M4 17L9 11.5L13 15.5L16 12.5L20 17").toNodes(),
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 1.7f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
        )
        .build()
}

private val exportEmlModeIcon by lazy {
    exportStrokeIcon(
        "ExportEml",
        "M13.5 3H7Q5 3 5 5V19Q5 21 7 21H17Q19 21 19 19V8.5L13.5 3Z M13.5 3V8.5H19 M9.8 12L8 13.8L9.8 15.6 M13.2 12L15 13.8L13.2 15.6",
        1.65f,
    )
}

private val exportCheckIcon by lazy { exportStrokeIcon("ExportCheck", "M7.5 12.4L10.6 15.4L16.8 9.2", 2.2f) }
private val exportChevronRightIcon by lazy { exportStrokeIcon("ExportChevron", "M9.5 5.5L16 12L9.5 18.5", 2f) }
private val exportCloseIcon by lazy { exportStrokeIcon("ExportClose", "M6.5 6.5L17.5 17.5 M17.5 6.5L6.5 17.5", 2.1f) }
internal val exportDownloadActionIcon by lazy {
    exportStrokeIcon("ExportDownloadAction", "M12 4V15 M7.5 10.5L12 15L16.5 10.5 M5 19.5H19", 2f)
}
private val exportInfoIcon by lazy {
    exportStrokeIcon("ExportInfo", "M12 3A9 9 0 1 1 12 21A9 9 0 1 1 12 3Z M12 11V16.5 M12 7.4V7.6", 1.9f)
}

@Composable
internal fun ExportCloseButton(onClick: () -> Unit, enabled: Boolean = true) {
    val palette = CouiTheme.colorScheme
    val source = remember { MutableInteractionSource() }
    Box(
        modifier = Modifier
            .size(48.dp)
            .clickable(enabled = enabled, interactionSource = source, indication = null, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = "关闭导出面板" },
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = exportCloseIcon,
            contentDescription = null,
            modifier = Modifier.size(25.dp),
            tint = if (enabled) palette.onSurfaceVariant else palette.onSurfaceVariant.copy(alpha = .38f),
        )
    }
}

@Composable
internal fun ExportMethodCards(
    method: ExportMethod,
    enabled: Boolean,
    onMethodChange: (ExportMethod) -> Unit,
) {
    val dark = CouiTheme.isDark
    val palette = CouiTheme.colorScheme
    val selectedBg = if (dark) palette.accent.copy(alpha = .16f) else palette.accent.copy(alpha = .09f)
    val unselectedBorder = palette.outlineVariant.copy(alpha = if (dark) 1f else .85f)
    val iconBoxBg = if (dark) palette.onSurface.copy(alpha = .06f) else Color(0xFFF3F4F6)
    val blueIconBg = if (dark) palette.accent.copy(alpha = .22f) else Color(0xFFE2EEFF)

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        // Long-image method card (default selected)
        val imageSelected = method == ExportMethod.IMAGE
        val imageSource = remember { MutableInteractionSource() }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(18.dp))
                .background(if (imageSelected) selectedBg else palette.card)
                .border(
                    width = if (imageSelected) 1.6.dp else 1.dp,
                    color = if (imageSelected) palette.accent else unselectedBorder,
                    shape = RoundedCornerShape(18.dp),
                )
                .selectable(
                    selected = imageSelected,
                    enabled = enabled,
                    role = Role.RadioButton,
                    interactionSource = imageSource,
                    indication = null,
                    onClick = { if (enabled) onMethodChange(ExportMethod.IMAGE) },
                )
                .padding(horizontal = 16.dp, vertical = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier.size(54.dp).clip(RoundedCornerShape(14.dp))
                    .background(if (imageSelected) blueIconBg else iconBoxBg),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = exportImageModeIcon,
                    contentDescription = null,
                    modifier = Modifier.size(31.dp),
                    tint = if (imageSelected) palette.accent else palette.onSurfaceVariant,
                )
            }
            Spacer(Modifier.width(14.dp))
            Box(Modifier.width(1.dp).height(38.dp).background(palette.outlineVariant))
            Spacer(Modifier.width(16.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                CouiText(
                    text = "长图导出",
                    kind = CouiTextKind.ItemTitle,
                    color = if (enabled) palette.onSurface else palette.onSurface.copy(alpha = .38f),
                )
                CouiText(
                    text = "生成高清 PNG，方便保存和分享",
                    kind = CouiTextKind.ItemSummary,
                    color = palette.onSurfaceVariant,
                    maxLines = 3,
                )
            }
            Spacer(Modifier.width(10.dp))
            ExportCardCheck(selected = imageSelected, enabled = enabled)
        }

        // Original EML card: tap directly triggers export (no secondary confirmation)
        val emlSource = remember { MutableInteractionSource() }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(18.dp))
                .background(if (method == ExportMethod.EML) selectedBg else palette.card)
                .border(
                    width = if (method == ExportMethod.EML) 1.6.dp else 1.dp,
                    color = if (method == ExportMethod.EML) palette.accent else unselectedBorder,
                    shape = RoundedCornerShape(18.dp),
                )
                .couiButtonFeedback(dark, emlSource, enabled)
                .clickable(
                    enabled = enabled,
                    interactionSource = emlSource,
                    indication = null,
                    role = Role.Button,
                    onClick = { if (enabled) onMethodChange(ExportMethod.EML) },
                )
                .semantics {
                    stateDescription = if (enabled) "点击直接导出原始邮件" else "请稍候"
                }
                .padding(horizontal = 16.dp, vertical = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier.size(54.dp).clip(RoundedCornerShape(14.dp))
                    .background(if (method == ExportMethod.EML) blueIconBg else iconBoxBg),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = exportEmlModeIcon,
                    contentDescription = null,
                    modifier = Modifier.size(29.dp),
                    tint = if (method == ExportMethod.EML) palette.accent else palette.onSurfaceVariant,
                )
            }
            Spacer(Modifier.width(14.dp))
            Box(Modifier.width(1.dp).height(38.dp).background(palette.outlineVariant))
            Spacer(Modifier.width(16.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                CouiText(
                    text = "原始邮件",
                    kind = CouiTextKind.ItemTitle,
                    color = if (enabled) palette.onSurface else palette.onSurface.copy(alpha = .38f),
                )
                CouiText(
                    text = "下载完整 EML 文件，保留原始邮件数据（最大 16 MB）",
                    kind = CouiTextKind.ItemSummary,
                    color = palette.onSurfaceVariant,
                    maxLines = 3,
                )
            }
            Spacer(Modifier.width(10.dp))
            Box(
                modifier = Modifier.size(26.dp)
                    .border(
                        width = if (method == ExportMethod.EML) 1.5.dp else 1.5.dp,
                        color = if (method == ExportMethod.EML) palette.accent else palette.onSurfaceVariant.copy(alpha = .35f),
                        shape = CircleShape,
                    )
                    .background(if (method == ExportMethod.EML) palette.accent else Color.Transparent),
                contentAlignment = Alignment.Center,
            ) {
                if (method == ExportMethod.EML) {
                    Icon(
                        imageVector = exportCheckIcon,
                        contentDescription = null,
                        modifier = Modifier.size(17.dp),
                        tint = palette.onAccent,
                    )
                }
            }
        }
    }
}

@Composable
private fun ExportCardCheck(selected: Boolean, enabled: Boolean) {
    val palette = CouiTheme.colorScheme
    if (selected) {
        Box(
            modifier = Modifier.size(28.dp).clip(CircleShape).background(palette.accent),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = exportCheckIcon,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
                tint = palette.onAccent,
            )
        }
    } else {
        Box(
            modifier = Modifier.size(26.dp).border(
                width = 1.5.dp,
                color = if (enabled) palette.onSurfaceVariant.copy(alpha = .3f) else palette.outlineVariant,
                shape = CircleShape,
            )
        )
    }
}

@Composable
internal fun ExportSectionLabel(text: String) {
    BasicText(
        text = text,
        style = TextStyle(
            color = CouiTheme.colorScheme.onSurface,
            fontSize = 16.sp,
            lineHeight = 22.sp,
            fontWeight = FontWeight.Bold,
        ),
        modifier = Modifier.padding(bottom = 10.dp),
        maxLines = 3,
        overflow = TextOverflow.Ellipsis,
    )
}

/**
 * Three-choice horizontal segmented selector matching the reference look: selected pill has blue
 * border + light-blue background + blue text (light mode); large font / narrow width falls back to
 * a vertical list of the same pills so nothing is ever clipped or truncated.
 */
@Composable
internal fun ExportContentSelector(
    content: ExportContent,
    translationAvailable: Boolean,
    checkingTranslation: Boolean,
    enabled: Boolean,
    onSelect: (ExportContent) -> Unit,
) {
    val fontScale = androidx.compose.ui.platform.LocalConfiguration.current.fontScale
    val screenWidth = androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp
    val dark = CouiTheme.isDark
    val palette = CouiTheme.colorScheme
    val compactStack = fontScale > 1.25f || screenWidth < 350
    val items = listOf(
        Triple(ExportContent.ORIGINAL, "原文", true),
        Triple(ExportContent.TRANSLATED, "译文", translationAvailable && !checkingTranslation),
        Triple(ExportContent.BILINGUAL, "双语（原文 + 译文）", translationAvailable && !checkingTranslation),
    )

    @Composable
    fun Pill(item: Triple<ExportContent, String, Boolean>, modifier: Modifier) {
        val (target, label, itemEnabled) = item
        val selected = content == target
        val clickableNow = enabled && itemEnabled
        val bg = when {
            selected -> if (dark) palette.accent.copy(alpha = .18f) else Color(0xFFEAF4FF)
            !itemEnabled || !enabled -> palette.onSurface.copy(alpha = .04f)
            else -> palette.onSurface.copy(alpha = .055f)
        }
        val fg = when {
            !enabled || !itemEnabled -> palette.onSurfaceVariant.copy(alpha = .45f)
            selected -> palette.accent
            else -> palette.onSurface
        }
        val source = remember { MutableInteractionSource() }
        Box(
            modifier = modifier
                .heightIn(min = 50.dp)
                .clip(RoundedCornerShape(13.dp))
                .background(bg)
                .then(
                    if (selected && itemEnabled) Modifier.border(1.5.dp, palette.accent, RoundedCornerShape(13.dp))
                    else Modifier
                )
                .selectable(
                    selected = selected,
                    enabled = clickableNow,
                    role = Role.RadioButton,
                    interactionSource = source,
                    indication = null,
                    onClick = { if (clickableNow) onSelect(target) },
                )
                .padding(horizontal = 8.dp, vertical = 10.dp),
            contentAlignment = Alignment.Center,
        ) {
            BasicText(
                text = label,
                style = TextStyle(
                    color = fg,
                    fontSize = if (label.length > 4) 13.5.sp else 15.sp,
                    lineHeight = if (label.length > 4) 19.sp else 21.sp,
                    fontWeight = if (selected) FontWeight.Bold else FontWeight.SemiBold,
                    textAlign = TextAlign.Center,
                ),
                maxLines = 3,
                overflow = TextOverflow.Clip,
            )
        }
    }

    Column(Modifier.fillMaxWidth().selectableGroup()) {
        if (compactStack) {
            items.forEachIndexed { idx, item ->
                Pill(item, Modifier.fillMaxWidth())
                if (idx != items.lastIndex) Spacer(Modifier.height(8.dp))
            }
        } else {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
                items.forEachIndexed { idx, item ->
                    val weight = if (item.first == ExportContent.BILINGUAL) 1.45f else 1f
                    Pill(item, Modifier.weight(weight))
                    if (idx != items.lastIndex) Spacer(Modifier.width(10.dp))
                }
            }
        }
    }
}

@Composable
internal fun ExportScopeOptions(
    config: ExportConfig,
    selectionValid: Boolean,
    selectionNotice: String?,
    enabled: Boolean,
    customEnabled: Boolean = true,
    onFixedScope: (ExportScope) -> Unit,
    onCustomClick: () -> Unit,
) {
    Column(Modifier.fillMaxWidth().selectableGroup()) {
        ExportScopeRow(
            label = "完整邮件（默认）",
            summary = "包含邮件标题、发件人和正文",
            selected = config.scope == ExportScope.FULL,
            enabled = enabled,
            onClick = { onFixedScope(ExportScope.FULL) },
        )
        ExportScopeRow(
            label = "仅邮件正文",
            summary = "不包含邮件头部信息",
            selected = config.scope == ExportScope.BODY,
            enabled = enabled,
            onClick = { onFixedScope(ExportScope.BODY) },
        )
        val customSelected = config.scope == ExportScope.CUSTOM && selectionValid
        val customRowEnabled = enabled && customEnabled
        val summary = when {
            !customEnabled -> "正文加载后可选择自定义范围（不影响导出原始邮件）"
            customSelected -> "已确认选区：${formatExportRangeSpan(config.selection!!)}（点击可重新选择）"
            config.scope == ExportScope.CUSTOM && config.selection != null && !selectionValid ->
                "原选区已失效，请重新选择范围"
            selectionNotice != null -> selectionNotice
            else -> "通过拖动选择导出内容范围"
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 66.dp)
                .selectable(
                    selected = customSelected,
                    enabled = customRowEnabled,
                    role = Role.RadioButton,
                    onClick = { if (customRowEnabled) onCustomClick() },
                )
                .padding(vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RadioButton(
                selected = customSelected,
                enabled = customRowEnabled,
                colors = CouiRadioButtonDefaults.colors(CouiTheme.colorScheme.controlAccent, CouiTheme.isDark),
            )
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                CouiText(
                    text = "自定义截取范围",
                    kind = CouiTextKind.ItemTitle,
                    color = if (customRowEnabled) CouiTheme.colorScheme.onSurface else CouiTheme.colorScheme.onSurface.copy(alpha = .38f),
                )
                CouiText(
                    text = summary,
                    kind = CouiTextKind.ItemSummary,
                    color = if (selectionNotice != null && !customSelected) ExportWarningColor
                        else CouiTheme.colorScheme.onSurfaceVariant,
                    maxLines = 4,
                )
            }
            Spacer(Modifier.width(8.dp))
            Icon(
                imageVector = exportChevronRightIcon,
                contentDescription = "选择自定义范围",
                modifier = Modifier.size(24.dp),
                tint = CouiTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (customSelected) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 42.dp, top = 2.dp, bottom = 4.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(CouiTheme.colorScheme.accent.copy(alpha = if (CouiTheme.isDark) .16f else .09f))
                    .clickable(enabled = enabled, onClick = onCustomClick)
                    .padding(horizontal = 12.dp, vertical = 9.dp),
            ) {
                CouiText(
                    text = "查看或修改选区",
                    kind = CouiTextKind.ItemSummary,
                    color = CouiTheme.colorScheme.accent,
                    maxLines = 2,
                )
            }
        }
    }
}

// Verified against coui-17.0.1 classes.jar via local javap:
// CouiColorScheme.getCard/getOutlineVariant/getAccent/getSurface, CouiDialogDefaults.themeColors(dark).copy(...),
// CouiRadioButtonDefaults.colors(controlAccent, dark), Switch(checked, onCheckedChange, dark, enabled, onDragCheckedChange).

private val ExportWarningColor: Color
    @Composable get() = com.itos.coui.dialog.CouiDialogDefaults.colors(CouiTheme.isDark).destructive

internal fun formatExportRangeSpan(selection: ExportSelection): String {
    val span = (selection.end - selection.start).coerceAtLeast(0.0)
    val percent = if (selection.documentHeight != null && selection.documentHeight > 0.0) {
        (span / selection.documentHeight * 100.0).coerceIn(0.0, 100.0)
    } else null
    val cssText = String.format(java.util.Locale.CHINA, "%.0f CSS px", span)
    return if (percent != null) String.format(java.util.Locale.CHINA, "%s（约占 %.0f%%）", cssText, percent) else cssText
}

@Composable
private fun ExportScopeRow(
    label: String,
    summary: String,
    selected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 66.dp)
            .selectable(selected = selected, enabled = enabled, role = Role.RadioButton, onClick = onClick)
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(
            selected = selected,
            enabled = enabled,
            colors = CouiRadioButtonDefaults.colors(CouiTheme.colorScheme.controlAccent, CouiTheme.isDark),
        )
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            CouiText(
                text = label,
                kind = CouiTextKind.ItemTitle,
                color = if (enabled) CouiTheme.colorScheme.onSurface else CouiTheme.colorScheme.onSurface.copy(alpha = .38f),
            )
            CouiText(
                text = summary,
                kind = CouiTextKind.ItemSummary,
                color = CouiTheme.colorScheme.onSurfaceVariant,
                maxLines = 3,
            )
        }
    }
}

/** Standard / HD quality selector: HD selected by default with solid blue fill and white text. */
@Composable
internal fun ExportQualitySelector(
    quality: ExportQuality,
    enabled: Boolean,
    onQualityChange: (ExportQuality) -> Unit,
) {
    val dark = CouiTheme.isDark
    val palette = CouiTheme.colorScheme
    val fontScale = androidx.compose.ui.platform.LocalConfiguration.current.fontScale

    @Composable
    fun QualityPill(target: ExportQuality, label: String, modifier: Modifier) {
        val selected = quality == target
        val bg = if (selected) palette.accent else palette.onSurface.copy(alpha = .06f)
        val fg = if (selected) palette.onAccent else if (enabled) palette.onSurface else palette.onSurface.copy(alpha = .38f)
        Box(
            modifier = modifier
                .heightIn(min = 52.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(bg)
                .clickable(enabled = enabled, role = Role.RadioButton) { onQualityChange(target) }
                .padding(horizontal = 10.dp, vertical = 8.dp),
            contentAlignment = Alignment.Center,
        ) {
            CouiText(
                text = label,
                kind = CouiTextKind.ItemTitle,
                color = fg,
                textAlign = TextAlign.Center,
                maxLines = 2,
            )
        }
    }

    Column(Modifier.fillMaxWidth().selectableGroup()) {
        if (fontScale > 1.5f) {
            QualityPill(ExportQuality.STANDARD, "标准", Modifier.fillMaxWidth())
            Spacer(Modifier.height(8.dp))
            QualityPill(ExportQuality.HD, "高清", Modifier.fillMaxWidth())
        } else {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(palette.onSurface.copy(alpha = .045f))
                    .padding(4.dp),
            ) {
                QualityPill(ExportQuality.STANDARD, "标准", Modifier.weight(1f))
                Spacer(Modifier.width(6.dp))
                QualityPill(ExportQuality.HD, "高清", Modifier.weight(1f))
            }
        }
    }
}

@Composable
internal fun ExportLogoSwitchRow(
    showLogo: Boolean,
    enabled: Boolean,
    onShowLogoChange: (Boolean) -> Unit,
) {
    val dark = CouiTheme.isDark
    val palette = CouiTheme.colorScheme
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .toggleable(value = showLogo, enabled = enabled, role = Role.Switch, onValueChange = onShowLogoChange)
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CouiText(
            text = "显示拾信标志",
            kind = CouiTextKind.ItemTitle,
            color = if (enabled) palette.onSurface else palette.onSurface.copy(alpha = .38f),
            modifier = Modifier.weight(1f),
        )
        Spacer(Modifier.width(12.dp))
        Switch(
            checked = showLogo,
            onCheckedChange = null,
            dark = dark,
            enabled = enabled,
            onDragCheckedChange = if (enabled) onShowLogoChange else null,
        )
    }
}

@Composable
internal fun ExportSummaryBanner(summary: String) {
    val dark = CouiTheme.isDark
    val palette = CouiTheme.colorScheme
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(if (dark) palette.accent.copy(alpha = .15f) else Color(0xFFEAF4FF))
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = exportInfoIcon,
            contentDescription = null,
            modifier = Modifier.size(22.dp),
            tint = palette.accent,
        )
        Spacer(Modifier.width(10.dp))
        CouiText(
            text = summary,
            kind = CouiTextKind.ItemSummary,
            color = if (dark) palette.onSurface else Color(0xFF2B3A4A),
            maxLines = 4,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
internal fun ExportGenerateButton(
    text: String = "生成长图",
    enabled: Boolean,
    onClick: () -> Unit,
) {
    Button(
        modifier = Modifier.fillMaxWidth().heightIn(min = 54.dp),
        onClick = onClick,
        enabled = enabled,
        style = CouiButtonStyle.Primary,
    ) {
        Icon(
            imageVector = exportDownloadActionIcon,
            contentDescription = null,
            modifier = Modifier.size(23.dp),
            tint = CouiTheme.colorScheme.onAccent,
        )
        Spacer(Modifier.width(10.dp))
        BasicText(
            text = text,
            style = rememberCouiTextStyle(CouiTextKind.Button).copy(fontWeight = FontWeight.Bold),
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
