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
            .size(38.dp)
            .clip(CircleShape)
            .clickable(enabled = enabled, interactionSource = source, indication = null, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = "关闭导出面板" },
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = exportCloseIcon,
            contentDescription = null,
            modifier = Modifier.size(20.dp),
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
    ExportCompactMethodCards(method = method, enabled = enabled, onMethodChange = onMethodChange)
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
internal fun ExportSectionLabel(text: String, modifier: Modifier = Modifier) {
    ExportCompactSectionLabel(text = text, modifier = modifier)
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
    ExportCompactContentSelector(
        content = content,
        translationAvailable = translationAvailable,
        checkingTranslation = checkingTranslation,
        enabled = enabled,
        onSelect = onSelect,
    )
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
    ExportCompactScopeOptions(
        config = config,
        selectionValid = selectionValid,
        selectionNotice = selectionNotice,
        enabled = enabled,
        customEnabled = customEnabled,
        onFixedScope = onFixedScope,
        onCustomClick = onCustomClick,
    )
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
    ExportCompactQualitySelector(quality = quality, enabled = enabled, onQualityChange = onQualityChange)
}

@Composable
internal fun ExportLogoSwitchRow(
    showLogo: Boolean,
    enabled: Boolean,
    onShowLogoChange: (Boolean) -> Unit,
) {
    ExportCompactLogoSwitchRow(showLogo = showLogo, enabled = enabled, onShowLogoChange = onShowLogoChange)
}

@Composable
internal fun ExportSummaryBanner(summary: String) {
    ExportCompactSummaryBanner(summary = summary)
}

@Composable
internal fun ExportGenerateButton(
    text: String = "生成长图",
    enabled: Boolean,
    onClick: () -> Unit,
) {
    ExportCompactPrimaryButton(text = text, enabled = enabled, onClick = onClick)
}
