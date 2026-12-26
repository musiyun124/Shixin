package app.shixin.mail

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.itos.coui.button.Button
import com.itos.coui.button.CouiButtonStyle
import com.itos.coui.dialog.CouiDialogAction
import com.itos.coui.dialog.CouiDialogActionStyle
import com.itos.coui.dialog.CouiDialogDefaults
import com.itos.coui.dialog.CouiSingleChoiceItem
import com.itos.coui.dialog.Dialog
import com.itos.coui.dialog.SingleChoiceDialog
import com.itos.coui.icon.Icon
import com.itos.coui.theme.CouiTheme
import com.itos.coui.layout.Item
import com.itos.coui.segmentbutton.SegmentedControl
import com.itos.coui.text.CouiTextKind
import com.itos.coui.text.Text
import com.itos.coui.textfield.CouiTextFieldDefaults
import com.itos.coui.textfield.UnderlinedTextField
import kotlin.math.roundToInt

// Keep business state and side effects with the caller. New screens share COUI controls.
@Composable internal fun Action(
    label: String, enabled: Boolean = true, primary: Boolean = false,
    modifier: Modifier = Modifier, click: () -> Unit
) {
    Button(modifier = modifier, onClick = click, enabled = enabled,
        style = if (primary) CouiButtonStyle.Primary else CouiButtonStyle.Secondary) {
        Text(text = label, kind = CouiTextKind.Button)
    }
}

// Titled fields own their horizontal inset. Only controls outside the fields need a gutter.
@Composable internal fun MailForm(
    title: String? = null, footer: String? = null, content: @Composable ColumnScope.() -> Unit
) {
    com.itos.coui.layout.Group(title = title, footer = footer) {
        Column(Modifier.fillMaxWidth().padding(top = 2.dp, bottom = 8.dp), content = content)
    }
}

@Composable internal fun FormActions(content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxWidth().padding(horizontal = com.itos.coui.layout.CouiPageDefaults.rowPadding)
        .padding(top = 12.dp, bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp), content = content)
}

@Composable internal fun Field(
    label: String, value: String, enabled: Boolean = true, multiline: Boolean = false,
    password: Boolean = false, limit: Int = 4096, keyboard: KeyboardType = KeyboardType.Text,
    change: (String) -> Unit
) {
    UnderlinedTextField(title=label,placeholder="",
        modifier = Modifier.fillMaxWidth().semantics { contentDescription = label },
        value = value,
        onValueChange = { next -> if (next.length <= limit || next.length < value.length) change(next) },
        enabled = enabled,
        minLines = if (multiline) 5 else 1, maxLines = if (multiline) 16 else 1,
        keyboardOptions = KeyboardOptions(
            keyboardType = if (password) KeyboardType.Password else keyboard,
            autoCorrectEnabled = false
        ),
        visualTransformation = if (password) PasswordVisualTransformation() else VisualTransformation.None
    )
}

// Compose rows: compact grey label sharing the input line, like the reference compose layout.
// The underline is drawn across the whole row (label + input + trailing slot) instead of
// only under the text column, and the built-in indicator is hidden to avoid a double line.
@Composable
internal fun ComposeFieldRow(
    label: String,
    value: String,
    enabled: Boolean = true,
    fieldModifier: Modifier = Modifier,
    multiline: Boolean = false,
    compact: Boolean = false,
    limit: Int = 4096,
    keyboard: KeyboardType = KeyboardType.Text,
    visualTransformation: VisualTransformation = VisualTransformation.None,
    trailing: (@Composable () -> Unit)? = null,
    change: (String) -> Unit
) {
    var focused by remember { mutableStateOf(false) }
    val focusFraction by animateFloatAsState(
        targetValue = if (focused && enabled) 1f else 0f,
        animationSpec = tween(durationMillis = 250),
        label = "composeFieldFocus"
    )
    val base = CouiTextFieldDefaults.underlinedColors()
    val hiddenIndicator = base.copy(
        indicator = Color.Transparent,
        focusedIndicator = Color.Transparent
    )
    val idleLine = colors.outlineVariant
    val activeLine = colors.accent
    val labelText: (@Composable () -> Unit)? = if (multiline) null else {
        { T(label, if (compact) 15 else 16, false, colors.onSurfaceVariant, lines = 1) }
    }
    val lineModifier = if (multiline) Modifier else Modifier.drawBehind {
        val normal = 0.33.dp.toPx().roundToInt().coerceAtLeast(1).toFloat()
        val active = 1.dp.toPx().roundToInt().coerceAtLeast(1).toFloat()
        val thickness = normal + (active - normal) * focusFraction
        val inset = (if (compact) 12.dp else 16.dp).toPx()
        drawRect(
            color = lerp(idleLine, activeLine, focusFraction),
            topLeft = Offset(inset, size.height - thickness),
            size = Size((size.width - inset * 2f).coerceAtLeast(0f), thickness)
        )
    }
    Box(Modifier.fillMaxWidth().then(lineModifier)) {
        UnderlinedTextField(
            value = value,
            onValueChange = { next ->
                if (next.length <= limit || next.length < value.length) change(next)
            },
            modifier = fieldModifier.fillMaxWidth()
                .onFocusChanged { focused = it.hasFocus }
                .semantics { contentDescription = label },
            enabled = enabled,
            minLines = if (multiline) 5 else 1,
            maxLines = if (multiline) 16 else 1,
            keyboardOptions = KeyboardOptions(
                keyboardType = keyboard,
                autoCorrectEnabled = false
            ),
            visualTransformation = visualTransformation,
            title = null,
            placeholder = if (multiline) label else "",
            leading = labelText,
            trailing = trailing,
            colors = hiddenIndicator
        )
    }
}

@Composable internal fun Confirm(
    title: String, description: String, button: String, close: () -> Unit, accept: () -> Unit
) {
    Dialog(onDismissRequest = close, title = title, message = description,
        material = CouiDialogDefaults.material(CouiTheme.isDark),
        confirmAction = CouiDialogAction(button, accept, style = CouiButtonStyle.Primary),
        dismissAction = CouiDialogAction("取消", close))
}

@Composable internal fun MailChoices(
    visible: Boolean, title: String, labels: List<String>, selected: Int?,
    close: () -> Unit, choose: (Int) -> Unit
) {
    if (labels.isEmpty()) return
    SingleChoiceDialog(
        visible = visible, title = title,
        material = CouiDialogDefaults.material(CouiTheme.isDark),
        items = labels.mapIndexed { i, label -> CouiSingleChoiceItem(i, label.ifBlank { "选项 ${i + 1}" }) },
        selectedValue = selected?.takeIf { it in labels.indices },
        onItemSelected = { index -> if (visible && index in labels.indices) { close(); choose(index) } },
        onDismissRequest = close,
        actionRows = listOf(listOf(CouiDialogAction("取消", close)))
    )
}

@Composable internal fun ChoiceRow(
    title: String, labels: List<String>, selected: Int, enabled: Boolean, onSelect: (Int) -> Unit
) {
    if (selected !in labels.indices) return
    var visible by remember { mutableStateOf(false) }
    Item(enabled = enabled, onClick = { if (enabled) visible = true },
        contentPadding = PaddingValues(vertical = 6.dp, horizontal = 4.dp),
        summary = {
            Text(text = labels[selected], kind = CouiTextKind.ItemSummary, color = colors.onSurfaceVariant,
                maxLines = 2, overflow = TextOverflow.Ellipsis)
        }) { Text(text = title, kind = CouiTextKind.ItemTitle) }
    MailChoices(visible && enabled, title, labels, selected, { visible = false }, onSelect)
}

@Composable internal fun MailSegments(labels: List<String>, selected: Int, onSelect: (Int) -> Unit) {
    if (labels.isEmpty()) return
    SegmentedControl(modifier = Modifier.fillMaxWidth(), labels = labels,
        selectedIndex = selected.coerceIn(labels.indices), onSelected = onSelect)
}

@Composable internal fun MailGroup(title:String?=null,footer:String?=null,content:@Composable ColumnScope.()->Unit){
    com.itos.coui.layout.Group(title=title,footer=footer){
        Column(Modifier.fillMaxWidth().padding(horizontal=16.dp,vertical=12.dp),verticalArrangement=Arrangement.spacedBy(8.dp),content=content)
    }
}
