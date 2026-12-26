package app.shixin.mail

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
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
import androidx.compose.foundation.text.BasicText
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
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.itos.coui.button.Button
import com.itos.coui.button.CouiButtonStyle
import com.itos.coui.dialog.CouiDialogDefaults
import com.itos.coui.icon.Icon
import com.itos.coui.radiobutton.CouiRadioButtonDefaults
import com.itos.coui.radiobutton.RadioButton
import com.itos.coui.switch.Switch
import com.itos.coui.theme.CouiTheme

private fun compactStrokeIcon(name: String, path: String, width: Float = 1.8f): ImageVector =
    ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f)
        .addPath(
            pathData = PathParser().parsePathString(path).toNodes(),
            stroke = SolidColor(Color.Black),
            strokeLineWidth = width,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
        )
        .build()

private val compactImageIcon by lazy {
    compactStrokeIcon("CompactImage", "M5 4.5H19Q20.5 4.5 20.5 6V18Q20.5 19.5 19 19.5H5Q3.5 19.5 3.5 18V6Q3.5 4.5 5 4.5Z M8.5 9.2A1.3 1.3 0 1 0 8.5 6.6A1.3 1.3 0 1 0 8.5 9.2Z M4 17L9 11.5L13 15.5L16 12.5L20 17", 1.7f)
}
private val compactEmlIcon by lazy {
    compactStrokeIcon("CompactEml", "M13.5 3H7Q5 3 5 5V19Q5 21 7 21H17Q19 21 19 19V8.5L13.5 3Z M13.5 3V8.5H19 M9.8 12L8 13.8L9.8 15.6 M13.2 12L15 13.8L13.2 15.6", 1.6f)
}
private val compactCheckIcon by lazy { compactStrokeIcon("CompactCheck", "M7.5 12.4L10.6 15.4L16.8 9.2", 2.2f) }
private val compactChevronIcon by lazy { compactStrokeIcon("CompactChevron", "M9.5 5.5L16 12L9.5 18.5", 2f) }
private val compactCloseIcon by lazy { compactStrokeIcon("CompactClose", "M6.5 6.5L17.5 17.5 M17.5 6.5L6.5 17.5", 2f) }
private val compactDownloadIcon by lazy { compactStrokeIcon("CompactDownload", "M12 4V15 M7.5 10.5L12 15L16.5 10.5 M5 19.5H19", 2f) }
private val compactInfoIcon by lazy {
    compactStrokeIcon("CompactInfo", "M12 3A9 9 0 1 1 12 21A9 9 0 1 1 12 3Z M12 11V16.5 M12 7.4V7.6", 1.9f)
}

internal fun compactExportTextStyle(
    color: Color,
    fontSize: Int,
    lineHeight: Int,
    weight: FontWeight = FontWeight.Normal,
    textAlign: TextAlign? = null,
): TextStyle = TextStyle(
    color = color,
    fontSize = fontSize.sp,
    lineHeight = lineHeight.sp,
    fontWeight = weight,
    textAlign = textAlign ?: TextAlign.Unspecified,
    platformStyle = PlatformTextStyle(includeFontPadding = false),
    lineHeightStyle = LineHeightStyle(
        alignment = LineHeightStyle.Alignment.Center,
        trim = LineHeightStyle.Trim.None,
    ),
)

internal fun exportCompactCustomHeaderHeightDp(): Int = 50
internal fun exportCompactCloseTouchDp(): Int = 38
internal fun exportCompactMethodCardHeightDp(): Int = 46
internal fun exportCompactQualityHeightDp(): Int = 30

@Composable
internal fun ExportCompactHeader(
    title: String,
    subtitle: String?,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val palette = CouiTheme.colorScheme
    val source = remember { MutableInteractionSource() }
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = exportCompactCustomHeaderHeightDp().dp)
            .padding(start = 14.dp, end = 8.dp, top = 1.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            BasicText(
                text = title,
                style = compactExportTextStyle(palette.onSurface, 20, 25, FontWeight.Bold),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (subtitle != null) {
                Spacer(Modifier.height(2.dp))
                BasicText(
                    text = subtitle,
                    style = compactExportTextStyle(palette.onSurfaceVariant, 11, 14),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Spacer(Modifier.width(8.dp))
        Box(
            modifier = Modifier
                .size(exportCompactCloseTouchDp().dp)
                .clip(CircleShape)
                .clickable(
                    enabled = enabled,
                    interactionSource = source,
                    indication = null,
                    role = Role.Button,
                    onClick = onClose,
                )
                .semantics { contentDescription = "关闭导出面板" },
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = compactCloseIcon,
                contentDescription = null,
                modifier = Modifier.size(20.dp),
                tint = if (enabled) palette.onSurfaceVariant else palette.onSurfaceVariant.copy(alpha = .38f),
            )
        }
    }
}

@Composable
internal fun ExportCompactMethodCards(
    method: ExportMethod,
    enabled: Boolean,
    onMethodChange: (ExportMethod) -> Unit,
    modifier: Modifier = Modifier,
) {
    val dark = CouiTheme.isDark
    val palette = CouiTheme.colorScheme

    @Composable
    fun Card(
        target: ExportMethod,
        title: String,
        summary: String,
        icon: ImageVector,
    ) {
        val selected = method == target
        val shape = RoundedCornerShape(12.dp)
        val source = remember { MutableInteractionSource() }
        val bg = when {
            selected -> if (dark) palette.accent.copy(alpha = .15f) else Color(0xFFEAF4FF)
            !enabled -> palette.onSurface.copy(alpha = .03f)
            else -> palette.card
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = exportCompactMethodCardHeightDp().dp)
                .clip(shape)
                .background(bg)
                .border(
                    width = 1.dp,
                    color = if (selected) palette.accent
                    else palette.outlineVariant.copy(alpha = if (dark) .85f else .65f),
                    shape = shape,
                )
                .selectable(
                    selected = selected,
                    enabled = enabled,
                    role = Role.RadioButton,
                    interactionSource = source,
                    indication = null,
                    onClick = { if (enabled) onMethodChange(target) },
                )
                .semantics {
                    stateDescription = when {
                        target == ExportMethod.EML && selected -> "已选择原始邮件，仅显示信息，点击保存后下载"
                        target == ExportMethod.EML -> "选择原始邮件，仅显示邮件信息，不会立即下载"
                        selected -> "已选择长图导出"
                        else -> "选择长图导出"
                    }
                }
                .padding(horizontal = 10.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(32.dp)
                    .clip(RoundedCornerShape(9.dp))
                    .background(
                        if (selected) palette.accent.copy(alpha = if (dark) .24f else .13f)
                        else palette.onSurface.copy(alpha = .05f)
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    modifier = Modifier.size(20.dp),
                    tint = if (selected) palette.accent else palette.onSurfaceVariant,
                )
            }
            Spacer(Modifier.width(10.dp))
            Box(Modifier.width(1.dp).height(26.dp).background(palette.outlineVariant))
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                BasicText(
                    text = title,
                    style = compactExportTextStyle(
                        if (enabled) palette.onSurface else palette.onSurface.copy(alpha = .38f),
                        14,
                        18,
                        FontWeight.SemiBold,
                    ),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(2.dp))
                BasicText(
                    text = summary,
                    style = compactExportTextStyle(palette.onSurfaceVariant, 11, 14),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.width(6.dp))
            if (selected) {
                Box(
                    modifier = Modifier.size(20.dp).clip(CircleShape).background(palette.accent),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = compactCheckIcon,
                        contentDescription = null,
                        modifier = Modifier.size(14.dp),
                        tint = palette.onAccent,
                    )
                }
            } else {
                Box(
                    modifier = Modifier.size(20.dp).border(
                        1.5.dp,
                        palette.onSurfaceVariant.copy(alpha = if (enabled) .32f else .15f),
                        CircleShape,
                    )
                )
            }
        }
    }

    Column(
        modifier = modifier.fillMaxWidth().padding(horizontal = 14.dp).selectableGroup(),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Card(
            target = ExportMethod.IMAGE,
            title = "长图导出",
            summary = "生成高清 PNG，方便保存和分享",
            icon = compactImageIcon,
        )
        Card(
            target = ExportMethod.EML,
            title = "原始邮件",
            summary = "完整 EML 原件 · 先查看信息，确认后再保存",
            icon = compactEmlIcon,
        )
    }
}

@Composable
internal fun ExportCompactSectionLabel(text: String, modifier: Modifier = Modifier) {
    BasicText(
        text = text,
        style = compactExportTextStyle(CouiTheme.colorScheme.onSurface, 12, 16, FontWeight.Bold),
        modifier = modifier.fillMaxWidth().padding(bottom = 5.dp),
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
    )
}

@Composable
internal fun ExportCompactContentSelector(
    content: ExportContent,
    translationAvailable: Boolean,
    checkingTranslation: Boolean,
    enabled: Boolean,
    onSelect: (ExportContent) -> Unit,
) {
    val palette = CouiTheme.colorScheme
    val dark = CouiTheme.isDark
    val config = LocalConfiguration.current
    val stacked = config.fontScale > 1.25f || config.screenWidthDp < 350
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
        val shape = RoundedCornerShape(9.dp)
        val bg = when {
            selected -> if (dark) palette.accent.copy(alpha = .2f) else Color(0xFFEAF4FF)
            else -> palette.onSurface.copy(alpha = if (!enabled || !itemEnabled) .035f else .055f)
        }
        val fg = when {
            !enabled || !itemEnabled -> palette.onSurfaceVariant.copy(alpha = .45f)
            selected -> palette.accent
            else -> palette.onSurface
        }
        val source = remember { MutableInteractionSource() }
        Box(
            modifier = modifier
                .heightIn(min = 34.dp)
                .clip(shape)
                .background(bg)
                .then(if (selected && itemEnabled) Modifier.border(1.dp, palette.accent, shape) else Modifier)
                .selectable(
                    selected = selected,
                    enabled = clickableNow,
                    role = Role.RadioButton,
                    interactionSource = source,
                    indication = null,
                    onClick = { if (clickableNow) onSelect(target) },
                )
                .padding(horizontal = 6.dp, vertical = 6.dp),
            contentAlignment = Alignment.Center,
        ) {
            BasicText(
                text = label,
                style = compactExportTextStyle(
                    fg,
                    if (label.length > 4) 11 else 13,
                    if (label.length > 4) 15 else 17,
                    if (selected) FontWeight.Bold else FontWeight.Medium,
                    textAlign = TextAlign.Center,
                ),
                maxLines = if (stacked) 1 else 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }

    Column(
        modifier = Modifier.fillMaxWidth().selectableGroup(),
        verticalArrangement = if (stacked) Arrangement.spacedBy(6.dp) else Arrangement.spacedBy(0.dp),
    ) {
        if (stacked) {
            items.forEach { Pill(it, Modifier.fillMaxWidth()) }
        } else {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                items.forEachIndexed { idx, item ->
                    val weight = if (item.first == ExportContent.BILINGUAL) 1.6f else 1f
                    Pill(item, Modifier.weight(weight))
                    if (idx != items.lastIndex) Spacer(Modifier.width(7.dp))
                }
            }
        }
    }
}

@Composable
internal fun ExportCompactScopeOptions(
    config: ExportConfig,
    selectionValid: Boolean,
    selectionNotice: String?,
    enabled: Boolean,
    customEnabled: Boolean,
    onFixedScope: (ExportScope) -> Unit,
    onCustomClick: () -> Unit,
) {
    val palette = CouiTheme.colorScheme
    val warningColor = CouiDialogDefaults.colors(CouiTheme.isDark).destructive

    @Composable
    fun RowScope.RadioLabel(text: String, summary: String, active: Boolean, itemEnabled: Boolean, warning: Boolean = false) {
        Column(Modifier.weight(1f)) {
            BasicText(
                text = text,
                style = compactExportTextStyle(
                    if (!itemEnabled) palette.onSurface.copy(alpha = .38f) else palette.onSurface,
                    13,
                    17,
                    if (active) FontWeight.SemiBold else FontWeight.Medium,
                ),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            BasicText(
                text = summary,
                style = compactExportTextStyle(
                    if (warning) warningColor else palette.onSurfaceVariant,
                    11,
                    14,
                ),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }

    Column(Modifier.fillMaxWidth().selectableGroup()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .selectable(
                    selected = config.scope == ExportScope.FULL,
                    enabled = enabled,
                    role = Role.RadioButton,
                    onClick = { onFixedScope(ExportScope.FULL) },
                )
                .heightIn(min = 36.dp)
                .padding(vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RadioButton(
                selected = config.scope == ExportScope.FULL,
                enabled = enabled,
                colors = CouiRadioButtonDefaults.colors(palette.controlAccent, CouiTheme.isDark),
            )
            Spacer(Modifier.width(10.dp))
            RadioLabel("完整邮件（默认）", "包含邮件标题、发件人和正文", config.scope == ExportScope.FULL, enabled)
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .selectable(
                    selected = config.scope == ExportScope.BODY,
                    enabled = enabled,
                    role = Role.RadioButton,
                    onClick = { onFixedScope(ExportScope.BODY) },
                )
                .heightIn(min = 36.dp)
                .padding(vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RadioButton(
                selected = config.scope == ExportScope.BODY,
                enabled = enabled,
                colors = CouiRadioButtonDefaults.colors(palette.controlAccent, CouiTheme.isDark),
            )
            Spacer(Modifier.width(10.dp))
            RadioLabel("仅邮件正文", "不包含邮件头部信息", config.scope == ExportScope.BODY, enabled)
        }
        val customSelected = config.scope == ExportScope.CUSTOM && selectionValid
        val customRowEnabled = enabled && customEnabled
        val summary = when {
            !customEnabled -> "正文加载后可选择（不影响原始邮件）"
            customSelected && config.selection != null ->
                "已选：${formatExportRangeSpan(config.selection!!)} · 点击修改"
            config.scope == ExportScope.CUSTOM && config.selection != null && !selectionValid ->
                "原选区已失效，请重新选择范围"
            selectionNotice != null -> selectionNotice
            else -> "通过拖动选择导出内容范围"
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .selectable(
                    selected = customSelected,
                    enabled = customRowEnabled,
                    role = Role.RadioButton,
                    onClick = { if (customRowEnabled) onCustomClick() },
                )
                .heightIn(min = 36.dp)
                .padding(vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RadioButton(
                selected = customSelected,
                enabled = customRowEnabled,
                colors = CouiRadioButtonDefaults.colors(palette.controlAccent, CouiTheme.isDark),
            )
            Spacer(Modifier.width(10.dp))
            RadioLabel(
                "自定义截取范围",
                summary,
                customSelected,
                customRowEnabled,
                warning = selectionNotice != null && !customSelected,
            )
            Spacer(Modifier.width(4.dp))
            Icon(
                imageVector = compactChevronIcon,
                contentDescription = "选择自定义范围",
                modifier = Modifier.size(18.dp),
                tint = if (customRowEnabled) palette.onSurfaceVariant else palette.onSurfaceVariant.copy(alpha = .35f),
            )
        }
    }
}

@Composable
internal fun ExportCompactQualitySelector(
    quality: ExportQuality,
    enabled: Boolean,
    onQualityChange: (ExportQuality) -> Unit,
) {
    val dark = CouiTheme.isDark
    val palette = CouiTheme.colorScheme
    val fontScale = LocalConfiguration.current.fontScale

    @Composable
    fun Pill(target: ExportQuality, label: String, modifier: Modifier) {
        val selected = quality == target
        val fg = when {
            selected -> Color.White
            !enabled -> palette.onSurface.copy(alpha = .38f)
            else -> palette.onSurface
        }
        Box(
            modifier = modifier
                .heightIn(min = exportCompactQualityHeightDp().dp)
                .clip(RoundedCornerShape(8.dp))
                .background(if (selected) palette.accent else Color.Transparent)
                .clickable(enabled = enabled, role = Role.RadioButton) { onQualityChange(target) }
                .padding(horizontal = 8.dp, vertical = 5.dp),
            contentAlignment = Alignment.Center,
        ) {
            BasicText(
                text = label,
                style = compactExportTextStyle(fg, 12, 16, FontWeight.SemiBold, textAlign = TextAlign.Center),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }

    Column(Modifier.fillMaxWidth().selectableGroup()) {
        if (fontScale > 1.5f) {
            Pill(ExportQuality.STANDARD, "标准", Modifier.fillMaxWidth())
            Spacer(Modifier.height(6.dp))
            Pill(ExportQuality.HD, "高清", Modifier.fillMaxWidth())
        } else {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(palette.onSurface.copy(alpha = if (dark) .08f else .05f))
                    .padding(2.dp),
            ) {
                Pill(ExportQuality.STANDARD, "标准", Modifier.weight(1f))
                Spacer(Modifier.width(4.dp))
                Pill(ExportQuality.HD, "高清", Modifier.weight(1f))
            }
        }
    }
}

@Composable
internal fun ExportCompactLogoSwitchRow(
    showLogo: Boolean,
    enabled: Boolean,
    onShowLogoChange: (Boolean) -> Unit,
) {
    val palette = CouiTheme.colorScheme
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .toggleable(value = showLogo, enabled = enabled, role = Role.Switch, onValueChange = onShowLogoChange),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BasicText(
            text = "显示拾信标志",
            style = compactExportTextStyle(
                if (enabled) palette.onSurface else palette.onSurface.copy(alpha = .38f),
                13,
                17,
                FontWeight.Medium,
            ),
            modifier = Modifier.weight(1f),
        )
        Spacer(Modifier.width(8.dp))
        Switch(
            checked = showLogo,
            onCheckedChange = null,
            dark = CouiTheme.isDark,
            enabled = enabled,
            onDragCheckedChange = if (enabled) onShowLogoChange else null,
        )
    }
}

@Composable
internal fun ExportCompactSummaryBanner(summary: String) {
    val dark = CouiTheme.isDark
    val palette = CouiTheme.colorScheme
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(9.dp))
            .background(if (dark) palette.accent.copy(alpha = .15f) else Color(0xFFEAF4FF))
            .padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = compactInfoIcon,
            contentDescription = null,
            modifier = Modifier.size(15.dp),
            tint = palette.accent,
        )
        Spacer(Modifier.width(7.dp))
        BasicText(
            text = summary,
            style = compactExportTextStyle(
                if (dark) palette.onSurface else Color(0xFF2B3A4A),
                11,
                15,
            ),
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
internal fun ExportCompactPrimaryButton(
    text: String,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = compactDownloadIcon,
    style: CouiButtonStyle = CouiButtonStyle.Primary,
) {
    val palette = CouiTheme.colorScheme
    val fg = when {
        style != CouiButtonStyle.Primary -> if (enabled) palette.onSurface else palette.onSurface.copy(alpha = .42f)
        enabled -> Color.White
        else -> palette.onSurface.copy(alpha = .48f)
    }
    Button(
        modifier = modifier.fillMaxWidth().heightIn(min = 44.dp),
        onClick = onClick,
        enabled = enabled,
        style = style,
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
    ) {
        if (icon != null) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                modifier = Modifier.size(19.dp),
                tint = fg,
            )
            Spacer(Modifier.width(8.dp))
        }
        BasicText(
            text = text,
            style = compactExportTextStyle(
                fg,
                14,
                18,
                FontWeight.Bold,
                textAlign = TextAlign.Center,
            ),
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * Pulls a pinned BottomSheet footer down by [pull] dp (0 = no-op) without growing the sheet.
 *
 * COUI's BottomSheet already reserves the navigation-bar inset below its content; the footer is
 * placed inside that reserved strip by reporting a height reduced by the pull and placing the
 * real (unchanged) footer content at y = pull. The freed height goes to the scrollable sibling
 * above (weight(1f, fill = true)), so no content is clipped, the reported height still fits the
 * sheet, and hit testing follows the shifted content (layout placement, not graphicsLayer).
 */
internal fun Modifier.exportFooterPull(pull: Dp): Modifier =
    if (pull <= 0.dp) this else layout { measurable, constraints ->
        val pullPx = pull.roundToPx()
        val placeable = measurable.measure(constraints)
        val reported = (placeable.height - pullPx).coerceAtLeast(0)
        layout(placeable.width, reported) { placeable.place(0, pullPx) }
    }
