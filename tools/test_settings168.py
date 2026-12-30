#!/usr/bin/env python3
"""168 settings source/wiring gates; stdlib only, no JVM or device.

These complement PageLimitModelTest/SettingsChoiceModelTest in Actions. They do
not establish rendered sheet height, Compose timing, IME or accessibility behavior.
"""
from pathlib import Path
import re
import unittest

ROOT = Path(__file__).resolve().parents[1]
SOURCE = ROOT / 'app/src/main/kotlin/app/shixin/mail'


def source(name):
    return (SOURCE / name).read_text(encoding='utf-8')


def between(text, start, end):
    return text.split(start, 1)[1].split(end, 1)[0]


class Settings168SourceTests(unittest.TestCase):
    def test_page_limit_caller_wires_explicit_confirmation_to_existing_persistence(self):
        controls = between(source('SettingsControls.kt'), '@Composable internal fun PageLimit(', '// The icon module')
        self.assertIn('PageLimitSheet(', controls)
        self.assertIn('selection = selection', controls)
        self.assertIn('onConfirm = { value ->', controls)
        self.assertIn('if (currentEnabled && value in SETTINGS_PAGE_LIMIT_RANGE) currentCommit(value)', controls)
        self.assertIn('val currentCommit by rememberUpdatedState(commit)', controls)
        self.assertNotIn('SettingsChoiceSheet(', controls)
        self.assertNotIn('if (visible.value)', controls)
        self.assertIn('onClick = { if (currentEnabled) visible.value = true }', controls)
        activity = source('MainActivity.kt')
        self.assertRegex(activity, r'PageLimit\(count, !busy\) \{ value ->\s*count = value\s*'
                         r'prefs\.edit\(\)\.putInt\("count", value\)\.apply\(\)')

    def test_presets_replace_dead_hundred_row_list_but_keep_custom_range(self):
        model = source('PageLimitModel.kt')
        self.assertRegex(model, r'SETTINGS_PAGE_LIMIT_PRESETS = listOf\(10, 25, 50, 100\)')
        selection = source('SettingsChoiceModel.kt')
        self.assertIn('SETTINGS_PAGE_LIMIT_RANGE = 1..100', selection)
        self.assertIn('SETTINGS_PAGE_LIMIT_DEFAULT = 50', selection)
        self.assertIn('if (limit in SETTINGS_PAGE_LIMIT_RANGE) limit else SETTINGS_PAGE_LIMIT_DEFAULT', selection)
        for name in ('SettingsControls.kt', 'SettingsChoiceModel.kt', 'SettingsChoiceUi.kt', 'PageLimitUi.kt'):
            self.assertNotIn('settingsPageLimitOptions', source(name))
        self.assertNotIn('SETTINGS_PAGE_LIMIT_RANGE.map', selection)

    def test_custom_input_validates_whole_ascii_number_without_paste_reinterpretation(self):
        parser = between(source('PageLimitModel.kt'), 'internal fun parseSettingsPageLimitInput(', '/** Per-opening draft')
        self.assertIn("input.length !in 1..3 || input.any { it !in '0'..'9' }", parser)
        self.assertIn('return null', parser)
        self.assertIn('input.toIntOrNull()?.takeIf { it in SETTINGS_PAGE_LIMIT_RANGE }', parser)
        for forbidden in ('.filter', '.take(', '.trim(', '.coerceIn('):
            self.assertNotIn(forbidden, parser)

    def test_draft_never_persists_edits_and_confirm_requires_all_current_guards(self):
        model = source('PageLimitModel.kt')
        self.assertIn('val value: Int? get() = parseSettingsPageLimitInput(input)', model)
        self.assertIn('fun edit(input: String): PageLimitDraft = if (active) copy(input = input) else this', model)
        self.assertIn('fun close(): PageLimitDraft = copy(active = false)', model)
        self.assertIn('if (!active || !enabled || !visible) return null', model)
        self.assertIn('return value?.let { PageLimitConfirmation(close(), it) }', model)
        self.assertIn('PageLimitDraft(settingsPageLimitSelection(selection).toString())', model)
        for forbidden in ('SharedPreferences', 'prefs.', 'commit(', 'save(', 'LocalVault'):
            self.assertNotIn(forbidden, model)

    def test_every_open_resets_from_selection_without_overwriting_active_draft(self):
        ui = source('PageLimitUi.kt')
        self.assertIn('val openings = remember { PageLimitOpenings() }', ui)
        self.assertIn('val opening = remember(visible.value) { openings.replace(selection, visible.value) }', ui)
        self.assertIn('val draftState = remember(opening) { mutableStateOf(opening.draft) }', ui)
        self.assertIn('val draft = draftState.value', ui)
        self.assertNotRegex(ui, r'var\s+(?:draft|opening)\s+by\s+remember')
        self.assertNotIn('remember(visible.value, selection)', ui)
        self.assertNotIn('rememberSaveable', ui)
        self.assertIn('val currentEnabled by rememberUpdatedState(enabled)', ui)
        self.assertIn('val currentOnConfirm by rememberUpdatedState(onConfirm)', ui)

    def test_cancel_back_outside_and_busy_all_close_without_confirmation(self):
        ui = source('PageLimitUi.kt')
        dismiss = between(ui, 'val dismiss = {', 'val accept = {')
        self.assertIn('opening.dismiss(visible.value, onClose = close)', dismiss)
        close = between(ui, 'val close = {', 'val dismiss = {')
        self.assertIn('draftState.value = opening.draft', close)
        self.assertIn('visible.value = false', close)
        self.assertNotIn('OnConfirm', dismiss + close)
        self.assertNotIn('.confirm(', dismiss + close)
        model_dismiss = between(source('PageLimitModel.kt'), 'fun dismiss(', 'fun accept(')
        self.assertIn('if (!draft.active || !visible) return', model_dismiss)
        self.assertLess(model_dismiss.index('invalidate()'), model_dismiss.index('onClose()'))
        self.assertNotIn('onConfirm', model_dismiss)
        self.assertIn('BackHandler(enabled = visible.value) { dismiss() }', ui)
        self.assertIn('onDismissRequest = dismiss', ui)
        self.assertIn('if (!enabled && visible.value) dismiss()', ui)
        self.assertIn('label = "取消", onClick = dismiss', ui)
        self.assertEqual(ui.count('currentOnConfirm('), 1)

    def test_only_valid_explicit_accept_consumes_before_external_callback(self):
        accept = between(source('PageLimitUi.kt'), 'val accept = {', 'val edit:')
        for token in ('opening.accept(', 'enabled = currentEnabled', 'visible = visible.value',
                      'onClose = close', 'onConfirm = { currentOnConfirm(it) }'):
            self.assertIn(token, accept)
        model_accept = source('PageLimitModel.kt').split('fun accept(', 1)[1]
        self.assertIn('val confirmation = draft.confirm(enabled, visible) ?: return', model_accept)
        order = [model_accept.index(t) for t in ('draft = confirmation.closedDraft', 'onClose()',
                                                'onConfirm(confirmation.value)')]
        self.assertEqual(order, sorted(order))
        close = between(source('PageLimitUi.kt'), 'val close = {', 'val dismiss = {')
        self.assertLess(close.index('draftState.value = opening.draft'), close.index('visible.value = false'))
        ui = source('PageLimitUi.kt')
        self.assertIn('label = "确定", onClick = accept', ui)
        self.assertIn('enabled = enabled && visible.value && draft.active && draft.value != null', ui)

    def test_presets_edit_only_local_draft_with_accessible_wrapping_targets(self):
        presets = between(source('PageLimitUi.kt'), 'FlowRow(', 'UnderlinedTextField(')
        for token in ('selectableGroup()', 'SETTINGS_PAGE_LIMIT_PRESETS.forEach',
                      'val selected = draft.value == preset', 'Role.RadioButton',
                      'Modifier.heightIn(min = 48.dp)', 'enabled = enabled && visible.value && draft.active',
                      'onClick = { edit(preset.toString()) }'):
            self.assertIn(token, presets)
        for forbidden in ('currentOnConfirm(', 'accept()', 'visible.value = false', 'LazyColumn'):
            self.assertNotIn(forbidden, presets)

    def test_input_can_clear_reports_errors_and_has_numeric_keyboard_without_auto_focus(self):
        field = source('PageLimitUi.kt').split('UnderlinedTextField(', 1)[1]
        for token in ('value = draft.input', 'onValueChange = edit',
                      'enabled = enabled && visible.value && draft.active', 'KeyboardType.Number',
                      'autoFocus = false', 'minLines = 1', 'maxLines = 1',
                      'counter = draft.error', 'counterIsError = draft.error != null',
                      'contentDescription = "自定义数量，1 至 100 封"'):
            self.assertIn(token, field)
        for forbidden in ('isNotEmpty()', '.filter(', '.take(', 'accept()', 'currentOnConfirm('):
            self.assertNotIn(forbidden, field)
        model = source('PageLimitModel.kt')
        self.assertIn('input.isEmpty() -> "请输入 1–100 的整数"', model)
        self.assertIn('else -> "数量须为 1–100 的整数"', model)

    def test_opening_owns_hidden_and_retired_state_and_shared_edit_guard(self):
        model = source('PageLimitModel.kt')
        replace = between(model, 'fun replace(', '/**\n * Capture this object')
        self.assertLess(replace.index('current?.invalidate()'), replace.index('PageLimitOpening(selection, visible)'))
        self.assertIn('PageLimitDraft.open(selection).let { if (visible) it else it.close() }', model)
        edit = between(model, 'fun edit(input: String, enabled:', '// Dismissal')
        self.assertIn('if (!draft.active || !enabled || !visible) return false', edit)
        self.assertLess(edit.index('return false'), edit.index('draft = draft.edit(input)'))
        ui = source('PageLimitUi.kt')
        edit_ui = between(ui, 'val edit: (String) -> Unit =', 'BackHandler(')
        self.assertIn('if (opening.edit(input, currentEnabled, visible.value))', edit_ui)
        self.assertIn('draftState.value = opening.draft', edit_ui)
        self.assertIn('enabled = visible.value && draft.active', ui)
        self.assertNotIn('var draft by', ui)

    def test_junit_exercises_production_opening_callbacks_not_only_immutable_drafts(self):
        tests = (ROOT / 'app/src/test/kotlin/app/shixin/mail/PageLimitModelTest.kt').read_text()
        for token in ('val opening = openings.replace(selection, visible)',
                      'opening.edit(input, enabled, visible)', 'opening.dismiss(visible, close)',
                      'opening.accept(enabled, visible, close)',
                      'fun consumedOpeningCallbacksCannotCloseSubmitOrEditReopenedSheet()',
                      'fun hiddenStageStartsInactiveAndItsCallbacksStayInertAfterReopen()',
                      'fun externalHideRetiresOpeningWithoutDependingOnDismissOrAHiddenStageCallback()',
                      'fun confirmationConsumesOnceBeforeCloseAndReentrantExternalCallbacks()',
                      'fun invalidHiddenAndDisabledCallbacksNeverSaveAndDisableCanStillCancel()',
                      'fun cancellationBeforeAnySelectionChangeNeverSaves()'):
            self.assertIn(token, tests)
        old_callbacks = between(tests, 'fun consumedOpeningCallbacksCannotCloseSubmitOrEditReopenedSheet()',
                                'fun hiddenStageStartsInactiveAndItsCallbacksStayInertAfterReopen()')
        for token in ('val b = sheet.compose(99)', 'a.dismiss()', 'a.accept()', 'a.edit("88")',
                      'assertEquals("99", b.opening.draft.input)', 'assertEquals(emptyList<Int>(), sheet.saved)'):
            self.assertIn(token, old_callbacks)

    def test_both_sheets_wrap_use_coui_scroll_and_own_insets_not_fixed_height(self):
        for name in ('SettingsChoiceUi.kt', 'PageLimitUi.kt'):
            with self.subTest(file=name):
                ui = source(name)
                self.assertEqual(ui.count('BottomSheet('), 1)
                self.assertIn('sheetHeight = null', ui)
                self.assertIn('nestedScrollEnabled = true', ui)
                self.assertIn('scrollableContent = true', ui)
                self.assertIn('backdrop = null', ui)
                self.assertIn('material = null', ui)
                for forbidden in ('LocalConfiguration', 'heightFraction', 'fillMaxHeight(',
                                  'fill = true', 'LazyColumn', 'verticalScroll(',
                                  'navigationBarsPadding(', 'imePadding(', 'WindowInsets'):
                    self.assertNotIn(forbidden, ui)
                # Horizontal label weight is intentional; no Column may force vertical fill.
                self.assertNotRegex(ui, r'Column\([^\n]*\.weight\(')

    def test_sheets_stay_mounted_to_allow_coui_exit_and_tappable_header_actions(self):
        controls = source('SettingsControls.kt')
        for section in (between(controls, '@Composable internal fun PageLimit(', '// The icon module'),
                        between(controls, '@Composable internal fun ImagePreference(', '@Composable internal fun Back(')):
            self.assertNotIn('if (visible.value)', section)
        for name in ('PageLimitUi.kt', 'SettingsChoiceUi.kt'):
            ui = source(name)
            self.assertNotRegex(ui, r'if\s*\(\s*!?visible\.value\s*\)\s*(?:return|\{\s*BottomSheet)')
        toolbar = between(source('PageLimitUi.kt'), 'leadingButton = CouiSheetButton(', 'titleContent = null,')
        self.assertEqual(toolbar.count('modifier = Modifier.heightIn(min = 48.dp)'), 2)

    def test_remote_image_options_remain_exact_and_wired_to_real_setting(self):
        model = source('SettingsChoiceModel.kt')
        expected = [(0, '每封手动加载'), (1, '仅 WLAN 自动加载'), (2, '始终自动加载'), (3, '不加载')]
        actual = [(int(value), label) for value, label in re.findall(r'SettingsChoiceOption\((\d+), "([^"]+)"\)', model)]
        self.assertEqual(actual, expected)
        controls = source('SettingsControls.kt').split('@Composable internal fun ImagePreference(', 1)[1]
        self.assertIn('SettingsChoiceSheet(', controls)
        self.assertIn('options = REMOTE_IMAGE_OPTIONS', controls)
        self.assertIn('selectedValue = selection', controls)
        self.assertIn('if (REMOTE_IMAGE_OPTIONS.any { it.value == value }) currentChange(value)', controls)
        self.assertIn('ImagePreference(imageMode){imageMode=it;prefs.edit().putInt("remoteImages",it).apply()}', source('MainActivity.kt'))

    def test_remote_radio_is_one_selectable_row_with_decorative_button_and_wrapping_label(self):
        ui = source('SettingsChoiceUi.kt')
        self.assertEqual(ui.count('.selectable('), 1)
        self.assertEqual(ui.count('role = Role.RadioButton'), 1)
        self.assertIn('.selectableGroup()', ui)
        self.assertIn('heightIn(min = 52.dp)', ui)
        button = between(ui, 'RadioButton(', 'Spacer(')
        self.assertNotIn('onClick =', button)
        self.assertIn('enabled = enabled && visible.value', button)
        label = ui.split('text = option.label,', 1)[1]
        self.assertIn('Modifier.weight(1f)', label)
        self.assertNotIn('maxLines = 1', label)
        self.assertNotIn('pendingSelection', ui)
        self.assertIn('val selected = option.value == selectedValue', ui)

    def test_remote_selection_closes_before_single_callback_and_dismiss_never_selects(self):
        ui = source('SettingsChoiceUi.kt')
        click = between(ui, 'onClick = {', '},\n                            )')
        self.assertIn('if (!currentEnabled || !visible.value || !acceptingInput) return@selectable', click)
        self.assertIn('var acceptingInput by remember(visible.value) { mutableStateOf(visible.value) }', ui)
        self.assertIn('enabled = enabled && visible.value && acceptingInput', ui)
        self.assertLess(click.index('acceptingInput = false'), click.index('visible.value = false'))
        self.assertLess(click.index('visible.value = false'), click.index('currentOnSelect(option.value)'))
        self.assertEqual(ui.count('currentOnSelect('), 1)
        dismiss = between(ui, 'val dismiss = {', 'BackHandler(')
        self.assertIn('currentOnDismiss()', dismiss)
        self.assertNotIn('currentOnSelect', dismiss)
        self.assertIn('BackHandler(enabled = visible.value) { dismiss() }', ui)
        self.assertIn('onDismissRequest = dismiss', ui)
        self.assertIn('if (!enabled && visible.value) dismiss()', ui)

    def test_ci_discovers_all_ai_once_and_has_separate_settings_gate_without_signer_changes(self):
        workflow = (ROOT / '.github/workflows/apk.yml').read_text()
        self.assertEqual(workflow.count("python3 -B -m unittest discover -s tools -p 'test_ai_*.py' -v"), 1)
        self.assertTrue((ROOT / 'tools/test_ai_reply_compact.py').is_file())
        self.assertEqual(workflow.count('python3 -B tools/test_settings168.py -v'), 1)
        self.assertIn('Run settings 168 source gates', workflow)
        self.assertIn('tee -a evaluation/tool-tests.log', workflow)
        signer = between(workflow, '\n  sign:\n', '\n  cleanup:\n')
        self.assertNotIn('actions/checkout', signer)
        self.assertNotIn('gradlew', signer)
        self.assertIn('environment: shixin-release', signer)


if __name__ == '__main__':
    unittest.main(verbosity=2)
