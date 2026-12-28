package app.shixin.mail

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MailReloadGateRegressionTest {
    private fun assertApplied(gate: MailReloadGate, expectedVersion: Long) {
        assertEquals(expectedVersion, gate.appliedVersion)
        assertNull(gate.pendingVersion)
        assertNull(gate.begin(0L, blocked = false))
    }

    @Test
    fun coldStartLoadsVersionZeroOnceWithoutBump() {
        val gate = MailReloadGate(-1L)
        gate.observe(0L)
        val first = gate.begin(0L, blocked = false)
        assertNotNull(first)
        assertEquals(0L, first!!.version)
        assertEquals(ReloadOutcome.APPLIED, gate.finish(first, true, 0L, 0L))
        gate.observe(0L)
        assertApplied(gate, 0L)
    }

    @Test
    fun busChangeDuringInitialReadDoesNotPublishStaleSnapshot() {
        val gate = MailReloadGate(-1L)
        gate.observe(0L)
        val first = gate.begin(0L, blocked = false) ?: error("expected request")
        assertEquals(ReloadOutcome.RETRY_NOW, gate.finish(first, true, 0L, 1L))
        assertEquals(-1L, gate.appliedVersion)
        val latest = gate.begin(0L, blocked = false) ?: error("expected request")
        assertEquals(ReloadOutcome.APPLIED, gate.finish(latest, true, 0L, 1L))
        assertApplied(gate, 1L)
    }

    @Test
    fun loadedSnapshotDoesNotSuppressNewerVersion() {
        val gate = MailReloadGate(initialAppliedVersion = 5L)
        gate.observe(6L)
        assertEquals(5L, gate.appliedVersion)
        assertEquals(6L, gate.pendingVersion)
        val request = gate.begin(epoch = 0L, blocked = false)
        assertEquals(MailReloadGate.ReloadRequest(6L, 0L), request)
        assertEquals(ReloadOutcome.APPLIED, gate.finish(request!!, success = true, epoch = 0L, latestBusVersion = 6L))
        assertApplied(gate, 6L)
    }

    @Test
    fun blockedPollKeepsPendingWithoutSpinning() {
        val gate = MailReloadGate(0L)
        gate.observe(1L)
        repeat(10) {
            assertNull(gate.begin(epoch = 0L, blocked = true))
            assertEquals(1L, gate.pendingVersion)
            assertEquals(0L, gate.appliedVersion)
        }
        val request = gate.begin(epoch = 0L, blocked = false)
        assertNotNull(request)
        assertEquals(1L, request!!.version)
        assertEquals(ReloadOutcome.APPLIED, gate.finish(request, success = true, epoch = 0L, latestBusVersion = 1L))
        assertApplied(gate, 1L)
    }

    @Test
    fun optimisticEpochChangeDiscardsInFlightSnapshotAndRetainsPending() {
        val gate = MailReloadGate(0L)
        gate.observe(2L)
        val stale = gate.begin(epoch = 0L, blocked = false)!!
        assertEquals(ReloadOutcome.RETRY_NOW, gate.finish(stale, success = true, epoch = 1L, latestBusVersion = 2L))
        assertEquals(0L, gate.appliedVersion)
        assertEquals(2L, gate.pendingVersion)
        assertNull(gate.begin(epoch = 1L, blocked = true))
        assertEquals(2L, gate.pendingVersion)
        val fresh = gate.begin(epoch = 1L, blocked = false)!!
        assertEquals(MailReloadGate.ReloadRequest(2L, 1L), fresh)
        assertEquals(ReloadOutcome.APPLIED, gate.finish(fresh, success = true, epoch = 1L, latestBusVersion = 2L))
        assertApplied(gate, 2L)
    }

    @Test
    fun multipleBumpsDuringOneLoadCoalesceIntoLatest() {
        val gate = MailReloadGate(0L)
        gate.observe(1L)
        gate.observe(2L)
        gate.observe(3L)
        assertEquals(3L, gate.pendingVersion)
        val first = gate.begin(epoch = 0L, blocked = false)!!
        assertEquals(3L, first.version)
        assertNull(gate.begin(epoch = 0L, blocked = false))
        gate.observe(4L)
        gate.observe(5L)
        assertEquals(5L, gate.pendingVersion)
        assertEquals(ReloadOutcome.RETRY_NOW, gate.finish(first, success = true, epoch = 0L, latestBusVersion = 5L))
        assertEquals(0L, gate.appliedVersion)
        assertEquals(5L, gate.pendingVersion)
        val second = gate.begin(epoch = 0L, blocked = false)!!
        assertEquals(5L, second.version)
        assertEquals(ReloadOutcome.APPLIED, gate.finish(second, success = true, epoch = 0L, latestBusVersion = 5L))
        assertApplied(gate, 5L)
        gate.observe(4L)
        gate.observe(5L)
        assertNull(gate.pendingVersion)
        assertNull(gate.begin(epoch = 0L, blocked = false))
    }

    @Test
    fun cancelledLoadAbandonKeepsPendingAndNewestAppliesOnce() {
        val gate = MailReloadGate(0L)
        gate.observe(1L)
        val cancelled = gate.begin(epoch = 0L, blocked = false)!!
        gate.observe(2L)
        gate.abandon(cancelled)
        assertEquals(2L, gate.pendingVersion)
        assertEquals(0L, gate.appliedVersion)
        val next = gate.begin(epoch = 0L, blocked = false)!!
        assertEquals(2L, next.version)
        assertEquals(ReloadOutcome.APPLIED, gate.finish(next, success = true, epoch = 0L, latestBusVersion = 2L))
        assertApplied(gate, 2L)
    }

    @Test
    fun jobSnapshotMarkAppliedClearsCoveredPendingAndInFlightGivesUp() {
        val gate = MailReloadGate(0L)
        gate.observe(3L)
        gate.markApplied(3L)
        assertEquals(3L, gate.appliedVersion)
        assertNull(gate.pendingVersion)
        assertNull(gate.begin(epoch = 0L, blocked = false))

        gate.observe(4L)
        val inFlight = gate.begin(epoch = 0L, blocked = false)!!
        gate.markApplied(5L)
        assertEquals(5L, gate.appliedVersion)
        assertNull(gate.pendingVersion)
        assertEquals(ReloadOutcome.GIVE_UP, gate.finish(inFlight, success = true, epoch = 0L, latestBusVersion = 5L))
        assertEquals(5L, gate.appliedVersion)
        assertNull(gate.pendingVersion)
        assertNull(gate.begin(epoch = 0L, blocked = false))
    }

    @Test
    fun loadFailuresRetryBoundedTimesThenLaterBumpRecovers() {
        val gate = MailReloadGate(0L)
        gate.observe(7L)
        var attempts = 0
        while (true) {
            val request = gate.begin(epoch = 0L, blocked = false) ?: break
            attempts++
            val outcome = gate.finish(request, success = false, epoch = 0L, latestBusVersion = 7L)
            if (outcome == ReloadOutcome.RETRY_LATER) {
                assertTrue(attempts < MailReloadGate.MAX_FAILURES)
                continue
            }
            assertEquals(ReloadOutcome.GIVE_UP, outcome)
            break
        }
        assertEquals(MailReloadGate.MAX_FAILURES, attempts)
        assertNull(gate.pendingVersion)
        assertNull(gate.begin(epoch = 0L, blocked = false))
        gate.observe(8L)
        val retry = gate.begin(epoch = 0L, blocked = false)!!
        assertEquals(8L, retry.version)
        assertEquals(ReloadOutcome.APPLIED, gate.finish(retry, success = true, epoch = 0L, latestBusVersion = 8L))
        assertApplied(gate, 8L)
    }

    @Test
    fun staleFailureWithNewerPendingDiscardsAndRetriesNewer() {
        val gate = MailReloadGate(0L)
        gate.observe(1L)
        val request = gate.begin(epoch = 0L, blocked = false)!!
        gate.observe(2L)
        assertEquals(ReloadOutcome.RETRY_NOW, gate.finish(request, success = false, epoch = 0L, latestBusVersion = 2L))
        assertEquals(2L, gate.pendingVersion)
        assertEquals(0L, gate.appliedVersion)
    }

    @Test
    fun jobSnapshotBeforeCacheLoadRejectedOnBusBump() {
        val gate = MailReloadGate(0L)
        gate.observe(4L)
        gate.observe(5L)
        assertFalse(gate.tryApplySnapshot(4L, 5L, 0L, 0L, optimisticBusy = false))
        assertEquals(0L, gate.appliedVersion)
        assertEquals(5L, gate.pendingVersion)
        val request = gate.begin(epoch = 0L, blocked = false)!!
        assertEquals(5L, request.version)
        assertEquals(ReloadOutcome.APPLIED, gate.finish(request, success = true, epoch = 0L, latestBusVersion = 5L))
        assertApplied(gate, 5L)
    }

    @Test
    fun snapshotOrderingRaceInBothDirections() {
        val gate = MailReloadGate(0L)
        gate.observe(5L)
        gate.observe(6L)
        val reload = gate.begin(epoch = 0L, blocked = false)!!
        assertEquals(ReloadOutcome.APPLIED, gate.finish(reload, success = true, epoch = 0L, latestBusVersion = 6L))
        assertEquals(6L, gate.appliedVersion)
        assertFalse(gate.tryApplySnapshot(5L, 6L, 0L, 0L, optimisticBusy = false))
        assertEquals(6L, gate.appliedVersion)
        assertNull(gate.pendingVersion)
        assertNull(gate.begin(epoch = 0L, blocked = false))

        val other = MailReloadGate(0L)
        other.observe(6L)
        val inFlight = other.begin(epoch = 0L, blocked = false)!!
        assertTrue(other.tryApplySnapshot(6L, 6L, 0L, 0L, optimisticBusy = false))
        assertEquals(6L, other.appliedVersion)
        assertNull(other.pendingVersion)
        assertEquals(ReloadOutcome.GIVE_UP, other.finish(inFlight, success = true, epoch = 0L, latestBusVersion = 6L))
        assertApplied(other, 6L)
    }

    @Test
    fun accountSettingsSnapshotRejectsLaterBumpDuringLoad() {
        val gate = MailReloadGate(0L)
        gate.observe(1L)
        gate.observe(2L)
        assertFalse(gate.tryApplySnapshot(1L, 2L, 0L, 0L, optimisticBusy = false))
        assertEquals(0L, gate.appliedVersion)
        assertEquals(2L, gate.pendingVersion)
        val reload = gate.begin(epoch = 0L, blocked = false)!!
        assertEquals(2L, reload.version)
        assertEquals(ReloadOutcome.APPLIED, gate.finish(reload, success = true, epoch = 0L, latestBusVersion = 2L))
        assertApplied(gate, 2L)

        val normal = MailReloadGate(0L)
        normal.observe(1L)
        assertTrue(normal.tryApplySnapshot(1L, 1L, 0L, 0L, optimisticBusy = false))
        assertApplied(normal, 1L)
    }

    @Test
    fun optimisticEpochOrBusyRejectsJobSnapshotWithoutLosingPending() {
        val gate = MailReloadGate(0L)
        gate.observe(3L)
        assertFalse(gate.tryApplySnapshot(3L, 3L, capturedEpoch = 0L, epoch = 1L, optimisticBusy = false))
        assertEquals(0L, gate.appliedVersion)
        assertEquals(3L, gate.pendingVersion)
        assertFalse(gate.tryApplySnapshot(3L, 3L, capturedEpoch = 1L, epoch = 1L, optimisticBusy = true))
        assertEquals(0L, gate.appliedVersion)
        assertEquals(3L, gate.pendingVersion)
        assertNull(gate.begin(epoch = 1L, blocked = true))
        val request = gate.begin(epoch = 1L, blocked = false)!!
        assertEquals(MailReloadGate.ReloadRequest(3L, 1L), request)
        assertEquals(ReloadOutcome.APPLIED, gate.finish(request, success = true, epoch = 1L, latestBusVersion = 3L))
        assertApplied(gate, 3L)
    }

    @Test
    fun normalJobSnapshotClearsOwnBumpButNotNewerPending() {
        val gate = MailReloadGate(0L)
        gate.observe(7L)
        assertTrue(gate.tryApplySnapshot(7L, 7L, 2L, 2L, optimisticBusy = false))
        assertApplied(gate, 7L)

        val pending = MailReloadGate(0L)
        pending.observe(4L)
        assertTrue(pending.tryApplySnapshot(4L, 4L, 0L, 0L, optimisticBusy = false))
        assertApplied(pending, 4L)
        pending.observe(5L)
        val newer = pending.begin(epoch = 0L, blocked = false)!!
        assertEquals(5L, newer.version)
        assertFalse(pending.tryApplySnapshot(4L, 5L, 0L, 0L, optimisticBusy = false))
        assertEquals(5L, pending.pendingVersion)
        assertEquals(ReloadOutcome.APPLIED, pending.finish(newer, success = true, epoch = 0L, latestBusVersion = 5L))
        assertApplied(pending, 5L)
    }

    @Test
    fun reorderSnapshotRejectsHigherBusBumpDuringLoad() {
        val gate = MailReloadGate(5L)
        gate.observe(5L)
        assertNull(gate.pendingVersion)
        gate.observe(6L)
        assertFalse(gate.tryApplySnapshot(5L, 6L, 0L, 0L, optimisticBusy = false))
        assertEquals(5L, gate.appliedVersion)
        assertEquals(6L, gate.pendingVersion)
        val reload = gate.begin(epoch = 0L, blocked = false)!!
        assertEquals(6L, reload.version)
        assertEquals(ReloadOutcome.APPLIED, gate.finish(reload, success = true, epoch = 0L, latestBusVersion = 6L))
        assertApplied(gate, 6L)
    }

    @Test
    fun initialLoadFallbackAcceptsSameVersionButRejectionsStayPending() {
        val fallback = MailReloadGate(-1L)
        fallback.observe(5L)
        assertEquals(-1L, fallback.appliedVersion)
        assertEquals(5L, fallback.pendingVersion)
        assertTrue(fallback.tryApplySnapshot(5L, 5L, 0L, 0L, optimisticBusy = false))
        assertApplied(fallback, 5L)

        val epochRejected = MailReloadGate(-1L)
        epochRejected.observe(5L)
        assertFalse(epochRejected.tryApplySnapshot(5L, 5L, capturedEpoch = 0L, epoch = 1L, optimisticBusy = false))
        assertEquals(-1L, epochRejected.appliedVersion)
        assertEquals(5L, epochRejected.pendingVersion)
        val epochReload = epochRejected.begin(epoch = 1L, blocked = false)!!
        assertEquals(MailReloadGate.ReloadRequest(5L, 1L), epochReload)
        assertEquals(ReloadOutcome.APPLIED, epochRejected.finish(epochReload, success = true, epoch = 1L, latestBusVersion = 5L))
        assertApplied(epochRejected, 5L)

        val busyRejected = MailReloadGate(-1L)
        busyRejected.observe(5L)
        assertFalse(busyRejected.tryApplySnapshot(5L, 5L, 0L, 0L, optimisticBusy = true))
        assertEquals(-1L, busyRejected.appliedVersion)
        assertEquals(5L, busyRejected.pendingVersion)
        assertNull(busyRejected.begin(epoch = 0L, blocked = true))
        val busyReload = busyRejected.begin(epoch = 0L, blocked = false)!!
        assertEquals(MailReloadGate.ReloadRequest(5L, 0L), busyReload)
        assertEquals(ReloadOutcome.APPLIED, busyRejected.finish(busyReload, success = true, epoch = 0L, latestBusVersion = 5L))
        assertApplied(busyRejected, 5L)
    }

    @Test
    fun staleAndSameVersionSnapshotsCannotOverwriteAppliedOrOptimisticState() {
        val gate = MailReloadGate(0L)
        gate.observe(5L)
        gate.observe(6L)
        val reload = gate.begin(epoch = 0L, blocked = false)!!
        assertEquals(ReloadOutcome.APPLIED, gate.finish(reload, success = true, epoch = 0L, latestBusVersion = 6L))
        assertEquals(6L, gate.appliedVersion)
        assertNull(gate.pendingVersion)
        assertFalse(gate.tryApplySnapshot(5L, 5L, 0L, 0L, optimisticBusy = false))
        assertEquals(6L, gate.appliedVersion)
        assertNull(gate.pendingVersion)

        val same = MailReloadGate(6L)
        assertFalse(same.tryApplySnapshot(6L, 6L, capturedEpoch = 0L, epoch = 1L, optimisticBusy = false))
        assertFalse(same.tryApplySnapshot(6L, 6L, capturedEpoch = 1L, epoch = 1L, optimisticBusy = true))
        assertEquals(6L, same.appliedVersion)
        assertNull(same.pendingVersion)
        assertTrue(same.tryApplySnapshot(6L, 6L, 1L, 1L, optimisticBusy = false))
        assertApplied(same, 6L)
    }

    @Test
    fun reorderBumpRejectedByBusyOrEpochStaysPendingForCollector() {
        val gate = MailReloadGate(5L)
        gate.observe(6L)
        assertFalse(gate.tryApplySnapshot(6L, 6L, 0L, 0L, optimisticBusy = true))
        assertEquals(5L, gate.appliedVersion)
        assertEquals(6L, gate.pendingVersion)
        assertNull(gate.begin(epoch = 0L, blocked = true))
        val reload = gate.begin(epoch = 0L, blocked = false)!!
        assertEquals(MailReloadGate.ReloadRequest(6L, 0L), reload)
        assertEquals(ReloadOutcome.APPLIED, gate.finish(reload, success = true, epoch = 0L, latestBusVersion = 6L))
        assertApplied(gate, 6L)

        val epochGate = MailReloadGate(5L)
        epochGate.observe(6L)
        assertFalse(epochGate.tryApplySnapshot(6L, 6L, capturedEpoch = 0L, epoch = 1L, optimisticBusy = false))
        assertEquals(5L, epochGate.appliedVersion)
        assertEquals(6L, epochGate.pendingVersion)
        val retry = epochGate.begin(epoch = 1L, blocked = false)!!
        assertEquals(MailReloadGate.ReloadRequest(6L, 1L), retry)
        assertEquals(ReloadOutcome.APPLIED, epochGate.finish(retry, success = true, epoch = 1L, latestBusVersion = 6L))
        assertApplied(epochGate, 6L)
    }
}
