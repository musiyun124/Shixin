package app.shixin.mail

import java.io.IOException
import java.util.concurrent.CancellationException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class InboxCatchupTest {
    private val gmailExpected = AccountIdentity("user@example.com", true, "g1")
    private val imapExpected = AccountIdentity("user@example.com", false, "g1")

    private fun gmailMeta(pending: Boolean, gen: String = "g1"): JSONObject {
        val coverage = GmailInboxCoverage("100", deltaPending = pending, browseMore = false)
        return JSONObject()
            .put("user", "user@example.com")
            .put("oauth", true)
            .put("gen", gen)
            .put("gmailCoverage", coverage.json())
    }

    private fun imapMeta(pending: Boolean, validity: Long = 7L): JSONObject {
        val meta = JSONObject().put("user", "user@example.com").put("gen", "g1").put("v", validity)
        val source = imapCoverageSource(meta) ?: error("missing coverage source")
        val coverage = if (pending) {
            ImapInboxCoverage(
                uidValidity = validity,
                high = 10L,
                top = 20L,
                headBefore = 11L,
                historyBefore = 11L,
                historyMore = false,
                bridge = ImapCoverageBridge(upper = 20L, stop = 10L, before = 16L),
                source = source
            )
        } else {
            ImapInboxCoverage(
                uidValidity = validity,
                high = 10L,
                top = 10L,
                headBefore = 5L,
                historyBefore = 5L,
                historyMore = false,
                source = source
            )
        }
        return meta.put(IMAP_COVERAGE_KEY, coverage.toJson())
    }

    private fun runRound(
        owner: String,
        expected: AccountIdentity,
        statusPending: () -> Boolean,
        readMeta: () -> JSONObject,
        cancelled: () -> Boolean = { false },
        sync: (() -> Boolean) -> Unit = { _ -> },
        writePending: (Boolean) -> Unit = { _ -> }
    ): InboxCatchupRound<Unit> = runInboxCatchupRound(
        owner = owner,
        expected = expected,
        statusPending = statusPending,
        readMeta = readMeta,
        cancelled = cancelled,
        sync = sync,
        writePending = writePending
    )

    private fun expectSynced(result: InboxCatchupRound<*>): InboxCatchupRound.Synced<*> =
        result as? InboxCatchupRound.Synced<*> ?: throw AssertionError("expected Synced but was $result")

    @Test
    fun pendingPredicateRejectsMissingCorruptLegacyAndForeignCoverage() {
        assertTrue(inboxCoveragePending(JSONObject()))
        assertTrue(inboxCoveragePending(JSONObject().put("user", "user@example.com").put("gen", "g1")))
        assertTrue(inboxCoveragePending(gmailMeta(true)))
        assertFalse(inboxCoveragePending(gmailMeta(false)))
        assertTrue(inboxCoveragePending(JSONObject(gmailMeta(false).toString()).also {
            val _ = it.remove("gmailCoverage")
        }))
        assertTrue(inboxCoveragePending(
            gmailMeta(false).put("gmailCoverage", JSONObject().put("version", 1))))
        val mismatched = gmailMeta(false)
        val _ = mismatched.getJSONObject("gmailCoverage").put("pending", true)
        assertTrue(inboxCoveragePending(mismatched))
        val imap = imapMeta(false)
        assertFalse(inboxCoveragePending(imap))
        assertTrue(inboxCoveragePending(imapMeta(true)))
        assertTrue(inboxCoveragePending(JSONObject(imap.toString()).put("v", 8L)))
        assertTrue(inboxCoveragePending(
            JSONObject(imap.toString()).put("imapHost", "imap.other.example")))
        assertTrue(inboxCoveragePending(
            JSONObject(imap.toString()).put(IMAP_COVERAGE_KEY, JSONObject().put("pending", false))))
        assertFalse(inboxCoveragePending(gmailMeta(false), gmailExpected))
        val _ = assertThrows(AccountChanged::class.java) {
            val _ = inboxCoveragePending(gmailMeta(false, gen = "g2"), gmailExpected)
        }
    }

    @Test
    fun legacyAndCorruptCoverageStillRunAndPersistPending() {
        val legacy = JSONObject(gmailMeta(true).toString()).also { val _ = it.remove("gmailCoverage") }
        val corrupt = gmailMeta(true).put("gmailCoverage", JSONObject().put("pending", false))
        for ((index, meta) in listOf(legacy, corrupt).withIndex()) {
            var syncs = 0
            val writes = mutableListOf<Boolean>()
            val result = runRound(
                owner = "catchup-schema-${System.nanoTime()}-$index",
                expected = gmailExpected,
                statusPending = { false },
                readMeta = { meta },
                sync = { _ -> syncs += 1 },
                writePending = { pending -> writes += pending }
            )
            assertTrue(expectSynced(result).pending)
            assertEquals(1, syncs)
            assertEquals(listOf(true), writes)
        }
    }

    @Test
    fun completedRoundClearsPendingAndNextPollStaysSilentWithoutEvents() {
        val owner = "catchup-complete-${System.nanoTime()}"
        var meta = gmailMeta(true)
        var status = false
        var syncs = 0
        val writes = mutableListOf<Boolean>()
        fun poll() = runRound(
            owner = owner,
            expected = gmailExpected,
            statusPending = { status },
            readMeta = { meta },
            sync = { _ ->
                syncs += 1
                if (syncs == 2) meta = gmailMeta(false)
            },
            writePending = { pending ->
                status = pending
                writes += pending
            }
        )
        val first = poll()
        assertTrue(expectSynced(first).pending)
        assertTrue(status)
        assertEquals(1, syncs)
        val second = poll()
        assertFalse(expectSynced(second).pending)
        assertFalse(status)
        assertEquals(listOf(true, false), writes)
        assertEquals(2, syncs)
        val third = poll()
        assertTrue(third is InboxCatchupRound.Idle)
        assertEquals(2, syncs)
        assertEquals(listOf(true, false), writes)
    }

    @Test
    fun noPendingDoesNoNetworkAndStaleStatusRunsOneClearingRound() {
        var syncs = 0
        val writes = mutableListOf<Boolean>()
        val idle = runRound(
            owner = "catchup-idle-${System.nanoTime()}",
            expected = gmailExpected,
            statusPending = { false },
            readMeta = { gmailMeta(false) },
            sync = { _ -> syncs += 1 },
            writePending = { pending -> writes += pending }
        )
        assertTrue(idle is InboxCatchupRound.Idle)
        assertEquals(0, syncs)
        assertTrue(writes.isEmpty())
        var imapSyncs = 0
        val imapIdle = runRound(
            owner = "catchup-idle-imap-${System.nanoTime()}",
            expected = imapExpected,
            statusPending = { false },
            readMeta = { imapMeta(false) },
            sync = { _ -> imapSyncs += 1 },
            writePending = { pending -> writes += pending }
        )
        assertTrue(imapIdle is InboxCatchupRound.Idle)
        assertEquals(0, imapSyncs)

        var staleStatus = true
        var statusSyncs = 0
        val cleared = runRound(
            owner = "catchup-stale-${System.nanoTime()}",
            expected = gmailExpected,
            statusPending = { staleStatus },
            readMeta = { gmailMeta(false) },
            sync = { _ -> statusSyncs += 1 },
            writePending = { pending ->
                staleStatus = pending
                writes += pending
            }
        )
        assertFalse(expectSynced(cleared).pending)
        assertEquals(1, statusSyncs)
        assertFalse(staleStatus)
        assertEquals(listOf(false), writes)
    }

    @Test
    fun failedAndBusyRoundsNeverAdvancePendingOrSchedule() {
        val owner = "catchup-busy-${System.nanoTime()}"
        val meta = gmailMeta(true)
        val writes = mutableListOf<Boolean>()
        val failed = runRound(
            owner = "$owner-fail",
            expected = gmailExpected,
            statusPending = { true },
            readMeta = { meta },
            sync = { _ -> throw IOException("network") },
            writePending = { pending -> writes += pending }
        )
        assertTrue(failed is InboxCatchupRound.Failed)
        assertTrue(writes.isEmpty())

        val held = CountDownLatch(1)
        val release = CountDownLatch(1)
        val holder = Thread {
            val run = MailSyncCoordinator.run(owner, SyncPolicy.WAIT) {
                held.countDown()
                try {
                    release.await()
                } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                }
            }
            check(run is SyncRun.Completed)
        }
        holder.start()
        assertTrue(held.await(5, TimeUnit.SECONDS))
        var busySyncs = 0
        val busy = try {
            runRound(
                owner = owner,
                expected = gmailExpected,
                statusPending = { true },
                readMeta = { meta },
                sync = { _ -> busySyncs += 1 },
                writePending = { pending -> writes += pending }
            )
        } finally {
            release.countDown()
            holder.join(5_000L)
        }
        assertTrue(busy is InboxCatchupRound.Busy)
        assertEquals(0, busySyncs)
        assertTrue(writes.isEmpty())

        val schedule = InboxCatchupSchedule()
        assertEquals(60_000L, schedule.nextDelayMs(InboxCatchupOutcome.FAILED))
        assertEquals(1, schedule.failures)
        val beforeBusy = schedule.failures
        assertEquals(60_000L, schedule.nextDelayMs(InboxCatchupOutcome.BUSY))
        assertEquals(beforeBusy, schedule.failures)
        assertEquals(60_000L, schedule.nextDelayMs(InboxCatchupOutcome.SUCCESS))
        assertEquals(0, schedule.failures)
    }

    @Test
    fun failureBackoffIsExponentialAndCappedAtFiveMinutes() {
        assertEquals(60_000L, inboxCatchupBackoffMs(0))
        assertEquals(120_000L, inboxCatchupBackoffMs(1))
        assertEquals(240_000L, inboxCatchupBackoffMs(2))
        assertEquals(300_000L, inboxCatchupBackoffMs(3))
        assertEquals(300_000L, inboxCatchupBackoffMs(Int.MAX_VALUE))
        val schedule = InboxCatchupSchedule()
        val delays = (0 until 5).map { schedule.nextDelayMs(InboxCatchupOutcome.FAILED) }
        assertEquals(listOf(60_000L, 120_000L, 240_000L, 300_000L, 300_000L), delays)
        assertEquals(5, schedule.failures)
        assertEquals(60_000L, schedule.nextDelayMs(InboxCatchupOutcome.IDLE))
        assertEquals(0, schedule.failures)
    }

    @Test
    fun cancelledGoneInterruptedOrClosedRoundsNeverWritePending() {
        val base = "catchup-cancel-${System.nanoTime()}"
        val writes = mutableListOf<Boolean>()
        var meta = gmailMeta(true)

        val changed = runRound(
            owner = "$base-gone",
            expected = gmailExpected,
            statusPending = { true },
            readMeta = { meta },
            sync = { _ -> meta = gmailMeta(true, gen = "g2") },
            writePending = { pending -> writes += pending }
        )
        assertTrue(changed is InboxCatchupRound.Gone)
        assertTrue(writes.isEmpty())

        meta = gmailMeta(true)
        var cancelled = false
        val closed = runRound(
            owner = "$base-closed",
            expected = gmailExpected,
            statusPending = { true },
            readMeta = { meta },
            cancelled = { cancelled },
            sync = { _ -> cancelled = true },
            writePending = { pending -> writes += pending }
        )
        assertTrue(closed is InboxCatchupRound.Cancelled)
        assertTrue(writes.isEmpty())

        meta = gmailMeta(true)
        var closedFlag = false
        val fenceClosed = runRound(
            owner = "$base-throw",
            expected = gmailExpected,
            statusPending = { true },
            readMeta = { meta },
            cancelled = {
                if (closedFlag) throw CancellationException("closed")
                false
            },
            sync = { _ -> closedFlag = true },
            writePending = { pending -> writes += pending }
        )
        assertTrue(fenceClosed is InboxCatchupRound.Cancelled)
        assertTrue(writes.isEmpty())

        meta = gmailMeta(true)
        var interruptedSyncs = 0
        val before = try {
            Thread.currentThread().interrupt()
            runRound(
                owner = "$base-interrupt-before",
                expected = gmailExpected,
                statusPending = { true },
                readMeta = { meta },
                sync = { _ -> interruptedSyncs += 1 },
                writePending = { pending -> writes += pending }
            )
        } finally {
            val _ = Thread.interrupted()
        }
        assertTrue(before is InboxCatchupRound.Cancelled)
        assertEquals(0, interruptedSyncs)
        assertTrue(writes.isEmpty())

        meta = gmailMeta(true)
        val during = try {
            runRound(
                owner = "$base-interrupt-during",
                expected = gmailExpected,
                statusPending = { true },
                readMeta = { meta },
                sync = { _ -> Thread.currentThread().interrupt() },
                writePending = { pending -> writes += pending }
            )
        } finally {
            val _ = Thread.interrupted()
        }
        assertTrue(during is InboxCatchupRound.Cancelled)
        assertTrue(writes.isEmpty())
    }

    @Test
    fun scheduledLegacyOrCorruptCoverageRepairsOnceWithoutEventsThenStaysSilent() {
        val cases = listOf(
            JSONObject(gmailMeta(false).toString()).also { val _ = it.remove("gmailCoverage") },
            gmailMeta(false).put("gmailCoverage", JSONObject().put("pending", false))
        )
        for ((index, legacy) in cases.withIndex()) {
            val owner = "scheduled-legacy-${System.nanoTime()}-$index"
            var meta = legacy
            var status = false
            var syncs = 0
            val writes = mutableListOf<Boolean>()
            fun scheduledPoll(): InboxCatchupRound<Unit> {
                val coverage = inboxCoveragePending(meta, gmailExpected)
                if (!inboxCacheSyncNeeded(status, force = false, coveragePending = coverage)) {
                    return InboxCatchupRound.Idle
                }
                return runRound(
                    owner = owner,
                    expected = gmailExpected,
                    statusPending = { status },
                    readMeta = { meta },
                    sync = { _ ->
                        syncs += 1
                        meta = gmailMeta(false)
                    },
                    writePending = { pending ->
                        status = pending
                        writes += pending
                    }
                )
            }

            assertTrue(inboxCoveragePending(meta, gmailExpected))
            val first = scheduledPoll()
            assertFalse(expectSynced(first).pending)
            assertEquals(1, syncs)
            assertFalse(status)
            assertEquals(listOf(false), writes)

            val second = scheduledPoll()
            assertTrue(second is InboxCatchupRound.Idle)
            assertEquals(1, syncs)
            assertEquals(listOf(false), writes)
        }
    }

    @Test
    fun manualPauseAndScheduledContinuationUsePersistentProgress() {
        assertFalse(realtimeInboxCatchupEnabled(SyncMode.MANUAL))
        assertFalse(realtimeInboxCatchupEnabled(SyncMode.MIN15))
        assertTrue(realtimeInboxCatchupEnabled(SyncMode.REALTIME))
        assertEquals(0L, SyncMode.MANUAL.periodMillis())
        assertTrue(SyncMode.MIN15.periodMillis() > 0L)
        assertTrue(inboxCacheSyncNeeded(statusPending = true, force = false))
        assertFalse(inboxCacheSyncNeeded(statusPending = false, force = false))
        assertTrue(inboxCacheSyncNeeded(statusPending = false, force = true))
        assertTrue(inboxCacheSyncNeeded(
            statusPending = false, force = false, coveragePending = true))
        assertFalse(inboxCacheSyncNeeded(
            statusPending = false, force = false, coveragePending = false))
        assertTrue(inboxCacheSyncNeeded(statusPending = true, force = false, coveragePending = false))
        assertTrue(inboxCacheSyncNeeded(statusPending = false, force = true, coveragePending = false))
        assertTrue(inboxCatchupNeeded(statusPending = true, coveragePending = false))
        assertTrue(inboxCatchupNeeded(statusPending = false, coveragePending = true))
        assertFalse(inboxCatchupNeeded(statusPending = false, coveragePending = false))
        assertTrue(inboxCoveragePending(imapMeta(true), imapExpected))
    }
}
