#!/usr/bin/env python3
"""169 layout source/wiring gates, not Compose/device/IME visual verification.

The real geometry function is exercised by ReaderReplyGeometryTest in Actions;
Python checks that production actually calls it in the same measure pass. It does
not reimplement Kotlin geometry or claim that JUnit ran on this machine.
"""
from pathlib import Path
import re
import unittest

ROOT = Path(__file__).resolve().parents[1]
MAIN = ROOT / 'app/src/main/kotlin/app/shixin/mail'


def source(name):
    return (MAIN / name).read_text(encoding='utf-8')


def between(text, start, end):
    return text.split(start, 1)[1].split(end, 1)[0]


def code(text):
    """Discard comments before negative source assertions (keep actual strings)."""
    return re.sub(r'/\*.*?\*/|//[^\n]*', '', text, flags=re.S)


class Layout169SourceTests(unittest.TestCase):
    def test_presets_are_one_equal_width_intrinsic_row_not_wrapping_or_grid(self):
        ui = code(source('PageLimitUi.kt'))
        cards = between(ui, 'Row(\n            modifier = Modifier.fillMaxWidth().height(IntrinsicSize.Min)',
                        'UnderlinedTextField(')
        for token in ('.selectableGroup()', 'Arrangement.spacedBy(8.dp)',
                      'SETTINGS_PAGE_LIMIT_PRESETS.forEach { preset ->',
                      'Modifier.weight(1f).fillMaxHeight().heightIn(min = 64.dp)',
                      'role = Role.RadioButton', 'onClick = { edit(preset.toString()) }'):
            self.assertIn(token, cards)
        for token in ('FlowRow', 'Grid', 'chunked(', 'horizontalScroll(', 'LazyRow', 'requiredWidth('):
            self.assertNotIn(token, ui)
        self.assertEqual(ui.count('SETTINGS_PAGE_LIMIT_PRESETS.forEach'), 1)
        self.assertIn('SETTINGS_PAGE_LIMIT_PRESETS = listOf(10, 25, 50, 100)', source('PageLimitModel.kt'))

    def test_count_and_unit_are_separate_lines_without_fixed_line_clipping(self):
        cards = between(code(source('PageLimitUi.kt')), 'SETTINGS_PAGE_LIMIT_PRESETS.forEach',
                        'UnderlinedTextField(')
        self.assertIn('text = preset.toString()', cards)
        self.assertIn('text = "封"', cards)
        for forbidden in ('maxLines', 'TextOverflow', 'fontSize', '.requiredHeight(', 'text = "$preset 封"'):
            self.assertNotIn(forbidden, cards)
        self.assertEqual(cards.count('textAlign = TextAlign.Center'), 2)

    def test_gray_panel_surface_cards_and_both_selection_borders(self):
        ui = code(source('PageLimitUi.kt'))
        self.assertIn('copy(surface = scheme.background)', ui)
        self.assertIn('start = 24.dp, end = 24.dp, top = 8.dp, bottom = 16.dp', ui)
        cards = between(ui, 'SETTINGS_PAGE_LIMIT_PRESETS.forEach', 'UnderlinedTextField(')
        for token in ('val accent = scheme.accentOnSurface',
                      'val border = if (selected) accent else scheme.onSurface.copy(alpha = .20f)',
                      'accent.copy(alpha = .12f).compositeOver(scheme.surface)',
                      'else scheme.surface', '.border(1.dp, border, shape)'):
            self.assertIn(token, cards)
        self.assertIn('.background(scheme.surface, RoundedCornerShape(16.dp))', cards)
        self.assertIn('.border(1.dp, scheme.onSurface.copy(alpha = .20f)', cards)

    def test_custom_header_uses_no_library_toolbar_slot_and_no_duplicate_body_title(self):
        ui = code(source('PageLimitUi.kt'))
        sheet = ui.split('BottomSheet(', 1)[1]
        self.assertIn('leadingButton = null', sheet)
        self.assertIn('trailingButton = null', sheet)
        self.assertIn('titleContent = null', sheet)
        self.assertNotIn('titleContent = {', sheet)
        slot = between(ui, 'header = {', '\n            },\n        ) {')
        self.assertEqual(slot.count('PageLimitHeader('), 1)
        self.assertIn('onCancel = dismiss', slot)
        self.assertIn('onConfirm = accept', slot)
        self.assertIn('cancelEnabled = visible.value && draft.active', slot)
        self.assertIn('confirmEnabled = enabled && visible.value && draft.active && draft.value != null', slot)
        self.assertEqual(ui.count('text = "每次收取数量"'), 1)
        body = between(ui, 'private fun PageLimitBody(', 'private fun PageLimitSheetContent(')
        self.assertNotIn('text = "每次收取数量"', body)

    def test_header_symmetric_actions_center_title_and_distinct_enabled_colors(self):
        ui = code(source('PageLimitUi.kt'))
        header = between(ui, 'private fun PageLimitHeader(', 'private fun PageLimitHeaderAction(')
        self.assertEqual(header.count('modifier = Modifier.weight(1f)'), 2)
        self.assertIn('Modifier.weight(2f).semantics { heading() }', header)
        for token in ('label = "取消", enabled = cancelEnabled, onClick = onCancel',
                      'background = Color.Transparent',
                      'foreground = if (cancelEnabled) scheme.onSurface else scheme.onSurface.copy(alpha = .38f)',
                      'label = "确定", enabled = confirmEnabled, onClick = onConfirm',
                      'background = if (confirmEnabled) scheme.accent else scheme.onSurface.copy(alpha = .10f)',
                      'foreground = if (confirmEnabled) scheme.onAccent else scheme.onSurface.copy(alpha = .38f)'):
            self.assertIn(token, header)
        action = between(ui, 'private fun PageLimitHeaderAction(', 'private fun Modifier.pageLimitHeaderTouchGuard(')
        self.assertIn('modifier.widthIn(min = 48.dp).heightIn(min = 48.dp)', action)
        self.assertIn('.clickable(enabled = enabled, role = Role.Button, onClick = onClick)', action)
        self.assertNotIn('maxLines', action)

    def test_settings_keep_library_inset_owner_with_only_bounded_nonfilling_body_weight(self):
        ui = code(source('PageLimitUi.kt'))
        for token in ('sheetHeight = null', 'scrollableContent = false', 'nestedScrollEnabled = true'):
            self.assertIn(token, ui)
        for forbidden in ('LazyColumn', 'imePadding(', 'windowInsetsPadding(',
                          'safeDrawingPadding(', 'navigationBarsPadding(', 'WindowInsets',
                          'heightFraction', '.fillMaxSize(', '.requiredHeight(', 'fill = true'):
            self.assertNotIn(forbidden, ui)
        body = between(ui, 'private fun PageLimitBody(', 'private fun PageLimitSheetContent(')
        self.assertEqual(body.count('.weight('), 1)
        self.assertEqual(body.count('.fillMaxHeight('), 1)
        self.assertIn('Modifier.weight(1f).fillMaxHeight().heightIn(min = 64.dp)', body)
        self.assertNotIn('verticalScroll(', body)
        content = between(ui, 'private fun PageLimitSheetContent(', 'private fun PageLimitHeader(')
        self.assertIn('BoxWithConstraints(Modifier.fillMaxWidth())', content)
        self.assertEqual(content.count('.weight('), 1)
        self.assertIn('else Modifier.weight(1f, fill = false).verticalScroll(scroll)', content)
        self.assertEqual(ui.count('.weight('), 5)  # cards, normal body, 3 horizontal header slots
        self.assertEqual(ui.count('.fillMaxHeight('), 1)

    def test_low_height_switch_has_stable_header_and_body_and_exactly_one_runtime_scroller(self):
        ui = code(source('PageLimitUi.kt'))
        content = between(ui, 'private fun PageLimitSheetContent(', 'private fun PageLimitHeader(')
        self.assertIn('val scroll = rememberScrollState()', content)
        self.assertEqual(ui.count('rememberScrollState()'), 1)
        self.assertIn('val fontScale = LocalDensity.current.fontScale', content)
        self.assertIn('val scrollHeader = pageLimitScrollHeader(maxHeight.value, maxWidth.value, fontScale)', content)
        self.assertEqual(content.count('pageLimitScrollHeader('), 1)
        # One call site per slot; switch modifiers, never branch composition/focus.
        expected = '''Column(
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
        }'''
        self.assertIn(expected, content)
        self.assertEqual(content.count('header(!scrollHeader)'), 1)
        self.assertEqual(content.count('body()'), 1)
        self.assertEqual(ui.count('PageLimitBody('), 2)  # one call plus declaration
        self.assertEqual(ui.count('PageLimitHeader('), 2)
        self.assertEqual(ui.count('verticalScroll('), 2)
        for forbidden in ('if (scrollHeader) {', 'key(', 'rememberSaveable', 'LaunchedEffect',
                          'heightIn(', 'fillMaxHeight(', 'requiredHeight(', 'screenHeight'):
            self.assertNotIn(forbidden, content)

    def test_only_fixed_header_guards_touches_while_fallback_uses_standard_scroll(self):
        ui = code(source('PageLimitUi.kt'))
        slot = between(ui, 'header = {', '\n            },\n        ) {')
        self.assertTrue(slot.startswith(' protectTouches ->'))
        self.assertIn('protectTouches = protectTouches,', slot)
        content = between(ui, 'private fun PageLimitSheetContent(', 'private fun PageLimitHeader(')
        self.assertIn('header: @Composable (Boolean) -> Unit,', content)
        self.assertEqual(content.count('header(!scrollHeader)'), 1)
        self.assertNotIn('pageLimitHeaderTouchGuard', content)
        self.assertNotIn('pointerInput', content)
        header = between(ui, 'private fun PageLimitHeader(', 'private fun PageLimitHeaderAction(')
        self.assertIn('protectTouches: Boolean,', header)
        # Fixed=true installs the existing Initial guard; fallback=false adds no
        # pointer handler, leaving header drags to the outer verticalScroll.
        self.assertIn('.then(if (protectTouches) Modifier.pageLimitHeaderTouchGuard() else Modifier)', header)
        self.assertEqual(header.count('pageLimitHeaderTouchGuard()'), 1)
        self.assertEqual(ui.count('pageLimitHeaderTouchGuard()'), 2)  # call plus declaration
        self.assertIn('nestedScrollEnabled = true,', ui)
        self.assertNotIn('draggable = false', ui)

    def test_low_height_policy_is_production_pure_threshold_not_a_python_geometry_model(self):
        policy = code(source('PageLimitLayoutPolicy.kt'))
        for token in ('internal fun pageLimitScrollHeader(availableHeightDp: Float, availableWidthDp: Float, fontScale: Float): Boolean',
                      'if (!availableHeightDp.isFinite() || availableHeightDp <= 0f) return true',
                      'if (!availableWidthDp.isFinite() || availableWidthDp <= 0f) return true',
                      'val textScale = if (fontScale.isFinite()) fontScale.coerceAtLeast(1f) else 1f',
                      'val widthScale = (320f / availableWidthDp).coerceAtLeast(1f)',
                      'val minimumFixedHeight = 160f * textScale * widthScale',
                      'return availableHeightDp < minimumFixedHeight'):
            self.assertIn(token, policy)
        for forbidden in ('android.', 'androidx.', 'remember', 'mutableState', 'screenHeight'):
            self.assertNotIn(forbidden, policy)

    def test_eight_low_height_junit_cases_call_real_production_policy(self):
        tests = (ROOT / 'app/src/test/kotlin/app/shixin/mail/PageLimitLayoutPolicyTest.kt').read_text()
        methods = re.findall(r'@Test\s+fun\s+(\w+)\(', tests)
        expected = {
            'fixedHeaderBoundaryIsInclusiveAndOnlyLowHeightFallsBack',
            'tinyLandscapeImeViewportsScrollTheWholeContent',
            'largeFontReservesMoreRoomBeforeFixingTheHeader',
            'narrowActionSlotsAccountForWrappingAndCombineWithTextScale',
            'smallTextOrExtraWideWindowDoesNotShrinkTheMinimumBodyReserve',
            'invalidOrEmptyConstraintsFailTowardOneWholeContentScroller',
            'malformedFontScaleUsesConservativeBaselineRatherThanNanComparison',
            'largerFontsOrNarrowerWindowsCannotReturnToFixedAtTheSameHeight',
        }
        self.assertEqual(set(methods), expected)
        self.assertEqual(len(methods), len(expected))
        self.assertNotRegex(tests, r'fun\s+pageLimitScrollHeader\s*\(')
        self.assertGreaterEqual(tests.count('pageLimitScrollHeader('), 23)
        for token in ('159.99f', '160f', '239.99f', '240f', '319.99f', '320f',
                      'Float.NaN', 'Float.POSITIVE_INFINITY', 'Float.NEGATIVE_INFINITY',
                      'for (height in 0..159)', 'for (height in 1..500)'):
            self.assertIn(token, tests)

    def test_header_initial_pass_accumulates_slop_and_consumes_only_pressed_moves(self):
        ui = code(source('PageLimitUi.kt'))
        header = between(ui, 'private fun PageLimitHeader(', 'private fun PageLimitHeaderAction(')
        self.assertIn('.pageLimitHeaderTouchGuard()', header)
        self.assertIn('.padding(horizontal = 24.dp, vertical = 4.dp)', header)
        self.assertEqual(ui.count('heading()'), 1)
        for forbidden in ('toolbar', 'titleContent', 'verticalScroll(', 'windowInsetsPadding('):
            self.assertNotIn(forbidden, header)
        guard = ui.split('private fun Modifier.pageLimitHeaderTouchGuard()', 1)[1]
        for token in ('pointerInput(Unit)', 'awaitEachGesture',
                      'awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)',
                      'var pointer = down.id', 'var displacement = Offset.Zero',
                      'viewConfiguration.touchSlop', 'PointerType.Mouse', '(0.125f / 18f)',
                      'awaitPointerEvent(PointerEventPass.Initial)',
                      'event.changes.firstOrNull { it.id == pointer }',
                      'if (primary == null || !primary.pressed)',
                      'event.changes.firstOrNull { it.pressed }?.let { pointer = it.id }',
                      'displacement += primary.positionChangeIgnoreConsumed()',
                      'val distance = displacement.getDistance()',
                      'if (distance > 0f && distance >= slop) ownsDrag = true',
                      'if (ownsDrag)',
                      'if (change.pressed && change.previousPressed && change.positionChangeIgnoreConsumed() != Offset.Zero)',
                      'change.consume()', 'while (event.changes.any { it.pressed })'):
            self.assertIn(token, guard)
        self.assertEqual(guard.count('Offset.Zero'), 2)
        self.assertEqual(guard.count('.consume()'), 1)
        self.assertEqual(guard.count('PointerEventPass.Initial'), 2)
        self.assertEqual(guard.count('ownsDrag = false'), 1)
        self.assertLess(guard.index('displacement += '), guard.index('if (ownsDrag)'))
        for forbidden in ('down.consume()', 'PointerEventPass.Main', 'awaitPointerEvent()',
                          'detectDragGestures', 'detectTapGestures', 'return@pointerInput'):
            self.assertNotIn(forbidden, guard)

    def test_reply_uses_scoped_coui_ime_with_one_union_owner(self):
        host = code(source('ReaderReplyUi.kt').split('internal fun ReaderReplySheetHost(', 1)[1])
        self.assertEqual(host.count('rememberCouiImeInsets()'), 1)
        self.assertIn('val ime = com.itos.coui.layout.rememberCouiImeInsets()', host)
        self.assertIn('WindowInsets.systemBars.union(WindowInsets.displayCutout).union(ime)', host)
        self.assertEqual(host.count('.windowInsetsPadding('), 1)
        self.assertIn('.windowInsetsPadding(sheetInsets)', host)
        for forbidden in ('imePadding(', 'navigationBarsPadding(', 'safeDrawingPadding(',
                          'WindowInsets.ime', '.add(ime)', 'consumeWindowInsets('):
            self.assertNotIn(forbidden, host)

    def test_reply_height_reads_current_measure_constraints_and_same_frame_ime(self):
        host = code(source('ReaderReplyUi.kt').split('internal fun ReaderReplySheetHost(', 1)[1])
        measure = between(host, '.layout { measurable, constraints ->', '.clip(sheetShape)')
        self.assertIn('val h = readerReplySheetHeight(constraints.maxHeight, ime.getBottom(this))', measure)
        self.assertIn('constraints.copy(minWidth = constraints.maxWidth, minHeight = h, maxHeight = h)', measure)
        self.assertIn('layout(constraints.maxWidth, h) { placeable.placeRelative(0, 0) }', measure)
        self.assertLess(host.index('.windowInsetsPadding(sheetInsets)'), host.index('.layout { measurable'))
        for forbidden in ('targetFraction', 'progress', 'Animatable', 'animateFloat', 'animateContentSize',
                          'heightFraction', 'LocalConfiguration', 'screenHeight', 'imeAnimationTarget',
                          'imeAnimationSource', 'ReaderSheetDetent', 'LaunchedEffect('):
            self.assertNotIn(forbidden, host)
        self.assertEqual(host.count('readerReplySheetHeight('), 1)

    def test_real_geometry_fills_positive_ime_and_only_closed_half_without_resubtraction(self):
        geometry = code(source('ReaderReplyGeometry.kt'))
        self.assertIn('private const val ReaderReplyHalfFraction = .56f', geometry)
        self.assertIn('internal fun readerReplySheetHeight(availableHeightPx: Int, imeBottomPx: Int): Int', geometry)
        self.assertIn('val available = availableHeightPx.coerceAtLeast(0)', geometry)
        self.assertIn('if (available == 0 || imeBottomPx > 0) return available', geometry)
        self.assertIn('return (available * ReaderReplyHalfFraction).roundToInt().coerceIn(1, available)', geometry)
        for forbidden in (' - ', 'Animatable', 'animate', 'android.', 'androidx.', 'mutableState', 'remember('):
            self.assertNotIn(forbidden, geometry)

    def test_eight_junit_cases_call_production_geometry_not_python_model(self):
        tests = (ROOT / 'app/src/test/kotlin/app/shixin/mail/ReaderReplyGeometryTest.kt').read_text()
        methods = re.findall(r'@Test\s+fun\s+(\w+)\(', tests)
        expected = {
            'closedPortraitStartsAtHalfWithoutAZeroHeightEntranceFrame',
            'dockedImeFillsTheEntireAvailablePortraitViewport',
            'navigationAndImeOverlapAreNotDeductedAgain',
            'landscapeWithTallImeDoesNotSubtractImeFromSmallConstraints',
            'everyOpeningAndClosingImeFrameFillsAvailableHeight',
            'orientationOrWindowResizeDoesNotReuseAnOldWindowHeight',
            'emptyAndVerySmallSafeViewportsStayWithinConstraints',
            'largeAvailableHeightRemainsBoundedWithoutIntegerOverflow',
        }
        self.assertEqual(set(methods), expected)
        self.assertEqual(len(methods), len(expected))
        self.assertNotRegex(tests, r'fun\s+readerReplySheetHeight\s*\(')
        self.assertGreaterEqual(tests.count('readerReplySheetHeight('), 20)
        for token in ('for ((imeBottom, available) in frames)', 'for (available in 0..64)',
                      'listOf(0, 1, 32, 480)', 'Int.MAX_VALUE', 'assertEquals(680, readerReplySheetHeight(680, 480))'):
            self.assertIn(token, tests)

    def test_back_first_hides_ime_and_every_close_uses_guarded_funnel(self):
        host = code(source('ReaderReplyUi.kt').split('internal fun ReaderReplySheetHost(', 1)[1])
        for token in ('val keyboardOpen = ime.getBottom(density) > 0',
                      'BackHandler(enabled = !keyboardOpen) { closeHolder.value() }',
                      'if (h != null) h.requestClose() else latestOnCloseRequest.value()',
                      'val closeHolder = rememberUpdatedState<() -> Unit>(requestUnifiedClose)',
                      'latestOnCloseController.value.invoke({ closeHolder.value() })',
                      'onDispose { latestOnCloseController.value.invoke(null) }',
                      'onClick = { closeHolder.value() }', 'onEmbeddedCloseHandle = { handle = it }',
                      'key(request.sessionId)', 'key(request.start.draft.id)'):
            self.assertIn(token, host)
        self.assertEqual(host.count('latestOnCloseRequest.value()'), 1)
        editor = code(source('ComposeMail.kt'))
        self.assertIn('BackHandler(enabled = !embedded) { onEditorBack() }', editor)
        self.assertIn('if (embedded && onEmbeddedCloseHandle != null)', editor)

    def test_scrim_hit_blocker_clip_and_single_embedded_editor_stay_present(self):
        host = code(source('ReaderReplyUi.kt').split('internal fun ReaderReplySheetHost(', 1)[1])
        for token in ('.background(Color(0x33111823))', '.clearAndSetSemantics {}',
                      '.pointerInput(Unit)', 'awaitPointerEventScope', 'awaitPointerEvent()',
                      '.clip(sheetShape)', 'RoundedCornerShape(topStart = 26.dp, topEnd = 26.dp)',
                      'embedded = true', 'exit = onEditorFinished'):
            self.assertIn(token, host)
        self.assertEqual(host.count('MailEditor('), 1)
        for forbidden in ('verticalScroll(', 'LazyColumn', '.consume()', 'detectTapGestures', 'Popup('):
            self.assertNotIn(forbidden, host)
        editor = code(source('ComposeMail.kt'))
        self.assertIn('.then(if (embedded) Modifier else Modifier.safeDrawingPadding().imePadding())', editor)
        embedded = between(editor, 'if (embedded) {\n            Column(', '\n        } else {')
        self.assertEqual(embedded.count('.verticalScroll('), 1)
        self.assertNotIn('.imePadding(', embedded)
        self.assertNotIn('windowInsetsPadding(', embedded)

    def test_workflow_runs_layout_gate_once_separately_without_touching_ai_gates(self):
        workflow = (ROOT / '.github/workflows/apk.yml').read_text()
        self.assertEqual(workflow.count('python3 -B tools/test_layout169.py -v'), 1)
        self.assertIn('Run layout 169 source gates', workflow)
        self.assertIn("echo '== tools/test_layout169.py (source gates, not device/functional tests) =='", workflow)
        self.assertEqual(workflow.count("python3 -B -m unittest discover -s tools -p 'test_ai_*.py' -v"), 1)
        self.assertEqual(workflow.count('python3 -B tools/test_settings168.py -v'), 1)
        self.assertEqual(workflow.count('python3 -B tools/test_loading167.py -v'), 1)
        self.assertIn('tee -a evaluation/tool-tests.log', workflow)
        signer = between(workflow, '\n  sign:\n', '\n  cleanup:\n')
        self.assertIn('environment: shixin-release', signer)
        self.assertNotIn('actions/checkout', signer)
        self.assertNotIn('gradlew', signer)


if __name__ == '__main__':
    unittest.main(verbosity=2)
