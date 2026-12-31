package app.shixin.mail

import android.content.Context
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.util.concurrent.CancellationException
import java.util.concurrent.ConcurrentHashMap
import javax.crypto.AEADBadTagException
import javax.crypto.BadPaddingException

// Durable alert queue and dedupe ledger stored in the existing encrypted LocalVault.
// No new database table or schema is introduced.
private const val KIND_PENDING = "pending_alert"
private const val KIND_NOTIFIED = "notified_alert"
private const val KIND_SUMMARY = "alert_summary"
private const val KIND_DISCOVERY = "discovery_receipt"

internal class AlertStorageException(message: String, cause: Throwable? = null) : IllegalStateException(message, cause)

internal data class AlertSummary(
    val count: Int = 0,
    val latestTime: Long = 0L,
    val posted: Boolean = false,
    val attempts: Int = 0,
    val nextAttemptAt: Long = 0L
) {
    // A previous successful post may still be awaiting deletion. Never include that
    // already-delivered count in a newly discovered batch.
    fun adding(n: Int, latest: Long): AlertSummary = if (posted) AlertSummary(n, latest)
        else copy(count = count + n, latestTime = maxOf(latestTime, latest))
}

internal data class EnqueueResult(
    val overflow: Boolean,
    val accepted: Int,
    val failed: Boolean = false,
    val summarized: Int = 0
)

internal class MailQueueStore private constructor(ctx: Context) {
    companion object {
        private var instance: MailQueueStore? = null
        @Synchronized
        fun get(ctx: Context): MailQueueStore =
            instance ?: MailQueueStore(ctx.applicationContext).also { instance = it }
    }

    private val vault = LocalVault.get(ctx.applicationContext)
    private val locks = ConcurrentHashMap<String, Any>()
    private val corruptByOwner = ConcurrentHashMap<String, Int>()
    private val storageFailureByOwner = ConcurrentHashMap<String, Int>()

    // Per-owner diagnostics without message content. lastCorruptRemoved stays a total
    // across owners so scanning one owner cannot hide another owner's cleanup.
    val lastCorruptRemoved: Int get() = corruptByOwner.values.sum()

    fun corruptRemoved(owner: String): Int = corruptByOwner[owner] ?: 0

    fun storageFailures(owner: String): Int = storageFailureByOwner[owner] ?: 0

    private fun noteStorageFailure(owner: String, error: Exception) {
        if (error is CancellationException || error is AccountChanged) throw error
        storageFailureByOwner.merge(owner, 1, Int::plus)
    }

    private fun removeCorrupt(owner: String, kind: String, ref: String) {
        try {
            vault.delete(owner, kind, ref)
        } catch (e: Exception) {
            noteStorageFailure(owner, e)
            throw AlertStorageException("corrupt queue cleanup failed", e)
        }
    }

    private fun lockFor(owner: String): Any = locks.computeIfAbsent(owner) { Any() }

    private fun ref(owner: String, id: String): String = fingerprint("alert", owner, id)

    private fun summaryRef(owner: String): String = fingerprint("alert-summary", owner)

    private fun discoveryRef(owner: String): String = fingerprint("alert-discovery", owner)

    private fun encodePending(entry: PendingAlert): String = JSONObject()
        .put("id", entry.id)
        .put("from", entry.from)
        .put("subject", entry.subject)
        .put("snippet", entry.snippet)
        .put("time", entry.time)
        .put("order", entry.order)
        .put("needsMetadata", entry.needsMetadata)
        .put("attempts", entry.attempts)
        .put("nextAttemptAt", entry.nextAttemptAt)
        .put("lastError", entry.lastError)
        .put("posted", entry.posted)
        .put("lastFailedAt", entry.lastFailedAt)
        .toString()

    private fun decodePending(raw: String): PendingAlert {
        val o = JSONObject(raw)
        val id = o.optString("id")
        if (id.isBlank()) throw JSONException("blank id")
        return PendingAlert(
            id = id,
            from = o.optString("from"),
            subject = o.optString("subject"),
            snippet = o.optString("snippet"),
            time = o.optLong("time", 0L),
            order = o.optLong("order", 0L),
            needsMetadata = o.optBoolean("needsMetadata", false),
            attempts = o.optInt("attempts", 0),
            nextAttemptAt = o.optLong("nextAttemptAt", 0L),
            lastError = o.optString("lastError", ""),
            posted = o.optBoolean("posted", false),
            lastFailedAt = o.optLong("lastFailedAt", 0L)
        )
    }

    // Only a bad tag/padding or truncated ciphertext can never become readable again.
    // A generic KeyStore/security outage (including key invalidation) is diagnostic and
    // must not wipe every queued alert.
    private fun isCorruptCiphertext(e: Throwable): Boolean {
        if (e is CancellationException || e is AccountChanged) return false
        var cur: Throwable? = e
        var depth = 0
        while (cur != null && depth < 8) {
            if (cur is AEADBadTagException || cur is BadPaddingException) return true
            if (cur.javaClass.name == "android.security.keystore.KeyPermanentlyInvalidatedException") return false
            if (cur is IllegalArgumentException) return true
            cur = cur.cause
            depth += 1
        }
        return false
    }

    private fun pendingLocked(owner: String): List<PendingAlert> {
        var corrupt = 0
        val out = ArrayList<PendingAlert>()
        val refs = try {
            vault.refs(owner, KIND_PENDING)
        } catch (e: Exception) {
            noteStorageFailure(owner, e)
            throw AlertStorageException("queue refs unavailable", e)
        }
        for (r in refs) {
            val raw = try {
                vault.read(owner, KIND_PENDING, r)
            } catch (e: Exception) {
                if (isCorruptCiphertext(e)) {
                    corrupt += 1
                    removeCorrupt(owner, KIND_PENDING, r)
                    continue
                }
                noteStorageFailure(owner, e)
                throw AlertStorageException("queue read unavailable", e)
            }
            if (raw == null) continue
            val entry = try {
                decodePending(raw)
            } catch (e: JSONException) {
                corrupt += 1
                removeCorrupt(owner, KIND_PENDING, r)
                continue
            }
            out.add(entry)
        }
        if (corrupt > 0) corruptByOwner.merge(owner, corrupt, Int::plus)
        return out
    }

    fun pending(owner: String): List<PendingAlert> = synchronized(lockFor(owner)) {
        pendingLocked(owner)
    }

    fun putPending(owner: String, entry: PendingAlert): Boolean {
        if (entry.id.isBlank()) return false
        return synchronized(lockFor(owner)) {
            try {
                vault.write(owner, KIND_PENDING, ref(owner, entry.id), encodePending(entry))
                true
            } catch (e: Exception) {
                noteStorageFailure(owner, e)
                false
            }
        }
    }

    fun removePending(owner: String, id: String): Boolean {
        if (id.isBlank()) return false
        return synchronized(lockFor(owner)) {
            try {
                vault.delete(owner, KIND_PENDING, ref(owner, id))
                true
            } catch (e: Exception) {
                noteStorageFailure(owner, e)
                false
            }
        }
    }

    fun pendingCount(owner: String): Int = synchronized(lockFor(owner)) {
        pendingLocked(owner).size
    }

    private fun isNotifiedLocked(owner: String, id: String): Boolean {
        if (id.isBlank()) return false
        return try {
            vault.read(owner, KIND_NOTIFIED, ref(owner, id)) != null
        } catch (e: Exception) {
            if (isCorruptCiphertext(e)) {
                removeCorrupt(owner, KIND_NOTIFIED, ref(owner, id))
                false
            } else {
                noteStorageFailure(owner, e)
                throw AlertStorageException("notified read unavailable", e)
            }
        }
    }

    fun isNotified(owner: String, id: String): Boolean = synchronized(lockFor(owner)) {
        isNotifiedLocked(owner, id)
    }

    private fun writeNotifiedLocked(
        owner: String,
        id: String,
        suppressed: Boolean,
        failure: String? = null,
        attempts: Int = 0
    ) {
        val value = JSONObject()
            .put("time", System.currentTimeMillis())
            .put("suppressed", suppressed)
        if (!failure.isNullOrBlank()) {
            value.put("failure", sanitizeAlertFailureKind(failure))
            value.put("attempts", attempts.coerceAtLeast(0))
        }
        vault.write(owner, KIND_NOTIFIED, ref(owner, id), value.toString())
    }

    private fun trimNotifiedLocked(owner: String) {
        // refs() is ordered by LocalVault.updated DESC; trim the oldest overflow entries.
        val refs = vault.refs(owner, KIND_NOTIFIED)
        if (refs.size > MAX_NOTIFIED_ALERTS) {
            for (old in refs.drop(MAX_NOTIFIED_ALERTS)) {
                vault.delete(owner, KIND_NOTIFIED, old)
            }
        }
    }

    fun markNotified(owner: String, id: String, suppressed: Boolean): Boolean {
        if (id.isBlank()) return false
        return synchronized(lockFor(owner)) {
            try {
                vault.atomic {
                    writeNotifiedLocked(owner, id, suppressed)
                    trimNotifiedLocked(owner)
                }
                true
            } catch (e: Exception) {
                noteStorageFailure(owner, e)
                false
            }
        }
    }

    // Terminal transitions write the notified/failure record and remove the pending
    // entry in one transaction so a crash cannot leave only half of the transition.
    fun markNotifiedAndRemovePending(
        owner: String,
        id: String,
        suppressed: Boolean,
        failure: String? = null,
        attempts: Int = 0
    ): Boolean {
        if (id.isBlank()) return false
        return synchronized(lockFor(owner)) {
            try {
                vault.atomic {
                    writeNotifiedLocked(owner, id, suppressed, failure, attempts)
                    vault.delete(owner, KIND_PENDING, ref(owner, id))
                    trimNotifiedLocked(owner)
                }
                true
            } catch (e: Exception) {
                noteStorageFailure(owner, e)
                false
            }
        }
    }

    private fun readSummaryLocked(owner: String): AlertSummary {
        return try {
            val raw = vault.read(owner, KIND_SUMMARY, summaryRef(owner)) ?: return AlertSummary()
            val o = JSONObject(raw)
            AlertSummary(
                count = o.getInt("count").coerceAtLeast(0),
                latestTime = o.optLong("latestTime", 0L),
                posted = o.optBoolean("posted", false),
                attempts = o.optInt("attempts", 0),
                nextAttemptAt = o.optLong("nextAttemptAt", 0L)
            )
        } catch (e: Exception) {
            if (e is JSONException || isCorruptCiphertext(e)) {
                removeCorrupt(owner, KIND_SUMMARY, summaryRef(owner))
                corruptByOwner.merge(owner, 1, Int::plus)
                return AlertSummary()
            }
            noteStorageFailure(owner, e)
            throw AlertStorageException("summary read unavailable", e)
        }
    }

    fun summary(owner: String): AlertSummary = synchronized(lockFor(owner)) { readSummaryLocked(owner) }

    fun summaryCount(owner: String): Int = summary(owner).count

    private fun saveSummaryLocked(owner: String, summary: AlertSummary) {
        val value = JSONObject()
            .put("count", summary.count)
            .put("latestTime", summary.latestTime)
            .put("posted", summary.posted)
            .put("attempts", summary.attempts)
            .put("nextAttemptAt", summary.nextAttemptAt)
            .toString()
        vault.write(owner, KIND_SUMMARY, summaryRef(owner), value)
    }

    fun putSummary(owner: String, summary: AlertSummary): Boolean = synchronized(lockFor(owner)) {
        try {
            saveSummaryLocked(owner, summary)
            true
        } catch (e: Exception) {
            noteStorageFailure(owner, e)
            false
        }
    }

    private fun writeSummaryLocked(owner: String, n: Int, latestTime: Long) {
        saveSummaryLocked(owner, readSummaryLocked(owner).adding(n, latestTime))
    }

    fun addSummary(owner: String, n: Int, latestTime: Long): Boolean = synchronized(lockFor(owner)) {
        if (n <= 0) return@synchronized true
        try {
            vault.atomic { writeSummaryLocked(owner, n, latestTime) }
            true
        } catch (e: Exception) {
            noteStorageFailure(owner, e)
            false
        }
    }

    fun clearSummary(owner: String): Boolean = synchronized(lockFor(owner)) {
        try {
            vault.delete(owner, KIND_SUMMARY, summaryRef(owner))
            true
        } catch (e: Exception) {
            noteStorageFailure(owner, e)
            false
        }
    }

    private fun readDiscoveryLocked(owner: String): Pair<String, Set<String>>? {
        val raw = try {
            vault.read(owner, KIND_DISCOVERY, discoveryRef(owner))
        } catch (e: Exception) {
            if (isCorruptCiphertext(e)) {
                removeCorrupt(owner, KIND_DISCOVERY, discoveryRef(owner))
                return null
            }
            noteStorageFailure(owner, e)
            throw AlertStorageException("discovery receipt unavailable", e)
        } ?: return null
        val o = try { JSONObject(raw) } catch (e: JSONException) { return null }
        val key = o.optString("startCursorKey", "")
        val ids = HashSet<String>()
        val arr = o.optJSONArray("handledIds")
        if (arr != null) {
            for (i in 0 until arr.length()) {
                val id = arr.optString(i)
                if (id.isNotBlank()) ids.add(id)
            }
        }
        return key to ids
    }

    private fun writeDiscoveryLocked(owner: String, key: String, handled: Set<String>) {
        val arr = JSONArray()
        for (id in handled) arr.put(id)
        val value = JSONObject()
            .put("startCursorKey", key)
            .put("handledIds", arr)
            .toString()
        vault.write(owner, KIND_DISCOVERY, discoveryRef(owner), value)
    }

    fun enqueue(
        owner: String,
        alerts: List<PendingAlert>,
        isNotified: (String) -> Boolean
    ): EnqueueResult = synchronized(lockFor(owner)) {
        enqueueLocked(owner, alerts, isNotified, discoveryKey = "")
    }

    fun enqueuePlanned(
        owner: String,
        candidates: List<PendingAlert>,
        discoveryKey: String
    ): EnqueueResult = synchronized(lockFor(owner)) {
        enqueueLocked(owner, candidates, { id -> isNotifiedLocked(owner, id) }, discoveryKey)
    }

    private fun enqueueLocked(
        owner: String,
        alerts: List<PendingAlert>,
        isNotified: (String) -> Boolean,
        discoveryKey: String
    ): EnqueueResult {
        val existing = pendingLocked(owner)
        val existingIds = HashSet<String>()
        for (entry in existing) existingIds.add(entry.id)
        val receipt = if (discoveryKey.isNotBlank()) readDiscoveryLocked(owner) else null
        val handled = if (receipt != null && receipt.first == discoveryKey) receipt.second else emptySet()
        val fresh = ArrayList<PendingAlert>()
        val seen = HashSet(existingIds)
        for (alert in alerts) {
            if (alert.id.isBlank()) continue
            if (!seen.add(alert.id)) continue
            if (alert.id in handled) continue
            if (isNotified(alert.id)) continue
            fresh.add(alert)
        }
        if (fresh.isEmpty()) return EnqueueResult(false, 0, false, 0)
        val plan = planAlerts(fresh, existing.size)
        val latest = fresh.maxOfOrNull { it.time } ?: 0L
        return try {
            vault.atomic {
                for (entry in plan.individual) {
                    vault.write(owner, KIND_PENDING, ref(owner, entry.id), encodePending(entry))
                }
                if (plan.summarized > 0) writeSummaryLocked(owner, plan.summarized, latest)
                if (discoveryKey.isNotBlank()) {
                    val merged = LinkedHashSet<String>()
                    if (receipt != null && receipt.first == discoveryKey) merged.addAll(receipt.second)
                    for (entry in fresh) merged.add(entry.id)
                    writeDiscoveryLocked(owner, discoveryKey, merged)
                }
            }
            EnqueueResult(false, plan.individual.size, false, plan.summarized)
        } catch (e: Exception) {
            noteStorageFailure(owner, e)
            EnqueueResult(false, 0, true, 0)
        }
    }
}
