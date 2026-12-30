package app.shixin.mail

import org.junit.Assert.*
import org.junit.Test

class AiMailIntegrationTest {
    @Test fun insertsWithoutChangingEnvelopeOrAttachments() {
        val draft = Draft(id="d", to="a@example.com", cc="c@example.com", bcc="b@example.com",
            subject="Re: test", body="My own draft\n\n> Original quote", parent="<message@example.com>",
            files=listOf(FileSpec("a.txt","text/plain",12)))
        val changed = insertAiReply(draft,draft,"  Suggested reply  ")!!
        assertEquals("Suggested reply\n\n${draft.body}", changed.body)
        assertEquals(draft, changed.copy(body=draft.body))
    }
    @Test fun rejectsStaleOrUncertainDraft() {
        val before=Draft(id="d",body="original")
        val variants=listOf(before.copy(body="new"),before.copy(subject="new"),
            before.copy(to="new@example.com"),before.copy(cc="c@example.com"),before.copy(bcc="b@example.com"),
            before.copy(id="another"),before.copy(parent="other"),
            before.copy(files=listOf(FileSpec("a.txt","text/plain",1))))
        variants.forEach { assertNull(insertAiReply(it,before,"suggestion")) }
        val uncertain=before.copy(uncertain=true)
        assertNull(insertAiReply(uncertain,uncertain,"suggestion"))
    }
    @Test fun emptyDraftAndExactBodyBoundaries() {
        val empty=Draft(id="d")
        assertEquals("reply",insertAiReply(empty,empty,"reply")!!.body)
        assertNull(insertAiReply(empty,empty,"  "))
        assertNull(insertAiReply(empty,empty,"x".repeat(AI_MAIL_MAX_OUTPUT_CHARS+1)))
        val large=empty.copy(body="b".repeat(139997))
        assertEquals(140000,insertAiReply(large,large,"x")!!.body.length)
        assertNull(insertAiReply(large,large,"xx"))
    }
    @Test fun rejectsPartialResponsesAcrossProtocols() {
        val incomplete=listOf(
            AI_CHAT to """{"choices":[{"finish_reason":"length","message":{"content":"partial"}}]}""",
            AI_CHAT to """{"choices":[{"finish_reason":"tool_calls","message":{"content":"partial"}}]}""",
            AI_RESPONSES to """{"status":"incomplete","output_text":"partial"}""",
            AI_ANTHROPIC to """{"stop_reason":"max_tokens","content":[{"type":"text","text":"partial"}]}""",
        )
        incomplete.forEach { (protocol,json) ->
            assertThrows(IllegalArgumentException::class.java) { parseAiMailResponse(protocol,json) }
        }
        val error=assertThrows(IllegalArgumentException::class.java) {
            parseAiMailResponse(AI_CHAT,"""{"error":{"message":"echoed-key-and-email-secret"}}""")
        }
        assertFalse(error.message.orEmpty().contains("secret"))
    }
}
