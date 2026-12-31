package app.shixin.mail

import java.util.concurrent.CancellationException
import org.json.JSONObject

internal const val INBOX_CATCHUP_INTERVAL_MS = 60_000L
internal const val INBOX_CATCHUP_MAX_BACKOFF_MS = 300_000L

/**
 * Persisted coverage predicate shared by foreground sync, watch cache repair, and the
 * realtime catch-up loop. Missing, corrupt, legacy, or foreign-source checkpoints are
 * never proof of complete coverage; callers must keep draining instead of clearing.
 */
internal fun inboxCoveragePending(meta: JSONObject): Boolean {
    val identity = accountIdentity(meta) ?: return true
    return if (identity.oauth) {
        GmailInboxCoverage.read(meta.optJSONObject("gmailCoverage"))?.pending ?: true
    } else {
        imapCoveragePending(meta)
    }
}

/** Same predicate bound to the exact account generation the caller just synced. */
internal fun inboxCoveragePending(meta: JSONObject, expected: AccountIdentity): Boolean {
    if (accountIdentity(meta) != expected) throw AccountChanged()
    return inboxCoveragePending(meta)
}

internal fun inboxCacheSyncNeeded(
    statusPending: Boolean,
    force: Boolean,
    coveragePending: Boolean = false
): Boolean = force || statusPending || coveragePending

internal fun inboxCatchupNeeded(statusPending: Boolean, coveragePending: Boolean): Boolean =
    statusPending || coveragePending

internal fun realtimeInboxCatchupEnabled(mode: SyncMode): Boolean = mode == SyncMode.REALTIME

internal fun inboxCatchupBackoffMs(failures: Int): Long {
    var delay = INBOX_CATCHUP_INTERVAL_MS
    repeat(failures.coerceAtLeast(0).coerceAtMost(8)) {
        if (delay >= INBOX_CATCHUP_MAX_BACKOFF_MS) return INBOX_CATCHUP_MAX_BACKOFF_MS
        delay *= 2L
    }
    return minOf(delay, INBOX_CATCHUP_MAX_BACKOFF_MS)
}

internal enum class InboxCatchupOutcome { IDLE, BUSY, SUCCESS, FAILED }

/** Realtime catch-up pacing: normal polling every 60s, failed rounds back off up to 5min. */
internal class InboxCatchupSchedule {
    var failures: Int = 0
        private set

    fun nextDelayMs(outcome: InboxCatchupOutcome): Long = when (outcome) {
        InboxCatchupOutcome.IDLE -> {
            failures = 0
            INBOX_CATCHUP_INTERVAL_MS
        }
        InboxCatchupOutcome.SUCCESS -> {
            failures = 0
            INBOX_CATCHUP_INTERVAL_MS
        }
        // A busy owner did not advance the catch-up attempt or its failure state.
        InboxCatchupOutcome.BUSY -> INBOX_CATCHUP_INTERVAL_MS
        InboxCatchupOutcome.FAILED -> {
            val delay = inboxCatchupBackoffMs(failures)
            val _ = failures++
            delay
        }
    }
}

internal sealed class InboxCatchupRound<out R> {
    data object Idle : InboxCatchupRound<Nothing>()
    data object Busy : InboxCatchupRound<Nothing>()
    data object Cancelled : InboxCatchupRound<Nothing>()
    data object Gone : InboxCatchupRound<Nothing>()
    data class Synced<T>(val value: T, val pending: Boolean) : InboxCatchupRound<T>()
    data class Failed(val error: Throwable) : InboxCatchupRound<Nothing>()
}

/**
 * One bounded catch-up attempt under the account's existing owner lock.
 * - Idle: neither status cachePending nor persisted coverage pending, so no network/write.
 * - Busy: SKIP_IF_BUSY found another owner; no status/cursor progress.
 * - Cancelled/Gone: interruption, closed watch generation, or changed account generation;
 *   never persists pending completion.
 * - Synced: one normal older=false receive committed; pending is re-derived from the latest
 *   metadata after re-validating the exact account identity and written via writePending.
 * - Failed: sync/metadata failure; pending stays untouched for the caller's backoff.
 */
internal fun <R> runInboxCatchupRound(
    owner: String,
    expected: AccountIdentity,
    statusPending: () -> Boolean,
    readMeta: () -> JSONObject,
    cancelled: () -> Boolean,
    sync: (cancelled: () -> Boolean) -> R,
    writePending: (Boolean) -> Unit
): InboxCatchupRound<R> {
    fun active(): InboxCatchupRound<Nothing>? = try {
        if (cancelled() || Thread.currentThread().isInterrupted) InboxCatchupRound.Cancelled else null
    } catch (_: CancellationException) {
        InboxCatchupRound.Cancelled
    } catch (_: AccountChanged) {
        InboxCatchupRound.Gone
    }
    val run = MailSyncCoordinator.run(owner, SyncPolicy.SKIP_IF_BUSY) {
        active()?.let { return@run it }
        val meta = try {
            readMeta()
        } catch (_: CancellationException) {
            return@run InboxCatchupRound.Cancelled
        } catch (_: AccountChanged) {
            return@run InboxCatchupRound.Gone
        } catch (e: Exception) {
            return@run InboxCatchupRound.Failed(e)
        }
        if (accountIdentity(meta) != expected) return@run InboxCatchupRound.Gone
        val persisted = try {
            inboxCoveragePending(meta)
        } catch (e: Exception) {
            return@run InboxCatchupRound.Failed(e)
        }
        val status = try {
            statusPending()
        } catch (_: CancellationException) {
            return@run InboxCatchupRound.Cancelled
        } catch (_: AccountChanged) {
            return@run InboxCatchupRound.Gone
        } catch (e: Exception) {
            return@run InboxCatchupRound.Failed(e)
        }
        if (!inboxCatchupNeeded(status, persisted)) return@run InboxCatchupRound.Idle
        active()?.let { return@run it }
        val value: R = try {
            sync { cancelled() || Thread.currentThread().isInterrupted }
        } catch (_: CancellationException) {
            return@run InboxCatchupRound.Cancelled
        } catch (_: AccountChanged) {
            return@run InboxCatchupRound.Gone
        } catch (e: Exception) {
            val stop = active()
            return@run stop ?: InboxCatchupRound.Failed(e)
        }
        active()?.let { return@run it }
        val latest = try {
            readMeta()
        } catch (_: CancellationException) {
            return@run InboxCatchupRound.Cancelled
        } catch (_: AccountChanged) {
            return@run InboxCatchupRound.Gone
        } catch (e: Exception) {
            return@run InboxCatchupRound.Failed(e)
        }
        if (accountIdentity(latest) != expected) return@run InboxCatchupRound.Gone
        val pending = try {
            inboxCoveragePending(latest)
        } catch (e: Exception) {
            return@run InboxCatchupRound.Failed(e)
        }
        active()?.let { return@run it }
        try {
            writePending(pending)
        } catch (_: CancellationException) {
            return@run InboxCatchupRound.Cancelled
        } catch (_: AccountChanged) {
            return@run InboxCatchupRound.Gone
        } catch (e: Exception) {
            return@run InboxCatchupRound.Failed(e)
        }
        InboxCatchupRound.Synced(value, pending)
    }
    return when (run) {
        is SyncRun.Completed -> run.value
        SyncRun.Skipped -> InboxCatchupRound.Busy
    }
}
