package app.shixin.mail

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.MeasurePolicy
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.itos.coui.effect.couiButtonFeedback
import com.itos.coui.icon.Icon
import com.itos.coui.input.CouiHapticFeedback
import com.itos.coui.input.performCouiHapticFeedback
import com.itos.coui.layout.*
import com.itos.coui.menu.*
import com.itos.coui.slider.Slider
import com.itos.coui.switch.Switch
import com.itos.coui.text.CouiTextKind
import com.itos.coui.text.Text
import com.itos.coui.theme.CouiTheme
import com.itos.coui.topappbar.TopAppBarButton
import kotlin.math.roundToInt

// COUI 17.0.1 DemoPreferenceRows: one switch semantics node and one press source.
@Composable internal fun Setting(title: String, value: Boolean, description: String? = null, change: (Boolean) -> Unit) {
    val source = remember { MutableInteractionSource() }
    val view = LocalView.current
    val dark = CouiTheme.isDark
    val palette = CouiPageDefaults.themeColors(dark)
    Item(
        modifier = Modifier.couiButtonFeedback(dark, source, true, list = true)
            .toggleable(value, source, null, true, Role.Switch) { target ->
                view.performCouiHapticFeedback(CouiHapticFeedback.Switch, true)
                change(target)
            },
        summary = description?.let { hint -> @Composable {
            Text(text = hint, kind = CouiTextKind.ItemSummary, color = palette.summary)
        } },
        trailing = {
            Switch(Modifier.padding(start = 16.dp), value, null, dark,
                interactionSource = source, onDragCheckedChange = change)
        }
    ) { Text(text = title, kind = CouiTextKind.ItemTitle, color = palette.title) }
}

internal enum class BodySize(val label: String, val sp: Int) {
    SMALL("较小", 15), STANDARD("标准", 17), LARGE("较大", 20);

    companion object {
        fun fromSp(value: Int) = entries.firstOrNull { it.sp == value } ?: STANDARD
    }
}

internal const val BODY_SAMPLE = "见字如面，展信安好。\nHope this email finds you well."

// Account for wrapping at the actual width and system font scale. Only place the active text.
internal fun previewMeasurePolicy(current: BodySize) = MeasurePolicy { texts, constraints ->
    val samples = texts.map { it.measure(constraints) }
    val height = samples.maxOf { it.height }
    val active = samples[current.ordinal]
    layout(samples.maxOf { it.width }, height) {
        active.placeRelative(0, (height - active.height) / 2)
    }
}

@Composable internal fun PageLimit(limit: Int, enabled: Boolean, commit: (Int) -> Unit) {
    val title = "每个账户单次收取数量"
    var position by remember(limit) { mutableFloatStateOf(limit.toFloat()) }
    val palette = CouiPageDefaults.themeColors()
    Column(Modifier.fillMaxWidth()) {
        Item(enabled = enabled, trailing = {
            Text(text = "${position.roundToInt()} 封", kind = CouiTextKind.ItemValue,
                color = if (enabled) palette.summary else palette.disabled)
        }) {
            Text(text = title, kind = CouiTextKind.ItemTitle,
                color = if (enabled) palette.title else palette.disabled)
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Slider(modifier = Modifier.weight(1f).semantics { contentDescription = title },
                value = position, valueRange = 1f..100f, steps = 98, showTickMarks = false,
                enabled = enabled, onValueChange = { position = it },
                onValueChangeFinished = { commit(position.roundToInt().coerceIn(1, 100)) })
        }
    }
}

// The icon module is optional. Keep small local vectors when building offline.
private fun outline(name: String, path: String, width: Float = 24f, stroke: Float = 1.55f) =
    ImageVector.Builder(name, width.dp, 24.dp, width, 24f).addPath(
        pathData = PathParser().parsePathString(path).toNodes(), stroke = SolidColor(Color.Black),
        strokeLineWidth = stroke, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round
    ).build()
private val backIcon = outline("back", "M22 12H2 M10 4L2 12L10 20")
internal val detailChevron = outline("details", "M5 9L12 16L19 9", stroke = 2.4f)

@Composable internal fun ReaderDetailsToggle(expanded: Boolean, onClick: () -> Unit) {
    val accent = colors.accentOnSurface
    val source = remember { MutableInteractionSource() }
    Box(Modifier.padding(start = 6.dp).heightIn(min = 48.dp)
        .clickable(source, null, true, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center) {
        Row(Modifier.background(accent.copy(alpha = .09f), androidx.compose.foundation.shape.RoundedCornerShape(50))
            .couiButtonFeedback(CouiTheme.isDark, source, true, list = true)
            .padding(horizontal = 11.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
            T(if (expanded) "收起" else "详情", 13, true, accent)
            Icon(imageVector = detailChevron, contentDescription = null, tint = accent,
                modifier = Modifier.size(14.dp).graphicsLayer { rotationZ = if (expanded) 180f else 0f })
        }
    }
}

@Composable internal fun ReaderAddresses(
    from: String,
    account: String,
    senderContact: MailContact? = null,
    accountContact: MailContact? = null,
    onContact: ((MailContact) -> Unit)? = null
) {
    // Keep the original From header here; aliases belong to the mail list and reader title.
    val sender = remember(from) { oneLine(from).ifBlank { "未知发件人" } }
    val rows = listOf(
        Triple("发件人", sender, senderContact),
        Triple("收件账户", account, accountContact)
    )
    Column(Modifier.fillMaxWidth().background(colors.card, androidx.compose.foundation.shape.RoundedCornerShape(16.dp))
        .padding(horizontal = 14.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        for ((label, value, contact) in rows) {
            val open = contact != null && onContact != null
            Row(
                Modifier.fillMaxWidth().then(
                    if (open) Modifier.clickable(role = Role.Button) { onContact?.invoke(contact!!) } else Modifier
                ),
                verticalAlignment = Alignment.Top
            ) {
                T(label, 13, c = colors.onSurfaceVariant, m = Modifier.widthIn(min = 72.dp), lines = 2)
                androidx.compose.foundation.text.selection.SelectionContainer(Modifier.weight(1f)) {
                    T(value, 13, c = if (open) colors.accentOnSurface else colors.onSurface, lines = Int.MAX_VALUE)
                }
            }
        }
    }
}

private val nextIcon = outline("next", "M5 6L11 12L5 18", 12f)
private val popupIcon = outline("options", "M3 10L7.5 5.5L12 10 M3 14L7.5 18.5L12 14", 14f, 1.3f)

@Composable internal fun PreferenceArrow(popup: Boolean = false) {
    Icon(modifier = Modifier.padding(start = 4.dp).size(if (popup) 14.dp else 12.dp, 24.dp),
        imageVector = if (popup) popupIcon else nextIcon, contentDescription = null,
        tint = if (CouiTheme.isDark) Color(0x4DFFFFFF) else Color(0x42000000))
}

@Composable internal fun ImagePreference(mode: Int, change: (Int) -> Unit) {
    val options = remember { listOf("每封手动加载", "仅 WLAN 自动加载", "始终自动加载", "不加载") }
    val selection = mode.takeIf { it in options.indices } ?: 2
    val anchor = rememberCouiMenuAnchor()
    val source = remember { MutableInteractionSource() }
    val palette = CouiPageDefaults.themeColors()
    var expanded by remember { mutableStateOf(false) }
    val pressed by source.collectIsPressedAsState()
    val active = pressed || expanded
    val buttonShape = RoundedCornerShape(18.dp)
    Box(Modifier.fillMaxWidth()) {
        Item(modifier = Modifier.fillMaxWidth(),
            trailing = {
                Row(Modifier.couiMenuAnchor(anchor)
                        .clip(buttonShape)
                        .background(if (active) colors.accentOnSurface.copy(alpha = .12f) else Color.Transparent, buttonShape)
                        .clickable(source, null, true, role = Role.Button) { anchor.open { expanded = true } }
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
                    Text(text = options[selection], kind = CouiTextKind.ItemValue, color = colors.accentOnSurface,
                        modifier = Modifier.widthIn(max = 154.dp), maxLines = 2,
                        overflow = TextOverflow.Ellipsis)
                    PreferenceArrow(popup = true)
                }
            }) { Text(text = "加载远程图片", kind = CouiTextKind.ItemTitle, color = palette.title, maxLines = 2) }
        val baseStyle = CouiMenuDefaults.style(CouiTheme.isDark)
        val menuStyle = baseStyle.copy(itemTextStyle = baseStyle.itemTextStyle.copy(color = colors.accentOnSurface))
        Menu(expanded = expanded, anchor = anchor, style = menuStyle, onDismissRequest = { expanded = false },
            items = remember(selection) { options.mapIndexed { i, label ->
                CouiMenuItem(i, label, selected = i == selection)
            } },
            onItemClick = { item -> expanded = false; change(item.value) })
    }
}

// Dialogs and other standalone surfaces have no COUI top bar backdrop source, so
// they reuse the original Box branch instead of TopAppBarButton on API 34+.
@Composable internal fun StandaloneRoundBack(back: () -> Unit) {
    val source = remember { MutableInteractionSource() }
    Box(Modifier.size(48.dp).couiButtonFeedback(CouiTheme.isDark, source, true)
        .clickable(source, null, role = Role.Button, onClick = back), contentAlignment = Alignment.Center) {
        Icon(Modifier.size(24.dp), imageVector = backIcon, contentDescription = "返回")
    }
}

@Composable internal fun RoundBack(back: () -> Unit) {
    if (android.os.Build.VERSION.SDK_INT >= 34) {
        TopAppBarButton(onClick = back) {
            Icon(Modifier.size(24.dp), imageVector = backIcon, contentDescription = "返回")
        }
    } else {
        StandaloneRoundBack(back)
    }
}
