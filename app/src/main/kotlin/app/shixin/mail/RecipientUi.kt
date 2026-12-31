package app.shixin.mail

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.Placeable
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt

// Recipients live inside the input line: the grey label, every committed chip and the
// text cursor share one row, chips wrap inside it and the address-book slot stays
// pinned to the trailing edge. The model value is still the raw address string, so
// store, draft validation and sending keep using the existing pure helpers.
@Composable
internal fun RecipientEditor(
    label: String,
    value: String,
    enabled: Boolean,
    book: ContactBook,
    field: RecipientField,
    vault: LocalVault,
    compact: Boolean = false,
    change: (String) -> Unit
) {
    val tokens = remember(value) { recipientTokens(value) }
    val existing = remember(value) { normalizePickerAddresses(recipientInputAddresses(value)) }
    var focused by remember { mutableStateOf(false) }
    var pickerOpen by remember { mutableStateOf(false) }
    var refocus by remember { mutableStateOf(false) }
    // The trailing recipient stays editable text while it is typed and turns into a chip
    // once a separator follows it, the field gains/loses focus or the picker inserts it.
    var committedTail by remember { mutableStateOf(false) }
    val focusRequester = remember { FocusRequester() }

    LaunchedEffect(enabled) { if (!enabled) pickerOpen = false }
    LaunchedEffect(pickerOpen, refocus) {
        if (!pickerOpen && refocus) {
            refocus = false
            val _ = runCatching { focusRequester.requestFocus() }
        }
    }

    val lastToken = tokens.lastOrNull()
    // Anything left after the last token means a separator already closed it.
    val separated = lastToken != null && value.trimEnd().length > lastToken.end
    val lastIsChip = lastToken != null &&
        (separated || (lastToken.address.isNotEmpty() && (committedTail || !focused)))
    val chipCount = when {
        lastToken == null -> 0
        lastIsChip -> tokens.size
        else -> tokens.size - 1
    }
    val tailText = when {
        lastToken == null -> value
        lastIsChip -> ""
        else -> value.substring(lastToken.start)
    }
    val tailPrefix = when {
        lastToken == null -> ""
        !lastIsChip -> value.substring(0, lastToken.start)
        separated -> value.trimEnd() + " "
        else -> value.trimEnd() + ", "
    }

    RecipientFieldRow(
        label = label,
        value = value,
        enabled = enabled,
        focused = focused,
        chipCount = chipCount,
        tailText = tailText,
        tailPrefix = tailPrefix,
        limit = 4096,
        compact = compact,
        fieldModifier = Modifier
            .onFocusChanged {
                focused = it.hasFocus
                // Focus changes settle whatever is already a complete address into a chip.
                committedTail = true
            }
            .focusRequester(focusRequester),
        trailing = {
            // Always reserve the trailing slot so focusing never shifts the text. The
            // 44dp slot keeps its place in the row, but the touch target slides 9dp into
            // the row's 16dp end padding: ContactIconButton centres the 26dp glyph with
            // 9dp of slack, so the glyph's right edge lands on the underline's 16dp
            // inset instead of floating 25dp away from the card edge.
            Box(Modifier.size(44.dp).offset(x = 9.dp), contentAlignment = Alignment.Center) {
                if (enabled && focused) {
                    ContactIconButton(
                        icon = ContactAddressBookIcon,
                        description = field.pickerTitle,
                        enabled = enabled,
                        iconSize = 26.dp
                    ) { pickerOpen = true }
                }
            }
        },
        chip = { index ->
            val token = tokens[index]
            val saved = book.byEmail[token.address.lowercase()]
            val alias = saved?.label?.trim().orEmpty()
            RecipientChip(
                text = recipientChipLabel(token, alias),
                vip = saved?.vip == true,
                enabled = enabled,
                compact = compact,
                remove = { change(removeRecipient(value, index)) }
            )
        },
        change = { next ->
            if (next.length <= 4096 || next.length < value.length) {
                committedTail = false
                change(next)
            }
        }
    )

    if (pickerOpen) {
        RecipientContactPickerDialog(
            field = field,
            book = book,
            vault = vault,
            existing = existing,
            enabled = enabled,
            onDismiss = {
                pickerOpen = false
                refocus = true
            },
            onConfirm = { picked ->
                if (enabled && picked.isNotEmpty()) {
                    committedTail = true
                    change(pickRecipients(value, picked))
                }
                pickerOpen = false
                refocus = true
            }
        )
    }
}

// Label, chips and the editable tail share one wrapping line; the trailing slot keeps
// its fixed width. The underline matches ComposeFieldRow (grey 0.33dp, accent 1dp).
@Composable
private fun RecipientFieldRow(
    label: String,
    value: String,
    enabled: Boolean,
    focused: Boolean,
    chipCount: Int,
    tailText: String,
    tailPrefix: String,
    limit: Int,
    compact: Boolean,
    fieldModifier: Modifier,
    trailing: @Composable () -> Unit,
    chip: @Composable (Int) -> Unit,
    change: (String) -> Unit
) {
    val focusFraction by animateFloatAsState(
        targetValue = if (focused && enabled) 1f else 0f,
        animationSpec = tween(durationMillis = 250),
        label = "recipientFieldFocus"
    )
    val idleLine = colors.outlineVariant
    val activeLine = colors.accent
    val rowMinHeight = if (compact) 46.dp else 52.dp
    val rowPadding = if (compact) 12.dp else 16.dp
    val rowVerticalPadding = if (compact) 6.dp else 10.dp
    val lineModifier = Modifier.drawBehind {
        val normal = 0.33.dp.toPx().roundToInt().coerceAtLeast(1).toFloat()
        val active = 1.dp.toPx().roundToInt().coerceAtLeast(1).toFloat()
        val thickness = normal + (active - normal) * focusFraction
        val inset = rowPadding.toPx()
        drawRect(
            color = lerp(idleLine, activeLine, focusFraction),
            topLeft = Offset(inset, size.height - thickness),
            size = Size((size.width - inset * 2f).coerceAtLeast(0f), thickness)
        )
    }
    Box(Modifier.fillMaxWidth().then(lineModifier)) {
        // 52dp keeps the regular editor aligned with COUI fields; the half-sheet uses 46dp.
        Row(
            Modifier.fillMaxWidth().defaultMinSize(minHeight = rowMinHeight)
                .padding(horizontal = rowPadding, vertical = rowVerticalPadding),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // Child order is fixed: label, one chip per committed token, then the input.
            Layout(
                modifier = Modifier.weight(1f),
                content = {
                    T(
                        label, 16, false, colors.onSurfaceVariant,
                        m = Modifier.padding(end = 8.dp), lines = 1
                    )
                    for (index in 0 until chipCount) {
                        key(index) { chip(index) }
                    }
                    BasicTextField(
                        value = tailText,
                        onValueChange = { typed ->
                            val merged = tailPrefix + typed.filterNot { it == '\n' || it == '\r' }
                            if (merged.length <= limit || merged.length < value.length) change(merged)
                        },
                        enabled = enabled,
                        singleLine = false,
                        textStyle = TextStyle(
                            fontSize = 16.sp,
                            color = if (enabled) colors.onSurface else colors.onSurface.copy(alpha = .6f)
                        ),
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Email,
                            autoCorrectEnabled = false
                        ),
                        cursorBrush = SolidColor(colors.accent),
                        modifier = fieldModifier.semantics { contentDescription = label },
                        decorationBox = { inner ->
                            Box(
                                Modifier.fillMaxWidth().heightIn(min = 28.dp),
                                contentAlignment = Alignment.CenterStart
                            ) { inner() }
                        }
                    )
                }
            ) { measurables, constraints ->
                val gap = 6.dp.roundToPx()
                val lineGap = 4.dp.roundToPx()
                val rowWidth = if (constraints.hasBoundedWidth) constraints.maxWidth else constraints.minWidth
                val minInput = 96.dp.roundToPx().coerceAtMost(rowWidth)
                val inputIndex = measurables.lastIndex
                // Defensive: a negative index would make ArrayList(-1) throw and
                // take the whole field down, so collapse to an empty row instead.
                val headCount = inputIndex.coerceAtLeast(0)
                if (inputIndex < 0) {
                    layout(constraints.minWidth, 0) {}
                } else {
                    val head = ArrayList<Placeable>(headCount)
                    for (index in 0 until headCount) {
                        head.add(measurables[index].measure(Constraints(maxWidth = rowWidth)))
                    }
                    val lefts = IntArray(headCount)
                    val lines = IntArray(headCount)
                    val lineHeights = ArrayList<Int>()
                    var cursor = 0
                    var line = 0
                    for (index in 0 until headCount) {
                        val item = head[index]
                        if (cursor > 0 && cursor + item.width > rowWidth) {
                            cursor = 0
                            line++
                        }
                        lefts[index] = cursor
                        lines[index] = line
                        while (lineHeights.size <= line) lineHeights.add(0)
                        if (item.height > lineHeights[line]) lineHeights[line] = item.height
                        cursor += item.width + gap
                    }
                    val remaining = if (cursor == 0) rowWidth else (rowWidth - cursor).coerceAtLeast(0)
                    val inputOwnLine = cursor > 0 && remaining < minInput
                    val inputWidth = if (inputOwnLine) rowWidth else remaining
                    val input = measurables[inputIndex]
                        .measure(Constraints(minWidth = inputWidth, maxWidth = inputWidth))
                    val inputLine = if (inputOwnLine) line + 1 else line
                    val inputLeft = if (inputOwnLine) 0 else cursor
                    while (lineHeights.size <= inputLine) lineHeights.add(0)
                    if (input.height > lineHeights[inputLine]) lineHeights[inputLine] = input.height
                    val tops = IntArray(lineHeights.size)
                    var total = 0
                    for (index in lineHeights.indices) {
                        tops[index] = total
                        total += lineHeights[index] + lineGap
                    }
                    layout(rowWidth, (total - lineGap).coerceAtLeast(0)) {
                        for (index in 0 until headCount) {
                            val item = head[index]
                            val top = tops[lines[index]] + (lineHeights[lines[index]] - item.height) / 2
                            item.placeRelative(lefts[index], top)
                        }
                        val top = tops[inputLine] + (lineHeights[inputLine] - input.height) / 2
                        input.placeRelative(inputLeft, top)
                    }
                }
            }
            trailing()
        }
    }
}

// Compact grey pill: VIP crown, truncated display label and a remove cross.
@Composable
private fun RecipientChip(text: String, vip: Boolean, enabled: Boolean, compact: Boolean = false, remove: () -> Unit) {
    Row(
        Modifier.clip(RoundedCornerShape(11.dp)).background(colors.outlineVariant)
            .semantics { contentDescription = "移除 $text" }
            .clickable(enabled = enabled, onClick = remove)
            .padding(horizontal = 10.dp, vertical = if (compact) 3.dp else 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        if (vip) VipCrown(filled = true, modifier = Modifier.size(14.dp))
        T(text, 14, true, colors.onSurface, Modifier.widthIn(max = 200.dp), lines = 1)
        T("×", 15, c = colors.onSurfaceVariant, lines = 1)
    }
}
