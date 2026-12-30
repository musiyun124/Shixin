#!/usr/bin/env python3
"""Source-only wiring guards: no Kotlin compilation, network, provider, or APK access."""
from pathlib import Path
import unittest

ROOT = Path(__file__).resolve().parents[1]
SOURCE = ROOT / "app/src/main/kotlin/app/shixin/mail"
MAIN = (SOURCE / "MainActivity.kt").read_text()
EDITOR = (SOURCE / "ComposeMail.kt").read_text()
READER = (SOURCE / "ReaderReplyUi.kt").read_text()


def between(source, start, end):
    return source.split(start, 1)[1].split(end, 1)[0]


class AiEditor166SourceTest(unittest.TestCase):
    def test_removed_reader_ai_menu_and_dead_state(self):
        for name in ("ReaderAiMenu", "ReaderAiState", "AiSummaryCard", "AiReplyAssistant",
                     "readerAiReady", "aiReplyPlain", "aiContentKey", "latestAiAccounts"):
            self.assertNotIn(name, MAIN)
        self.assertIn('TopIconAction(readerDownloadIcon,"导出邮件"', MAIN)
        self.assertEqual(MAIN.count("AiDetailsSummary("), 1)

    def test_summary_lifetime_is_inside_address_details(self):
        block = between(MAIN, 'if(details) {', '\n             val code=')
        self.assertLess(block.index("ReaderAddresses("), block.index("AiDetailsSummary("))
        self.assertIn('ReaderDetailsToggle(details) { details=!details }', MAIN)
        for guard in ('pageRole==ReaderPageRole.FULL', 'googlePageActive',
                      'mail.identity==current.identity', '!pagerState.isScrollInProgress',
                      '!busy', 'readerReplySession==null', 'mail.body!=null'):
            self.assertIn(guard, block)
        self.assertNotIn("requestAiMail", block)
        self.assertNotIn("LaunchedEffect", block)

    def test_details_remember_key_has_account_incarnation_and_content(self):
        self.assertIn('remember(pageAcc.owner,pageAcc.generation,pageAcc.oauth,mail.identity,mail.messageId,mail.title,mail.body,mail.html)', MAIN)

    def test_reply_menu_stays_reply_and_forward_only(self):
        enum = between(READER, 'internal enum class ReaderReplyMode', 'internal enum class ReaderSheetDetent')
        self.assertIn('title = "回复"', enum)
        self.assertIn('title = "转发"', enum)
        self.assertNotIn('辅助', enum)
        self.assertNotIn('AI', enum)
        self.assertIn('aiSource = request.aiSource', READER)

    def test_single_inline_assistant_and_no_editor_modal(self):
        self.assertNotIn('AiReplyAssistant(', EDITOR)
        self.assertEqual(EDITOR.count('AiReplyInlineAssistant('), 1)
        self.assertEqual(EDITOR.count('aiSection()'), 2)
        self.assertIn('val aiReplyVisible = remember { mutableStateOf(false) }', EDITOR)
        self.assertNotIn('Action("辅助回复",', EDITOR)
        section = between(EDITOR, 'val aiSection:', 'val openReview:')
        for modal in ('BottomSheet(', 'LazyColumn(', 'verticalScroll(', '.weight('):
            self.assertNotIn(modal, section)

    def test_both_editor_forms_put_tool_between_subject_and_body(self):
        embedded = between(EDITOR, 'RecipientField.TO, vault, compact = true', '\n        } else {\n            Column(')
        standalone = between(EDITOR, '                MailForm {\n', '\n                MailGroup {')
        for form, body_call in ((embedded, 'bodyInput(true)'), (standalone, 'bodyInput(false)')):
            self.assertLess(form.index('"主题"'), form.index('aiSection()'))
            self.assertLess(form.index('aiSection()'), form.index(body_call))
            self.assertEqual(form.count(body_call), 1)
        shared_body = between(EDITOR, 'val bodyInput: @Composable (Boolean) -> Unit', 'val aiSection:')
        self.assertEqual(shared_body.count('ComposeFieldRow('), 1)
        self.assertIn('"正文", d.body, bodyEnabled', shared_body)
        self.assertIn('multiline = true, compact = compact, limit = 140000', shared_body)
        self.assertIn('if (embeddedTitle == "转发") "辅助写作" else "辅助回复"', EDITOR)

    def test_expand_captures_draft_and_account_before_showing(self):
        opening = between(EDITOR, 'aiInsertPending = null\n                } else {', '\n            if (aiReplyVisible.value')
        self.assertLess(opening.index('aiDraftSnapshot = d'), opening.index('aiReplyVisible.value = true'))
        self.assertLess(opening.index('aiAccountSnapshot = acc'), opening.index('aiReplyVisible.value = true'))
        self.assertNotIn('requestAi', opening)
        self.assertNotIn('launch', opening)

    def test_reference_only_prepares_in_expanded_valid_lifetime(self):
        section = between(EDITOR, 'if (aiReplyVisible.value && aiMatches && aiCanUse) {', '\n    val openReview:')
        self.assertIn('val aiReference by produceState<String?>(null, aiSource, aiSnapshot)', section)
        self.assertIn('aiMailPlainBody(aiSource.body, aiSource.html)', section)
        self.assertEqual(EDITOR.count('aiMailPlainBody('), 1)
        self.assertIn('preparing = aiCanUse && aiMatches && aiReference == null', section)

    def test_no_enabled_open_collapse_feedback_loop(self):
        can_use = between(EDITOR, 'val aiCanUse =', 'val aiBusy =')
        self.assertNotIn('aiReplyVisible', can_use)
        self.assertNotIn('aiBusy', can_use)
        self.assertNotIn('inputsEnabled', can_use)
        self.assertIn('aiReplyVisible.value || (aiCanUse && aiInsertPending == null)', EDITOR)
        self.assertIn('val aiBusy = aiReplyVisible.value || aiInsertPending != null', EDITOR)

    def test_snapshot_checks_all_draft_and_account_dimensions(self):
        rule = between(EDITOR, 'internal fun aiEditorSnapshotMatches(', 'private data class PendingAuthorization')
        for check in ('expectedDraft == currentDraft', '!currentDraft.uncertain',
                      'expectedAccount.owner == currentAccount.owner',
                      'expectedAccount.generation == currentAccount.generation',
                      'expectedAccount.oauth == currentAccount.oauth'):
            self.assertIn(check, rule)
        self.assertGreaterEqual(EDITOR.count('aiEditorSnapshotMatches(expected, d, expectedAccount, current)'), 2)
        self.assertGreaterEqual(EDITOR.count('accountStillValid(expectedAccount)'), 2)

    def test_manual_insert_keeps_existing_text_protection(self):
        section = between(EDITOR, 'onApply = { text ->', '\n    if (askSaveDraft)')
        self.assertIn('else if (d.body.isBlank())', section)
        self.assertIn('else aiInsertPending = text', section)
        self.assertIn('Confirm("插入 AI 回复？"', section)
        self.assertEqual(section.count('insertAiReply(d, requireNotNull(expected), text)'), 2)
        self.assertNotIn('send(', section)
        self.assertNotIn('body = text', section)

    def test_close_and_invalid_input_cancel_inline(self):
        self.assertIn('if (aiReplyVisible.value) { aiReplyVisible.value = false; aiInsertPending = null; return }', EDITOR)
        self.assertIn('if (!aiMatches || !aiCanUse) { aiReplyVisible.value = false; aiInsertPending = null }', EDITOR)
        self.assertIn('BackHandler(enabled = !embedded) { onEditorBack() }', EDITOR)
        self.assertIn('!sending && !switching && !translating && current != null', EDITOR)

    def test_editor_is_only_scroll_owner(self):
        self.assertEqual(EDITOR.count('verticalScroll(rememberScrollState())'), 2)
        self.assertEqual(EDITOR.count('fillMaxWidth().weight(1f).verticalScroll(rememberScrollState())'), 2)


if __name__ == '__main__':
    unittest.main(verbosity=2)
