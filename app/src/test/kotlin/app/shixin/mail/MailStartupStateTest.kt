package app.shixin.mail

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class MailStartupStateTest {
    private fun mailbox(generation: String = "generation-1"): InboxSnapshot {
        val mail = Letter(1L, "Sender <sender@example.com>", "Subject", 100L, true, false, "body")
        return InboxSnapshot(listOf(Account(0, "me@example.com", false, 0L, listOf(mail), generation = generation)))
    }

    private fun entry(presentation: MailStartupPresentation, busy: Boolean = presentation.busy): AppEntryState =
        appEntryState(presentation.ready, busy, presentation.baseline.snapshot.accounts.size)

    private fun gateFor(presentation: MailStartupPresentation, busVersion: Long): MailReloadGate =
        MailReloadGate(initialMailReloadVersion(presentation.baseline.version, busVersion, presentation.ready))

    @Test
    fun freshProcessIsUnknownAndFirstVersionZeroIsNotSwallowed() {
        val retained = MailStartupState()
        val presentation = retained.presentation(0L)
        assertEquals(-1L, presentation.baseline.version)
        assertFalse(presentation.ready)
        assertTrue(presentation.busy)
        assertEquals(AppEntryState.LOADING, entry(presentation))
        val gate = gateFor(presentation, 0L)
        gate.observe(0L)
        assertEquals(0L, gate.begin(0L, false)?.version)
    }

    @Test
    fun sameVersionReusesTheExactAcceptedSnapshotWithoutAnotherReadRequest() {
        val disk = mailbox()
        val retained = MailStartupState()
        assertTrue(retained.acceptDiskSnapshot(disk, 7L))
        val presentation = retained.presentation(7L)
        assertSame(disk, presentation.baseline.snapshot)
        assertSame(retained.baseline, presentation.baseline)
        assertTrue(presentation.ready)
        assertFalse(presentation.busy)
        assertEquals(AppEntryState.MAIN, entry(presentation))
        val gate = gateFor(presentation, 7L)
        repeat(3) {
            gate.observe(7L)
            assertNull(gate.begin(0L, false))
            assertSame(disk, retained.presentation(7L).baseline.snapshot)
        }
    }

    @Test
    fun newerBusKeepsTheIncrementalBaselineButClosesEveryBusinessSurface() {
        val retained = MailStartupState()
        val disk = mailbox()
        retained.acceptDiskSnapshot(disk, 4L)
        val stale = retained.presentation(5L)
        assertSame(disk, stale.baseline.snapshot)
        assertFalse(stale.ready)
        assertTrue(stale.busy)
        assertEquals(AppEntryState.LOADING, entry(stale))
        val gate = gateFor(stale, 5L)
        assertEquals(4L, gate.appliedVersion)
        gate.observe(5L)
        assertEquals(5L, gate.begin(0L, false)?.version)
    }

    @Test
    fun removingLastAccountCannotExposeRetainedInboxAndThenOpensOnlySetup() {
        val retained = MailStartupState()
        retained.acceptDiskSnapshot(mailbox(), 10L)
        val stale = retained.presentation(11L)
        assertEquals(AppEntryState.LOADING, entry(stale))
        val gate = gateFor(stale, 11L)
        gate.observe(11L)
        val request = requireNotNull(gate.begin(0L, false))
        val emptyDisk = InboxSnapshot(emptyList())
        val result = gate.finish(request, true, 0L, 11L)
        assertEquals(ReloadOutcome.APPLIED, result)
        if (result == ReloadOutcome.APPLIED) retained.acceptDiskSnapshot(emptyDisk, request.version)
        val restored = retained.presentation(11L)
        assertTrue(restored.ready)
        assertFalse(restored.busy)
        assertSame(emptyDisk, restored.baseline.snapshot)
        assertEquals(AppEntryState.ADD_ACCOUNT, entry(restored))
    }

    @Test
    fun acceptedEmptyMailboxIsReusableButUnknownOrFailedMailboxIsNeverSetup() {
        val retained = MailStartupState()
        assertEquals(AppEntryState.LOAD_FAILED, entry(retained.presentation(0L), busy = false))
        retained.acceptDiskSnapshot(InboxSnapshot(emptyList()), 0L)
        assertEquals(AppEntryState.ADD_ACCOUNT, entry(retained.presentation(0L)))
        val invalidated = retained.presentation(1L)
        assertEquals(AppEntryState.LOADING, entry(invalidated))
        assertEquals(AppEntryState.LOAD_FAILED, entry(invalidated, busy = false))
    }

    @Test
    fun olderOrNegativeBaselineCannotReplaceTheLastAcceptedDiskState() {
        val retained = MailStartupState()
        val current = mailbox("new-generation")
        retained.acceptDiskSnapshot(current, 8L)
        val baseline = retained.baseline
        assertFalse(retained.acceptDiskSnapshot(mailbox("old-generation"), 7L))
        assertFalse(retained.acceptDiskSnapshot(InboxSnapshot(emptyList()), -1L))
        assertSame(baseline, retained.baseline)
        assertSame(current, retained.presentation(8L).baseline.snapshot)
        assertFalse(retained.presentation(7L).ready)
    }

    @Test
    fun equalVersionAcceptedDiskRefreshIsAllowedWithoutInventingANewVersion() {
        val retained = MailStartupState()
        retained.acceptDiskSnapshot(mailbox(), 2L)
        val refreshed = mailbox()
        assertTrue(retained.acceptDiskSnapshot(refreshed, 2L))
        assertSame(refreshed, retained.presentation(2L).baseline.snapshot)
    }

    @Test
    fun optimisticUiChangesAreNotTheRetainedBaseline() {
        val retained = MailStartupState()
        val disk = mailbox()
        retained.acceptDiskSnapshot(disk, 3L)
        val optimistic = disk.optimisticBatch(disk.letters, BatchAction.READ)
        assertTrue(disk.letters.single().unread)
        assertFalse(optimistic.letters.single().unread)
        val restored = retained.presentation(3L)
        assertSame(disk, restored.baseline.snapshot)
        assertTrue(restored.baseline.snapshot.letters.single().unread)
    }

    @Test
    fun failedReloadKeepsRetainedBaselineUnknownAndRetryStillRequestsWork() {
        val retained = MailStartupState()
        retained.acceptDiskSnapshot(mailbox(), 5L)
        val previous = retained.baseline
        val stale = retained.presentation(6L)
        val gate = gateFor(stale, 6L)
        gate.observe(6L)
        repeat(MailReloadGate.MAX_FAILURES) {
            val request = requireNotNull(gate.begin(0L, false))
            val outcome = gate.finish(request, false, 0L, 6L)
            if (outcome == ReloadOutcome.APPLIED) error("A failed read must never be accepted")
        }
        assertSame(previous, retained.baseline)
        assertEquals(AppEntryState.LOAD_FAILED, entry(retained.presentation(6L), busy = false))
        val retryGate = gateFor(retained.presentation(6L), 6L)
        retryGate.observe(6L)
        assertNotNull(retryGate.begin(0L, false))
    }

    @Test
    fun notReadyRetryAtSameVersionCannotBeSeededAsAlreadyApplied() {
        // Defensive retry policy: ready=false always needs a verified read, even if the
        // retained version happens to equal the currently observed version.
        val gate = MailReloadGate(initialMailReloadVersion(6L, 6L, ready = false))
        assertEquals(5L, gate.appliedVersion)
        gate.observe(6L)
        assertEquals(6L, gate.begin(0L, false)?.version)
    }

    @Test
    fun cancelledLoadNeverPublishesIntoRetentionAndStillHasPendingWork() {
        val retained = MailStartupState()
        retained.acceptDiskSnapshot(mailbox(), 1L)
        val baseline = retained.baseline
        val gate = gateFor(retained.presentation(2L), 2L)
        gate.observe(2L)
        val cancelled = requireNotNull(gate.begin(0L, false))
        gate.abandon(cancelled)
        assertEquals(ReloadOutcome.GIVE_UP, gate.finish(cancelled, true, 0L, 2L))
        assertSame(baseline, retained.baseline)
        assertNotNull(gate.begin(0L, false))
    }

    @Test
    fun staleEpochAndNewerBusRejectResultsBeforeTheyReachRetention() {
        for (newerBus in listOf(false, true)) {
            val retained = MailStartupState()
            retained.acceptDiskSnapshot(mailbox("current"), 1L)
            val baseline = retained.baseline
            val gate = gateFor(retained.presentation(2L), 2L)
            gate.observe(2L)
            val request = requireNotNull(gate.begin(1L, false))
            val result = gate.finish(request, true, if (newerBus) 1L else 2L, if (newerBus) 3L else 2L)
            assertEquals(ReloadOutcome.RETRY_NOW, result)
            if (result == ReloadOutcome.APPLIED) retained.acceptDiskSnapshot(mailbox("stale"), request.version)
            assertSame(baseline, retained.baseline)
            assertFalse(retained.presentation(if (newerBus) 3L else 2L).ready)
        }
    }

    @Test
    fun setupInFlightBlocksInitialReadAndRejectsAlreadyRunningRead() {
        val retained = MailStartupState()
        retained.acceptDiskSnapshot(InboxSnapshot(emptyList()), 1L)
        val baseline = retained.baseline
        val gate = gateFor(retained.presentation(2L), 2L)
        gate.observe(2L)
        assertNull(gate.begin(0L, blocked = true))
        val request = requireNotNull(gate.begin(0L, blocked = false))
        val result = gate.finish(request, true, 0L, 2L, blocked = true)
        assertEquals(ReloadOutcome.RETRY_LATER, result)
        if (result == ReloadOutcome.APPLIED) retained.acceptDiskSnapshot(mailbox(), request.version)
        assertSame(baseline, retained.baseline)
        assertEquals(AppEntryState.LOADING, entry(retained.presentation(2L)))
        assertNotNull(gate.begin(0L, blocked = false))
    }

    @Test
    fun foregroundResultMustPassVersionAndOptimisticGuardsBeforeRetention() {
        val retained = MailStartupState()
        retained.acceptDiskSnapshot(mailbox("current"), 3L)
        val baseline = retained.baseline
        val gate = gateFor(retained.presentation(4L), 4L)
        fun publish(capturedVersion: Long, latestVersion: Long, optimisticBusy: Boolean): Boolean {
            val accepted = gate.tryApplySnapshot(capturedVersion, latestVersion, 0L, 0L, optimisticBusy)
            if (accepted) retained.acceptDiskSnapshot(mailbox("next"), capturedVersion)
            return accepted
        }
        assertFalse(publish(2L, 4L, false))
        assertFalse(publish(4L, 5L, false))
        assertFalse(publish(5L, 5L, true))
        assertSame(baseline, retained.baseline)
        assertTrue(publish(5L, 5L, false))
        assertEquals("next", retained.presentation(5L).baseline.snapshot.accounts.single().generation)
        assertEquals(AppEntryState.MAIN, entry(retained.presentation(5L)))
    }
}
