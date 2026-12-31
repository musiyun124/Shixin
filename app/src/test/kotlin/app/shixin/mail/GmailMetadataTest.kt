package app.shixin.mail

import java.io.IOException
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class GmailMetadataTest {
    private fun message(id: String = "m", vararg labels: String): JSONObject =
        JSONObject().put("id", id).put("labelIds", JSONArray(labels.toList())).put("internalDate", "123")

    @Test fun onlyConfirmedAbsenceOrExplicitCurrentLabelsCanRemove() {
        for (msg in listOf(message(), message("m", "STARRED"), message("m", "INBOX", "TRASH"), message("m", "SPAM"))) {
            assertNull(gmailInboxMetadata("m") { minimal -> assertFalse(minimal); msg })
        }
        assertNull(gmailInboxMetadata("m") { throw GmailNotFound() })
        val flags = gmailInboxMetadata("m") { message("m", "INBOX", "STARRED", "UNREAD") }?.second
        assertEquals(setOf("INBOX", "STARRED", "UNREAD"), flags)
        assertEquals(setOf("INBOX"), gmailInboxMetadata("m") { message("m", "INBOX") }?.second)
    }

    @Test fun omittedProjectionRequiresOneIndependentMinimalConfirmation() {
        val partial = JSONObject().put("id", "m").put("internalDate", "123")
        var requests = 0
        assertNull(gmailInboxMetadata("m") { minimal ->
            requests += 1
            if (minimal) JSONObject().put("id", "m").put("threadId", "thread") else partial
        })
        assertEquals(2, requests)
        assertNull(gmailInboxMetadata("m") { if (it) throw GmailNotFound() else partial })
        val restored = gmailInboxMetadata("m") { if (it) message("m", "INBOX") else partial }
        assertSame(partial, restored?.first)
        assertEquals(setOf("INBOX"), restored?.second)
        for (bad in listOf(partial, JSONObject().put("id", "m").put("threadId", " "), message("other"),
            message().put("threadId", "thread").put("labelIds", JSONObject.NULL))) {
            val _ = assertThrows(IllegalArgumentException::class.java) {
                val _ = gmailInboxMetadata("m") { if (it) bad else partial }
            }
        }
        val _ = assertThrows(IOException::class.java) {
            val _ = gmailInboxMetadata("m") { if (it) throw IOException() else partial }
        }
    }

    @Test fun malformedLabelsAndMismatchedIdsNeverBecomeAbsence() {
        for (bad in listOf(JSONObject.NULL, "INBOX", JSONArray().put(1), JSONArray().put(""),
            JSONArray().put(" INBOX"), JSONArray().put("INBOX").put(JSONObject.NULL))) {
            val _ = assertThrows(IllegalArgumentException::class.java) {
                val _ = gmailInboxMetadata("m") { minimal -> assertFalse(minimal); message().put("labelIds", bad) }
            }
        }
        for (msg in listOf(message("other", "INBOX"), message("other"), JSONObject(), message().put("id", 42))) {
            val _ = assertThrows(IllegalArgumentException::class.java) { val _ = gmailMessageLabels(msg, "m") }
        }
    }

    @Test fun historyChecksMappedFlagsAndDeletionsButSkipsUnrelatedUnknownMail() {
        val page = JSONObject("""{"historyId":"50","history":[{
            "messagesAdded":[{"message":{"id":"sent","labelIds":["SENT"]}},{"message":{"id":"new"}}],
            "labelsAdded":[{"message":{"id":"restore"},"labelIds":["INBOX"]},
                {"message":{"id":"outside"},"labelIds":["STARRED"]}],
            "labelsRemoved":[{"message":{"id":"flag"},"labelIds":["UNREAD"]},
                {"message":{"id":"archive"},"labelIds":["INBOX"]},
                {"message":{"id":"untrash"},"labelIds":["TRASH"]}],
            "messagesDeleted":[{"message":{"id":"deleted"}},{"message":{"id":"unrelated"}}]
        }]}""")
        val ids = parseGmailCoverageHistoryPage(page) { it in setOf("flag", "archive", "deleted") }.ids
        assertEquals(listOf("new", "restore", "flag", "archive", "untrash", "deleted"), ids)
        val _ = page.getJSONArray("history").getJSONObject(0).put("messagesDeleted", JSONArray().put(JSONObject()))
        val _ = assertThrows(IllegalArgumentException::class.java) { val _ = parseGmailCoverageHistoryPage(page) }
    }

    @Test fun missingRowRetainsMappingAndSequenceNeverReusesUids() {
        val source = JSONObject().put("seq", 7).put("ids", JSONObject().put("3", "old"))
        val map = GmailUidMap(source)
        assertEquals(3L, map.allocate("old") { error("already mapped") })
        assertEquals(8L, map.allocate("new") { false })
        assertEquals(8L, map.seq)
        assertEquals("old", map.ids.getString("3"))
        assertEquals(1, source.getJSONObject("ids").length())
        val _ = assertThrows(IllegalStateException::class.java) { val _ = map.allocate("collision") { true } }
        assertEquals(8L, map.seq); assertNull(map.uid("collision"))
        val legacy = GmailUidMap(JSONObject().put("ids", JSONObject().put("5", "legacy")))
        assertEquals(6L, legacy.allocate("next") { false })
    }

    @Test fun invalidOrAmbiguousMappingRejectedBeforeUse() {
        for (bad in listOf(JSONObject.NULL, "bad", JSONObject().put("0", "m"), JSONObject().put("01", "m"),
            JSONObject().put("1", "m").put("2", "m"), JSONObject().put("4294967296", "m"),
            JSONObject().put("1", 1), JSONObject().put("2", ".."), JSONObject().put("1", " "))) {
            val _ = assertThrows(IllegalArgumentException::class.java) { val _ = GmailUidMap(JSONObject().put("ids", bad)) }
        }
        for (bad in listOf(-1, "7", 2.5, 4294967296L, JSONObject.NULL)) {
            val _ = assertThrows(IllegalArgumentException::class.java) { val _ = GmailUidMap(JSONObject().put("seq", bad)) }
        }
        val full = GmailUidMap(JSONObject().put("seq", 0xffffffffL).put("ids", JSONObject()))
        val _ = assertThrows(IllegalStateException::class.java) { val _ = full.allocate("overflow") { false } }
    }
}
