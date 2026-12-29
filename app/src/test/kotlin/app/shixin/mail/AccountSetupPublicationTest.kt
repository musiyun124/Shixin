package app.shixin.mail

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AccountSetupPublicationTest {
    /**
     * Mirrors the publication contract used by MainActivity: the collector may not
     * start while account setup is writing the database, and a load that was
     * already in flight when setup began must not publish its snapshot.
     */
    private class PublicationHarness(
        initialAccountCount: Int,
        initialAppliedVersion: Long = 0L
    ) {
        val gate = MailReloadGate(initialAppliedVersion)
        var publishedAccountCount = initialAccountCount
            private set
        var ready = true
            private set
        var loading = false
            private set
        var accountSetupInFlight = false
            private set

        val entryState: AppEntryState
            get() = appEntryState(ready, loading, publishedAccountCount)

        fun observe(version: Long) = gate.observe(version)

        fun startSetup() {
            accountSetupInFlight = true
            loading = true
        }

        fun endSetup() {
            accountSetupInFlight = false
            loading = false
        }

        fun begin(epoch: Long = 0L): MailReloadGate.ReloadRequest? =
            gate.begin(epoch, blocked = accountSetupInFlight)

        fun finishLoad(
            request: MailReloadGate.ReloadRequest,
            success: Boolean,
            latestBusVersion: Long,
            snapshotAccountCount: Int,
            epoch: Long = 0L
        ): ReloadOutcome {
            val outcome = gate.finish(
                request = request,
                success = success,
                epoch = epoch,
                latestBusVersion = latestBusVersion,
                blocked = accountSetupInFlight
            )
            if (outcome == ReloadOutcome.APPLIED) {
                publishedAccountCount = snapshotAccountCount
            }
            return outcome
        }

        fun publishJobSnapshot(
            capturedVersion: Long,
            latestBusVersion: Long,
            snapshotAccountCount: Int,
            epoch: Long = 0L
        ): Boolean {
            val accepted = gate.tryApplySnapshot(
                capturedVersion = capturedVersion,
                latestBusVersion = latestBusVersion,
                capturedEpoch = epoch,
                epoch = epoch,
                optimisticBusy = false
            )
            if (accepted) publishedAccountCount = snapshotAccountCount
            return accepted
        }
    }

    @Test
    fun setupInFlightBlocksBeginAndPreservesPending() {
        val h = PublicationHarness(initialAccountCount = 0)
        h.startSetup()
        h.observe(1L)
        repeat(3) {
            assertNull(h.begin())
            assertEquals(1L, h.gate.pendingVersion)
            assertEquals(0L, h.gate.appliedVersion)
        }
        assertEquals(0, h.publishedAccountCount)
        assertEquals(AppEntryState.ADD_ACCOUNT, h.entryState)

        h.endSetup()
        val request = h.begin() ?: error("expected pending reload after setup")
        assertEquals(1L, request.version)
        assertEquals(ReloadOutcome.APPLIED, h.finishLoad(request, true, 1L, snapshotAccountCount = 1))
        assertEquals(1, h.publishedAccountCount)
        assertEquals(AppEntryState.MAIN, h.entryState)
    }

    @Test
    fun inFlightReloadFinishingDuringSetupIsNotAppliedAndKeepsPending() {
        val h = PublicationHarness(initialAccountCount = 0)
        h.observe(1L)
        val request = h.begin() ?: error("expected reload before setup")
        assertEquals(MailReloadGate.ReloadRequest(1L, 0L), request)

        h.startSetup()
        h.observe(2L)
        val outcome = h.finishLoad(
            request,
            success = true,
            latestBusVersion = 2L,
            snapshotAccountCount = 1
        )
        assertEquals(ReloadOutcome.RETRY_LATER, outcome)
        assertEquals(0L, h.gate.appliedVersion)
        assertEquals(2L, h.gate.pendingVersion)
        assertEquals(0, h.publishedAccountCount)
        assertEquals(AppEntryState.ADD_ACCOUNT, h.entryState)
        assertNull(h.begin())

        h.endSetup()
        val reread = h.begin() ?: error("expected reread after setup")
        assertEquals(2L, reread.version)
        assertEquals(ReloadOutcome.APPLIED, h.finishLoad(reread, true, 2L, snapshotAccountCount = 1))
        assertEquals(1, h.publishedAccountCount)
        assertEquals(AppEntryState.MAIN, h.entryState)
    }

    @Test
    fun successfulJobSnapshotPublishesMainAndDropsStaleCollector() {
        val h = PublicationHarness(initialAccountCount = 0)
        h.observe(1L)
        val staleCollector = h.begin() ?: error("expected collector request")
        h.startSetup()
        h.observe(2L)
        assertNull(h.begin())

        assertTrue(h.publishJobSnapshot(capturedVersion = 2L, latestBusVersion = 2L, snapshotAccountCount = 1))
        assertEquals(1, h.publishedAccountCount)
        assertEquals(2L, h.gate.appliedVersion)
        assertNull(h.gate.pendingVersion)
        assertEquals(AppEntryState.MAIN, h.entryState)

        h.endSetup()
        assertEquals(
            ReloadOutcome.GIVE_UP,
            h.finishLoad(staleCollector, success = true, latestBusVersion = 2L, snapshotAccountCount = 0)
        )
        assertEquals(1, h.publishedAccountCount)
        assertNull(h.begin())
        assertEquals(AppEntryState.MAIN, h.entryState)
    }

    @Test
    fun failedPasswordRollbackReloadsEmptySnapshotAndAllowsRetry() {
        val h = PublicationHarness(initialAccountCount = 0)
        h.startSetup()
        h.observe(1L)
        assertNull(h.begin())
        assertEquals(AppEntryState.ADD_ACCOUNT, h.entryState)

        h.observe(2L)
        assertNull(h.begin())
        h.endSetup()

        val reread = h.begin() ?: error("expected rollback reload")
        assertEquals(2L, reread.version)
        assertEquals(ReloadOutcome.APPLIED, h.finishLoad(reread, true, 2L, snapshotAccountCount = 0))
        assertEquals(0, h.publishedAccountCount)
        assertEquals(AppEntryState.ADD_ACCOUNT, h.entryState)

        h.startSetup()
        h.observe(3L)
        assertNull(h.begin())
        assertTrue(h.publishJobSnapshot(capturedVersion = 3L, latestBusVersion = 3L, snapshotAccountCount = 1))
        h.endSetup()
        assertEquals(1, h.publishedAccountCount)
        assertEquals(AppEntryState.MAIN, h.entryState)
        assertNull(h.begin())
    }

    @Test
    fun failedGoogleRollbackSnapshotStaysAddAccountAndAllowsRetry() {
        val h = PublicationHarness(initialAccountCount = 0)
        h.startSetup()
        h.observe(1L)
        h.observe(2L)
        assertNull(h.begin())

        assertTrue(h.publishJobSnapshot(capturedVersion = 2L, latestBusVersion = 2L, snapshotAccountCount = 0))
        assertEquals(0, h.publishedAccountCount)
        assertEquals(AppEntryState.ADD_ACCOUNT, h.entryState)
        assertEquals(2L, h.gate.appliedVersion)
        assertNull(h.gate.pendingVersion)

        h.endSetup()
        assertNull(h.begin())
        assertEquals(AppEntryState.ADD_ACCOUNT, h.entryState)

        h.startSetup()
        h.observe(3L)
        assertNull(h.begin())
        assertTrue(h.publishJobSnapshot(capturedVersion = 3L, latestBusVersion = 3L, snapshotAccountCount = 1))
        h.endSetup()
        assertEquals(1, h.publishedAccountCount)
        assertEquals(AppEntryState.MAIN, h.entryState)
        assertNull(h.begin())
    }

    @Test
    fun existingAccountStaysMainButHalfCreatedSnapshotIsNotPublished() {
        val h = PublicationHarness(initialAccountCount = 1)
        assertEquals(AppEntryState.MAIN, h.entryState)

        h.observe(1L)
        val request = h.begin() ?: error("expected reload")
        h.startSetup()
        h.observe(2L)
        val outcome = h.finishLoad(
            request,
            success = true,
            latestBusVersion = 2L,
            snapshotAccountCount = 2
        )
        assertEquals(ReloadOutcome.RETRY_LATER, outcome)
        assertEquals(1, h.publishedAccountCount)
        assertEquals(AppEntryState.MAIN, h.entryState)
        assertNull(h.begin())

        assertTrue(h.publishJobSnapshot(capturedVersion = 2L, latestBusVersion = 2L, snapshotAccountCount = 2))
        h.endSetup()
        assertEquals(2, h.publishedAccountCount)
        assertEquals(AppEntryState.MAIN, h.entryState)
        assertNull(h.begin())
    }

    @Test
    fun normalReloadDefaultBehaviorAndBlockedFinishDoesNotConsumeFailures() {
        val normal = PublicationHarness(initialAccountCount = 1)
        normal.observe(1L)
        val request = normal.begin() ?: error("expected reload")
        assertEquals(ReloadOutcome.APPLIED, normal.gate.finish(request, true, 0L, 1L))
        assertEquals(1L, normal.gate.appliedVersion)
        assertNull(normal.gate.pendingVersion)
        assertNull(normal.begin())

        val blocked = PublicationHarness(initialAccountCount = 0)
        blocked.observe(1L)
        val blockedRequest = blocked.begin() ?: error("expected reload")
        blocked.startSetup()
        assertEquals(
            ReloadOutcome.RETRY_LATER,
            blocked.finishLoad(blockedRequest, success = false, latestBusVersion = 1L, snapshotAccountCount = 1)
        )
        blocked.endSetup()

        val second = blocked.begin() ?: error("expected first real failure")
        assertEquals(
            ReloadOutcome.RETRY_LATER,
            blocked.finishLoad(second, success = false, latestBusVersion = 1L, snapshotAccountCount = 0)
        )
        val third = blocked.begin() ?: error("expected second real failure")
        assertEquals(
            ReloadOutcome.RETRY_LATER,
            blocked.finishLoad(third, success = false, latestBusVersion = 1L, snapshotAccountCount = 0)
        )
        val fourth = blocked.begin() ?: error("expected retry after failures")
        assertEquals(
            ReloadOutcome.APPLIED,
            blocked.finishLoad(fourth, success = true, latestBusVersion = 1L, snapshotAccountCount = 0)
        )
        assertEquals(0, blocked.publishedAccountCount)
        assertEquals(AppEntryState.ADD_ACCOUNT, blocked.entryState)
    }

    /**
     * Contract test (not a UI test): a job snapshot whose captured version is
     * older than the latest bus version is rejected by tryApplySnapshot. The
     * pending version must survive setup so the collector rereads the latest
     * snapshot after setup ends instead of publishing the stale one.
     */
    @Test
    fun contractTestStaleJobSnapshotIsRejectedAndCollectorRereadsLatestAfterSetup() {
        val h = PublicationHarness(initialAccountCount = 0)
        h.startSetup()
        h.observe(1L)
        h.observe(2L)
        assertNull(h.begin())

        assertFalse(h.publishJobSnapshot(capturedVersion = 1L, latestBusVersion = 2L, snapshotAccountCount = 1))
        assertEquals(0, h.publishedAccountCount)
        assertEquals(0L, h.gate.appliedVersion)
        assertEquals(2L, h.gate.pendingVersion)
        assertEquals(AppEntryState.ADD_ACCOUNT, h.entryState)
        assertNull(h.begin())

        h.endSetup()
        val reread = h.begin() ?: error("expected pending reload after setup")
        assertEquals(2L, reread.version)
        assertEquals(ReloadOutcome.APPLIED, h.finishLoad(reread, true, 2L, snapshotAccountCount = 1))
        assertEquals(1, h.publishedAccountCount)
        assertEquals(2L, h.gate.appliedVersion)
        assertNull(h.gate.pendingVersion)
        assertEquals(AppEntryState.MAIN, h.entryState)
        assertNull(h.begin())
    }

    /**
     * Contract test (not a UI cancellation test): cancelling a new account
     * during setup rolls back to an empty snapshot (count 0). Any in-flight
     * half-created snapshot (count 1) must not be published, and after setup
     * ends the collector must reread the rollback bump, stay on ADD_ACCOUNT,
     * and still allow the next account creation to succeed.
     */
    @Test
    fun contractTestCancelledNewAccountRollbackBumpIsNotPublishedAndAllowsRetry() {
        val h = PublicationHarness(initialAccountCount = 0)
        h.observe(1L)
        val preSetupLoad = h.begin() ?: error("expected reload before setup")
        h.startSetup()
        h.observe(2L)
        assertNull(h.begin())

        assertEquals(
            ReloadOutcome.RETRY_LATER,
            h.finishLoad(preSetupLoad, success = true, latestBusVersion = 2L, snapshotAccountCount = 1)
        )
        assertEquals(0, h.publishedAccountCount)
        assertEquals(0L, h.gate.appliedVersion)
        assertEquals(2L, h.gate.pendingVersion)
        assertEquals(AppEntryState.ADD_ACCOUNT, h.entryState)
        assertNull(h.begin())

        h.endSetup()
        val rollbackReread = h.begin() ?: error("expected rollback reread after setup")
        assertEquals(2L, rollbackReread.version)
        assertEquals(ReloadOutcome.APPLIED, h.finishLoad(rollbackReread, true, 2L, snapshotAccountCount = 0))
        assertEquals(0, h.publishedAccountCount)
        assertNull(h.gate.pendingVersion)
        assertEquals(AppEntryState.ADD_ACCOUNT, h.entryState)

        h.startSetup()
        h.observe(3L)
        assertNull(h.begin())
        assertTrue(h.publishJobSnapshot(capturedVersion = 3L, latestBusVersion = 3L, snapshotAccountCount = 1))
        h.endSetup()
        assertEquals(1, h.publishedAccountCount)
        assertEquals(AppEntryState.MAIN, h.entryState)
        assertNull(h.begin())
    }
}
