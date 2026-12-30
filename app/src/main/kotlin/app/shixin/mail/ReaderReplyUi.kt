package app.shixin.mail

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import com.itos.coui.floatingtoolbar.CouiFloatingToolbarDefaults
import com.itos.coui.floatingtoolbar.CouiFloatingToolbarItem
import com.itos.coui.floatingtoolbar.FloatingToolbar
import com.itos.coui.icon.Icon
import com.itos.coui.theme.CouiTheme
import kotlin.math.roundToInt

// ---------------------------------------------------------------------------
// Pure rules (kept free of Android/Compose types where possible for JVM checks).
// ---------------------------------------------------------------------------

internal enum class ReaderReplyMode(val forward: Boolean, val title: String) {
    REPLY(forward = false, title = "回复"),
    FORWARD(forward = true, title = "转发")
}

internal enum class ReaderSheetDetent { HALF, FULL }

internal data class ReaderReplyRequest(
    val sessionId: Long,
    val mailIdentity: Long,
    val mode: ReaderReplyMode,
    val start: EditDraft,
    val aiSource: Letter? = null
)

internal fun readerReplyReady(
    routeIsTop: Boolean,
    bodyLoaded: Boolean,
    accountPresent: Boolean,
    busy: Boolean,
    activeKind: Int,
    sheetOpen: Boolean = false
): Boolean =
    routeIsTop && bodyLoaded && accountPresent && (!busy || activeKind == 2) && !sheetOpen

internal fun readerRespondDraft(mail: Letter, forward: Boolean): Draft =
    if (forward) respond(mail, true)
    else Draft(
        to = replyAddress(mail.replyTo.ifBlank { mail.from }),
        subject = subjectFor(mail.title, false),
        body = "",
        parent = mail.messageId
    )

internal data class ReaderDraftBaseline(
    val to: String,
    val cc: String,
    val bcc: String,
    val subject: String,
    val body: String,
    val files: List<String>
)

internal fun readerDraftBaseline(draft: Draft): ReaderDraftBaseline = ReaderDraftBaseline(
    to = draft.to,
    cc = draft.cc,
    bcc = draft.bcc,
    subject = draft.subject,
    body = draft.body,
    files = draft.files.map { it.id }
)

internal fun readerDraftDirty(baseline: ReaderDraftBaseline, current: Draft): Boolean =
    baseline.to != current.to ||
        baseline.cc != current.cc ||
        baseline.bcc != current.bcc ||
        baseline.subject != current.subject ||
        baseline.body != current.body ||
        baseline.files != current.files.map { it.id }

/**
 * Swipe state machine (deltaY < 0 means finger moved up):
 * HALF + up past threshold -> FULL; HALF + down past threshold -> null (request close);
 * FULL + down past threshold -> HALF. Otherwise unchanged.
 */
internal fun nextReaderSheetDetent(
    current: ReaderSheetDetent,
    deltaY: Float,
    thresholdPx: Float
): ReaderSheetDetent? {
    if (thresholdPx <= 0f) return null
    return when (current) {
        ReaderSheetDetent.HALF -> when {
            deltaY <= -thresholdPx -> ReaderSheetDetent.FULL
            deltaY >= thresholdPx -> null
            else -> current
        }
        ReaderSheetDetent.FULL -> when {
            deltaY >= thresholdPx -> ReaderSheetDetent.HALF
            else -> current
        }
    }
}

internal fun nextReaderSheetDetentToggle(current: ReaderSheetDetent): ReaderSheetDetent =
    if (current == ReaderSheetDetent.HALF) ReaderSheetDetent.FULL else ReaderSheetDetent.HALF

internal fun readerMenuBubbleTint(menuOpen: Boolean, enabled: Boolean, accent: Color, normal: Color): Color =
    when {
        menuOpen && enabled -> accent
        !enabled -> normal.copy(alpha = .38f)
        else -> normal
    }

// ---------------------------------------------------------------------------
// Icons
// ---------------------------------------------------------------------------

internal fun readerBubbleMenuIcon(): ImageVector = ImageVector.Builder("ReaderReplyBubble", 24.dp, 24.dp, 24f, 24f)
    .addPath(
        pathData = PathParser().parsePathString(
            "M12 3.5C6.8 3.5 2.7 6.9 2.7 11.2c0 2.3 1 4.3 2.7 5.7-.1 1.1-.6 2.1-1.4 2.9 1.9-.1 3.6-.6 4.8-1.5 1 .3 2.1.4 3.2.4 5.2 0 9.3-3.4 9.3-7.5S17.2 3.5 12 3.5Z"
        ).toNodes(),
        stroke = SolidColor(Color.Black),
        strokeLineWidth = 1.8f,
        strokeLineCap = StrokeCap.Round,
        strokeLineJoin = StrokeJoin.Round
    )
    .addPath(
        pathData = PathParser().parsePathString("M7.7 11.2h.02M12 11.2h.02M16.3 11.2h.02").toNodes(),
        stroke = SolidColor(Color.Black),
        strokeLineWidth = 2.7f,
        strokeLineCap = StrokeCap.Round,
        strokeLineJoin = StrokeJoin.Round
    ).build()

internal fun readerReplyPencilIcon(): ImageVector = ImageVector.Builder("ReaderMenuPencil", 24.dp, 24.dp, 24f, 24f)
    .addPath(
        pathData = PathParser().parsePathString("M3.5 20.5v-4.6L16.1 3.3a1.3 1.3 0 0 1 1.8 0l3.3 3.3a1.3 1.3 0 0 1 0 1.8L8.6 20.5H3.5ZM14.4 5l4.4 4.4").toNodes(),
        stroke = SolidColor(Color.Black),
        strokeLineWidth = 1.85f,
        strokeLineCap = StrokeCap.Round,
        strokeLineJoin = StrokeJoin.Round
    ).build()

internal fun readerReplyForwardIcon(): ImageVector = ImageVector.Builder("ReaderMenuPlane", 24.dp, 24.dp, 24f, 24f)
    .addPath(
        pathData = PathParser().parsePathString("M2.4 10.2 21.6 2.8 16.2 21l-5.7-4.8-3 3 .5-5.1ZM7.7 12.5 21.6 2.8 10 14.2").toNodes(),
        stroke = SolidColor(Color.Black),
        strokeLineWidth = 1.8f,
        strokeLineCap = StrokeCap.Round,
        strokeLineJoin = StrokeJoin.Round
    ).build()

// ---------------------------------------------------------------------------
// Reader bottom bar (4 slots preserved: bubble menu, star, trash, translate).
// ---------------------------------------------------------------------------

// Matches COUI 17.0.1 CouiFloatingToolbarDefaults: itemSize 44dp, itemSpacing 4dp,
// edgeInset 6dp, itemHeight 40dp -> capsule width 4*44 + 3*4 + 2*6 = 200dp, slot 0 starts at 6dp.
private val ReaderSlot0EdgeInset = 6.dp
private val ReaderSlot0ButtonSize = 44.dp
private val ReaderMenuGap = 10.dp
// Visible capsule width for the four slots (same 4*44 + 3*4 + 2*6 = 200dp geometry).
private val ReaderBarCapsuleWidth = 200.dp
// COUI FloatingToolbar paints its 44dp capsule inside a 76dp node, so the node carries
// (containerHeight - height) / 2 = 16dp of invisible padding above and below the visible capsule.
private val ReaderBarCapsuleTopInset =
    (CouiFloatingToolbarDefaults.containerHeight - CouiFloatingToolbarDefaults.height) / 2

@Composable
internal fun ReaderBottomBar(
    labels: List<String>,
    icons: List<ImageVector>,
    itemEnabled: (Int) -> Boolean,
    menuOpen: Boolean,
    onMenuToggle: () -> Unit,
    onMenuDismiss: () -> Unit,
    onMenuAction: (ReaderReplyMode) -> Unit,
    onRunAction: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    if (labels.size < 4 || icons.size < 4) return
    val accent = colors.accentOnSurface
    val normal = colors.onSurface
    val barEnabled = itemEnabled(0)
    val runSlot: (Int) -> Unit = { i ->
        when {
            i == 0 -> onMenuToggle()
            // While the reply menu is open, tapping another slot only collapses the menu.
            menuOpen -> onMenuDismiss()
            else -> {
                onMenuDismiss()
                if (itemEnabled(i)) onRunAction(i)
            }
        }
    }

    Box(modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        // Wrap-content anchor (never a fixed width): COUI FloatingToolbar folds slots 3/4
        // (delete / translate) into an overflow "⋮" button as soon as the available width cannot
        // fit all four slots, so the bar is left unconstrained and keeps four inline buttons.
        // The menu is anchored to the measured capsule node instead of to a fixed width box.
        val capsuleBounds = remember { mutableStateOf<Rect?>(null) }
        val density = LocalDensity.current
        val capsuleTopInsetPx = remember(density) {
            if (android.os.Build.VERSION.SDK_INT >= 34) with(density) { ReaderBarCapsuleTopInset.roundToPx() } else 0
        }
        Box(contentAlignment = Alignment.Center) {
            if (android.os.Build.VERSION.SDK_INT >= 34) {
                FloatingToolbar(
                    modifier = Modifier.onGloballyPositioned { capsuleBounds.value = it.boundsInWindow() },
                    items = listOf(
                        // Open state paints the bubble blue; closed state keeps the plain constructor.
                        if (menuOpen && barEnabled) CouiFloatingToolbarItem(0, labels[0], icons[0], barEnabled, iconTint = accent)
                        else CouiFloatingToolbarItem(0, labels[0], icons[0], barEnabled),
                        CouiFloatingToolbarItem(1, labels[1], icons[1], itemEnabled(1)),
                        CouiFloatingToolbarItem(2, labels[2], icons[2], itemEnabled(2)),
                        CouiFloatingToolbarItem(3, labels[3], icons[3], itemEnabled(3))
                    ),
                    onItemClick = { value ->
                        val i = value as? Int ?: return@FloatingToolbar
                        runSlot(i)
                    }
                )
            } else {
                // Pre-34: same four-icon capsule (no big text buttons), same slot geometry.
                Row(
                    Modifier
                        .onGloballyPositioned { capsuleBounds.value = it.boundsInWindow() }
                        .clip(RoundedCornerShape(50))
                        .background(if (CouiTheme.isDark) colors.card else Color.White)
                        .padding(horizontal = ReaderSlot0EdgeInset, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    labels.forEachIndexed { i, label ->
                        val enabled = if (i == 0) (barEnabled || menuOpen) else itemEnabled(i)
                        val tint = if (i == 0) readerMenuBubbleTint(menuOpen, barEnabled, accent, normal)
                            else if (enabled) normal else normal.copy(alpha = .38f)
                        val source = remember(i) { MutableInteractionSource() }
                        Box(
                            Modifier
                                .size(ReaderSlot0ButtonSize)
                                .clip(CircleShape)
                                .semantics { contentDescription = label }
                                .clickable(
                                    enabled = enabled,
                                    interactionSource = source,
                                    indication = null,
                                    role = Role.Button
                                ) { if (enabled) runSlot(i) },
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                Modifier.size(22.dp),
                                imageVector = icons[i],
                                contentDescription = null,
                                tint = tint
                            )
                        }
                    }
                }
            }
            if (menuOpen) {
                ReaderReplyMenuPopup(
                    itemEnabled = barEnabled,
                    capsuleBounds = capsuleBounds,
                    capsuleTopInsetPx = capsuleTopInsetPx,
                    onDismiss = onMenuDismiss,
                    onAction = onMenuAction
                )
            }
        }
    }
}

@Composable
private fun ReaderReplyMenuPopup(
    itemEnabled: Boolean,
    capsuleBounds: State<Rect?>,
    capsuleTopInsetPx: Int,
    onDismiss: () -> Unit,
    onAction: (ReaderReplyMode) -> Unit,
) {
    val density = LocalDensity.current
    val positionProvider = remember(density, capsuleBounds, capsuleTopInsetPx) {
        object : PopupPositionProvider {
            override fun calculatePosition(
                anchorBounds: IntRect,
                windowSize: IntSize,
                layoutDirection: LayoutDirection,
                popupContentSize: IntSize
            ): IntOffset {
                val gapPx = with(density) { ReaderMenuGap.toPx() }.roundToInt()
                val capsuleWidthPx = with(density) { ReaderBarCapsuleWidth.toPx() }.roundToInt()
                // Measured capsule node in window coordinates (null before the first layout pass:
                // fall back to the popup's own anchor bounds, which wrap the same node).
                val bounds = capsuleBounds.value
                // The visible capsule is centred in the measured node, so its left edge is
                // centerX - capsuleWidth / 2 even when COUI keeps extra width around the capsule.
                val capsuleCenterX = bounds?.center?.x?.roundToInt() ?: anchorBounds.center.x
                // The visible capsule starts (containerHeight - height) / 2 below the node top,
                // so anchoring here puts the menu ReaderMenuGap above the visible capsule edge.
                val capsuleTop = (bounds?.top?.roundToInt() ?: anchorBounds.top) + capsuleTopInsetPx
                val x = capsuleCenterX - capsuleWidthPx / 2
                val y = (capsuleTop - gapPx - popupContentSize.height).coerceAtLeast(0)
                return IntOffset(
                    x.coerceIn(0, (windowSize.width - popupContentSize.width).coerceAtLeast(0)),
                    y
                )
            }
        }
    }
    Popup(
        popupPositionProvider = positionProvider,
        onDismissRequest = onDismiss,
        properties = PopupProperties(
            focusable = true,
            dismissOnBackPress = true,
            dismissOnClickOutside = true
        )
    ) {
        // Back / outside tap only dismisses the menu; the reader route is not popped and
        // no mail action (star/delete/translate) is triggered from here.
        ReaderReplyMenuCard(enabled = itemEnabled, onDismiss = onDismiss, onAction = onAction)
    }
}

@Composable
private fun ReaderReplyMenuCard(
    enabled: Boolean,
    onDismiss: () -> Unit,
    onAction: (ReaderReplyMode) -> Unit
) {
    val progress = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        progress.animateTo(1f, animationSpec = tween(durationMillis = 180, easing = FastOutSlowInEasing))
    }
    val cardShape = RoundedCornerShape(21.dp)
    val bg = if (CouiTheme.isDark) colors.card else Color.White
    val pencil = remember { readerReplyPencilIcon() }
    val plane = remember { readerReplyForwardIcon() }
    Column(
        Modifier
            // widthIn(min = 111dp) outside IntrinsicSize.Max: the intrinsic size wraps the
            // widest row (so the card is ~111dp, never the screen width), and the minimum
            // floor keeps the rows usable while large fonts widen it further.
            .widthIn(min = 111.dp)
            .width(IntrinsicSize.Max)
            .graphicsLayer {
                val p = progress.value
                alpha = p
                val s = .88f + .12f * p
                scaleX = s
                scaleY = s
                transformOrigin = TransformOrigin(.14f, 1f)
                translationY = (1f - p) * 10.dp.toPx()
            }
            .shadow(elevation = 10.dp, shape = cardShape)
            .clip(cardShape)
            .background(bg)
            .padding(vertical = 2.dp)
            .semantics { contentDescription = "回复或转发菜单" },
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        ReaderReplyMenuRow("回复", pencil, enabled, onClick = {
            if (enabled) {
                onDismiss()
                onAction(ReaderReplyMode.REPLY)
            }
        })
        // Fixed-width divider: a fillMaxWidth divider would inflate the intrinsic card width.
        Box(
            Modifier.width(67.dp).height(1.dp)
                .background(colors.onSurface.copy(alpha = .08f))
        )
        ReaderReplyMenuRow("转发", plane, enabled, onClick = {
            if (enabled) {
                onDismiss()
                onAction(ReaderReplyMode.FORWARD)
            }
        })
    }
}

@Composable
private fun ReaderReplyMenuRow(
    label: String,
    icon: ImageVector,
    enabled: Boolean,
    onClick: () -> Unit
) {
    val source = remember { MutableInteractionSource() }
    val fg = if (enabled) colors.onSurface else colors.onSurface.copy(alpha = .38f)
    Row(
        Modifier
            // Fills the intrinsic card width (>= 111dp); never widens it by itself.
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .semantics { role = Role.Button }
            .clickable(enabled = enabled, interactionSource = source, indication = null, role = Role.Button, onClick = onClick)
            .padding(horizontal = 22.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center
    ) {
        Icon(
            Modifier.size(22.dp),
            imageVector = icon,
            contentDescription = null,
            tint = fg
        )
        Spacer(Modifier.width(12.dp))
        T(label, 16, true, c = fg, lines = 1)
    }
}

// ---------------------------------------------------------------------------
// Half-screen -> Full-screen -> Half-screen -> Close compose sheet host.
// Hosted inside the reader route so the original reader + scroll position stay alive.
// ---------------------------------------------------------------------------

@Composable
internal fun ReaderReplySheetHost(
    request: ReaderReplyRequest?,
    accounts: List<Account>,
    contactBook: ContactBook,
    stores: Accounts,
    vault: LocalVault,
    activity: android.app.Activity,
    onCloseRequest: () -> Unit,
    onEditorFinished: (String) -> Unit,
    onCloseController: ((() -> Unit)?) -> Unit = {},
    modifier: Modifier = Modifier
) {
    if (request == null) return
    key(request.sessionId) {
        var handle by remember { mutableStateOf<MailEditorCloseHandle?>(null) }
        val latestHandle = rememberUpdatedState(handle)
        val latestOnCloseRequest = rememberUpdatedState(onCloseRequest)
        val latestOnCloseController = rememberUpdatedState(onCloseController)
        val density = LocalDensity.current
        // Configure adjustResize for this window while the editor is attached, instead
        // of leaving Android free to pan the entire reader when a text field focuses.
        val ime = com.itos.coui.layout.rememberCouiImeInsets()
        // Exactly one inset owner. Union (not addition) keeps navigation/cutout and
        // IME overlap from being deducted twice. Embedded MailEditor adds no insets.
        val sheetInsets = WindowInsets.systemBars.union(WindowInsets.displayCutout).union(ime)
        val keyboardOpen = ime.getBottom(density) > 0

        // Single exit funnel: every close path goes through the editor's guarded close
        // callback (save/discard/cancel protection), never straight to a destructive path.
        val requestUnifiedClose: () -> Unit = {
            val h = latestHandle.value
            if (h != null) h.requestClose() else latestOnCloseRequest.value()
        }
        val closeHolder = rememberUpdatedState<() -> Unit>(requestUnifiedClose)

        // Let the system dismiss the IME first. The reader NavDisplay's own back
        // input is already disabled while this session exists; the next back still
        // reaches the same guarded editor-close funnel after the keyboard is gone.
        androidx.activity.compose.BackHandler(enabled = !keyboardOpen) { closeHolder.value() }
        DisposableEffect(request.sessionId) {
            latestOnCloseController.value.invoke({ closeHolder.value() })
            onDispose { latestOnCloseController.value.invoke(null) }
        }

        Box(modifier.fillMaxSize()) {
            // Scrim consumes all touches outside the sheet and routes taps to unified close protection.
            Box(
                Modifier.fillMaxSize()
                    .background(Color(0x33111823))
                    .clearAndSetSemantics {}
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = { closeHolder.value() }
                    )
            )
            Box(
                Modifier
                    .fillMaxSize()
                    .windowInsetsPadding(sheetInsets),
                contentAlignment = Alignment.BottomCenter
            ) {
                val sheetShape = RoundedCornerShape(topStart = 26.dp, topEnd = 26.dp)
                Column(
                    Modifier
                        .fillMaxWidth()
                        // Hit blocker only: the node stays a hit target for the whole panel so
                        // blank taps are never dispatched to the scrim behind it (which would
                        // close the sheet). It never consumes a change, so scrolling, text
                        // selection and clicks inside the editor are untouched.
                        .pointerInput(Unit) {
                            awaitPointerEventScope {
                                while (true) {
                                    awaitPointerEvent()
                                }
                            }
                        }
                        .layout { measurable, constraints ->
                            // Read the SAME frame's IME in measurement, after the sole
                            // inset owner has bounded the viewport. Never multiply its
                            // animated size by a second 220ms half->full animation, and
                            // never re-subtract the raw IME from these safe constraints.
                            val h = readerReplySheetHeight(constraints.maxHeight, ime.getBottom(this))
                            val placeable = measurable.measure(
                                constraints.copy(minWidth = constraints.maxWidth, minHeight = h, maxHeight = h)
                            )
                            layout(constraints.maxWidth, h) { placeable.placeRelative(0, 0) }
                        }
                        .clip(sheetShape)
                        .background(colors.surface)
                ) {
                    Box(Modifier.fillMaxWidth().weight(1f)) {
                        key(request.start.draft.id) {
                            MailEditor(
                                activity = activity,
                                start = request.start,
                                stores = stores,
                                vault = vault,
                                book = contactBook,
                                accounts = accounts,
                                embedded = true,
                                aiSource = request.aiSource,
                                embeddedTitle = request.mode.title,
                                onEmbeddedCloseHandle = { handle = it },
                                exit = onEditorFinished
                            )
                        }
                    }
                }
            }
        }
    }
}
