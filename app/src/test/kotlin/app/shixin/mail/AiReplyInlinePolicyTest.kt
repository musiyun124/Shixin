package app.shixin.mail

import org.junit.Assert.*
import org.junit.Test

class AiReplyInlinePolicyTest {
    private val snapshot = AiReplySnapshot(
        contextKey = "account-generation/mail/draft",
        subject = "subject",
        body = "current reply draft\noriginal message",
        intent = "acknowledge",
        options = AiTaskOptions(),
    )

    @Test fun unchangedSnapshotCanBeAppliedAfterAsyncConfigurationCheck() {
        assertTrue(aiReplySnapshotMatches(snapshot, snapshot.copy()))
    }

    @Test fun changedAccountMailDraftOrSourceCannotApplyOldSuggestion() {
        listOf(
            snapshot.copy(contextKey = "replacement-account/mail/draft"),
            snapshot.copy(contextKey = "account-generation/other-mail/draft"),
            snapshot.copy(contextKey = "account-generation/mail/other-draft"),
            snapshot.copy(subject = "edited subject"),
            snapshot.copy(body = "edited current reply draft\noriginal message"),
        ).forEach { assertFalse(aiReplySnapshotMatches(snapshot, it)) }
    }

    @Test fun changedIntentLengthLanguageOrToneCannotApplyOldSuggestion() {
        listOf(
            snapshot.copy(intent = "decline"),
            snapshot.copy(options = snapshot.options.copy(length = "detailed")),
            snapshot.copy(options = snapshot.options.copy(language = "英语")),
            snapshot.copy(options = snapshot.options.copy(tone = "formal")),
        ).forEach { assertFalse(aiReplySnapshotMatches(snapshot, it)) }
    }

    @Test fun disclosureUsesTheParentsRealScopeIncludingAnExistingReplyDraft() {
        val scope = "使用当前回复草稿与原邮件主题、正文，不包含附件。"
        val disclosure = aiReplyDisclosure("Actual Service", scope)
        assertTrue(disclosure.startsWith(scope))
        assertTrue(disclosure.contains("Actual Service"))
        assertTrue(disclosure.contains("回复意图和选项"))
        assertTrue(disclosure.contains("不会自动发送"))
        assertFalse(disclosure.contains("本封邮件的"))
    }

    @Test fun unconfiguredDisclosureDoesNotInventAServiceOrHost() {
        val disclosure = aiReplyDisclosure(null, "只使用当前草稿的主题与正文。")
        assertTrue(disclosure.contains("所选 AI 服务"))
        assertFalse(disclosure.contains("http"))
        assertFalse(disclosure.contains("未知主机"))
    }

    @Test fun inlineApplicationOnlyChangesBodyAndPreservesUnrelatedDraftFields() {
        val draft = Draft(id = "draft", to = "a@example.com", subject = "subject", body = "existing")
        val changed = insertAiReply(draft, draft, "generated")!!
        assertEquals("generated\n\nexisting", changed.body)
        assertEquals(draft, changed.copy(body = draft.body))
    }
}
