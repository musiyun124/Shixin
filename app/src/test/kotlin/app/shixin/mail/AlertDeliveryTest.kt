package app.shixin.mail

import java.io.IOException
import java.util.concurrent.CancellationException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class AlertDeliveryTest {
    private val original = PendingAlert("g:42", "", "", "", 0L, 1L, needsMetadata = true)
    private val mail = AlertMail("sender", "subject", "", id = "42")
    private var clock = 1_000L
    private var current = true
    private val generation = MailWatchGeneration.next()
    private var locked = false
    private var sealAfterPost = false
    private var posts = 0
    private val fence = ImapWatchFence(generation, { block ->
        check(!locked)
        locked = true
        try { block() } finally {
            locked = false
            if (sealAfterPost && posts > 0) generation.markClosed()
        }
    }) { if (!current) throw AccountChanged() }
    private var entry: PendingAlert? = original
    private var summary = AlertSummary()
    private var notified = false
    private val writes = mutableListOf<String>()
    private var failAt = ""
    private var result = NotifyResult.SENT
    private var fetch: () -> AlertMail? = { mail }
    private var fetches = 0
    private val failures = mutableListOf<String>()

    private fun attempt(name: String, write: () -> Unit): Boolean {
        assertTrue(locked)
        writes += name
        if (name == failAt) return false
        write()
        return true
    }

    private val queue = object : AlertQueue {
        override fun pending() = listOfNotNull(entry)
        override fun isNotified(id: String) = notified
        override fun remove(id: String) = attempt("remove") { entry = null }
        override fun save(entry: PendingAlert) = attempt(if (entry.posted) "posted" else "retry") {
            this@AlertDeliveryTest.entry = entry
        }
        override fun finish(entry: PendingAlert, suppressed: Boolean, failure: AlertFailure?) =
            attempt(if (suppressed) "suppress" else "finish") {
                if (!suppressed) assertTrue(this@AlertDeliveryTest.entry!!.posted)
                this@AlertDeliveryTest.entry = null
            }
        override fun summary() = this@AlertDeliveryTest.summary
        override fun saveSummary(summary: AlertSummary) = attempt("summary") {
            this@AlertDeliveryTest.summary = summary
        }
        override fun clearSummary() = attempt("clear") { this@AlertDeliveryTest.summary = AlertSummary() }
    }

    private fun drain(enabled: Boolean = true) = AlertDrainer(
        queue, fence,
        fetchMetadata = { id ->
            assertFalse(locked)
            assertEquals("42", id)
            fetches += 1
            fetch()
        },
        post = { message, replace ->
            assertTrue(locked)
            assertEquals(if (replace) "summary" else "g:42", message.id)
            posts += 1
            result
        },
        summaryMail = { mail.copy(id = "summary", subject = summaryText(it)) },
        recordFailure = { kind, attempts ->
            assertTrue(locked)
            failures += "$kind:$attempts"
        },
        now = { clock }
    ).drain(enabled)

    @Test fun failedLedgerRetriesOnlyLedgerEvenAfterRestart() {
        failAt = "finish"
        val _ = assertThrows(AlertStorageException::class.java) { drain() }
        assertEquals(listOf("posted", "finish"), writes)
        assertTrue(entry!!.posted)
        failAt = ""
        drain()
        assertEquals(listOf("posted", "finish", "finish"), writes)
        assertEquals(1, fetches)
        assertEquals(1, posts)
        assertEquals(null, entry)
    }

    @Test fun sealImmediatelyAfterPostCannotLosePostedMarker() {
        sealAfterPost = true
        val _ = assertThrows(CancellationException::class.java) { drain() }
        assertTrue(entry!!.posted)
        assertEquals(listOf("posted"), writes)
        assertEquals(1, posts)
    }

    @Test fun alreadyActiveMustAlsoPersistPostedBeforeFinishing() {
        result = NotifyResult.ALREADY_ACTIVE
        failAt = "posted"
        val _ = assertThrows(AlertStorageException::class.java) { drain() }
        assertEquals(listOf("posted"), writes)
        assertEquals(original, entry)
        assertEquals(listOf("STORAGE:0"), failures)
    }

    @Test fun transientFailureDurablyBacksOffAndStopsAtCap() {
        fetch = { throw IOException() }
        drain()
        assertEquals(61_000L, entry!!.nextAttemptAt)
        drain()
        assertEquals(1, fetches)
        clock = 61_000L
        entry = entry!!.copy(attempts = MAX_ALERT_ATTEMPTS - 1)
        drain()
        assertEquals(listOf("retry", "suppress"), writes)
        assertEquals(listOf("TRANSIENT:1", "TRANSIENT:$MAX_ALERT_ATTEMPTS"), failures)
        assertEquals(null, entry)
    }

    @Test fun retryAndTerminalFailuresAreNotConvertedToFetchFailures() {
        fetch = { throw NeedsConsent() }
        failAt = "retry"
        val _ = assertThrows(AlertStorageException::class.java) { drain() }
        fetch = { throw GmailNotFound() }
        failAt = "suppress"
        val _ = assertThrows(AlertStorageException::class.java) { drain() }
        assertEquals(listOf("STORAGE:1", "STORAGE:1"), failures)
        assertEquals(original, entry)
        assertEquals(0, posts)
    }

    @Test fun authRetryIsRecordedBeforeConsentPropagates() {
        val auth = NeedsConsent()
        fetch = { throw auth }
        assertSame(auth, assertThrows(NeedsConsent::class.java) { drain() })
        assertEquals("AUTH", entry!!.lastError)
        assertEquals(listOf("AUTH:1"), failures)
    }

    @Test fun accountChangeAndCancellationAreNotTransientFailures() {
        val stop = CancellationException()
        fetch = { throw stop }
        assertSame(stop, assertThrows(CancellationException::class.java) { drain() })
        val changed = AccountChanged()
        fetch = { throw changed }
        assertSame(changed, assertThrows(AccountChanged::class.java) { drain() })
        fetch = { current = false; throw IOException() }
        val _ = assertThrows(AccountChanged::class.java) { drain() }
        assertTrue(writes.isEmpty() && failures.isEmpty())
        assertEquals(0, posts)
    }

    @Test fun sealedDuringMetadataCannotPostOrMutateQueue() {
        fetch = { generation.markClosed(); mail }
        val _ = assertThrows(CancellationException::class.java) { drain() }
        assertTrue(writes.isEmpty() && failures.isEmpty())
        assertEquals(0, posts)
        assertEquals(original, entry)
    }

    @Test fun disabledSuppressesEvenFutureRetriesAndSummaryWithoutNetwork() {
        entry = original.copy(nextAttemptAt = Long.MAX_VALUE)
        summary = AlertSummary(10)
        drain(false)
        assertEquals(listOf("suppress", "clear"), writes)
        assertEquals(0, posts)
        assertEquals(0, fetches)
    }

    @Test fun notifiedLedgerSkipsMetadataAndRemovalFailureSurfaces() {
        notified = true
        failAt = "remove"
        val _ = assertThrows(AlertStorageException::class.java) { drain() }
        assertEquals(0, fetches)
        assertEquals(0, posts)
        assertEquals(original, entry)
    }

    @Test fun summaryClearRetriesWithoutRepostingOrRecountingOldBatch() {
        entry = null
        summary = AlertSummary(20)
        failAt = "clear"
        val _ = assertThrows(AlertStorageException::class.java) { drain() }
        assertTrue(summary.posted)
        assertEquals(AlertSummary(5, 300L), summary.adding(5, 300L))
        failAt = ""
        drain()
        assertEquals(1, posts)
        assertEquals(AlertSummary(), summary)
    }

    @Test fun summaryRetryBacksOffAndCannotIgnoreStorageFailures() {
        entry = null
        summary = AlertSummary(5)
        result = NotifyResult.FAILED
        failAt = "summary"
        val _ = assertThrows(AlertStorageException::class.java) { drain() }
        failAt = ""
        drain()
        drain()
        assertEquals(2, posts)
        assertEquals(61_000L, summary.nextAttemptAt)
        assertEquals(5, summary.count)
        assertEquals(listOf("STORAGE:1", "TRANSIENT:1"), failures)
    }

    @Test fun cursorRequiresSuccessfulQueueAndFreshGenerationEvenOnReplay() {
        var commits = 0
        val _ = assertThrows(AlertStorageException::class.java) {
            commitAlertDiscovery(fence, { EnqueueResult(false, 0, failed = true) }) { commits += 1 }
        }
        assertEquals(0, commits)
        commitAlertDiscovery(fence, { EnqueueResult(false, 0) }) { commits += 1 }
        assertEquals(1, commits)
        val _ = assertThrows(CancellationException::class.java) {
            commitAlertDiscovery(fence, { generation.markClosed(); EnqueueResult(false, 1) }) { commits += 1 }
        }
        assertEquals(1, commits)
    }

    @Test fun storageFailuresDoNotBlockOtherWorkAndCancellationStopsImmediately() {
        val expected = AlertStorageException("queue")
        val seen = mutableListOf<String>()
        val error = assertThrows(AlertStorageException::class.java) {
            runAlertRound(
                { seen += "enqueue"; throw expected },
                { seen += "drain"; throw IOException() },
                { seen += "cache"; throw IOException() }
            )
        }
        assertSame(expected, error)
        assertEquals(2, error.suppressed.size)
        assertEquals(listOf("enqueue", "drain", "cache"), seen)
        val _ = assertThrows(CancellationException::class.java) {
            runAlertRound({}, { throw CancellationException() }, { error("stale cache write") })
        }
    }

    @Test fun quietSyncUsesHistoryChangesOrRateLimitedNormalImapReceive() {
        assertTrue(gmailCacheChanged("10", "11", false))
        assertTrue(gmailCacheChanged("10", "10", true))
        assertFalse(gmailCacheChanged("10", "10", false))
        assertTrue(imapVerifyDue(0L, 1L))
        assertFalse(imapVerifyDue(1L, IMAP_VERIFY_INTERVAL_MS))
        assertTrue(imapVerifyDue(1L, IMAP_VERIFY_INTERVAL_MS + 1))
        assertTrue(imapVerifyDue(100L, 50L))
    }
}
