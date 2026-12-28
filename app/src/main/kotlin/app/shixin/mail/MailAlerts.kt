package app.shixin.mail

import org.json.JSONObject
import javax.mail.internet.MimeUtility

// Pure alert/sync mode logic shared by the offline checks and the Android watcher/job.
internal enum class SyncMode(val key: String, val label: String, val intervalMinutes: Int) {
    MANUAL("manual", "手动", 0),
    REALTIME("realtime", "实时", 0),
    MIN15("15m", "每隔 15 分钟", 15),
    HOUR1("1h", "每隔 1 小时", 60),
    HOUR4("4h", "每隔 4 小时", 240),
    HOUR12("12h", "每隔 12 小时", 720);

    companion object {
        fun of(key: String?): SyncMode = entries.firstOrNull { it.key == key } ?: MANUAL
    }
}

// JobScheduler period for an account; realtime accounts keep a 15 minute fallback job.
internal fun SyncMode.periodMillis(): Long = when (this) {
    SyncMode.MANUAL -> 0L
    SyncMode.REALTIME -> 15 * 60 * 1000L
    else -> intervalMinutes.coerceAtLeast(15) * 60 * 1000L
}

internal data class AlertMail(
    val from: String,
    val subject: String,
    val snippet: String,
    val time: Long = 0L,
    val id: String = ""
)

internal fun alertSender(raw: String?): String {
    val value = raw?.trim().orEmpty()
    return senderLabel(value.ifBlank { "未知发件人" }).ifBlank { "未知发件人" }
}

internal fun alertSubject(raw: String?): String =
    oneLine(raw.orEmpty()).ifBlank { "无主题" }.take(160)

internal fun alertSnippet(raw: String?, max: Int = 140): String =
    oneLine(raw.orEmpty()).take(max)

internal fun alertMailWithBody(
    from: String?,
    subject: String?,
    plain: String?,
    html: String?,
    id: String = ""
): AlertMail {
    val subj = alertSubject(subject)
    val snippet = alertSnippet(inboxSnippet(plain.orEmpty(), subj, html))
    return AlertMail(alertSender(from), subj, snippet, id = id)
}

internal fun alertMailFromSnippet(
    from: String?,
    subject: String?,
    snippet: String?,
    id: String = ""
): AlertMail = AlertMail(alertSender(from), alertSubject(subject), alertSnippet(snippet), id = id)

// IMAP: marker is the highest UID already accounted for; uidNext is the server's next UID.
internal data class ImapScan(val notify: Boolean, val marker: Long, val startUid: Long, val endUid: Long)

internal const val MAX_ALERTS_PER_SCAN = 10
internal const val MAX_PENDING_ALERTS = 200
internal const val MAX_NOTIFIED_ALERTS = 1000
internal const val MAX_ALERT_ATTEMPTS = 6
internal const val ALERT_BULK_THRESHOLD = 20

internal fun imapScan(prevValidity: Long, prevMarker: Long, validity: Long, uidNext: Long): ImapScan {
    val last = (uidNext - 1).coerceAtLeast(0L)
    if (validity <= 0L) return ImapScan(false, prevMarker, 0L, 0L)
    // An initialized mailbox is identified by its saved UIDVALIDITY. An empty mailbox
    // legitimately has marker=0; using marker<=0 as "first scan" would skip UID=1 forever.
    if (prevValidity != validity) return ImapScan(false, last, 0L, 0L)
    val marker = prevMarker.coerceAtLeast(0L)
    val start = marker + 1
    if (start > last) return ImapScan(false, marker, 0L, 0L)
    return ImapScan(true, last, start, last)
}

// A UIDNEXT gap alone is not evidence of new mail. When muted, only a valid UID
// is needed for cache sync; never pass messages to the notification fetch path.
internal data class ImapArrivals<T>(val hasNewMail: Boolean, val forAlerts: List<Pair<T, Long>>)

internal inline fun <T> imapArrivals(messages: List<T>, notifyNewMail: Boolean, uidOf: (T) -> Long): ImapArrivals<T> {
    if (!notifyNewMail) return ImapArrivals(messages.any { uidOf(it) > 0L }, emptyList())
    val withUid = messages.mapNotNull { msg ->
        val uid = uidOf(msg)
        if (uid <= 0L) null else msg to uid
    }.sortedBy { it.second }
    return ImapArrivals(withUid.isNotEmpty(), withUid)
}

internal data class PendingAlert(
    val id: String,
    val from: String,
    val subject: String,
    val snippet: String,
    val time: Long,
    val order: Long,
    val needsMetadata: Boolean = false,
    val attempts: Int = 0,
    val nextAttemptAt: Long = 0L,
    val lastError: String = "",
    val posted: Boolean = false,
    val lastFailedAt: Long = 0L
)

internal enum class AlertFailure { TRANSIENT, NOT_FOUND, AUTH, PERMANENT }

internal fun sanitizeAlertFailureKind(kind: String): String {
    val normalized = kind.trim().uppercase()
    return if (normalized in setOf(
            AlertFailure.TRANSIENT.name,
            AlertFailure.NOT_FOUND.name,
            AlertFailure.AUTH.name,
            AlertFailure.PERMANENT.name,
            "STORAGE",
            "CORRUPT_QUEUE"
        )) normalized else "OTHER"
}

internal fun alertRetryDelayMs(attempts: Int): Long {
    val n = attempts.coerceAtLeast(1).coerceAtMost(16)
    val delay = 60_000L shl (n - 1)
    return if (delay <= 0L) 3_600_000L else delay.coerceAtMost(3_600_000L)
}

internal fun alertRetryDecision(entry: PendingAlert, failure: AlertFailure, now: Long): PendingAlert? =
    when (failure) {
        AlertFailure.NOT_FOUND, AlertFailure.PERMANENT -> null
        AlertFailure.TRANSIENT, AlertFailure.AUTH -> {
            val next = entry.attempts + 1
            if (next >= MAX_ALERT_ATTEMPTS) null
            else entry.copy(
                attempts = next,
                nextAttemptAt = now + alertRetryDelayMs(next),
                lastError = failure.name,
                lastFailedAt = now
            )
        }
    }

internal fun dueAlerts(
    entries: List<PendingAlert>,
    now: Long,
    max: Int = MAX_ALERTS_PER_SCAN
): List<PendingAlert> = entries
    .filter { it.nextAttemptAt <= now }
    .sortedWith(compareBy<PendingAlert> { it.order }.thenBy { it.id })
    .take(max.coerceAtLeast(0))

internal data class AlertPlan(val individual: List<PendingAlert>, val summarized: Int)

internal fun planAlerts(
    candidates: List<PendingAlert>,
    queueSize: Int,
    bulkThreshold: Int = ALERT_BULK_THRESHOLD,
    individualMax: Int = MAX_ALERTS_PER_SCAN,
    queueMax: Int = MAX_PENDING_ALERTS
): AlertPlan {
    if (candidates.isEmpty()) return AlertPlan(emptyList(), 0)
    val sorted = candidates.sortedWith(compareBy<PendingAlert> { it.order }.thenBy { it.id })
    val chosen = if (candidates.size > bulkThreshold) {
        sorted.takeLast(individualMax.coerceAtLeast(0))
    } else {
        sorted
    }
    val room = (queueMax - queueSize).coerceAtLeast(0)
    val individual = if (chosen.size <= room) chosen else chosen.takeLast(room)
    return AlertPlan(individual, candidates.size - individual.size)
}

internal fun summaryText(count: Int): String = "另有 $count 封新邮件"

internal fun pendingAlertFromMail(mail: AlertMail, order: Long, needsMetadata: Boolean = false): PendingAlert =
    PendingAlert(mail.id, mail.from, mail.subject, mail.snippet, mail.time, order, needsMetadata, 0)

internal fun nextPendingAlerts(entries: List<PendingAlert>, max: Int = MAX_ALERTS_PER_SCAN): List<PendingAlert> =
    entries.sortedWith(compareBy<PendingAlert> { it.order }.thenBy { it.id }).take(max.coerceAtLeast(0))

internal fun requeueOrder(entries: List<PendingAlert>): Long =
    (entries.maxOfOrNull { it.order } ?: 0L) + 1L

internal fun gmailAlertKey(gmailId: String): String = "g:$gmailId"

internal fun imapAlertKey(validity: Long, uid: Long): String = "i:$validity:$uid"

internal fun notificationIdentity(owner: String, mailKey: String): String = "$owner:$mailKey"

internal fun gmailHistoryUnchanged(previous: String, current: String): Boolean =
    current.isNotBlank() && current == previous

internal fun gmailNewMessageIds(history: JSONObject): List<String> {
    val entries = history.optJSONArray("history") ?: return emptyList()
    val ids = LinkedHashSet<String>()
    for (i in 0 until entries.length()) {
        val added = entries.optJSONObject(i)?.optJSONArray("messagesAdded") ?: continue
        for (j in 0 until added.length()) {
            val msg = added.optJSONObject(j)?.optJSONObject("message") ?: continue
            val id = msg.optString("id")
            if (id.isNotBlank()) ids.add(id)
        }
    }
    return ids.toList()
}

internal fun gmailAlertLabels(labels: Set<String>): Boolean =
    "INBOX" in labels && "TRASH" !in labels && "SPAM" !in labels &&
        "SENT" !in labels && "DRAFT" !in labels

private fun alertHeader(value: String): String =
    runCatching { MimeUtility.decodeText(value) }.getOrDefault(value).trim()

internal fun gmailAlertMail(msg: JSONObject): AlertMail? {
    val labelArray = msg.optJSONArray("labelIds") ?: return null
    val labels = (0 until labelArray.length()).map { labelArray.optString(it) }.toSet()
    if (!gmailAlertLabels(labels)) return null
    val headers = msg.optJSONObject("payload")?.optJSONArray("headers")
    val h = if (headers == null) emptyMap() else (0 until headers.length())
        .map { headers.getJSONObject(it) }
        .associate { it.optString("name").lowercase() to it.optString("value") }
    return AlertMail(
        from = alertSender(alertHeader(h["from"].orEmpty())),
        subject = alertSubject(alertHeader(h["subject"].orEmpty())),
        snippet = alertSnippet(msg.optString("snippet")),
        time = msg.optLong("internalDate", 0L),
        id = msg.optString("id")
    )
}
