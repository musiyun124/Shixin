package app.shixin.mail

import java.util.concurrent.CancellationException
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class ImapInboxCoverageTest {
    private fun ids(first: Int, last: Int): List<Long> = (first..last).map { it.toLong() }
    private data class Read(val before: Long?, val limit: Int)

    /** Only transport/storage are fakes: every test drives the production public orchestration. */
    private class Mailbox(var server: List<Long>, val limit: Int = 10) {
        var validity = 7L
        var source = "inbox-a"
        var meta = JSONObject()
        val cache = linkedSetOf<Long>()
        val reads = mutableListOf<Read>()
        val commits = mutableListOf<ImapInboxCoverage>()
        var failCommit: Int? = null
        var cancelInCommit = false
        var cancelled = false
        var sourceValid = true
        var afterRead: (Long?) -> Unit = {}
        var afterCommit: (Int) -> Unit = {}
        var overridePage: ImapCoveragePage<Long>? = null

        fun state(): ImapInboxCoverage = requireNotNull(ImapInboxCoverage.fromJson(meta.optJSONObject(IMAP_COVERAGE_KEY), validity))

        fun sync(older: Boolean = false): ImapInboxCoverage {
            val stored = ImapInboxCoverage.fromJson(meta.optJSONObject(IMAP_COVERAGE_KEY), meta.optLong("v"))
            val reset = meta.optLong("v") != validity || (stored != null && stored.source != source)
            val current = if (reset) null else stored
            var commitNumber = 0
            return runImapInboxCoverage(current, validity, source, if (reset || current != null) null else cache.minOrNull(),
                meta.optBoolean("more", true), reset, older, limit,
                uid = { it }, page = { before, size ->
                    val _ = reads.add(Read(before, size))
                    val sorted = server.sorted()
                    // Use the same deleted-anchor binary search as the real IMAP adapter.
                    val end = if (before == null) sorted.size else imapBeforeUid(before, sorted.size) { sorted[it - 1] }
                    val start = maxOf(0, end - size)
                    val result = overridePage ?: ImapCoveragePage(sorted.subList(start, end), start > 0)
                    afterRead(before)
                    result
                }, check = {
                    if (cancelled) throw CancellationException()
                    if (!sourceValid) throw AccountChanged()
                }, commit = { next, rows, clear, _ ->
                    commitNumber++
                    if (commitNumber == failCommit) error("injected atomic commit failure")
                    if (cancelInCommit) throw CancellationException()
                    // Simulate Cache.commit's all-or-nothing transaction, including the serialized checkpoint.
                    val nextMeta = JSONObject(meta.toString()).put("v", validity)
                        .put(IMAP_COVERAGE_KEY, next.toJson()).put("more", next.more)
                    if (clear) cache.clear()
                    val _ = cache.addAll(rows)
                    meta = nextMeta
                    val _ = commits.add(next)
                    afterCommit(commitNumber)
                })
        }

        fun reopen(): Mailbox = Mailbox(server, limit).also {
            it.validity = validity
            it.source = source
            it.meta = JSONObject(meta.toString())
            val _ = it.cache.addAll(cache)
        }
    }

    @Test
    fun firstLoginAndFirstOlderOnlyFetchLatestLimitNotAllHistory() {
        for (older in listOf(false, true)) {
            val box = Mailbox(ids(1, 100), 50)
            val state = box.sync(older)
            assertEquals(listOf(Read(null, 50)), box.reads)
            assertEquals(ids(51, 100).toSet(), box.cache)
            assertEquals(100L, state.high)
            assertEquals(51L, state.historyBefore)
            assertTrue(state.historyMore)
            assertFalse(state.pending)
        }
    }

    @Test
    fun offlineGapBridgesWithoutJumpingFromHeadToGlobalMinimum() {
        val box = Mailbox(ids(1, 100), 50)
        val _ = box.sync()
        box.server = ids(1, 180)
        box.reads.clear()
        val state = box.sync()
        assertEquals(listOf(Read(null, 50), Read(131, 50)), box.reads)
        assertEquals(ids(51, 180).toSet(), box.cache)
        assertEquals(180L, state.high)
        assertEquals(51L, state.historyBefore)
        assertFalse(state.pending)
        box.reads.clear()
        val end = box.sync(older = true)
        assertEquals(listOf(Read(51, 50)), box.reads)
        assertEquals(ids(1, 180).toSet(), box.cache)
        assertFalse(end.more)
    }

    @Test
    fun bridgeSpansThreeMoreVisitsAndNeverAdvancesHighPrematurely() {
        val box = Mailbox(ids(1, 100))
        val _ = box.sync()
        box.server = ids(1, 145)
        var state = box.sync()
        assertEquals(100L, state.high)
        assertEquals(ImapCoverageBridge(145, 100, 126), state.bridge)
        for (cursor in listOf(116L, 106L)) {
            val count = box.reads.size
            state = box.sync(older = true)
            assertEquals(count + 1, box.reads.size)
            assertEquals(100L, state.high)
            assertEquals(cursor, state.bridge?.before)
        }
        state = box.sync(older = true)
        assertEquals(145L, state.high)
        assertFalse(state.pending)
        assertEquals(91L, state.historyBefore)
        assertEquals(ids(91, 145).toSet(), box.cache)
        val _ = box.sync(older = true)
        assertEquals(Read(91, 10), box.reads.last())
    }

    @Test
    fun sparseUidGapsAreNotMissingMailAndHistoryHasIndependentCursor() {
        val box = Mailbox(listOf(5, 11, 20, 30, 40).map { it.toLong() }, 2)
        val _ = box.sync()
        box.server = listOf(5, 11, 20, 30, 40, 80, 150, 300, 500, 900).map { it.toLong() }
        val pending = box.sync()
        assertEquals(ImapCoverageBridge(900, 40, 150), pending.bridge)
        val done = box.sync(older = true)
        assertEquals(900L, done.high)
        assertEquals(30L, done.historyBefore)
        assertFalse(done.pending)
        val _ = box.sync(older = true)
        assertEquals(Read(30, 2), box.reads.last())
        val end = box.sync(older = true)
        assertEquals(box.server.toSet(), box.cache)
        assertFalse(end.more)
    }

    @Test
    fun legacyRepairUsesFixedOldMinimumNotAnyCachedOverlapOrOldMoreFalse() {
        val box = Mailbox(ids(1, 60))
        box.meta = JSONObject().put("v", 7L).put("more", false)
        val _ = box.cache.addAll(listOf(1L, 2L, 29L, 30L) + ids(51, 60))
        var state = box.sync()
        assertEquals(ImapCoverageBridge(60, 1, 41), state.bridge)
        assertTrue(box.meta.getBoolean("more"))
        repeat(3) {
            state = box.sync(older = true)
            assertTrue(state.pending) // Includes an entire visit over already-cached 29/30.
            assertEquals(1L, state.bridge?.stop)
        }
        state = box.sync(older = true)
        assertFalse(state.pending)
        assertFalse(state.more)
        assertEquals(ids(1, 60).toSet(), box.cache)
    }

    @Test
    fun legacyOldestBoundaryAbsorbsServerMoreWhenBridgeEndsOnEqualLow() {
        val box = Mailbox(ids(1, 60), 10)
        box.meta = JSONObject().put("v", 7L).put("more", false)
        val _ = box.cache.addAll(ids(21, 30))
        var state = box.sync()
        assertEquals(ImapCoverageBridge(60, 21, 41), state.bridge)
        assertTrue(state.pending)
        state = box.sync(older = true)
        assertEquals(ImapCoverageBridge(60, 21, 31), state.bridge)
        state = box.sync(older = true)
        assertEquals(60L, state.high)
        assertNull(state.bridge)
        assertEquals(21L, state.historyBefore)
        assertTrue(state.historyMore)
        assertFalse(state.pending)
        assertTrue(state.more)
        assertTrue(box.meta.getBoolean("more"))
        state = box.sync(older = true)
        assertEquals(11L, state.historyBefore)
        assertTrue(state.historyMore)
        state = box.sync(older = true)
        assertEquals(1L, state.historyBefore)
        assertFalse(state.more)
        assertEquals(ids(1, 60).toSet(), box.cache)
        assertEquals(listOf<Long?>(null, 51, 41, 31, 21, 11), box.reads.map { it.before })
    }

    @Test
    fun observeHeadEqualLowAbsorbsMoreFromNewHead() {
        val box = Mailbox(ids(1, 30), 10)
        box.meta = JSONObject().put("v", 7L).put("more", false)
        val _ = box.cache.addAll(listOf(21L, 30L))
        var state = box.sync()
        assertEquals(listOf(Read(null, 10)), box.reads)
        assertEquals(30L, state.high)
        assertNull(state.bridge)
        assertEquals(21L, state.historyBefore)
        assertTrue(state.historyMore)
        assertFalse(state.pending)
        assertTrue(state.more)
        state = box.sync(older = true)
        assertEquals(11L, state.historyBefore)
        assertTrue(state.historyMore)
        state = box.sync(older = true)
        assertEquals(1L, state.historyBefore)
        assertFalse(state.more)
        assertEquals(ids(1, 30).toSet(), box.cache)
    }

    @Test
    fun emptyInboxThenSmallAndOverLimitArrivalsCompleteCorrectly() {
        val box = Mailbox(emptyList(), 10)
        val empty = box.sync()
        assertEquals(0L, empty.high)
        assertEquals(0L, empty.top)
        assertEquals(0L, empty.historyBefore)
        assertFalse(empty.pending)
        assertFalse(empty.more)
        assertTrue(box.cache.isEmpty())
        assertEquals(listOf(Read(null, 10)), box.reads)

        box.server = ids(1, 5)
        box.reads.clear()
        val small = box.sync()
        assertEquals(listOf(Read(null, 10)), box.reads)
        assertEquals(5L, small.high)
        assertEquals(5L, small.top)
        assertEquals(1L, small.historyBefore)
        assertFalse(small.pending)
        assertFalse(small.more)
        assertEquals(ids(1, 5).toSet(), box.cache)
        assertFalse(box.meta.getBoolean("more"))

        val large = Mailbox(emptyList(), 10)
        val _ = large.sync()
        large.server = ids(1, 25)
        large.reads.clear()
        var state = large.sync()
        assertEquals(listOf(Read(null, 10), Read(16, 10)), large.reads)
        assertEquals(0L, state.high)
        assertEquals(ImapCoverageBridge(25, 0, 6), state.bridge)
        assertTrue(state.pending)
        assertTrue(large.meta.getBoolean("more"))
        state = large.sync(older = true)
        assertEquals(25L, state.high)
        assertNull(state.bridge)
        assertEquals(1L, state.historyBefore)
        assertFalse(state.pending)
        assertFalse(state.more)
        assertEquals(ids(1, 25).toSet(), large.cache)
        assertEquals(listOf(Read(null, 10), Read(16, 10), Read(6, 10)), large.reads)
    }

    @Test
    fun sameValiditySourceChangeCommitsOnlyFreshHeadAndDropsOldCursor() {
        val box = Mailbox(ids(1, 80), 10)
        val initial = box.sync()
        assertEquals(80L, initial.high)
        box.server = ids(1, 120)
        val pending = box.sync()
        assertTrue(pending.pending)
        assertEquals(ImapCoverageBridge(120, 80, 101), pending.bridge)
        box.source = "inbox-b"
        box.server = ids(101, 135)
        box.reads.clear()
        val state = box.sync(older = true)
        assertEquals(listOf(Read(null, 10)), box.reads)
        assertEquals(ids(126, 135).toSet(), box.cache)
        assertEquals(7L, state.uidValidity)
        assertEquals("inbox-b", state.source)
        assertEquals(135L, state.high)
        assertEquals(135L, state.top)
        assertNull(state.bridge)
        assertFalse(state.pending)
        assertTrue(state.more)
        assertEquals(7L, box.meta.getLong("v"))
    }

    @Test
    fun sourceDigestBindsIdentityAndServerButNotCredentials() {
        val base = JSONObject().put("user", "mail@example.org").put("gen", "gen-1")
            .put("key", "secret-1").put("smtpKey", "smtp-secret")
            .put("imapHost", "IMAP.Example.org").put("imapPort", 993)
            .put("imapSecurity", "ssl").put("imapPrefix", "")
        val source = requireNotNull(imapCoverageSource(base))
        assertEquals(source, imapCoverageSource(JSONObject(base.toString()).put("key", "secret-2")))
        assertEquals(source, imapCoverageSource(JSONObject(base.toString()).put("smtpKey", "other")))
        assertEquals(source, imapCoverageSource(JSONObject(base.toString()).put("imapHost", "imap.example.org")))
        assertNotEquals(source, imapCoverageSource(JSONObject(base.toString()).put("imapHost", "imap.other.org")))
        assertNotEquals(source, imapCoverageSource(JSONObject(base.toString()).put("imapPrefix", "Archive/")))
        assertNotEquals(source, imapCoverageSource(JSONObject(base.toString()).put("imapPort", 143)))
        assertNotEquals(source, imapCoverageSource(JSONObject(base.toString()).put("imapSecurity", "starttls")))
        assertNotEquals(source, imapCoverageSource(JSONObject(base.toString()).put("gen", "gen-2")))
        assertNotEquals(source, imapCoverageSource(JSONObject(base.toString()).put("user", "other@example.org")))
        assertNull(imapCoverageSource(JSONObject(base.toString()).put("oauth", true)))
        assertNull(imapCoverageSource(JSONObject().put("v", 7L)))
    }

    @Test
    fun realMetaPendingRequiresExactSourceAndStrictCheckpoint() {
        val meta = JSONObject().put("user", "mail@example.org").put("gen", "gen-1")
            .put("key", "secret").put("imapHost", "imap.example.org").put("imapPort", 993)
            .put("imapSecurity", "ssl").put("imapPrefix", "").put("v", 7L)
        val source = requireNotNull(imapCoverageSource(meta))
        val done = ImapInboxCoverage(7, 10, 10, 1, 1, false, source = source)
        val _ = meta.put(IMAP_COVERAGE_KEY, done.toJson())
        assertFalse(imapCoveragePending(meta))
        val _ = meta.put("key", "changed-secret")
        assertFalse(imapCoveragePending(meta))
        val pending = done.copy(top = 20, headBefore = 11, bridge = ImapCoverageBridge(20, 10, 11))
        val _ = meta.put(IMAP_COVERAGE_KEY, pending.toJson())
        assertTrue(imapCoveragePending(meta))
        val _ = meta.put(IMAP_COVERAGE_KEY, done.toJson())
        val _ = meta.put("imapHost", "imap.other.org")
        assertTrue(imapCoveragePending(meta))
        val _ = meta.put("imapHost", "imap.example.org")
        assertFalse(imapCoveragePending(meta))
        val _ = meta.put(IMAP_COVERAGE_KEY, JSONObject().put("pending", false))
        assertTrue(imapCoveragePending(meta))
        val _ = meta.put(IMAP_COVERAGE_KEY, "not-an-object")
        assertTrue(imapCoveragePending(meta))
        val _ = meta.remove(IMAP_COVERAGE_KEY)
        assertTrue(imapCoveragePending(meta))
        val _ = meta.put(IMAP_COVERAGE_KEY, done.toJson()).put("oauth", true)
        assertTrue(imapCoveragePending(meta))
    }

    @Test
    fun invalidJsonNeverClaimsCompletedAndLegacyMigrationStillRepairs() {
        val box = Mailbox(ids(1, 30), 5)
        box.meta = JSONObject().put("v", 7L).put("more", false)
            .put(IMAP_COVERAGE_KEY, JSONObject().put("pending", false))
        val _ = box.cache.addAll(listOf(1L, 30L))
        assertTrue(imapCoveragePending(box.meta))
        val state = box.sync()
        assertTrue(state.pending)
        assertEquals(ImapCoverageBridge(30, 1, 21), state.bridge)
        assertTrue(imapCoveragePending(box.meta))
        assertTrue(box.meta.getBoolean("more"))
    }

    @Test
    fun failedBridgeCommitRetainsHeadAndDurableCursorResumesAfterReopen() {
        val box = Mailbox(ids(1, 100))
        val _ = box.sync()
        box.server = ids(1, 145)
        box.failCommit = 2
        val _ = assertThrows(IllegalStateException::class.java) { val _ = box.sync() }
        assertEquals(ImapCoverageBridge(145, 100, 136), box.state().bridge)
        assertEquals((ids(91, 100) + ids(136, 145)).toSet(), box.cache)
        val reopened = box.reopen()
        val state = reopened.sync(older = true)
        assertEquals(listOf(Read(136, 10)), reopened.reads)
        assertEquals(ImapCoverageBridge(145, 100, 126), state.bridge)
        assertTrue(reopened.cache.containsAll(ids(126, 145)))
    }

    @Test
    fun failedHeadCommitDoesNotExposeRowsOrCheckpoint() {
        val box = Mailbox(ids(1, 100))
        val _ = box.sync()
        val before = box.meta.toString()
        box.server = ids(1, 145)
        box.failCommit = 1
        val _ = assertThrows(IllegalStateException::class.java) { val _ = box.sync() }
        assertEquals(before, box.meta.toString())
        assertEquals(ids(91, 100).toSet(), box.cache)
    }

    @Test
    fun cancellationAfterNetworkAndInsideAtomicCommitNeverAdvancesPage() {
        for (inside in listOf(false, true)) {
            val box = Mailbox(ids(1, 100))
            val _ = box.sync()
            val before = box.meta.toString()
            box.server = ids(1, 145)
            if (inside) box.cancelInCommit = true else box.afterRead = { box.cancelled = true }
            val _ = assertThrows(CancellationException::class.java) { val _ = box.sync() }
            assertEquals(before, box.meta.toString())
            assertEquals(ids(91, 100).toSet(), box.cache)
        }
    }

    @Test
    fun cancellationBetweenPagesKeepsOnlySuccessfulHeadAndReopenContinues() {
        val box = Mailbox(ids(1, 100))
        val _ = box.sync()
        box.server = ids(1, 145)
        box.afterCommit = { if (it == 1) box.cancelled = true }
        val _ = assertThrows(CancellationException::class.java) { val _ = box.sync() }
        assertEquals(ImapCoverageBridge(145, 100, 136), box.state().bridge)
        val reopened = box.reopen()
        val _ = reopened.sync(older = true)
        assertEquals(Read(136, 10), reopened.reads.single())
        assertEquals(ImapCoverageBridge(145, 100, 126), reopened.state().bridge)
    }

    @Test
    fun sourceInvalidationAfterSecondReadDoesNotCommitForeignPage() {
        val box = Mailbox(ids(1, 100))
        val _ = box.sync()
        box.server = ids(1, 145)
        box.afterRead = { if (it != null) box.sourceValid = false }
        val _ = assertThrows(AccountChanged::class.java) { val _ = box.sync() }
        assertEquals(ImapCoverageBridge(145, 100, 136), box.state().bridge)
        assertEquals((ids(91, 100) + ids(136, 145)).toSet(), box.cache)
    }

    @Test
    fun continuousNewHeadsCannotStarveOrResetFrozenBridge() {
        val box = Mailbox(ids(1, 20), 5)
        val _ = box.sync()
        box.server = ids(1, 60)
        var state = box.sync()
        assertEquals(ImapCoverageBridge(60, 20, 51), state.bridge)
        var visits = 0
        var before = 51L
        while (state.high == 20L && visits < 10) {
            visits++
            box.server = ids(1, 60 + visits * 5)
            val count = box.reads.size
            state = box.sync()
            assertEquals(count + 2, box.reads.size)
            state.bridge?.let {
                assertEquals(60L, it.upper)
                assertEquals(20L, it.stop)
                assertTrue(it.before < before)
                before = it.before
            }
        }
        assertTrue(visits < 10)
        assertEquals(60L, state.high)
        assertTrue(state.top > 60L)
        assertTrue(state.pending)
        assertTrue(box.meta.getBoolean("more"))
        val latestTop = state.top
        val count = box.reads.size
        state = box.sync(older = true)
        assertEquals(count + 1, box.reads.size)
        assertEquals(latestTop, state.bridge?.upper)
        assertEquals(60L, state.bridge?.stop)
    }

    @Test
    fun overlappingHeadCanAdvanceHighWithoutExtraPageAndRetainsHistory() {
        val box = Mailbox(ids(1, 100), 50)
        val _ = box.sync()
        box.server = ids(1, 110)
        box.reads.clear()
        val state = box.sync()
        assertEquals(listOf(Read(null, 50)), box.reads)
        assertEquals(110L, state.high)
        assertEquals(51L, state.historyBefore)
        assertFalse(state.pending)
    }

    @Test
    fun deletedCursorsAndSparseBinarySearchDoNotSkipEarlierRows() {
        val box = Mailbox(ids(1, 100), 50)
        val _ = box.sync()
        box.server = ids(1, 100).filter { it != 51L }
        val state = box.sync(older = true)
        assertEquals(Read(51, 50), box.reads.last())
        assertTrue(box.cache.containsAll(ids(1, 50)))
        assertFalse(state.more)
        val sparse = listOf(3L, 10L, 90L, 200L)
        for ((anchor, expected) in listOf(1L to 0, 3L to 0, 5L to 1, 10L to 1, 89L to 2, 90L to 2, 201L to 4)) {
            assertEquals(expected, imapBeforeUid(anchor, sparse.size) { sparse[it - 1] })
        }
        assertEquals(0, imapBeforeUid(10L, 0) { error("empty search") })
    }

    @Test
    fun emptySameValidityNeverDeletesCacheOrErasesHistoryCheckpoint() {
        val box = Mailbox(ids(1, 100), 50)
        val initial = box.sync()
        box.server = emptyList()
        val state = box.sync()
        assertEquals(initial, state)
        assertEquals(ids(51, 100).toSet(), box.cache)
    }

    @Test
    fun uidValidityChangeDropsOldCursorAndOnlyCommitsOneHead() {
        val box = Mailbox(ids(1, 100))
        val _ = box.sync()
        box.server = ids(1, 145)
        assertTrue(box.sync().pending)
        box.validity = 8L
        box.server = ids(1, 35)
        box.reads.clear()
        val state = box.sync(older = true)
        assertEquals(listOf(Read(null, 10)), box.reads)
        assertEquals(ids(26, 35).toSet(), box.cache)
        assertEquals(35L, state.high)
        assertEquals(8L, state.uidValidity)
        assertNull(state.bridge)
    }

    @Test
    fun atHistoryTailMoreIsFalseAndRepeatedOlderDoesNoIo() {
        val box = Mailbox(ids(1, 15))
        val _ = box.sync()
        assertTrue(box.state().more)
        val state = box.sync(older = true)
        assertFalse(state.more)
        val count = box.reads.size
        val _ = box.sync(older = true)
        assertEquals(count, box.reads.size)
        assertFalse(box.meta.getBoolean("more"))
        assertEquals(ids(1, 15).toSet(), box.cache)
    }

    @Test
    fun olderOnLegacyMigrationHasOnePageBudgetAndStillExposesPending() {
        val box = Mailbox(ids(1, 40), 5)
        box.meta = JSONObject().put("v", 7L).put("more", false)
        val _ = box.cache.addAll(listOf(1L, 40L))
        val state = box.sync(older = true)
        assertEquals(listOf(Read(null, 5)), box.reads)
        assertEquals(ImapCoverageBridge(40, 1, 36), state.bridge)
        assertTrue(state.pending && state.more)
    }

    @Test
    fun invalidUidsOrderingPageSizeAndSourceValidityAreRejectedWithoutCommit() {
        val invalid = listOf(
            ImapCoveragePage(listOf(0L), false),
            ImapCoveragePage(listOf(0x100000000L), false),
            ImapCoveragePage(listOf(3L, 2L), false),
            ImapCoveragePage(listOf(2L, 2L), false),
            ImapCoveragePage(emptyList<Long>(), true),
            ImapCoveragePage(ids(1, 11), false)
        )
        for (page in invalid) {
            val box = Mailbox(ids(1, 100))
            box.overridePage = page
            val _ = assertThrows(IllegalArgumentException::class.java) { val _ = box.sync() }
            assertTrue(box.commits.isEmpty())
            assertTrue(box.cache.isEmpty())
        }
        for (validity in listOf(0L, -1L, 0x100000000L)) {
            val box = Mailbox(ids(1, 100))
            box.validity = validity
            val _ = assertThrows(IllegalArgumentException::class.java) { val _ = box.sync() }
            assertTrue(box.reads.isEmpty())
        }
    }

    @Test
    fun checkpointRoundTripIsStrictAndNewSyncFieldsDoNotWriteCredentialsOrSettings() {
        val state = ImapInboxCoverage(7, 10, 100, 91, 1, false, ImapCoverageBridge(100, 10, 71), source = "inbox-a")
        assertEquals(state, ImapInboxCoverage.fromJson(JSONObject(state.toJson().toString()), 7))
        assertEquals(state, ImapInboxCoverage.fromJson(JSONObject(state.toJson().toString()), 7, "inbox-a"))
        assertNull(ImapInboxCoverage.fromJson(JSONObject(state.toJson().toString()), 7, "inbox-b"))
        val bad = listOf(
            state.toJson().put("version", 2), state.toJson().put("uidValidity", 8),
            state.toJson().put("high", -1), state.toJson().put("top", 0x100000000L),
            state.toJson().put("headBefore", "91"), state.toJson().put("pending", false),
            state.toJson().put("historyMore", "false"), state.toJson().put("source", ""),
            state.toJson().put("source", 7),
            state.toJson().also { val _ = it.remove("source") },
            state.toJson().put("historyBefore", 0), state.toJson().put("headBefore", 0),
            state.toJson().put("bridge", JSONObject().put("upper", 100).put("stop", 11).put("before", 71)),
            state.toJson().put("bridge", JSONObject().put("upper", 100).put("stop", 10).put("before", 10))
        )
        for (json in bad) assertNull(ImapInboxCoverage.fromJson(json, 7))
        assertTrue(imapCoveragePending(JSONObject().put("v", 7)))
        val current = JSONObject().put("user", "mail@example.org").put("key", "unchanged-secret")
            .put("imapHost", "imap.example.org").put("autoCache", false)
        val synced = JSONObject().put(IMAP_COVERAGE_KEY, state.toJson()).put("gmailCoverage", JSONObject().put("version", 1))
            .put("user", "foreign").put("key", "must-not-write").put("imapHost", "foreign").put("autoCache", true)
        val merged = mergeSyncMeta(current, synced)
        assertNotNull(merged.optJSONObject("gmailCoverage"))
        assertEquals(state, ImapInboxCoverage.fromJson(merged.getJSONObject(IMAP_COVERAGE_KEY), 7))
        assertEquals("mail@example.org", merged.getString("user"))
        assertEquals("unchanged-secret", merged.getString("key"))
        assertEquals("imap.example.org", merged.getString("imapHost"))
        assertFalse(merged.getBoolean("autoCache"))
        assertFalse(state.toJson().has("key"))
        assertFalse(state.toJson().has("imapHost"))
    }
}
