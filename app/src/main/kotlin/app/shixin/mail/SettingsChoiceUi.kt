package app.shixin.mail

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.itos.coui.dialog.CouiDialogDefaults
import com.itos.coui.layout.CouiPageDefaults
import com.itos.coui.radiobutton.CouiRadioButtonDefaults
import com.itos.coui.radiobutton.RadioButton
import com.itos.coui.sheet.BottomSheet
import com.itos.coui.text.CouiTextKind
import com.itos.coui.text.Text
import com.itos.coui.theme.CouiTheme

/** Small immediate-choice sheet. COUI owns scrolling, safe insets and exit motion. */
@Composable
internal fun SettingsChoiceSheet(
    visible: MutableState<Boolean>,
    title: String,
    description: String?,
    options: List<SettingsChoiceOption>,
    selectedValue: Int,
    onDismiss: () -> Unit,
    onSelect: (Int) -> Unit,
    enabled: Boolean = true,
) {
    val dark = CouiTheme.isDark
    val scheme = colors
    val palette = CouiPageDefaults.themeColors(dark)
    val sheetColors = CouiDialogDefaults.themeColors(dark).copy(surface = scheme.surface)
    val currentEnabled by rememberUpdatedState(enabled)
    val currentOnDismiss by rememberUpdatedState(onDismiss)
    val currentOnSelect by rememberUpdatedState(onSelect)
    // Consume the particular opening as well as visible; an old row callback
    // stays inert even if the sheet has already been reopened during its exit.
    var acceptingInput by remember(visible.value) { mutableStateOf(visible.value) }
    val dismiss = {
        if (visible.value && acceptingInput) {
            acceptingInput = false
            visible.value = false
            currentOnDismiss()
        }
    }

    BackHandler(enabled = visible.value) { dismiss() }
    LaunchedEffect(enabled, visible.value) {
        if (!enabled && visible.value) dismiss()
    }

    // Always mounted at the call site: COUI retains its own window during exit.
    BottomSheet(
        visible = visible,
        onDismissRequest = dismiss,
        dismissDescription = "关闭${title}选择",
        dark = dark,
        sheetHeight = null,
        showDragHandle = true,
        colors = sheetColors,
        backdrop = null,
        material = null,
        nestedScrollEnabled = true,
        scrollableContent = true,
        leadingButton = null,
        trailingButton = null,
        titleContent = null,
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(
                start = 16.dp, end = 16.dp, top = 8.dp, bottom = 16.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = title,
                kind = CouiTextKind.ItemTitle,
                color = palette.title,
                modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)
                    .padding(horizontal = 8.dp, vertical = 12.dp).semantics { heading() },
                textAlign = TextAlign.Center,
            )
            if (!description.isNullOrBlank()) {
                Text(
                    text = description,
                    kind = CouiTextKind.ItemSummary,
                    color = palette.summary,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
                    textAlign = TextAlign.Center,
                )
            }
            Column(Modifier.fillMaxWidth().selectableGroup()) {
                options.forEach { option ->
                    val selected = option.value == selectedValue
                    Row(
                        modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)
                            .selectable(
                                selected = selected,
                                enabled = enabled && visible.value && acceptingInput,
                                role = Role.RadioButton,
                                onClick = {
                                    if (!currentEnabled || !visible.value || !acceptingInput) return@selectable
                                    // Close first: a repeated/stale exit click cannot commit again.
                                    acceptingInput = false
                                    visible.value = false
                                    currentOnSelect(option.value)
                                },
                            )
                            .padding(horizontal = 8.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        // No onClick here: the entire row is the single selectable node.
                        RadioButton(
                            selected = selected,
                            enabled = enabled && visible.value,
                            colors = CouiRadioButtonDefaults.colors(
                                CouiTheme.colorScheme.controlAccent, dark,
                            ),
                        )
                        Spacer(Modifier.width(14.dp))
                        Text(
                            text = option.label,
                            kind = CouiTextKind.ItemTitle,
                            color = if (enabled) palette.title else palette.disabled,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }
        }
    }
}
