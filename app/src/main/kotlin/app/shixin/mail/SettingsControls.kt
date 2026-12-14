package app.shixin.mail

import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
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

@Composable internal fun PageLimit(limit: Int, enabled: Boolean, commit: (Int) -> Unit) {
    val title = "每个账户每页收取"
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
    Box(Modifier.fillMaxWidth()) {
        Item(modifier = Modifier.couiMenuAnchor(anchor)
            .couiButtonFeedback(CouiTheme.isDark, source, true, list = true, hoverLocked = expanded)
            .clickable(source, null, true, role = Role.Button) { anchor.open { expanded = true } },
            trailing = {
                Text(text = options[selection], kind = CouiTextKind.ItemValue, color = palette.summary,
                    modifier = Modifier.widthIn(max = 162.dp).padding(start = 16.dp), maxLines = 2,
                    overflow = TextOverflow.Ellipsis)
                PreferenceArrow(popup = true)
            }) { Text(text = "远程图片", kind = CouiTextKind.ItemTitle, color = palette.title) }
        Menu(expanded = expanded, anchor = anchor, onDismissRequest = { expanded = false },
            items = remember(selection) { options.mapIndexed { i, label ->
                CouiMenuItem(i, label, selected = i == selection)
            } },
            onItemClick = { item -> expanded = false; change(item.value) })
    }
}

@Composable internal fun RoundBack(back: () -> Unit) {
    if (android.os.Build.VERSION.SDK_INT >= 34) {
        TopAppBarButton(onClick = back) {
            Icon(Modifier.size(24.dp), imageVector = backIcon, contentDescription = "返回")
        }
    } else {
        val source = remember { MutableInteractionSource() }
        Box(Modifier.size(48.dp).couiButtonFeedback(CouiTheme.isDark, source, true)
            .clickable(source, null, role = Role.Button, onClick = back), contentAlignment = Alignment.Center) {
            Icon(Modifier.size(24.dp), imageVector = backIcon, contentDescription = "返回")
        }
    }
}
