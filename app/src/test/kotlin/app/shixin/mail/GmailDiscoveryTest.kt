package app.shixin.mail

import java.io.IOException
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class GmailDiscoveryTest {
    private val maximum = "18446744073709551615"
    private fun entry(id: Any, gid: Any = "m"): JSONObject = JSONObject().put("id", id).put("messagesAdded",
        JSONArray().put(JSONObject().put("message", JSONObject().put("id", gid))))
    private fun page(vararg entries: JSONObject, next: String? = null): JSONObject = JSONObject()
        .put("historyId", maximum).put("history", JSONArray(entries.toList())).also {
            if (next != null) { val _ = it.put("nextPageToken", next) }
        }

    @Test fun unsignedBoundariesAndNoRollbackOnOlderProfile() {
        assertTrue(compareGmailHistoryIds("10", "9") > 0)
        assertTrue(compareGmailHistoryIds(maximum, "9223372036854775808") > 0)
        assertEquals(GmailDiscovery(emptyList(), maximum, baseline = true),
            discoverGmailHistory(null, maximum) { _, _ -> error("unexpected history") })
        for (profile in listOf(maximum, "100")) {
            assertEquals(GmailDiscovery(emptyList(), maximum),
                discoverGmailHistory(maximum, profile) { _, _ -> error("unexpected history") })
        }
        for (bad in listOf("01", "-1", "1.0", "18446744073709551616", "1 ", "１")) {
            val _ = assertThrows(IllegalArgumentException::class.java) {
                val _ = discoverGmailHistory(bad, maximum) { _, _ -> error("unexpected history") }
            }
            val _ = assertThrows(IllegalArgumentException::class.java) {
                val _ = discoverGmailHistory(null, bad) { _, _ -> error("unexpected history") }
            }
        }
    }

    @Test fun completePagesUseResponseCursorAndStableUniqueMessageOrder() {
        val result = discoverGmailHistory("9223372036854775807", "9223372036854775809") { start, token ->
            assertEquals("9223372036854775807", start)
            if (token == null) page(entry("9223372036854775808", "b"), next = "p2")
            else page(entry("9223372036854775809", "a"), entry(maximum, "b"))
        }
        assertEquals(GmailDiscovery(listOf("b", "a"), maximum), result)
        assertEquals(maximum, discoverGmailHistory("10", "11") { _, _ -> JSONObject().put("historyId", maximum) }.historyId)
    }

    @Test fun badEntryOrMalformedPageCannotCommitPartialCursor() {
        val bad = listOf(JSONObject(), page().put("historyId", 123), page().put("history", JSONObject.NULL),
            page().put("history", JSONArray().put(9)), page(entry("11")).put("historyId", "10"),
            page(entry("10")), page(entry("13"), entry("12")), page(entry("11"), entry("11")),
            page(entry(11)), page(entry("11", 7)), page(entry("11", " ")), page(entry("11", "..")),
            page(JSONObject().put("id", "11")), page(entry("11").put("messagesAdded", JSONArray())),
            page(entry("11").put("messagesAdded", JSONArray().put(JSONObject()))),
            page(entry("11")).put("nextPageToken", 3), page().put("nextPageToken", JSONObject.NULL), page(next = " "))
        for (response in bad) {
            val _ = assertThrows(IllegalArgumentException::class.java) {
                val _ = discoverGmailHistory("10", maximum) { _, _ -> response }
            }
        }
        val _ = assertThrows(IllegalStateException::class.java) {
            val _ = discoverGmailHistory("10", "12") { _, _ -> page().put("historyId", "10") }
        }
    }

    @Test fun pageBudgetStopsAtLastFullyProcessedUnsignedEntry() {
        var calls = 0
        val result = discoverGmailHistory("9223372036854775807", maximum) { _, _ ->
            calls += 1
            page(entry("92233720368547758${(7 + calls).toString().padStart(2, '0')}", "m$calls"), next = "p$calls")
        }
        assertEquals(10, calls)
        assertEquals("9223372036854775817", result.historyId)
        assertEquals((1..10).map { "m$it" }, result.messageIds)
    }

    @Test fun invalidTokensAndRestartsShareTenRequests() {
        var calls = 0
        val result = discoverGmailHistory("10", maximum) { start, token ->
            calls += 1
            if (token != null) throw GmailCoveragePageExpired()
            val value = 10 + (calls - 1) / 2
            assertEquals(value.toString(), start)
            page(entry((value + 1).toString(), "m$value"), next = "token")
        }
        assertEquals(10, calls)
        assertEquals(GmailDiscovery((10..14).map { "m$it" }, "15"), result)
    }

    @Test fun emptyCyclicPagesNeverJumpToProfile() {
        var calls = 0
        val result = discoverGmailHistory("10", maximum) { start, token ->
            calls += 1
            assertEquals("10", start)
            page(next = if (token == "a") "b" else "a")
        }
        assertTrue(calls in 1..10)
        assertEquals(GmailDiscovery(emptyList(), "10"), result)
    }

    @Test fun expirationAfterProgressCannotEraseAlreadyDiscoveredIds() {
        assertTrue(discoverGmailHistory("10", "20") { _, _ -> throw GmailCoverageHistoryExpired() }.expired)
        val result = discoverGmailHistory("10", "20") { _, token ->
            if (token == null) page(entry("11"), next = "p2") else throw GmailCoverageHistoryExpired()
        }
        assertEquals(GmailDiscovery(listOf("m"), "11"), result)
        for (failure in listOf(IOException(), NeedsConsent(), GmailRateLimited())) {
            val error = assertThrows(Exception::class.java) {
                val _ = discoverGmailHistory("10", "20") { _, _ -> throw failure }
            }
            assertSame(failure, error)
        }
    }

    @Test fun onlyExplicitBadCursorOrFirstPage404Expire() {
        assertNull(gmailCoverageCursorFailure(400, "Invalid argument", true, false))
        assertNull(gmailCoverageCursorFailure(400, "Invalid argument", true, true))
        assertNull(gmailCoverageCursorFailure(400, "Invalid page token", true, false))
        assertTrue(gmailCoverageCursorFailure(400, "Invalid startHistoryId", true, true) is GmailCoverageHistoryExpired)
        assertTrue(gmailCoverageCursorFailure(404, "", true, true) is GmailCoveragePageExpired)
        assertTrue(gmailCoverageCursorFailure(400, "Expired page_token", true, true) is GmailCoveragePageExpired)
        assertEquals(GmailHttpOutcome.CONSENT, gmailHttpOutcome(401, "Invalid startHistoryId", true, true))
        assertEquals(GmailHttpOutcome.RATE_LIMITED, gmailHttpOutcome(403, "quotaExceeded", true, true))
        assertEquals(GmailHttpOutcome.RATE_LIMITED, gmailHttpOutcome(429, "", true, true))
        assertEquals(GmailHttpOutcome.OTHER, gmailHttpOutcome(503, "Expired page token", true, false))
    }
}
