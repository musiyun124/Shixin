package app.shixin.mail

import java.util.concurrent.CancellationException

internal enum class NotifyResult { SENT, ALREADY_ACTIVE, SUPPRESSED, FAILED }

internal interface AlertQueue {
    fun pending(): List<PendingAlert>
    fun isNotified(id: String): Boolean
    fun remove(id: String): Boolean
    fun save(entry: PendingAlert): Boolean
    fun finish(entry: PendingAlert, suppressed: Boolean, failure: AlertFailure?): Boolean
    fun summary(): AlertSummary
    fun saveSummary(summary: AlertSummary): Boolean
    fun clearSummary(): Boolean
}

internal class AlertOwnerQueue(private val store: MailQueueStore, private val owner: String) : AlertQueue {
    override fun pending() = store.pending(owner)
    override fun isNotified(id: String) = store.isNotified(owner, id)
    override fun remove(id: String) = store.removePending(owner, id)
    override fun save(entry: PendingAlert) = store.putPending(owner, entry)
    override fun finish(entry: PendingAlert, suppressed: Boolean, failure: AlertFailure?) =
        store.markNotifiedAndRemovePending(owner, entry.id, suppressed, failure?.name, entry.attempts)
    override fun summary() = store.summary(owner)
    override fun saveSummary(summary: AlertSummary) = store.putSummary(owner, summary)
    override fun clearSummary() = store.clearSummary(owner)
}

// Caller serializes by owner. Each local effect has a fresh identity/generation check;
// even reads may remove corrupt rows. Only the metadata callback may use the network.
internal class AlertDrainer(
    private val queue: AlertQueue,
    private val fence: ImapWatchFence,
    private val fetchMetadata: ((String) -> AlertMail?)?,
    private val post: (AlertMail, Boolean) -> NotifyResult,
    private val summaryMail: (Int) -> AlertMail,
    private val recordFailure: (String, Int) -> Unit,
    private val now: () -> Long = System::currentTimeMillis
) {
    private fun persist(attempts: Int, action: () -> Boolean) = fence.write {
        if (!action()) {
            recordFailure("STORAGE", attempts)
            throw AlertStorageException("alert transition failed")
        }
    }

    private fun finish(entry: PendingAlert, suppressed: Boolean, failure: AlertFailure? = null) =
        persist(entry.attempts) { queue.finish(entry, suppressed, failure) }

    private fun fail(entry: PendingAlert, kind: AlertFailure) {
        val retry = alertRetryDecision(entry, kind, now())
        val attempts = entry.attempts + 1
        if (retry == null) finish(entry.copy(attempts = attempts), true, kind)
        else persist(attempts) { queue.save(retry) }
        fence.write { recordFailure(kind.name, attempts) }
    }

    // Keep persistence outside try/catch: a failed transition is not another fetch failure.
    private fun metadata(entry: PendingAlert): AlertMail? {
        val fetch = fetchMetadata ?: return null
        fence.check()
        val mail = try {
            fetch(entry.id.removePrefix("g:"))
        } catch (e: CancellationException) {
            throw e
        } catch (e: AccountChanged) {
            throw e
        } catch (e: NeedsConsent) {
            fail(entry, AlertFailure.AUTH)
            throw e
        } catch (_: GmailNotFound) {
            null
        } catch (e: AlertStorageException) {
            throw e
        } catch (_: Exception) {
            fail(entry, AlertFailure.TRANSIENT)
            return null
        }
        if (mail == null) fail(entry, AlertFailure.NOT_FOUND)
        return mail?.copy(id = entry.id)
    }

    // NotificationManager and the posted marker share a single local fence. A seal
    // racing the system call may postpone finalization, never the marker write.
    private fun postAndSave(
        mail: AlertMail,
        replace: Boolean,
        attempts: Int,
        save: () -> Boolean
    ): NotifyResult {
        lateinit var result: NotifyResult
        persist(attempts) {
            result = post(mail, replace)
            when (result) {
                NotifyResult.SENT, NotifyResult.ALREADY_ACTIVE -> save()
                NotifyResult.SUPPRESSED, NotifyResult.FAILED -> true
            }
        }
        return result
    }

    private fun deliver(entry: PendingAlert) {
        if (entry.posted) {
            finish(entry, false)
            return
        }
        var notified = false
        fence.write { notified = queue.isNotified(entry.id) }
        if (notified) {
            persist(entry.attempts) { queue.remove(entry.id) }
            return
        }
        val mail = if (entry.needsMetadata) metadata(entry) ?: return
            else AlertMail(entry.from, entry.subject, entry.snippet, entry.time, entry.id)
        val posted = entry.copy(posted = true)
        when (postAndSave(mail, false, entry.attempts) { queue.save(posted) }) {
            NotifyResult.SENT, NotifyResult.ALREADY_ACTIVE -> finish(posted, false)
            NotifyResult.SUPPRESSED -> finish(entry, true)
            NotifyResult.FAILED -> fail(entry, AlertFailure.TRANSIENT)
        }
    }

    private fun deliverSummary() {
        var summary = AlertSummary()
        fence.write { summary = queue.summary() }
        val current = summary
        if (current.count <= 0) return
        if (!current.posted) {
            if (current.nextAttemptAt > now()) return
            val mail = summaryMail(current.count)
            val result = postAndSave(mail, true, current.attempts) {
                queue.saveSummary(current.copy(posted = true))
            }
            when (result) {
                NotifyResult.SENT, NotifyResult.ALREADY_ACTIVE, NotifyResult.SUPPRESSED -> Unit
                NotifyResult.FAILED -> {
                    // A summary can represent many mails; cap the backoff, not its lifetime.
                    val attempts = current.attempts.coerceIn(0, 15) + 1
                    val retry = current.copy(attempts = attempts, nextAttemptAt = now() + alertRetryDelayMs(attempts))
                    persist(attempts) { queue.saveSummary(retry) }
                    fence.write { recordFailure(AlertFailure.TRANSIENT.name, attempts) }
                    return
                }
            }
        }
        persist(current.attempts) { queue.clearSummary() }
    }

    fun drain(enabled: Boolean) {
        var entries = emptyList<PendingAlert>()
        fence.write { entries = queue.pending() }
        if (!enabled) {
            // Include future retries: restoring permission must not replay old mail.
            for (entry in entries) finish(entry, !entry.posted)
            persist(0) { queue.clearSummary() }
        } else {
            for (entry in dueAlerts(entries, now())) deliver(entry)
            deliverSummary()
        }
    }
}

internal const val IMAP_VERIFY_INTERVAL_MS = 30L * 60L * 1000L

internal fun imapVerifyDue(last: Long, now: Long): Boolean =
    last <= 0L || now < last || now - last >= IMAP_VERIFY_INTERVAL_MS

internal fun gmailCacheChanged(prev: String?, current: String, hasArrivals: Boolean): Boolean =
    hasArrivals || prev.isNullOrBlank() || (current.isNotBlank() && current != prev)

// A receipt is committed with the queue. On replay after a cursor failure, an empty
// successful enqueue means the batch was already handled and may safely advance.
internal fun commitAlertDiscovery(
    fence: ImapWatchFence,
    enqueue: () -> EnqueueResult,
    commit: (EnqueueResult) -> Unit
) {
    lateinit var result: EnqueueResult
    fence.write { result = enqueue() }
    if (result.failed || result.overflow) throw AlertStorageException("alert enqueue failed")
    fence.write { commit(result) }
}

// Neither a queue/storage error nor a failed cache refresh may silence the other.
// Cancellation and replacement are control flow and abort the round immediately.
internal inline fun alertFailure(block: () -> Unit): Exception? = try {
    block()
    null
} catch (e: CancellationException) {
    throw e
} catch (e: AccountChanged) {
    throw e
} catch (e: Exception) {
    e
}

internal fun runAlertRound(
    discover: () -> Unit,
    drain: () -> Unit,
    refresh: () -> Unit
) {
    val discoveryFailure = alertFailure(discover)
    val deliveryFailure = alertFailure(drain)
    val cacheFailure = alertFailure(refresh)
    val first = discoveryFailure ?: deliveryFailure ?: cacheFailure ?: return
    if (deliveryFailure != null && deliveryFailure !== first) first.addSuppressed(deliveryFailure)
    if (cacheFailure != null && cacheFailure !== first) first.addSuppressed(cacheFailure)
    throw first
}
