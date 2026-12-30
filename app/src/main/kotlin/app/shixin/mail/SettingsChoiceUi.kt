package app.shixin.mail

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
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
import androidx.compose.ui.platform.LocalConfiguration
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

/**
 * Single-choice settings sheet built on COUI 17.0.2 BottomSheet/RadioButton.
 * Visibility stays owned by the caller so COUI can play its own exit motion.
 */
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
    val configuration = LocalConfiguration.current
    val screenHeight = configuration.screenHeightDp.coerceAtLeast(1)
    val landscape = configuration.screenWidthDp > configuration.screenHeightDp
    val heightFraction = if (landscape) 0.92f else if (options.size > 8) 0.88f else 0.55f
    val maxHeightDp = if (landscape || options.size > 8) 1200f else 420f
    val sheetHeight = (screenHeight * heightFraction).coerceAtMost(maxHeightDp).dp
    val sheetColors = CouiDialogDefaults.themeColors(dark).let { base ->
        base.copy(surface = scheme.surface)
    }
    val listState = rememberLazyListState()
    var pendingSelection by remember { mutableStateOf(selectedValue) }
    val hasDescription = !description.isNullOrBlank()
    val currentEnabled by rememberUpdatedState(enabled)
    val currentOnDismiss by rememberUpdatedState(onDismiss)
    val currentOnSelect by rememberUpdatedState(onSelect)

    BackHandler(enabled = visible.value) { currentOnDismiss() }

    // busy can become true while the sheet is open: disable rows immediately and close.
    LaunchedEffect(enabled, visible.value) {
        if (!enabled && visible.value) visible.value = false
    }

    BottomSheet(
        visible = visible,
        onDismissRequest = { currentOnDismiss() },
        dismissDescription = "关闭${title}选择",
        dark = dark,
        sheetHeight = sheetHeight,
        showDragHandle = true,
        colors = sheetColors,
        backdrop = null,
        material = null,
        nestedScrollEnabled = true,
        scrollableContent = false,
        leadingButton = null,
        trailingButton = null,
        titleContent = null,
    ) {
        LaunchedEffect(visible.value) {
            if (visible.value) {
                pendingSelection = selectedValue
                if (options.isNotEmpty()) {
                    // Long lists jump to the current value; short lists reset to the top.
                    val targetIndex = if (options.size > 8) {
                        options.indexOfFirst { it.value == selectedValue }.coerceAtLeast(0) +
                            if (hasDescription) 1 else 0
                    } else {
                        0
                    }
                    listState.scrollToItem(targetIndex)
                }
            }
        }

        Column(Modifier.fillMaxWidth().weight(1f, fill = true)) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(
                    start = 24.dp,
                    end = 24.dp,
                    top = 8.dp,
                    bottom = 8.dp,
                ),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = title,
                    kind = CouiTextKind.ItemTitle,
                    color = palette.title,
                    modifier = Modifier.fillMaxWidth().semantics { heading() },
                    textAlign = TextAlign.Center,
                    maxLines = 3,
                )
            }

            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxWidth().weight(1f, fill = true).selectableGroup(),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                if (hasDescription) {
                    item(key = "description", contentType = "description") {
                        Text(
                            text = description.orEmpty(),
                            kind = CouiTextKind.ItemSummary,
                            color = palette.summary,
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
                            textAlign = TextAlign.Center,
                        )
                    }
                }
                items(
                    items = options,
                    key = { it.value },
                    contentType = { "option" },
                ) { option ->
                    val selected = option.value == pendingSelection
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 52.dp)
                            .selectable(
                                selected = selected,
                                enabled = enabled,
                                role = Role.RadioButton,
                                onClick = {
                                    if (!currentEnabled || !visible.value) return@selectable
                                    pendingSelection = option.value
                                    currentOnSelect(option.value)
                                    visible.value = false
                                },
                            )
                            .padding(horizontal = 8.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(
                            selected = selected,
                            enabled = enabled,
                            colors = CouiRadioButtonDefaults.colors(
                                CouiTheme.colorScheme.controlAccent,
                                dark,
                            ),
                        )
                        Spacer(Modifier.width(14.dp))
                        Text(
                            text = option.label,
                            kind = CouiTextKind.ItemTitle,
                            color = if (enabled) palette.title else palette.disabled,
                        )
                    }
                }
            }
        }
    }
}
