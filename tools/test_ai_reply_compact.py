#!/usr/bin/env python3
"""Compact reply source/wiring guards; stdlib only, no JVM, APK or network.

These supplement (not replace) AiReplyPresentationTest and device accessibility/
IME checks. Source guards cannot prove rendered geometry or Compose scheduling.
"""
from pathlib import Path
import re
import unittest

ROOT = Path(__file__).resolve().parents[1]
SOURCE = ROOT / "app/src/main/kotlin/app/shixin/mail"
UI = (SOURCE / "AiMailUi.kt").read_text()
EDITOR = (SOURCE / "ComposeMail.kt").read_text()
PRESENTATION = (SOURCE / "AiReplyPresentation.kt").read_text()
REPLY = UI.split("internal fun AiReplyInlineAssistant(", 1)[1]


def between(source, start, end):
    return source.split(start, 1)[1].split(end, 1)[0]


class AiReplyCompactSourceTest(unittest.TestCase):
    def test_intent_is_two_line_minimum_without_a_nested_scroll_ceiling(self):
        field = between(REPLY, "com.itos.coui.textfield.TextField(", "if (shouldShowAiReplyIntentCount")
        for token in ("value = intent", "onValueChange = { updateIntent(it) }",
                      "minLines = 2", "maxLines = Int.MAX_VALUE",
                      '.semantics { contentDescription = "回复要求" }',
                      '.onFocusChanged { intentFocused = it.hasFocus }'):
            self.assertIn(token, field)
        self.assertNotIn("Field(", field.replace("TextField(", ""))
        update = between(REPLY, "fun updateIntent(", "fun updateOptions(")
        self.assertIn("next.length > AI_REPLY_INTENT_LIMIT && next.length >= intent.length", update)
        self.assertLess(update.index("return"), update.index("intent = next"))
        self.assertIn("clearResult()", update)
        self.assertIn("internal const val AI_REPLY_INTENT_LIMIT = 1400", PRESENTATION)

    def test_intent_count_only_while_focused_or_near_limit(self):
        self.assertIn("var intentFocused by remember { mutableStateOf(false) }", REPLY)
        self.assertIn("if (shouldShowAiReplyIntentCount(intentFocused, intent.length))", REPLY)
        self.assertIn('text = "${intent.length}/$AI_REPLY_INTENT_LIMIT"', REPLY)
        self.assertRegex(PRESENTATION, r"AI_REPLY_INTENT_COUNT_THRESHOLD = 1200\b")
        self.assertRegex(PRESENTATION, r"shouldShowAiReplyIntentCount\(focused: Boolean, length: Int\): Boolean =\s*"
                         r"focused \|\| length >= AI_REPLY_INTENT_COUNT_THRESHOLD")

    def test_quick_intents_wrap_and_only_update_intent(self):
        tags = between(REPLY, "AI_REPLY_QUICK_INTENTS.forEach", "if (currentResult != null)")
        self.assertIn("ReplyIntentTag(quick.label, enabled, intent.contains(quick.text))", tags)
        self.assertIn("updateIntent(appendAiReplyQuickIntent(intent, quick))", tags)
        for forbidden in ("startRequest(", "requestAiMail(", "applyResult(", "latestOnApply("):
            self.assertNotIn(forbidden, tags)
        prefix = REPLY[:REPLY.index("AI_REPLY_QUICK_INTENTS.forEach")]
        self.assertIn("FlowRow(", prefix)
        self.assertIn("horizontalArrangement = Arrangement.spacedBy(8.dp)", prefix)
        self.assertIn("verticalArrangement = Arrangement.spacedBy(4.dp)", prefix)
        append = between(PRESENTATION, "internal fun appendAiReplyQuickIntent", "/** Unknown/custom")
        self.assertIn("intent.contains(quick.text) -> intent", append)
        self.assertIn('intent.trimEnd() + "\\n" + quick.text', append)
        self.assertIn(".take(AI_REPLY_INTENT_LIMIT)", append)

    def test_light_tags_and_secondary_actions_have_48dp_accessible_targets(self):
        action = between(REPLY, "private fun ReplyTextAction(", "private fun ReplyIntentTag(")
        self.assertIn(".sizeIn(minWidth = 48.dp, minHeight = 48.dp)", action)
        self.assertIn(".clickable(enabled = enabled, role = Role.Button, onClick = click)", action)
        self.assertNotIn("fillMaxWidth", action)
        self.assertNotIn("Action(", action.replace("ReplyTextAction(", ""))
        tag = REPLY.split("private fun ReplyIntentTag(", 1)[1]
        self.assertIn("ReplyTextAction(", tag)
        self.assertIn(".semantics { this.selected = selected }", tag)
        self.assertIn(".border(1.dp, colors.outlineVariant, shape)", tag)

    def test_adjustment_is_local_default_collapsed_and_does_not_reset_choices(self):
        self.assertIn("var optionsExpanded by remember { mutableStateOf(false) }", REPLY)
        toggle = between(REPLY, 'label = if (optionsExpanded)', "if (optionsExpanded) {")
        self.assertIn("{ optionsExpanded = !optionsExpanded }", toggle)
        for forbidden in ("options =", "updateOptions(", "clearResult(", "startRequest(", "vault."):
            self.assertNotIn(forbidden, toggle)
        choices = between(REPLY, "if (optionsExpanded) {", "// One pre-generation disclosure")
        self.assertEqual(choices.count("ChoiceRow("), 3)
        self.assertEqual(choices.count("updateOptions("), 3)
        for title in ("回复长度", "语气", "语言"):
            self.assertIn(f'title = "{title}"', choices)
        self.assertIn("var options by remember { mutableStateOf(accepted?.options ?: defaultAiTaskOptions()) }", REPLY)
        self.assertNotIn("rememberSaveable", REPLY)

    def test_summary_displays_real_custom_options_without_changing_them(self):
        self.assertIn("text = aiReplyOptionsSummary(options)", REPLY)
        summary = PRESENTATION.split("internal fun aiReplyOptionsSummary(", 1)[1]
        for token in ('?: value.ifBlank { "默认" }', '"跟随原文" -> "跟随原邮件"',
                      'label(AI_REPLY_LENGTHS, options.length)', 'label(AI_REPLY_TONES, options.tone)',
                      '.joinToString(" · ")'):
            self.assertIn(token, summary)
        for forbidden in ("vault.", "requestAiMail", "options =", "loadAi", "saveAi"):
            self.assertNotIn(forbidden, summary)

    def test_result_has_only_one_primary_action_and_light_secondary_actions(self):
        actions = between(REPLY, "if (currentResult != null && !running) {", "if (error.isNotBlank() && currentConfig != null)")
        self.assertEqual(len(re.findall(r"(?<![\w])Action\(", actions)), 1)
        self.assertEqual(actions.count("primary = true"), 1)
        self.assertEqual(actions.count("ReplyTextAction("), 2)
        self.assertEqual(actions.count('label = "写入正文"'), 1)
        self.assertIn(") { applyResult() }", actions)
        self.assertIn('label = "重新生成"', actions)
        self.assertIn(") { startRequest() }", actions)
        self.assertIn('ReplyTextAction(label = "复制", enabled = enabled)', actions)
        self.assertIn("copyAiText(context, currentResult.text)", actions)
        self.assertIn("SelectionContainer", REPLY)
        self.assertIn("text = currentResult.text", REPLY)
        self.assertIn("需核实后使用", REPLY)
        self.assertNotIn('text = "回复草稿"', REPLY)

    def test_privacy_disclosure_is_local_and_separate_from_the_assistant_toggle(self):
        self.assertIn("var disclosureExpanded by remember { mutableStateOf(false) }", REPLY)
        disclosure = between(REPLY, "// One pre-generation disclosure", "if (running) {")
        self.assertIn("if (currentResult == null)", disclosure)
        self.assertIn("{ disclosureExpanded = !disclosureExpanded }", disclosure)
        self.assertIn("if (disclosureExpanded) aiReplyDisclosure(displayService, contextDescription)", disclosure)
        self.assertIn("else compactAiReplyDisclosure(displayService, contextDescription)", disclosure)
        self.assertEqual(disclosure.count("Text("), 1)  # replacement in place, not duplicate disclosures
        self.assertIn("currentConfig?.engine?.name", disclosure)
        self.assertIn("accepted?.selection?.first?.name", disclosure)
        for forbidden in ("startRequest(", "requestAiMail(", "latestOnApply(", "visible.value =",
                          "apiKey", "baseUrl", "endpoint", "所需内容"):
            self.assertNotIn(forbidden, disclosure)
        compact = between(PRESENTATION, "internal fun compactAiReplyDisclosure(", "/** Unknown/custom")
        self.assertIn('AI_REPLY_DRAFT_SCOPE -> "当前草稿主题与正文"', compact)
        self.assertIn('AI_REPLY_SOURCE_SCOPE -> "原邮件主题与正文、当前草稿正文"', compact)
        self.assertIn("else -> return aiReplyDisclosure(service, contextDescription)", compact)
        self.assertIn("回复要求和选项", compact)
        self.assertIn("不含附件，不会自动发送邮件", compact)
        self.assertIn("contextDescription = if (aiSource == null) AI_REPLY_DRAFT_SCOPE else AI_REPLY_SOURCE_SCOPE", EDITOR)

    def test_fixed_single_line_title_has_only_one_toggle_in_both_editor_forms(self):
        toggle = between(EDITOR, "private fun AiReplyToggle(", "private data class PendingAuthorization")
        self.assertIn(".heightIn(min = 48.dp)", toggle)
        self.assertIn("role = Role.Button", toggle)
        self.assertIn('stateDescription = if (expanded) "已展开" else "已收起"', toggle)
        self.assertIn("T(title, 15, false, tint, m = Modifier.weight(1f), lines = 1)", toggle)
        self.assertIn("if (expanded) 180f else 0f", toggle)
        self.assertNotIn('"收起" else', toggle)
        self.assertEqual(EDITOR.count("AiReplyToggle("), 2)  # declaration + shared caller
        self.assertIn('val toolTitle = if (embeddedTitle == "转发") "辅助写作" else "辅助回复"', EDITOR)
        self.assertEqual(EDITOR.count("aiSection()"), 2)

    def test_apply_does_not_dispose_preview_before_editor_accepts_the_insert(self):
        apply = between(REPLY, "fun applyResult()", "val lengthChoices")
        callback_tail = between(apply, "latestOnApply(current.text)", "} catch (e: CancellationException)")
        # onApply may merely open Confirm, or reject an outdated/overlong draft.
        # Only the editor knows whether insertion actually succeeded. Clearing
        # here also destroys the preview when the user cancels Confirm.
        self.assertNotIn("visible.value = false", callback_tail)
        self.assertNotIn("result = null", callback_tail)
        self.assertIn("val verified = withContext", apply)
        self.assertIn("!matches(current)", apply)
        self.assertIn("aiSummaryGeneration() != current.generation", apply)

    def test_cancel_insert_confirmation_only_clears_pending_text(self):
        confirm = between(EDITOR, 'Confirm("插入 AI 回复？"', "if (askSaveDraft)")
        self.assertIn('"插入", { aiInsertPending = null }) {', confirm)
        self.assertIn("val next = if (aiCanUse && aiEditorSnapshotMatches", confirm)
        self.assertIn("accountStillValid(expectedAccount)", confirm)
        self.assertIn("insertAiReply(d, requireNotNull(expected), text) else null", confirm)
        for forbidden in ("requestAiMail(", "send(", "body = text"):
            self.assertNotIn(forbidden, confirm)

    def test_only_successful_insert_collapses_and_schedules_body_focus(self):
        callback = between(EDITOR, "onApply = { text ->", "val openReview:")
        confirm = between(EDITOR, 'Confirm("插入 AI 回复？"', "if (askSaveDraft)")
        for section in (callback, confirm):
            success = between(section, "if (next != null) {", "} else message")
            self.assertIn("d = next", success)
            self.assertIn("aiReplyVisible.value = false", success)
            self.assertIn("aiBodyFocusRequest = AiBodyFocusRequest(next, requireNotNull(expectedAccount))", success)
            self.assertEqual(section.count("aiReplyVisible.value = false"), 1)
            self.assertEqual(section.count("aiBodyFocusRequest = AiBodyFocusRequest("), 1)
        self.assertEqual(EDITOR.count("aiBodyFocusRequest = AiBodyFocusRequest("), 2)
        self.assertIn("else aiInsertPending = text", callback)

    def test_body_refocus_is_shared_one_shot_and_snapshot_guarded(self):
        body = between(EDITOR, "val bodyInput: @Composable (Boolean) -> Unit", "val aiSection:")
        self.assertIn("val focusRequester = remember { FocusRequester() }", body)
        self.assertIn("val bringRequester = remember { BringIntoViewRequester() }", body)
        self.assertIn("request != null && bodyEnabled && aiCanUse && !aiBusy && !exited.get()", body)
        self.assertIn("aiEditorSnapshotMatches(request.draft, d, request.account, current)", body)
        self.assertIn("val canReturnToBody by rememberUpdatedState(", body)
        self.assertIn("LaunchedEffect(request)", body)
        self.assertNotIn("LaunchedEffect(request,", body)
        effect = body.split("LaunchedEffect(request)", 1)[1]
        self.assertLess(effect.index("withFrameNanos { }"), effect.index("focusRequester.requestFocus()"))
        self.assertIn("if (canReturnToBody && focusRequester.requestFocus())", effect)
        self.assertIn("if (canReturnToBody)", effect)
        self.assertIn("bringRequester.bringIntoView(Rect(0f, 0f, 1f, 1f))", effect)
        self.assertIn("if (aiBodyFocusRequest === request) aiBodyFocusRequest = null", effect)
        self.assertNotIn("} finally {", effect)
        cancelled = between(effect, "catch (e: CancellationException)", "catch (_: IllegalStateException)")
        self.assertIn("throw e", cancelled)
        self.assertNotIn("aiBodyFocusRequest = null", cancelled)
        dispose = between(body, "DisposableEffect(request)", "LaunchedEffect(request)")
        self.assertIn("onDispose", dispose)
        self.assertIn("if (aiBodyFocusRequest === request) aiBodyFocusRequest = null", dispose)
        self.assertIn("fieldModifier = Modifier.focusRequester(focusRequester).bringIntoViewRequester(bringRequester)", body)
        self.assertEqual(EDITOR.count("bodyInput(true)"), 1)
        self.assertEqual(EDITOR.count("bodyInput(false)"), 1)


if __name__ == "__main__":
    unittest.main(verbosity=2)
