package app.shixin.mail

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.itos.coui.dialog.CouiDialogDefaults
import com.itos.coui.layout.CouiPageDefaults
import com.itos.coui.sheet.BottomSheet
import com.itos.coui.sheet.CouiSheetButton
import com.itos.coui.text.CouiTextKind
import com.itos.coui.text.Text
import com.itos.coui.textfield.UnderlinedTextField
import com.itos.coui.theme.CouiTheme

/** Draft-only presets/input. Only the explicit confirmation can persist a valid count. */
@Composable
internal fun PageLimitSheet(
    visible: MutableState<Boolean>,
    selection: Int,
    enabled: Boolean,
    onConfirm: (Int) -> Unit,
) {
    val dark = CouiTheme.isDark
    val scheme = colors
    val palette = CouiPageDefaults.themeColors(dark)
    val currentEnabled by rememberUpdatedState(enabled)
    val currentOnConfirm by rememberUpdatedState(onConfirm)
    // Key the opening, not selection: refresh from latest selection on every open,
    // but do not overwrite an in-progress draft if its caller recomposes.
    val openings = remember { PageLimitOpenings() }
    val opening = remember(visible.value) { openings.replace(selection, visible.value) }
    // Capture both this opening and its state cell in callbacks. A remembered delegate
    // alone can redirect an old callback to the newest opening after recomposition.
    val draftState = remember(opening) { mutableStateOf(opening.draft) }
    val draft = draftState.value
    val close = {
        draftState.value = opening.draft
        visible.value = false
    }
    val dismiss = { opening.dismiss(visible.value, onClose = close) }
    val accept = {
        opening.accept(
            enabled = currentEnabled,
            visible = visible.value,
            onClose = close,
            onConfirm = { currentOnConfirm(it) },
        )
    }
    val edit: (String) -> Unit = { input ->
        if (opening.edit(input, currentEnabled, visible.value)) {
            draftState.value = opening.draft
        }
    }

    BackHandler(enabled = visible.value) { dismiss() }
    LaunchedEffect(enabled, visible.value) {
        if (!enabled && visible.value) dismiss()
    }

    // COUI owns the IME/navigation union. Its non-scrolling toolbar keeps confirmation
    // reachable above the keyboard even if the body needs scrolling on a small landscape.
    BottomSheet(
        visible = visible,
        onDismissRequest = dismiss,
        dismissDescription = "关闭每次收取数量设置",
        dark = dark,
        sheetHeight = null,
        showDragHandle = true,
        colors = CouiDialogDefaults.themeColors(dark).copy(surface = scheme.surface),
        backdrop = null,
        material = null,
        nestedScrollEnabled = true,
        scrollableContent = true,
        leadingButton = CouiSheetButton(
            label = "取消", onClick = dismiss,
            enabled = visible.value && draft.active,
            modifier = Modifier.heightIn(min = 48.dp),
        ),
        trailingButton = CouiSheetButton(
            label = "确定", onClick = accept,
            enabled = enabled && visible.value && draft.active && draft.value != null,
            modifier = Modifier.heightIn(min = 48.dp),
        ),
        titleContent = null,
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(
                start = 24.dp, end = 24.dp, top = 8.dp, bottom = 16.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = "每次收取数量",
                kind = CouiTextKind.ItemTitle,
                color = palette.title,
                modifier = Modifier.fillMaxWidth().semantics { heading() },
                textAlign = TextAlign.Center,
            )
            Text(
                text = "每个账户单次收取 1–100 封邮件。",
                kind = CouiTextKind.ItemSummary,
                color = palette.summary,
            )
            Text(text = "常用数量", kind = CouiTextKind.ItemSummary, color = palette.summary)
            FlowRow(
                modifier = Modifier.fillMaxWidth().selectableGroup(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                SETTINGS_PAGE_LIMIT_PRESETS.forEach { preset ->
                    val selected = draft.value == preset
                    Text(
                        text = "$preset 封",
                        kind = CouiTextKind.ItemTitle,
                        color = if (!enabled) palette.disabled else if (selected) {
                            scheme.accentOnSurface
                        } else palette.title,
                        modifier = Modifier.heightIn(min = 48.dp)
                            .background(
                                if (selected) scheme.accentOnSurface.copy(alpha = .12f) else scheme.card,
                                RoundedCornerShape(16.dp),
                            )
                            .selectable(
                                selected = selected,
                                enabled = enabled && visible.value && draft.active,
                                role = Role.RadioButton,
                                onClick = { edit(preset.toString()) },
                            )
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                    )
                }
            }
            UnderlinedTextField(
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                    .semantics { contentDescription = "自定义数量，1 至 100 封" },
                value = draft.input,
                onValueChange = edit,
                enabled = enabled && visible.value && draft.active,
                autoFocus = false,
                title = "自定义数量",
                placeholder = "输入 1–100",
                contentPadding = PaddingValues(vertical = 10.dp),
                minLines = 1,
                maxLines = 1,
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Number, autoCorrectEnabled = false,
                ),
                counter = draft.error,
                counterIsError = draft.error != null,
            )
        }
    }
}
