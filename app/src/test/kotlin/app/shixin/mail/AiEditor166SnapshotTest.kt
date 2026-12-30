package app.shixin.mail

import org.junit.Assert.*
import org.junit.Test

class AiEditor166SnapshotTest {
    private val account = Account(0, "sender@example.com", false, 0L, emptyList(), generation = "original")
    private val draft = Draft(id = "draft", to = "to@example.com", cc = "cc@example.com",
        bcc = "bcc@example.com", subject = "Re: example", body = "Handwritten\n\n> quoted mail",
        parent = "<original@example.com>", files = listOf(FileSpec("a.txt", "text/plain", 12, "file")))

    @Test fun currentSnapshotIsAccepted() {
        assertTrue(aiEditorSnapshotMatches(draft, draft, account, account))
        assertTrue(aiEditorSnapshotMatches(draft, draft.copy(), account, account.copy(last = 20L)))
    }

    @Test fun emptyReplyCanOpenBeforeTyping() {
        val empty = Draft(id = "empty", to = "to@example.com", subject = "Re: example")
        assertTrue(aiEditorSnapshotMatches(empty, empty, account, account))
    }

    @Test fun absentSnapshotOrAccountIsRejected() {
        assertFalse(aiEditorSnapshotMatches(null, draft, account, account))
        assertFalse(aiEditorSnapshotMatches(draft, draft, null, account))
        assertFalse(aiEditorSnapshotMatches(draft, draft, account, null))
    }

    @Test fun accountReplacementReauthorizationAndOAuthChangeAreRejected() {
        val changed = listOf(account.copy(slot = 1), account.copy(address = "other@example.com"),
            account.copy(generation = "replacement"), account.copy(oauth = true))
        changed.forEach { assertFalse(aiEditorSnapshotMatches(draft, draft, account, it)) }
    }

    @Test fun anyInputChangeInvalidatesGeneratedText() {
        val changed = listOf(draft.copy(id = "other"), draft.copy(to = "other@example.com"),
            draft.copy(cc = ""), draft.copy(bcc = ""), draft.copy(subject = "new"),
            draft.copy(body = "new body"), draft.copy(parent = "other"), draft.copy(files = emptyList()),
            draft.copy(files = listOf(draft.files.single().copy(name = "renamed.txt"))))
        changed.forEach { assertFalse(aiEditorSnapshotMatches(draft, it, account, account)) }
    }

    @Test fun uncertainDraftNeverAcceptsAiResult() {
        val uncertain = draft.copy(uncertain = true)
        assertFalse(aiEditorSnapshotMatches(uncertain, uncertain, account, account))
    }

    @Test fun acceptedSuggestionOnlyPrependsAndPreservesEnvelopeQuoteAndFiles() {
        assertTrue(aiEditorSnapshotMatches(draft, draft, account, account))
        val applied = requireNotNull(insertAiReply(draft, draft, "AI suggestion"))
        assertEquals("AI suggestion\n\n${draft.body}", applied.body)
        assertEquals(draft, applied.copy(body = draft.body))
    }

    @Test fun staleSuggestionCannotBypassInsertionGuard() {
        val edited = draft.copy(body = "Later handwritten text")
        assertFalse(aiEditorSnapshotMatches(draft, edited, account, account))
        assertNull(insertAiReply(edited, draft, "stale suggestion"))
    }
}
