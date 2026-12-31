package app.shixin.mail

import java.io.IOException
import java.util.concurrent.CancellationException
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class GmailInboxCoverageTest {
    private class Fake : GmailCoverageRequests<String> {
        var saved: GmailInboxCoverage? = null
        var hasCache = false
        var oldest: Long? = 10_999L
        var oldestReads = 0
        var profile = "100"
        var metadataCalls = 0
        var commits = 0
        var failCommit = false
        var cancel = false
        var metadata: (String) -> String? = { it }
        var listing: (Long?, String?, Int) -> GmailCoveragePage = { _, _, _ -> GmailCoveragePage(listOf("front"), "browse2") }
        var history: (String, String?, Int) -> GmailCoveragePage = { _, _, _ -> GmailCoveragePage(emptyList(), historyId = "101") }
        val events = mutableListOf<String>()
        val rows = linkedMapOf<String, Long>()
        private val gone = linkedSetOf<String>()
        var seq = 0L
        override fun profileHistoryId(): String { val _ = events.add("profile:$profile"); return profile }
        override fun list(afterSeconds: Long?, token: String?, max: Int): GmailCoveragePage {
            val _ = events.add("list:$afterSeconds:$token:$max"); return listing(afterSeconds, token, max)
        }
        override fun history(start: String, token: String?, max: Int): GmailCoveragePage {
            val _ = events.add("history:$start:$token:$max"); return history.invoke(start, token, max)
        }
        override fun metadata(id: String): String? {
            metadataCalls += 1
            val _ = events.add("meta:$id")
            val item = metadata.invoke(id)
            if (item == null && id in rows) { val _ = gone.add(id) }
            return item
        }
        fun run(older: Boolean = false, limit: Int = 2) {
            gone.clear()
            receiveGmailCoverage(saved, hasCache, { oldestReads += 1; oldest }, older, limit, this, { cancel }) { state, updates ->
                val _ = events.add("commit")
                if (failCommit) throw IOException("disk")
                // Like Cache.commit, rows + gid allocation + cursor become visible together.
                for (id in gone) { val _ = rows.remove(id) }
                for (id in updates) if (id !in rows) rows[id] = ++seq
                saved = GmailInboxCoverage.read(JSONObject(state.json().toString()))!!
                commits += 1
                hasCache = rows.isNotEmpty()
            }
        }
    }

    @Test fun newAccountOnlyFirstPageThenCapturesInitialRaceFromHistory() {
        val f = Fake()
        f.run()
        assertEquals(listOf("profile:100", "list:null:null:2", "meta:front", "commit"), f.events)
        assertEquals(0, f.oldestReads)
        assertEquals("browse2", f.saved!!.browseToken)
        assertTrue(f.saved!!.pending)
        f.history = { start, token, _ ->
            assertEquals("100", start); assertNull(token)
            GmailCoveragePage(listOf("backdated-arrival-during-first-list"), historyId = "102")
        }
        f.run()
        assertEquals(setOf("front", "backdated-arrival-during-first-list"), f.rows.keys)
        assertEquals("102", f.saved!!.historyId)
        assertFalse(f.saved!!.pending)
    }

    @Test fun moreThanThreePagesOfNewMailNeverAdvanceToProfileEarly() {
        val f = Fake()
        f.saved = GmailInboxCoverage("100", deltaPending = false, browseMore = false)
        f.profile = "900"
        f.history = { start, token, max ->
            assertEquals("100", start); assertEquals(2, max)
            val page = token?.toInt() ?: 0
            GmailCoveragePage(listOf("a$page", "b$page"), if (page < 4) "${page + 1}" else null, "200")
        }
        repeat(4) {
            f.run(); assertTrue(f.saved!!.pending); assertEquals("100", f.saved!!.historyId)
        }
        f.run()
        assertEquals(10, f.rows.size)
        assertEquals("200", f.saved!!.historyId)
        assertFalse(f.saved!!.pending)
        assertEquals(0, f.events.count { it.startsWith("profile:") || it.startsWith("list:") })
    }

    @Test fun oversizedHistoryRecordPersistsIdsOffsetAndTokenWithoutRefetch() {
        val f = Fake()
        f.saved = GmailInboxCoverage("100")
        f.history = { _, _, _ -> GmailCoveragePage(listOf("1", "2", "2", "3", "4", "5"), "next", "150") }
        f.run()
        assertEquals(2, f.metadataCalls)
        assertEquals(2, f.saved!!.batch!!.offset)
        assertEquals("100", f.saved!!.historyId)
        f.run(); f.run()
        assertEquals(1, f.events.count { it.startsWith("history:") })
        assertEquals(5, f.metadataCalls)
        assertEquals("next", f.saved!!.historyToken)
        assertEquals("100", f.saved!!.historyId)
        f.listing = { _, _, _ -> GmailCoveragePage(emptyList()) }
        f.history = { _, token, _ -> assertEquals("next", token); GmailCoveragePage(emptyList(), historyId = "200") }
        f.run()
        assertEquals("200", f.saved!!.historyId)
        assertEquals(5, f.metadataCalls)
        assertTrue(f.events.any { it.startsWith("list:null:null:") })
    }

    @Test fun legacyMoreFalseDoesNotSealBrowserAndKnownGidDoesNotStopRepair() {
        val legacy = JSONObject().put("paged", true).put("more", false).put("next", "stale")
        val f = Fake()
        f.rows["known"] = ++f.seq
        f.hasCache = true
        f.saved = GmailInboxCoverage.read(legacy.optJSONObject("gmailCoverage"))
        f.listing = { after, token, _ ->
            if (after == null) { assertNull(token); GmailCoveragePage(listOf("front"), "fresh-browser") }
            else {
                assertEquals(9L, after)
                when (token) {
                    null -> GmailCoveragePage(listOf("known", "gap1"), "repair2")
                    "repair2" -> GmailCoveragePage(listOf("known", "gap2"), "repair3")
                    else -> GmailCoveragePage(listOf("gap3"))
                }
            }
        }
        f.run()
        assertEquals("fresh-browser", f.saved!!.browseToken)
        assertTrue(f.saved!!.browseMore)
        repeat(3) { f.run() }
        assertEquals(setOf("known", "front", "gap1", "gap2", "gap3"), f.rows.keys)
        assertEquals(1L, f.rows["known"])
        assertEquals(1, f.oldestReads)
        assertFalse(f.saved!!.repair)
        assertNull(f.saved!!.afterSeconds)
        assertTrue(f.saved!!.pending) // Still must replay history since captured H0.
        assertEquals("100", f.saved!!.historyId)
    }

    @Test fun arrivalsDuringRepairIncludingBackdatedMailComeFromCapturedH0() {
        val f = Fake()
        f.hasCache = true
        f.run()
        f.profile = "500"
        f.listing = { after, _, _ -> assertEquals(9L, after); GmailCoveragePage(listOf("repair")) }
        f.run()
        assertTrue(f.saved!!.pending)
        f.history = { start, _, _ ->
            assertEquals("100", start)
            GmailCoveragePage(listOf("new-with-old-date"), historyId = "500")
        }
        f.run()
        assertTrue("new-with-old-date" in f.rows)
        assertEquals(1, f.events.count { it.startsWith("profile:") })
        assertFalse(f.saved!!.pending)
    }

    @Test fun zeroUnknownDateUsesFullButStillBoundedWindow() {
        val f = Fake(); f.hasCache = true; f.oldest = 0L
        f.run()
        assertNull(f.saved!!.afterSeconds)
        assertTrue(f.saved!!.repair)
        f.listing = { after, _, max -> assertNull(after); assertEquals(2, max); GmailCoveragePage(listOf("1", "2"), "next") }
        val before = f.metadataCalls
        f.run()
        assertEquals(2, f.metadataCalls - before)
        assertTrue(f.saved!!.repair)
    }

    @Test fun metadataFailureCannotCommitAnyPartialOffset() {
        val f = Fake(); f.saved = GmailInboxCoverage("100")
        f.history = { _, _, _ -> GmailCoveragePage(listOf("1", "2"), historyId = "200") }
        f.metadata = { if (it == "2") throw IOException("network") else it }
        val _ = assertThrows(IOException::class.java) { f.run() }
        assertEquals("100", f.saved!!.historyId); assertNull(f.saved!!.batch)
        assertEquals(0, f.commits); assertTrue(f.rows.isEmpty())
        f.metadata = { it }; f.run()
        assertEquals(setOf("1", "2"), f.rows.keys)
        assertEquals("200", f.saved!!.historyId)
    }

    @Test fun cancellationAfterMetadataDoesNotAdvanceOrWriteRows() {
        val f = Fake(); f.saved = GmailInboxCoverage("100")
        f.history = { _, _, _ -> GmailCoveragePage(listOf("1"), historyId = "200") }
        f.metadata = { f.cancel = true; it }
        val _ = assertThrows(CancellationException::class.java) { f.run() }
        assertEquals(0, f.commits); assertEquals("100", f.saved!!.historyId)
        f.cancel = false; f.metadata = { it }; f.run()
        assertEquals(setOf("1"), f.rows.keys)
    }

    @Test fun failedCommitReplaysSameIdsAndMappingAllocationIsIdempotent() {
        val f = Fake(); f.saved = GmailInboxCoverage("100")
        f.history = { _, _, _ -> GmailCoveragePage(listOf("1", "1", "2"), historyId = "200") }
        f.failCommit = true
        val _ = assertThrows(IOException::class.java) { f.run() }
        assertEquals("100", f.saved!!.historyId); assertEquals(0L, f.seq)
        f.failCommit = false; f.run()
        val allocated = f.rows.toMap()
        f.run() // Same gids replayed again; no new local seq is allocated.
        assertEquals(allocated, f.rows)
        assertEquals(2L, f.seq)
    }

    @Test fun historyExpirationStartsWindowRepairWithoutDroppingCacheOrBrowser() {
        val f = Fake(); f.rows["retained"] = ++f.seq
        f.saved = GmailInboxCoverage("100", historyToken = "page3", browseToken = "browse9")
        f.history = { _, _, _ -> throw GmailCoverageHistoryExpired() }
        f.run()
        assertEquals("100", f.saved!!.historyId); assertEquals(9L, f.saved!!.afterSeconds)
        assertEquals("browse9", f.saved!!.browseToken); assertTrue(f.saved!!.repair)
        assertEquals(setOf("retained"), f.rows.keys)
        assertEquals(1, f.oldestReads)
        assertTrue(f.events.indexOf("profile:100") < f.events.indexOf("commit"))
    }

    @Test fun historyPageTokenFailureRestartsSameHistoryNotCurrentProfile() {
        val f = Fake(); f.saved = GmailInboxCoverage("100", historyToken = "bad")
        f.history = { _, _, _ -> throw GmailCoveragePageExpired() }
        f.run()
        assertEquals("100", f.saved!!.historyId); assertNull(f.saved!!.historyToken)
        assertTrue(f.saved!!.pending)
        assertEquals(0, f.oldestReads)
        assertFalse(f.events.any { it.startsWith("profile:") })
    }

    @Test fun repairPageTokenFailureRetainsFixedWindow() {
        val f = Fake(); f.saved = GmailInboxCoverage("100", repair = true, afterSeconds = 55L, repairToken = "bad")
        f.listing = { after, _, _ -> assertEquals(55L, after); throw GmailCoveragePageExpired() }
        f.run()
        assertEquals(55L, f.saved!!.afterSeconds); assertNull(f.saved!!.repairToken)
        assertTrue(f.saved!!.repair); assertEquals(0, f.oldestReads)
    }

    @Test fun invalidBrowserTokenAndMissingTokenRebuildBoundedly() {
        val f = Fake(); f.saved = GmailInboxCoverage("100", browseToken = "bad")
        f.listing = { _, _, _ -> throw GmailCoveragePageExpired() }
        f.run(older = true)
        assertNull(f.saved!!.browseToken); assertTrue(f.saved!!.browseMore)
        f.listing = { _, token, _ -> assertNull(token); GmailCoveragePage(listOf("rebuild"), "next") }
        f.run(older = true)
        assertEquals("next", f.saved!!.browseToken)
        assertEquals(setOf("rebuild"), f.rows.keys)
    }

    @Test fun onlyExplicitCursorFailuresResetStateNotNetworkAuthOrRateLimit() {
        assertTrue(gmailCoverageCursorFailure(404, "", true, false) is GmailCoverageHistoryExpired)
        assertTrue(gmailCoverageCursorFailure(400, "Invalid startHistoryId", true, false) is GmailCoverageHistoryExpired)
        assertTrue(gmailCoverageCursorFailure(400, "Invalid pageToken", true, true) is GmailCoveragePageExpired)
        assertNull(gmailCoverageCursorFailure(400, "Bad request", true, true))
        assertNull(gmailCoverageCursorFailure(404, "missing mailbox", false, true))
        for (status in listOf(401, 403, 429, 500)) assertNull(gmailCoverageCursorFailure(status, "Invalid pageToken", true, true))
        val f = Fake(); val original = GmailInboxCoverage("100", historyToken = "keep")
        f.saved = original
        f.history = { _, _, _ -> throw IOException("network") }
        val _ = assertThrows(IOException::class.java) { f.run() }
        assertEquals(original, f.saved); assertEquals(0, f.commits)
    }

    @Test fun onlyConfirmedMissingOrNotInboxRemovesLocalRow() {
        val f = Fake(); f.saved = GmailInboxCoverage("100"); f.rows["not-inbox"] = ++f.seq
        f.rows["not-on-page"] = ++f.seq
        f.history = { _, _, _ -> GmailCoveragePage(listOf("404", "not-inbox"), historyId = "200") }
        f.metadata = { id -> gmailInboxMetadata(id) {
            if (id == "404") throw GmailNotFound()
            JSONObject().put("id", id).put("labelIds", JSONArray())
        }?.let { id } }
        f.run()
        assertEquals(2, f.metadataCalls); assertEquals("200", f.saved!!.historyId)
        assertEquals(setOf("not-on-page"), f.rows.keys)
    }

    @Test fun schemaRoundTripsPendingBatchAndRejectsInvalidOrUnknownVersions() {
        val state = GmailInboxCoverage("100", batch = GmailCoverageBatch(listOf("a", "b"), 1, "next", "150"), browseToken = "browse")
        assertEquals(state, GmailInboxCoverage.read(JSONObject(state.json().toString())))
        assertTrue(state.json().getBoolean("pending"))
        assertNull(GmailInboxCoverage.read(state.json().put("version", 2)))
        assertNull(GmailInboxCoverage.read(state.json().put("batch", GmailCoverageBatch(listOf("a"), 9, historyId = "150").json())))
        assertNull(GmailInboxCoverage.read(JSONObject()))
    }

    @Test fun schemaRejectsMissingFieldsWrongTypesAndInconsistentDerivedPending() {
        val valid = GmailInboxCoverage("100", batch = GmailCoverageBatch(listOf("a", "b"), 1, "next", "150"), browseToken = "browse").json()
        assertNotNull(GmailInboxCoverage.read(JSONObject(valid.toString())))
        for (key in listOf("version", "historyId", "repair", "afterSeconds", "repairToken", "historyToken", "batch",
            "deltaPending", "pending", "browseToken", "browseMore", "browseBatch")) {
            assertNull(GmailInboxCoverage.read(JSONObject(valid.toString()).also { val _ = it.remove(key) }))
        }
        assertNull(GmailInboxCoverage.read(JSONObject(valid.toString()).put("version", "1")))
        assertNull(GmailInboxCoverage.read(JSONObject(valid.toString()).put("version", 2)))
        assertNull(GmailInboxCoverage.read(JSONObject(valid.toString()).put("repair", "false")))
        assertNull(GmailInboxCoverage.read(JSONObject(valid.toString()).put("deltaPending", 0)))
        assertNull(GmailInboxCoverage.read(JSONObject(valid.toString()).put("browseMore", "true")))
        assertNull(GmailInboxCoverage.read(JSONObject(valid.toString()).put("pending", "true")))
        assertNull(GmailInboxCoverage.read(JSONObject(valid.toString()).put("pending", false)))
        assertNull(GmailInboxCoverage.read(JSONObject(valid.toString()).put("historyId", 100)))
        assertNull(GmailInboxCoverage.read(JSONObject(valid.toString()).put("historyId", "H0")))
        assertNull(GmailInboxCoverage.read(JSONObject(valid.toString()).put("afterSeconds", "9")))
        assertNull(GmailInboxCoverage.read(JSONObject(valid.toString()).put("afterSeconds", -1)))
        assertNull(GmailInboxCoverage.read(JSONObject(valid.toString()).put("repairToken", JSONArray())))
        assertNull(GmailInboxCoverage.read(JSONObject(valid.toString()).put("browseToken", JSONObject())))
        assertNull(GmailInboxCoverage.read(JSONObject(valid.toString()).put("browseToken", "")))
        assertNull(GmailInboxCoverage.read(JSONObject(valid.toString()).put("batch", "bad")))
        val badOffsetType = GmailCoverageBatch(listOf("a"), 0, null, "150").json().put("offset", "0")
        assertNull(GmailInboxCoverage.read(JSONObject(valid.toString()).put("batch", badOffsetType)))
        val badIdType = JSONObject().put("ids", JSONArray().put(1)).put("offset", 0)
            .put("next", JSONObject.NULL).put("historyId", "150")
        assertNull(GmailInboxCoverage.read(JSONObject(valid.toString()).put("batch", badIdType)))
        val residual = GmailInboxCoverage("100", batch = GmailCoverageBatch(listOf("a"), 1, "next", "150"))
        assertEquals(residual, GmailInboxCoverage.read(JSONObject(residual.json().toString())))
    }

    @Test fun corruptCoverageStateWithCachedRowsTriggersRepairNotCleanDelta() {
        val corrupt = GmailInboxCoverage("100", deltaPending = false, browseMore = false).json()
            .put("historyToken", "inconsistent").put("pending", false)
        assertNull(GmailInboxCoverage.read(corrupt))
        val f = Fake()
        f.hasCache = true
        f.rows["cached"] = ++f.seq
        f.listing = { after, token, _ ->
            if (after == null) { assertNull(token); GmailCoveragePage(listOf("front"), "browse") }
            else { assertEquals(9L, after); assertNull(token); GmailCoveragePage(emptyList()) }
        }
        f.run()
        assertTrue(f.saved!!.repair)
        assertTrue(f.saved!!.deltaPending)
        assertTrue(f.saved!!.pending)
        assertEquals(9L, f.saved!!.afterSeconds)
        f.events.clear()
        f.run()
        assertTrue(f.events.any { it.startsWith("list:9:") })
        assertFalse(f.events.any { it.startsWith("history:") })
        assertFalse(f.saved!!.repair)
        assertNull(f.saved!!.afterSeconds)
        assertTrue(f.saved!!.deltaPending)
    }

    @Test fun historyPageAcceptsLabelAddedAndMessageAddedWithValidatedHistoryId() {
        val page = JSONObject().put("historyId", "18446744073709551615").put("history", JSONArray()
            .put(JSONObject().put("messagesAdded", JSONArray().put(JSONObject().put("message", JSONObject().put("id", "m1")))))
            .put(JSONObject().put("labelsAdded", JSONArray().put(JSONObject()
                .put("message", JSONObject().put("id", "m2")).put("labelIds", JSONArray().put("INBOX")))))
            .put(JSONObject().put("messagesAdded", JSONArray().put(JSONObject().put("message", JSONObject().put("id", "m1")))))
            .put(JSONObject().put("labelsRemoved", JSONArray().put(JSONObject().put("message", JSONObject().put("id", "removed")))))
            .put(JSONObject().put("messagesDeleted", JSONArray().put(JSONObject().put("message", JSONObject().put("id", "deleted")))))
        ).put("nextPageToken", "p2")
        val parsed = parseGmailCoverageHistoryPage(page)
        assertEquals(listOf("m1", "m2", "removed", "deleted"), parsed.ids)
        assertEquals("p2", parsed.next)
        assertEquals("18446744073709551615", parsed.historyId)
        val path = gmailCoverageHistoryPath("18446744073709551615", "p2", 2)
        assertTrue(path.contains("startHistoryId=18446744073709551615"))
        assertTrue(path.contains("historyTypes=messageAdded"))
        assertTrue(path.contains("historyTypes=labelAdded"))
        assertTrue(path.contains("historyTypes=labelRemoved"))
        assertTrue(path.contains("historyTypes=messageDeleted"))
        assertFalse(path.contains("labelId=INBOX"))
        assertTrue(path.contains("maxResults=2"))
        assertTrue(path.contains("pageToken=p2"))
        assertTrue(isGmailHistoryId("0"))
        assertTrue(isGmailHistoryId("18446744073709551615"))
        assertFalse(isGmailHistoryId("18446744073709551616"))
        assertFalse(isGmailHistoryId("01"))
        assertFalse(isGmailHistoryId("-1"))
        assertFalse(isGmailHistoryId("H0"))
        assertFalse(isGmailHistoryId(""))
        val _ = assertThrows(IllegalArgumentException::class.java) {
            val _ = parseGmailCoverageHistoryPage(JSONObject().put("historyId", "H0"))
        }
    }

    @Test fun strictParsersRejectMalformedListAndHistoryResponses() {
        fun historyWith(value: Any?): GmailCoveragePage =
            parseGmailCoverageHistoryPage(JSONObject().put("historyId", "101").put("history", value))
        fun entry(key: String, value: Any?): GmailCoveragePage =
            historyWith(JSONArray().put(JSONObject().put(key, value)))
        fun event(id: Any?): JSONObject =
            JSONObject().put("message", JSONObject().put("id", id))
        val _ = assertThrows(IllegalArgumentException::class.java) { val _ = historyWith("bad") }
        val _ = assertThrows(IllegalArgumentException::class.java) { val _ = historyWith(JSONArray().put("entry")) }
        val _ = assertThrows(IllegalArgumentException::class.java) { val _ = entry("messagesAdded", "bad") }
        val _ = assertThrows(IllegalArgumentException::class.java) { val _ = entry("messagesAdded", JSONArray().put("event")) }
        val _ = assertThrows(IllegalArgumentException::class.java) { val _ = entry("messagesAdded", JSONArray().put(JSONObject())) }
        val _ = assertThrows(IllegalArgumentException::class.java) {
            val _ = entry("labelsRemoved", JSONArray().put(event(" ")))
        }
        val _ = assertThrows(IllegalArgumentException::class.java) {
            val _ = entry("labelsAdded", JSONArray().put(event(7)))
        }
        val _ = assertThrows(IllegalArgumentException::class.java) {
            val _ = parseGmailCoverageHistoryPage(JSONObject().put("historyId", "101").put("nextPageToken", 3))
        }
        val _ = assertThrows(IllegalArgumentException::class.java) {
            val _ = parseGmailCoverageListPage(JSONObject().put("messages", "bad"))
        }
        val _ = assertThrows(IllegalArgumentException::class.java) {
            val _ = parseGmailCoverageListPage(JSONObject().put("messages", JSONArray().put("entry")))
        }
        val _ = assertThrows(IllegalArgumentException::class.java) {
            val _ = parseGmailCoverageListPage(JSONObject().put("messages", JSONArray().put(JSONObject().put("id", ""))))
        }
        val _ = assertThrows(IllegalArgumentException::class.java) {
            val _ = parseGmailCoverageListPage(JSONObject().put("messages", JSONArray().put(JSONObject().put("id", 7))))
        }
        val _ = assertThrows(IllegalArgumentException::class.java) {
            val _ = parseGmailCoverageListPage(JSONObject().put("nextPageToken", 3))
        }
    }

    @Test fun parsersTreatOmittedFieldsAsEmptyWithoutFalseErrors() {
        val history = parseGmailCoverageHistoryPage(JSONObject().put("historyId", "101"))
        assertTrue(history.ids.isEmpty())
        assertNull(history.next)
        assertEquals("101", history.historyId)
        val list = parseGmailCoverageListPage(JSONObject())
        assertTrue(list.ids.isEmpty())
        assertNull(list.next)
        assertNull(list.historyId)
        val emptyHistory = parseGmailCoverageHistoryPage(JSONObject().put("historyId", "101")
            .put("history", JSONArray()).put("nextPageToken", JSONObject.NULL))
        assertTrue(emptyHistory.ids.isEmpty())
        assertNull(emptyHistory.next)
        val emptyList = parseGmailCoverageListPage(JSONObject().put("messages", JSONArray()))
        assertTrue(emptyList.ids.isEmpty())
        val unrelated = parseGmailCoverageHistoryPage(JSONObject().put("historyId", "101")
            .put("history", JSONArray().put(JSONObject().put("messagesDeleted", JSONArray()))))
        assertTrue(unrelated.ids.isEmpty())
    }

    @Test fun malformedHistoryAndListResponsesFailBeforeMetadataOrCommit() {
        val f = Fake()
        f.saved = GmailInboxCoverage("100", deltaPending = false, browseMore = false)
        val missingMessage = JSONObject().put("messagesAdded", JSONArray().put(JSONObject()))
        val badHistory = JSONObject().put("historyId", "200").put("history", JSONArray().put(missingMessage))
        f.history = { _, _, _ -> parseGmailCoverageHistoryPage(badHistory) }
        val _ = assertThrows(IllegalArgumentException::class.java) { f.run() }
        assertEquals("100", f.saved!!.historyId)
        assertEquals(0, f.metadataCalls)
        assertEquals(0, f.commits)

        val g = Fake()
        g.listing = { _, _, _ -> parseGmailCoverageListPage(JSONObject().put("messages", JSONObject())) }
        val _ = assertThrows(IllegalArgumentException::class.java) { g.run() }
        assertNull(g.saved)
        assertEquals(0, g.commits)
    }

    @Test fun labelsRemovedAndNewMailSharePageWithinMetadataBudget() {
        val f = Fake()
        f.saved = GmailInboxCoverage("100")
        val added = JSONObject().put("messagesAdded", JSONArray().put(JSONObject()
            .put("message", JSONObject().put("id", "new"))))
        val removed = JSONObject().put("labelsRemoved", JSONArray().put(JSONObject()
            .put("message", JSONObject().put("id", "flag")).put("labelIds", JSONArray().put("UNREAD"))))
        f.history = { _, _, _ ->
            parseGmailCoverageHistoryPage(JSONObject().put("historyId", "200")
                .put("history", JSONArray().put(added).put(removed)))
        }
        f.run(limit = 1)
        assertEquals(1, f.metadataCalls)
        assertEquals(listOf("new"), f.rows.keys.toList())
        assertEquals("100", f.saved!!.historyId)
        assertEquals(listOf("new", "flag"), f.saved!!.batch!!.ids)
        assertEquals(1, f.saved!!.batch!!.offset)
        assertEquals(1, f.commits)
        f.run(limit = 1)
        assertEquals(2, f.metadataCalls)
        assertEquals(setOf("new", "flag"), f.rows.keys)
        assertEquals("200", f.saved!!.historyId)
        assertFalse(f.saved!!.pending)
        assertEquals(2, f.commits)
    }

    @Test fun labelsRemovedWithInconclusiveMetadataCannotDeleteOrAdvance() {
        val f = Fake()
        f.rows["archived"] = ++f.seq
        f.hasCache = true
        f.saved = GmailInboxCoverage("100")
        val removed = JSONObject().put("labelsRemoved", JSONArray().put(JSONObject()
            .put("message", JSONObject().put("id", "archived"))))
        f.history = { _, _, _ ->
            parseGmailCoverageHistoryPage(JSONObject().put("historyId", "200")
                .put("history", JSONArray().put(removed)))
        }
        f.metadata = { id -> gmailInboxMetadata(id) { JSONObject().put("id", id) }?.let { id } }
        val _ = assertThrows(IllegalArgumentException::class.java) { f.run() }
        assertEquals(1, f.metadataCalls)
        assertEquals(setOf("archived"), f.rows.keys)
        assertEquals("100", f.saved!!.historyId)
        assertEquals(0, f.commits)
    }

    @Test fun confirmedRemovalRollsBackWithOtherMetadataAndCommitFailures() {
        val f = Fake(); f.saved = GmailInboxCoverage("100")
        f.rows["gone"] = ++f.seq
        f.history = { _, _, _ -> GmailCoveragePage(listOf("gone", "live"), historyId = "200") }
        f.metadata = { if (it == "live") throw IOException() else null }
        val _ = assertThrows(IOException::class.java) { f.run() }
        assertEquals(setOf("gone"), f.rows.keys)
        f.metadata = { it.takeIf { id -> id == "live" } }; f.failCommit = true
        val _ = assertThrows(IOException::class.java) { f.run() }
        assertEquals(setOf("gone"), f.rows.keys)
        assertEquals("100", f.saved!!.historyId)
        f.failCommit = false; f.run()
        assertEquals(setOf("live"), f.rows.keys)
        assertEquals("200", f.saved!!.historyId)
    }

    @Test fun earlierHistoryOrRepairCaptureCannotRollBackCursor() {
        val f = Fake(); f.saved = GmailInboxCoverage("18446744073709551614")
        f.history = { _, _, _ -> GmailCoveragePage(listOf("x"), historyId = "9223372036854775808") }
        val _ = assertThrows(IllegalStateException::class.java) { f.run() }
        f.history = { _, _, _ -> throw GmailCoverageHistoryExpired() }
        val _ = assertThrows(IllegalStateException::class.java) { f.run() }
        assertEquals(0, f.metadataCalls); assertEquals(0, f.commits)
    }

    @Test fun repeatedPageTokenNeverAdvancesOrCommits() {
        val f = Fake()
        f.saved = GmailInboxCoverage("100", historyToken = "loop")
        f.history = { _, token, _ ->
            assertEquals("loop", token)
            GmailCoveragePage(emptyList(), "loop", "200")
        }
        val _ = assertThrows(IllegalStateException::class.java) { f.run() }
        assertEquals("100", f.saved!!.historyId)
        assertEquals("loop", f.saved!!.historyToken)
        assertEquals(0, f.commits)

        val g = Fake()
        g.saved = GmailInboxCoverage("100", browseToken = "loop", deltaPending = false, browseMore = true)
        g.listing = { _, token, _ ->
            assertEquals("loop", token)
            GmailCoveragePage(listOf("x"), "loop")
        }
        val _ = assertThrows(IllegalStateException::class.java) { g.run(older = true) }
        assertNull(g.saved!!.browseBatch)
        assertEquals(0, g.commits)
    }

    @Test fun profileHistoryIdMustBeValidDecimalBeforeCoverageRequests() {
        val f = Fake()
        f.profile = "H0"
        val _ = assertThrows(IllegalArgumentException::class.java) { f.run() }
        assertFalse(f.events.any { it.startsWith("list:") || it.startsWith("history:") || it.startsWith("meta:") })
        assertEquals(0, f.commits)
    }

    @Test fun filteredNonInboxActivityDoesNotTriggerHomepageMetadata() {
        val f = Fake(); f.saved = GmailInboxCoverage("100")
        val entry = JSONObject().put("messagesDeleted", JSONArray().put(JSONObject()
            .put("message", JSONObject().put("id", "unrelated"))))
        f.history = { _, _, _ ->
            parseGmailCoverageHistoryPage(JSONObject().put("historyId", "101").put("history", JSONArray().put(entry))) { false }
        }
        f.run()
        assertEquals(listOf("history:100:null:2", "commit"), f.events)
        assertEquals("101", f.saved!!.historyId)
    }

    @Test fun noDeltaHistoryCalibratesHomepageWithinMetadataBudget() {
        val f = Fake()
        f.saved = GmailInboxCoverage("100", deltaPending = false, browseMore = false)
        f.history = { start, token, max ->
            assertEquals("100", start); assertNull(token); assertEquals(2, max)
            GmailCoveragePage(emptyList(), historyId = "101")
        }
        f.listing = { after, token, max ->
            assertNull(after); assertNull(token); assertEquals(2, max)
            GmailCoveragePage(listOf("front", "front2", "extra"), "older")
        }
        f.run(limit = 2)
        assertEquals(listOf("history:100:null:2", "list:null:null:2", "meta:front", "meta:front2", "commit"), f.events)
        assertEquals(2, f.metadataCalls)
        assertEquals(setOf("front", "front2"), f.rows.keys)
        assertEquals("101", f.saved!!.historyId)
        assertFalse(f.saved!!.pending)
        assertNull(f.saved!!.browseToken)
        assertFalse(f.saved!!.browseMore)
    }

    @Test fun repairCompletionDoesNotSqueezeCalibrationIntoRepairRun() {
        val f = Fake(); f.rows["kept"] = ++f.seq; f.hasCache = true
        f.saved = GmailInboxCoverage("100", repair = true, afterSeconds = 55L)
        f.listing = { after, token, max ->
            assertEquals(55L, after); assertNull(token); assertEquals(2, max)
            GmailCoveragePage(emptyList())
        }
        f.run(limit = 2)
        assertEquals(listOf("list:55:null:2", "commit"), f.events)
        assertEquals(0, f.metadataCalls)
        assertFalse(f.saved!!.repair)
        assertNull(f.saved!!.afterSeconds)
        assertNull(f.saved!!.repairToken)
        assertTrue(f.saved!!.deltaPending)
        assertTrue(f.saved!!.pending)
        assertEquals("100", f.saved!!.historyId)
        assertEquals(setOf("kept"), f.rows.keys)
    }

    @Test fun commitGuardRejectsStaleMetadataAndAllowsUnrelatedSettings() {
        val meta = JSONObject().put("user", "one@example.com").put("oauth", true).put("gen", "g1")
            .put("seq", 7).put("ids", JSONObject().put("1", "g1"))
            .put("gmailCoverage", GmailInboxCoverage("100", deltaPending = false).json())
            .put("syncMode", "auto")
        val ident = accountIdentity(meta)!!
        val base = captureGmailCommitSnapshot(meta, ident)
        val targetMeta = JSONObject().put("seq", 8).put("ids", JSONObject().put("1", "g1").put("2", "g2"))
            .put("gmailCoverage", GmailInboxCoverage("101").json())
        val target = captureGmailCommitSnapshot(targetMeta, ident)
        requireGmailCommitCurrent(meta, base, target, ident)
        val settingsEdited = JSONObject(meta.toString()).put("syncMode", "manual").put("note", "kept")
        requireGmailCommitCurrent(settingsEdited, base, target, ident)
        val merged = JSONObject(settingsEdited.toString())
        val _ = merged.put("seq", 8)
        val _ = merged.put("ids", JSONObject(targetMeta.getJSONObject("ids").toString()))
        val _ = merged.put("gmailCoverage", JSONObject(targetMeta.getJSONObject("gmailCoverage").toString()))
        requireGmailCommitCurrent(merged, base, target, ident)
        val _ = assertThrows(GmailCommitConflict::class.java) {
            requireGmailCommitCurrent(JSONObject(meta.toString()).put("seq", 9), base, target, ident)
        }
        val _ = assertThrows(GmailCommitConflict::class.java) {
            requireGmailCommitCurrent(JSONObject(meta.toString()).put("ids", JSONObject().put("1", "other")), base, target, ident)
        }
        val _ = assertThrows(GmailCommitConflict::class.java) {
            requireGmailCommitCurrent(JSONObject(meta.toString()).put("gmailCoverage", GmailInboxCoverage("102").json()), base, target, ident)
        }
        val _ = assertThrows(GmailCommitConflict::class.java) {
            requireGmailCommitCurrent(JSONObject(meta.toString()).also { val _ = it.remove("gmailCoverage") }, base, target, ident)
        }
        val _ = assertThrows(AccountChanged::class.java) {
            requireGmailCommitCurrent(JSONObject(meta.toString()).put("gen", "g2"), base, target, ident)
        }
        val _ = assertThrows(AccountChanged::class.java) {
            requireGmailCommitCurrent(JSONObject(meta.toString()).put("key", "pw"), base, target, ident)
        }
        val _ = assertThrows(AccountChanged::class.java) {
            requireGmailCommitCurrent(meta, base, target, AccountIdentity("other@example.com", true, "g1"))
        }
    }

    @Test fun residualBatchAtIdsSizeCompletesWithoutRefetchOrMetadata() {
        val f = Fake()
        f.saved = GmailInboxCoverage("100", batch = GmailCoverageBatch(listOf("a"), 1, null, "150"))
        f.run()
        assertEquals(listOf("commit"), f.events)
        assertEquals(0, f.metadataCalls)
        assertEquals("150", f.saved!!.historyId)
        assertNull(f.saved!!.batch)
        assertFalse(f.saved!!.pending)
    }

    @Test fun oversizedInitialPageAlsoHonorsBudgetBeforeDelta() {
        val f = Fake()
        f.listing = { _, _, _ -> GmailCoveragePage(listOf("1", "2", "3"), "browse") }
        f.run(limit = 2)
        assertEquals(2, f.metadataCalls); assertEquals(2, f.saved!!.browseBatch!!.offset)
        f.run(limit = 2)
        assertEquals(3, f.metadataCalls); assertNull(f.saved!!.browseBatch)
        assertEquals(0, f.events.count { it.startsWith("history:") })
        assertEquals("browse", f.saved!!.browseToken)
    }
}
