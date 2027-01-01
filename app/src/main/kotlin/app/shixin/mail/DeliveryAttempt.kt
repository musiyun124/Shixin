package app.shixin.mail

import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext

// Only this exception is evidence that THIS attempt did not submit a message.
// Never infer that from an arbitrary IOException, cancellation or SMTP send error.
internal class DeliveryNotSubmitted(cause: Exception) : Exception(cause)
internal class DeliveryAlreadyRunning : IllegalStateException()
internal class DeliveryAlreadyAccepted : IllegalStateException()

internal fun <T> beforeSubmission(action: () -> T): T = try {
    action()
} catch (e: DeliveryNotSubmitted) {
    throw e
} catch (e: Exception) {
    throw DeliveryNotSubmitted(e)
}

// The submit call is deliberately a one-way boundary. Even an authentication-like
// exception thrown AFTER this boundary is unknown unless the protocol proves rejection.
internal fun <T> submitOnce(prepare: () -> T, submit: (T) -> Unit, close: (T) -> Unit) {
    val prepared = beforeSubmission(prepare)
    try {
        submit(prepared)
    } finally {
        // A QUIT/disconnect failure cannot turn confirmed acceptance into failure.
        try { close(prepared) } catch (_: Exception) { }
    }
}

// Non-blocking process-local admission, not an account/vault/network mutex. A newly
// opened editor must not send the current persisted marker while its owner is alive.
// After process death the persisted uncertain marker still requires manual review.
internal object DeliveryClaims {
    // Owner + draft id is stable across re-authorization; a new generation must
    // not start a second transport while the old incarnation is still completing.
    private data class Key(val owner: String, val id: String)
    private val active = ConcurrentHashMap<Key, String>()

    fun claim(account: Account, draft: Draft): String {
        val attempt = UUID.randomUUID().toString()
        if (active.putIfAbsent(Key(account.owner, draft.id), attempt) != null) {
            throw DeliveryAlreadyRunning()
        }
        return attempt
    }

    fun checkEditable(account: Account, draft: Draft) {
        if (active.containsKey(Key(account.owner, draft.id))) throw DeliveryAlreadyRunning()
    }

    fun release(account: Account, draft: Draft, attempt: String) {
        val _ = active.remove(Key(account.owner, draft.id), attempt)
    }
}

internal sealed class DeliveryOutcome {
    data class PreparationFailed(val error: Exception) : DeliveryOutcome()
    data class NotSubmitted(val error: Exception, val retained: DraftPersistence, val restored: Boolean) : DeliveryOutcome()
    data class Unknown(val error: Exception, val retained: DraftPersistence) : DeliveryOutcome()
    // Accepted is independent of both durable acknowledgement and local deletion.
    data class Accepted(val cleared: Boolean, val recorded: Boolean) : DeliveryOutcome()
}

// One explicitly requested attempt, not a queue or an automatic retry service.
// Finish the IO and durable outcome even if the editor's parent job is cancelled.
// UI callbacks run outside this context and may be discarded on disposal safely.
internal suspend fun completeDelivery(
    prepare: () -> PreparedDelivery,
    canSubmit: () -> Boolean,
    transport: (PreparedDelivery, () -> Boolean) -> Unit,
    rows: DraftRows,
    currentAccounts: () -> List<Account>,
    withLockedAccount: (Account, () -> Unit) -> Unit,
    dispatcher: CoroutineDispatcher = Dispatchers.IO
): DeliveryOutcome {
    val caller = currentCoroutineContext()
    caller.ensureActive()
    return withContext(NonCancellable + dispatcher) {
        val ready = try {
            prepare()
        } catch (e: Exception) {
            return@withContext DeliveryOutcome.PreparationFailed(e)
        }
        try {
            try {
                beforeSubmission {
                    if (!caller.isActive || !canSubmit()) throw SenderChangedException()
                }
                transport(ready) { caller.isActive && canSubmit() }
            } catch (e: DeliveryNotSubmitted) {
                val restored = ready.restoreNotSubmitted(rows, currentAccounts, withLockedAccount)
                return@withContext DeliveryOutcome.NotSubmitted(
                    (e.cause as? Exception) ?: e, restored ?: ready.marked, restored != null
                )
            } catch (e: Exception) {
                return@withContext DeliveryOutcome.Unknown(e, ready.marked)
            }
            val accepted = ready.recordAccepted(rows, currentAccounts, withLockedAccount)
            DeliveryOutcome.Accepted(
                cleared = accepted != null && accepted.clearAccepted(rows, currentAccounts, withLockedAccount),
                recorded = accepted != null
            )
        } finally {
            ready.release()
        }
    }
}
