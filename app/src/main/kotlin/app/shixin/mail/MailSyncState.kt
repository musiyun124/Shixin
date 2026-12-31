package app.shixin.mail

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject

// Non-sensitive background sync state. Reasons must already be sanitized via syncErrorLabel.
internal data class MailSyncStatus(
    val syncMode: String = "manual",
    val syncing: Boolean = false,
    val watching: Boolean = false,
    val watchHeartbeatAt: Long = 0,
    val lastSyncAt: Long = 0,
    val lastSuccessAt: Long = 0,
    val lastFailureAt: Long = 0,
    val lastFailureReason: String = "",
    val lastNewMailAt: Long = 0,
    val pendingCount: Int = 0,
    val lastNetworkRecoveryAt: Long = 0,
    val cachePending: Boolean = false,
    val failedAlertCount: Int = 0,
    val lastAlertFailureAt: Long = 0,
    val lastAlertFailureReason: String = "",
    val lastAlertFailureAttempts: Int = 0,
    val lastImapReceiveAt: Long = 0L,
    val lastGmailDiscoveryAt: Long = 0L
)

internal class MailSyncStatusStore private constructor(ctx: Context) {
    companion object {
        private const val PREFS = "mail-sync-status"
        private const val PREFIX = "s:"
        private var instance: MailSyncStatusStore? = null
        @Synchronized
        fun get(ctx: Context): MailSyncStatusStore =
            instance ?: MailSyncStatusStore(ctx.applicationContext).also { instance = it }
    }

    private val prefs = ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private val lock = Any()
    private val _states = MutableStateFlow(loadAll())
    val states: StateFlow<Map<String, MailSyncStatus>> = _states.asStateFlow()

    private fun encode(s: MailSyncStatus): String = JSONObject()
        .put("syncMode", s.syncMode)
        .put("syncing", s.syncing)
        .put("watching", s.watching)
        .put("watchHeartbeatAt", s.watchHeartbeatAt)
        .put("lastSyncAt", s.lastSyncAt)
        .put("lastSuccessAt", s.lastSuccessAt)
        .put("lastFailureAt", s.lastFailureAt)
        .put("lastFailureReason", s.lastFailureReason)
        .put("lastNewMailAt", s.lastNewMailAt)
        .put("pendingCount", s.pendingCount)
        .put("lastNetworkRecoveryAt", s.lastNetworkRecoveryAt)
        .put("cachePending", s.cachePending)
        .put("failedAlertCount", s.failedAlertCount)
        .put("lastAlertFailureAt", s.lastAlertFailureAt)
        .put("lastAlertFailureReason", s.lastAlertFailureReason)
        .put("lastAlertFailureAttempts", s.lastAlertFailureAttempts)
        .put("lastImapReceiveAt", s.lastImapReceiveAt)
        .put("lastGmailDiscoveryAt", s.lastGmailDiscoveryAt)
        .toString()

    private fun decode(raw: String): MailSyncStatus? = runCatching {
        val o = JSONObject(raw)
        MailSyncStatus(
            syncMode = o.optString("syncMode", "manual"),
            syncing = o.optBoolean("syncing", false),
            watching = o.optBoolean("watching", false),
            watchHeartbeatAt = o.optLong("watchHeartbeatAt", 0L),
            lastSyncAt = o.optLong("lastSyncAt", 0L),
            lastSuccessAt = o.optLong("lastSuccessAt", 0L),
            lastFailureAt = o.optLong("lastFailureAt", 0L),
            lastFailureReason = o.optString("lastFailureReason", ""),
            lastNewMailAt = o.optLong("lastNewMailAt", 0L),
            pendingCount = o.optInt("pendingCount", 0),
            lastNetworkRecoveryAt = o.optLong("lastNetworkRecoveryAt", 0L),
            cachePending = o.optBoolean("cachePending", false),
            failedAlertCount = o.optInt("failedAlertCount", 0),
            lastAlertFailureAt = o.optLong("lastAlertFailureAt", 0L),
            lastAlertFailureReason = o.optString("lastAlertFailureReason", ""),
            lastAlertFailureAttempts = o.optInt("lastAlertFailureAttempts", 0),
            lastImapReceiveAt = o.optLong("lastImapReceiveAt", 0L),
            lastGmailDiscoveryAt = o.optLong("lastGmailDiscoveryAt", 0L)
        )
    }.getOrNull()

    private fun loadAll(): Map<String, MailSyncStatus> {
        val out = HashMap<String, MailSyncStatus>()
        val all = runCatching { prefs.all }.getOrNull().orEmpty()
        for ((key, value) in all) {
            if (!key.startsWith(PREFIX)) continue
            val raw = value as? String ?: continue
            val status = decode(raw) ?: continue
            out[key.removePrefix(PREFIX)] = status
        }
        return out
    }

    private fun update(
        owner: String,
        durable: Boolean = false,
        transform: (MailSyncStatus) -> MailSyncStatus
    ): MailSyncStatus =
        synchronized(lock) {
            val current = _states.value[owner] ?: MailSyncStatus()
            val next = transform(current)
            if (!durable && next == current) return current
            val editor = prefs.edit().putString(PREFIX + owner, encode(next))
            if (durable) {
                // A durable state change must be on disk before the caller advances a cursor.
                if (!editor.commit()) throw IllegalStateException("sync state commit failed")
            } else {
                editor.apply()
            }
            if (next != current) _states.value = _states.value + (owner to next)
            next
        }

    fun status(owner: String): MailSyncStatus = _states.value[owner] ?: MailSyncStatus()

    fun beginSync(owner: String, syncMode: String, background: Boolean = false): MailSyncStatus = update(owner) {
        it.copy(syncMode = syncMode, syncing = !background, lastSyncAt = System.currentTimeMillis())
    }

    fun endSync(owner: String): MailSyncStatus = update(owner) { it.copy(syncing = false) }

    fun markSuccess(owner: String): MailSyncStatus = update(owner) {
        it.copy(syncing = false, lastSuccessAt = System.currentTimeMillis(), lastFailureReason = "")
    }

    fun markFailure(owner: String, reason: String): MailSyncStatus = update(owner) {
        it.copy(syncing = false, lastFailureAt = System.currentTimeMillis(), lastFailureReason = reason)
    }

    fun markNewMail(
        owner: String,
        discovered: Boolean,
        pendingCount: Int? = null,
        gmailDiscoveryAt: Long? = null
    ): MailSyncStatus = update(owner) {
        it.copy(
            lastGmailDiscoveryAt = gmailDiscoveryAt ?: it.lastGmailDiscoveryAt,
            lastNewMailAt = if (discovered) System.currentTimeMillis() else it.lastNewMailAt,
            pendingCount = pendingCount ?: it.pendingCount
        )
    }

    fun setPendingCount(owner: String, n: Int): MailSyncStatus = update(owner) {
        it.copy(pendingCount = n.coerceAtLeast(0))
    }

    fun setCachePending(owner: String, pending: Boolean, imapReceived: Boolean = false): MailSyncStatus =
        update(owner, durable = true) {
            it.copy(
                cachePending = pending,
                lastImapReceiveAt = if (imapReceived) System.currentTimeMillis() else it.lastImapReceiveAt
            )
        }

    fun recordAlertFailure(owner: String, kind: String, attempts: Int = 1): MailSyncStatus = update(owner) {
        it.copy(
            failedAlertCount = it.failedAlertCount + 1,
            lastAlertFailureAt = System.currentTimeMillis(),
            lastAlertFailureReason = sanitizeAlertFailureKind(kind),
            lastAlertFailureAttempts = attempts.coerceAtLeast(0)
        )
    }

    fun setSyncMode(owner: String, syncMode: String): MailSyncStatus = update(owner) {
        it.copy(syncMode = SyncMode.of(syncMode).key)
    }

    fun clear(owner: String) {
        synchronized(lock) {
            if (!prefs.edit().remove(PREFIX + owner).commit()) {
                throw IllegalStateException("sync state clear failed")
            }
            val current = _states.value
            if (current.containsKey(owner)) _states.value = current - owner
        }
    }

    fun setWatching(owner: String, watching: Boolean): MailSyncStatus = update(owner) {
        it.copy(watching = watching)
    }

    fun touchWatch(owner: String): MailSyncStatus = update(owner) {
        it.copy(watching = true, watchHeartbeatAt = System.currentTimeMillis())
    }

    fun markNetworkRecovery(owner: String): MailSyncStatus = update(owner) {
        it.copy(lastNetworkRecoveryAt = System.currentTimeMillis())
    }

    fun isWatchHealthy(owner: String, now: Long, windowMs: Long = 300_000L): Boolean {
        val s = status(owner)
        return s.watching && (now - s.watchHeartbeatAt) in 0L..windowMs
    }
}

internal fun watchingFresh(status: MailSyncStatus, now: Long, windowMs: Long = 600_000L): Boolean =
    status.watching && (now - status.watchHeartbeatAt) in 0L..windowMs
