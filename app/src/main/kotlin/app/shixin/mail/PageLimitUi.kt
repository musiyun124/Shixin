package app.shixin.mail

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChangeIgnoreConsumed
import androidx.compose.ui.platform.LocalDensity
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

    // COUI still owns IME/navigation insets and the drag handle. No toolbar slot:
    // its title padding/heading and private action touch ownership do not fit this header.
    // The bounded content below owns exactly one vertical scroll container instead.
    BottomSheet(
        visible = visible,
        onDismissRequest = dismiss,
        dismissDescription = "关闭每次收取数量设置",
        dark = dark,
        sheetHeight = null,
        showDragHandle = true,
        colors = CouiDialogDefaults.themeColors(dark).copy(surface = scheme.background),
        backdrop = null,
        material = null,
        nestedScrollEnabled = true,
        scrollableContent = false,
        leadingButton = null,
        trailingButton = null,
        titleContent = null,
    ) {
        PageLimitSheetContent(
            header = { protectTouches ->
                PageLimitHeader(
                    protectTouches = protectTouches,
                    cancelEnabled = visible.value && draft.active,
                    confirmEnabled = enabled && visible.value && draft.active && draft.value != null,
                    onCancel = dismiss,
                    onConfirm = accept,
                )
            },
        ) {
            PageLimitBody(draft, enabled, visible.value, edit)
        }
    }
}

/** One shared body call/site across compact and fixed-header layouts. */
@Composable
private fun PageLimitBody(
    draft: PageLimitDraft,
    enabled: Boolean,
    visible: Boolean,
    edit: (String) -> Unit,
) {
    val scheme = colors
    val palette = CouiPageDefaults.themeColors(CouiTheme.isDark)
    Column(
        modifier = Modifier.fillMaxWidth().padding(
            start = 24.dp, end = 24.dp, top = 8.dp, bottom = 16.dp,
        ),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            text = "每个账户单次收取 1–100 封邮件。",
            kind = CouiTextKind.ItemSummary,
            color = palette.summary,
        )
        Text(text = "常用数量", kind = CouiTextKind.ItemSummary, color = palette.summary)
        // One row at every font scale. Intrinsic height follows the tallest label,
        // so equal-width cards grow together rather than clipping or forming a grid.
        Row(
            modifier = Modifier.fillMaxWidth().height(IntrinsicSize.Min).selectableGroup(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            SETTINGS_PAGE_LIMIT_PRESETS.forEach { preset ->
                val selected = draft.value == preset
                val shape = RoundedCornerShape(16.dp)
                val accent = scheme.accentOnSurface
                val border = if (selected) accent else scheme.onSurface.copy(alpha = .20f)
                val foreground = if (!enabled) palette.disabled else if (selected) accent else palette.title
                Column(
                    modifier = Modifier.weight(1f).fillMaxHeight().heightIn(min = 64.dp)
                        .clip(shape)
                        .background(
                            if (selected) accent.copy(alpha = .12f).compositeOver(scheme.surface)
                            else scheme.surface,
                        )
                        .border(1.dp, border, shape)
                        .selectable(
                            selected = selected,
                            enabled = enabled && visible && draft.active,
                            role = Role.RadioButton,
                            onClick = { edit(preset.toString()) },
                        )
                        .padding(horizontal = 4.dp, vertical = 10.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Text(
                        text = preset.toString(), kind = CouiTextKind.ItemTitle,
                        color = foreground, textAlign = TextAlign.Center,
                    )
                    Text(
                        text = "封", kind = CouiTextKind.ItemSummary,
                        color = foreground, textAlign = TextAlign.Center,
                    )
                }
            }
        }
        Column(
            modifier = Modifier.fillMaxWidth()
                .background(scheme.surface, RoundedCornerShape(16.dp))
                .border(1.dp, scheme.onSurface.copy(alpha = .20f), RoundedCornerShape(16.dp))
                .padding(horizontal = 14.dp, vertical = 4.dp),
        ) {
            UnderlinedTextField(
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                    .semantics { contentDescription = "自定义数量，1 至 100 封" },
                value = draft.input,
                onValueChange = edit,
                enabled = enabled && visible && draft.active,
                autoFocus = false,
                title = "自定义数量",
                placeholder = "输入 1–100",
                trailing = {
                    Text(text = "封", kind = CouiTextKind.ItemSummary, color = palette.summary)
                },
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

/**
 * Keep the same content nodes/call sites when constraints change (including IME
 * animation): only the scroll modifier moves, not the text field or its focus.
 * maxHeight comes from COUI's already-inset bounded panel, not a screen estimate.
 * Only a fixed header guards touches; whole-content fallback lets verticalScroll
 * own header drags so even a header-only viewport can reach the body.
 */
@Composable
private fun PageLimitSheetContent(
    header: @Composable (Boolean) -> Unit,
    body: @Composable () -> Unit,
) {
    val scroll = rememberScrollState()
    val fontScale = LocalDensity.current.fontScale
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val scrollHeader = pageLimitScrollHeader(maxHeight.value, maxWidth.value, fontScale)
        Column(
            modifier = Modifier.fillMaxWidth().then(
                if (scrollHeader) Modifier.verticalScroll(scroll) else Modifier,
            ),
        ) {
            header(!scrollHeader)
            Column(
                modifier = Modifier.fillMaxWidth().then(
                    if (scrollHeader) Modifier
                    else Modifier.weight(1f, fill = false).verticalScroll(scroll),
                ),
            ) {
                body()
            }
        }
    }
}

/** Equal side slots keep the sole heading centered, without COUI title-slot padding. */
@Composable
private fun PageLimitHeader(
    protectTouches: Boolean,
    cancelEnabled: Boolean,
    confirmEnabled: Boolean,
    onCancel: () -> Unit,
    onConfirm: () -> Unit,
) {
    val scheme = colors
    Row(
        modifier = Modifier.fillMaxWidth().background(scheme.background)
            .then(if (protectTouches) Modifier.pageLimitHeaderTouchGuard() else Modifier)
            .padding(horizontal = 24.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        PageLimitHeaderAction(
            label = "取消", enabled = cancelEnabled, onClick = onCancel,
            background = Color.Transparent,
            foreground = if (cancelEnabled) scheme.onSurface else scheme.onSurface.copy(alpha = .38f),
            modifier = Modifier.weight(1f),
        )
        Text(
            text = "每次收取数量", kind = CouiTextKind.ItemTitle,
            color = scheme.onSurface, textAlign = TextAlign.Center,
            modifier = Modifier.weight(2f).semantics { heading() },
        )
        PageLimitHeaderAction(
            label = "确定", enabled = confirmEnabled, onClick = onConfirm,
            background = if (confirmEnabled) scheme.accent else scheme.onSurface.copy(alpha = .10f),
            foreground = if (confirmEnabled) scheme.onAccent else scheme.onSurface.copy(alpha = .38f),
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun PageLimitHeaderAction(
    label: String,
    enabled: Boolean,
    onClick: () -> Unit,
    background: Color,
    foreground: Color,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier.widthIn(min = 48.dp).heightIn(min = 48.dp)
            .clip(RoundedCornerShape(12.dp)).background(background)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        // ItemTitle has no implicit maxLines/ellipsis: large fonts may grow the header.
        Text(text = label, kind = CouiTextKind.ItemTitle, color = foreground, textAlign = TextAlign.Center)
    }
}

/**
 * COUI sheetDrag awaits vertical slop in Main. Observe in Initial so the first
 * over-slop move is already consumed when its Main handler runs. Down/up and
 * under-slop jitter remain untouched: clickable keeps normal press/click and
 * accessibility semantics; a real drag cancels the click, never moves the sheet.
 *
 * Follow the same primary-pointer handoff as COUI's Compose slop detector:
 * preserve accumulated deltas but never add a jump between fingers' positions.
 * Once slop is reached, protect all remaining moves until every finger is up.
 * awaitEachGesture resets this local session on system cancellation or pointer-
 * input disposal; no global ownership survives cancellation.
 */
private fun Modifier.pageLimitHeaderTouchGuard(): Modifier = pointerInput(Unit) {
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
        var pointer = down.id
        var displacement = Offset.Zero
        // Compose 1.13 pointerSlop uses 0.125dp / 18dp for a mouse. That helper
        // is internal, so mirror only its documented source ratio, not an API/reflection.
        val slop = viewConfiguration.touchSlop * if (down.type == PointerType.Mouse) (0.125f / 18f) else 1f
        var ownsDrag = false
        do {
            val event = awaitPointerEvent(PointerEventPass.Initial)
            val primary = event.changes.firstOrNull { it.id == pointer }
            if (primary == null || !primary.pressed) {
                event.changes.firstOrNull { it.pressed }?.let { pointer = it.id }
            } else {
                displacement += primary.positionChangeIgnoreConsumed()
                val distance = displacement.getDistance()
                // >= is deliberate: Compose's parent detector accepts exact slop too.
                if (distance > 0f && distance >= slop) ownsDrag = true
            }
            if (ownsDrag) {
                event.changes.forEach { change ->
                    if (change.pressed && change.previousPressed && change.positionChangeIgnoreConsumed() != Offset.Zero) {
                        change.consume()
                    }
                }
            }
        } while (event.changes.any { it.pressed })
    }
}
