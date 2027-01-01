package app.shixin.mail

import java.io.IOException
import java.util.concurrent.CancellationException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class DeliveryAttemptTest {
    // The only fake is transactional platform IO. All state transitions below call
    // the production completeDelivery / DraftPersistence / PreparedDelivery code.
    private class Rows : DraftRows {
        val data = mutableMapOf<Triple<String, String, String>, String>()
        var inTransaction = false
        var beforeCommit: () -> Unit = {}
        override fun <T> atomic(action: () -> T): T = synchronized(this) {
            check(!inTransaction)
            val before = data.toMap()
            inTransaction = true
            try { action().also { beforeCommit() } }
            catch (e: Throwable) { data.clear(); data.putAll(before); throw e }
            finally { inTransaction = false }
        }
        override fun read(owner: String, kind: String, ref: String) = data[Triple(owner, kind, ref)]
        override fun write(owner: String, kind: String, ref: String, value: String) { data[Triple(owner, kind, ref)] = value }
        override fun delete(owner: String, kind: String, ref: String) { val _ = data.remove(Triple(owner, kind, ref)) }
        override fun removeKind(owner: String, kind: String) { val _ = data.keys.removeAll { it.first == owner && it.second == kind } }
        override fun hasRows(owner: String, kind: String) = data.keys.any { it.first == owner && it.second == kind }
    }
    private class Fixture(uncertain: Boolean = false) {
        val rows = Rows()
        val account = Account(0, "sender@example.org", false, 0L, emptyList(), generation = "g1")
        val draft = Draft(to = "to@example.org", body = "body", uncertain = uncertain)
        var accounts = listOf(account)
        var locked = false
        val persistence = DraftPersistence(EditDraft(account, draft)).persist(rows, account, draft) { accounts }
        fun stored(): Draft? = rows.read(account.owner, LocalVault.DRAFT, draft.id)?.let { parseDraft(draft.id, it) }
        fun withAccount(owner: Account, action: () -> Unit) {
            assertEquals(account, owner)
            assertFalse(locked)
            locked = true
            try { action() } finally { locked = false }
        }
        suspend fun execute(canSubmit: () -> Boolean = { true }, transport: (PreparedDelivery, () -> Boolean) -> Unit): DeliveryOutcome =
            completeDelivery(
                prepare = { persistence.prepareDelivery(rows, account, draft) { accounts } },
                canSubmit = canSubmit, transport = transport, rows = rows,
                currentAccounts = { accounts }, withLockedAccount = ::withAccount
            )
    }

    @Test fun authenticationBeforeSubmissionRestoresPreviouslyCertainDraft() = runBlocking {
        val f = Fixture()
        val result = f.execute { _, _ -> beforeSubmission<Unit> { throw javax.mail.AuthenticationFailedException() } }
        assertTrue(result is DeliveryOutcome.NotSubmitted)
        assertTrue((result as DeliveryOutcome.NotSubmitted).restored)
        assertEquals(f.draft, f.stored())
    }

    @Test fun explicitFailureNeverClearsEarlierUnknownAttempt() = runBlocking {
        val f = Fixture(uncertain = true)
        val result = f.execute { _, _ -> throw DeliveryNotSubmitted(IOException("connect")) }
        assertTrue(result is DeliveryOutcome.NotSubmitted)
        assertEquals(f.draft, f.stored())
        assertTrue(checkNotNull(f.stored()).uncertain)
    }

    @Test fun arbitraryIOExceptionAfterBoundaryRemainsUnknownWithoutAutomaticRetry() = runBlocking {
        val f = Fixture()
        val calls = AtomicInteger()
        val result = f.execute { _, _ ->
            val _ = calls.incrementAndGet()
            throw IOException("lost acknowledgement")
        }
        assertTrue(result is DeliveryOutcome.Unknown)
        assertEquals(1, calls.get())
        assertTrue(checkNotNull(f.stored()).uncertain)
        assertTrue(checkNotNull(f.stored()).deliveryAttempt.isNotBlank())
        assertFalse(checkNotNull(f.stored()).accepted)
    }

    @Test fun ambiguousGmailSuccessRetainsUnknownMarkerInsteadOfClearingOrRestoring() = runBlocking {
        for (body in listOf("""{"id":"msg","error":null}""", """{"id":"msg"}false""")) {
            val f = Fixture()
            val result = f.execute { _, _ -> confirmGoogleAcceptance(200) { body } }
            assertTrue(result is DeliveryOutcome.Unknown)
            val stored = checkNotNull(f.stored())
            assertTrue(stored.deliveryAttempt.isNotBlank())
            assertEquals(f.draft.copy(uncertain = true, deliveryAttempt = stored.deliveryAttempt), stored)
            DeliveryClaims.checkEditable(f.account, stored)
        }
    }

    @Test fun cancellationThrownByTransportIsAlsoUnknownAndClaimIsReleased() = runBlocking {
        val f = Fixture()
        assertTrue(f.execute { _, _ -> throw CancellationException("transport cancelled") } is DeliveryOutcome.Unknown)
        DeliveryClaims.checkEditable(f.account, checkNotNull(f.stored()))
        assertTrue(checkNotNull(f.stored()).uncertain)
    }

    @Test fun failedPreSubmitCheckNeverCallsTransportAndRestoresTheExactVersion() = runBlocking {
        for (throws in listOf(false, true)) {
            val f = Fixture()
            var called = false
            val result = f.execute(canSubmit = { if (throws) throw SenderChangedException() else false }) { _, _ -> called = true }
            assertTrue(result is DeliveryOutcome.NotSubmitted)
            assertFalse(called)
            assertEquals(f.draft, f.stored())
        }
    }

    @Test fun acceptanceAndCleanupHappenWithoutAnyNetworkLockOrTransaction() = runBlocking {
        val f = Fixture()
        val result = f.execute { _, _ -> assertFalse(f.rows.inTransaction); assertFalse(f.locked) }
        assertEquals(DeliveryOutcome.Accepted(cleared = true, recorded = true), result)
        assertNull(f.stored())
        DeliveryClaims.checkEditable(f.account, f.draft)
    }

    @Test fun acceptedButDeleteFailureLeavesPersistentAcceptedState() = runBlocking {
        val f = Fixture()
        val result = f.execute { _, _ ->
            f.rows.beforeCommit = { if (f.stored() == null) throw IOException("disk delete") }
        }
        assertEquals(DeliveryOutcome.Accepted(cleared = false, recorded = true), result)
        assertTrue(checkNotNull(f.stored()).accepted)
        assertTrue(checkNotNull(f.stored()).uncertain)
    }

    @Test fun failedAcceptanceWriteNeverDowngradesServerAcceptanceToUnknown() = runBlocking {
        val f = Fixture()
        val result = f.execute { _, _ -> f.rows.beforeCommit = { throw IOException("disk ack") } }
        assertEquals(DeliveryOutcome.Accepted(cleared = false, recorded = false), result)
        assertTrue(checkNotNull(f.stored()).uncertain)
        assertFalse(checkNotNull(f.stored()).accepted)
    }

    @Test fun generationReplacementAfterAcceptanceCannotDeleteAnyDraft() = runBlocking {
        val f = Fixture()
        val result = f.execute { _, _ -> f.accounts = listOf(f.account.copy(generation = "replacement")) }
        assertEquals(DeliveryOutcome.Accepted(cleared = false, recorded = false), result)
        assertTrue(checkNotNull(f.stored()).uncertain)
    }

    @Test fun parentCancellationDuringTransportCannotLoseSuccessfulCleanup() = runBlocking {
        val f = Fixture()
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val finished = CountDownLatch(1)
        val parent = Job()
        val job = launch(parent + Dispatchers.Default) {
            try {
                f.execute { _, _ ->
                    entered.countDown()
                    check(release.await(5, TimeUnit.SECONDS))
                }
            } finally { finished.countDown() }
        }
        try {
            assertTrue(entered.await(5, TimeUnit.SECONDS))
            parent.cancel()
        } finally { release.countDown() }
        job.join()
        assertTrue(finished.await(5, TimeUnit.SECONDS))
        assertNull(f.stored())
        DeliveryClaims.checkEditable(f.account, f.draft)
    }

    @Test fun parentCancellationBeforeTrueSubmitBoundaryRecoversWithoutSending() = runBlocking {
        val f = Fixture()
        val connected = CountDownLatch(1)
        val release = CountDownLatch(1)
        val submitted = AtomicInteger()
        val parent = Job()
        val job = launch(parent + Dispatchers.Default) {
            f.execute { _, canSubmit ->
                connected.countDown()
                check(release.await(5, TimeUnit.SECONDS))
                beforeSubmission { if (!canSubmit()) throw SenderChangedException() }
                val _ = submitted.incrementAndGet()
            }
        }
        try {
            assertTrue(connected.await(5, TimeUnit.SECONDS))
            parent.cancel()
        } finally { release.countDown() }
        job.join()
        assertEquals(0, submitted.get())
        assertEquals(f.draft, f.stored())
    }

    @Test fun duplicateEditorCannotMutateOrStartSecondAttemptDuringTransport() = runBlocking {
        val f = Fixture()
        val result = f.execute { ready, _ ->
            val other = DraftPersistence(EditDraft(f.account, ready.saved.draft, persisted = true))
            val _ = assertThrows(DeliveryAlreadyRunning::class.java) {
                val _ = other.prepareDelivery(f.rows, f.account, ready.saved.draft) { f.accounts }
            }
            val _ = assertThrows(DeliveryAlreadyRunning::class.java) {
                val _ = other.persist(f.rows, f.account, ready.saved.draft.copy(body = "newer")) { f.accounts }
            }
        }
        assertEquals(DeliveryOutcome.Accepted(cleared = true, recorded = true), result)
    }

    @Test fun reauthorizedOwnerCannotClaimOrEditUntilTheOldAttemptReleases() {
        val f = Fixture()
        val next = f.account.copy(generation = "g2")
        assertEquals(f.account.owner, next.owner)
        val first = DeliveryClaims.claim(f.account, f.draft)
        try {
            val _ = assertThrows(DeliveryAlreadyRunning::class.java) {
                val _ = DeliveryClaims.claim(next, f.draft)
            }
            val _ = assertThrows(DeliveryAlreadyRunning::class.java) {
                DeliveryClaims.checkEditable(next, f.draft)
            }
            DeliveryClaims.checkEditable(next.copy(slot = 1), f.draft)
            DeliveryClaims.checkEditable(next, f.draft.copy(id = "other"))
        } finally { DeliveryClaims.release(f.account, f.draft, first) }
        val second = DeliveryClaims.claim(next, f.draft)
        try {
            DeliveryClaims.release(f.account, f.draft, first)
            val _ = assertThrows(DeliveryAlreadyRunning::class.java) {
                DeliveryClaims.checkEditable(next, f.draft)
            }
        } finally { DeliveryClaims.release(next, f.draft, second) }
        DeliveryClaims.checkEditable(next, f.draft)
    }

    @Test fun oldJsonAndAcceptedJsonRoundTripPreserveBackwardsCompatibility() {
        val legacy = parseDraft("old", "{\"to\":\"to@example.org\",\"body\":\"body\",\"pending\":true}")
        assertTrue(legacy.uncertain)
        assertFalse(legacy.accepted)
        assertEquals("", legacy.deliveryAttempt)
        assertEquals(legacy, parseDraft(legacy.id, legacy.serialize()))
        val accepted = legacy.copy(accepted = true, deliveryAttempt = "unique")
        assertEquals(accepted, parseDraft(accepted.id, accepted.serialize()))
        val json = JSONObject(accepted.serialize())
        assertNotNull(json.remove("pending"))
        assertTrue(parseDraft(accepted.id, json.toString()).uncertain)
    }
}
