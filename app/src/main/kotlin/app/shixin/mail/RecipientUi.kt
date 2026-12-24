package app.shixin.mail

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp

@Composable
internal fun RecipientEditor(
    label: String,
    value: String,
    enabled: Boolean,
    book: ContactBook,
    field: RecipientField,
    vault: LocalVault,
    change: (String) -> Unit
) {
    val tokens = remember(value) { recipientTokens(value) }
    val existing = remember(value) { normalizePickerAddresses(recipientInputAddresses(value)) }
    val displayLabels = remember(value, book.byEmail) {
        recipientTokens(value).map { token ->
            if (token.address.isEmpty()) ""
            else recipientChipLabel(token, book.byEmail[token.address.lowercase()]?.label.orEmpty())
        }
    }
    val displayTransformation = remember(displayLabels) { RecipientDisplayTransformation(displayLabels) }
    var focused by remember { mutableStateOf(false) }
    var pickerOpen by remember { mutableStateOf(false) }
    var refocus by remember { mutableStateOf(false) }
    val focusRequester = remember { FocusRequester() }

    LaunchedEffect(enabled) { if (!enabled) pickerOpen = false }
    LaunchedEffect(pickerOpen, refocus) {
        if (!pickerOpen && refocus) {
            refocus = false
            runCatching { focusRequester.requestFocus() }
        }
    }

    Column(Modifier.fillMaxWidth()) {
        ComposeFieldRow(
            label = label,
            value = value,
            enabled = enabled,
            fieldModifier = Modifier
                .onFocusChanged { focused = it.hasFocus }
                .focusRequester(focusRequester),
            limit = 4096,
            keyboard = KeyboardType.Email,
            visualTransformation = displayTransformation,
            trailing = {
                // Always reserve the trailing slot so focusing never shifts the text.
                Box(Modifier.size(44.dp), contentAlignment = Alignment.Center) {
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
            change = change
        )
        val removable = tokens.withIndex().filter { it.value.address.isNotEmpty() }
        if (removable.isNotEmpty()) {
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())
                    .padding(horizontal = 4.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                removable.forEach { indexed ->
                    val token = indexed.value
                    val saved = book.byEmail[token.address.lowercase()]
                    val vip = saved?.vip == true
                    val alias = saved?.label?.trim().orEmpty()
                    val chipText = recipientChipLabel(token, alias)
                    Row(
                        Modifier.clip(RoundedCornerShape(14.dp)).background(colors.card)
                            .semantics { contentDescription = "移除 $chipText" }
                            .clickable(enabled = enabled) {
                                change(removeRecipient(value, indexed.index))
                            }
                            .padding(horizontal = 10.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        if (vip) VipCrown(filled = true, modifier = Modifier.size(14.dp))
                        T(chipText, 13, c = colors.onSurface, m = Modifier.widthIn(max = 200.dp), lines = 1)
                        T("×", 15, c = colors.onSurfaceVariant, lines = 1)
                    }
                }
            }
        }
    }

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
                if (enabled && picked.isNotEmpty()) change(pickRecipients(value, picked))
                pickerOpen = false
                refocus = true
            }
        )
    }
}

// Shows compact recipient names in the field while the model keeps full addresses.
private class RecipientDisplayTransformation(
    private val labels: List<String>
) : VisualTransformation {
    override fun filter(text: AnnotatedString): TransformedText {
        val map = RecipientDisplayMap(text.text, labels)
        val transformed = if (map.display == text.text) text else AnnotatedString(map.display)
        return TransformedText(transformed, object : OffsetMapping {
            override fun originalToTransformed(offset: Int): Int = map.displayOffset(offset)
            override fun transformedToOriginal(offset: Int): Int = map.rawOffset(offset)
        })
    }
}
