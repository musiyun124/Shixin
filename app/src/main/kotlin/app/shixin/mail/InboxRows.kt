package app.shixin.mail

import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

// Prepared on the cache-loading worker. Lazy items may be disposed and reused many
// times during a fling; they should never parse headers or clean preview text.
internal class InboxRow(val mail: Letter, stamp: String) {
    val contactKey: String = contactFrom(mail.from)?.key.orEmpty()
    val subject = oneLine(mail.title).ifBlank { "（无主题）" }
    val sender = senderLabel(mail.from)
    val snippet = mail.body?.let { inboxSnippet(it, subject, mail.html) }.orEmpty()
    val date = stamp.take(5)
    val time = stamp.takeLast(5)
}

internal class InboxSnapshot(val accounts: List<Account>) {
    private val all = if (accounts.isEmpty()) emptyList<InboxRow>() else {
        // Formatter is confined to this load, never shared across jobs.
        val format = SimpleDateFormat("MM-dd HH:mm", Locale.CHINA)
        accounts.flatMap { it.messages }.sortedByDescending { it.time }.map { mail ->
            InboxRow(mail, if (mail.time == 0L) "" else format.format(Date(mail.time)))
        }
    }

    fun rowsFor(slot: Int): List<InboxRow> = if (slot < 0) all else all.filter { it.mail.slot == slot }
}

// One visible list entry: a single mail when aggregation is off, or a subject thread.
// Threads may span several mailboxes, so `mails` carries every member's own slot.
internal class InboxThread(val key: String, val rows: List<InboxRow>) {
    val latest: InboxRow = rows.first()
    val mails: List<Letter> = rows.map { it.mail }
    val count: Int = rows.size
    val isThread: Boolean get() = count > 1
    val unread: Boolean = mails.any { it.unread }
    val starred: Boolean = mails.any { it.star }
    val allStarred: Boolean = mails.all { it.star }
}

// Reply/forward prefixes in the common western and Chinese forms, case-insensitive.
private val subjectPrefix = Regex(
    "^\\s*(?:(?:re|fwd|fw)|(?:回复|回覆|答复|答覆|转发|轉發|转寄|轉寄))\\s*[:：]\\s*",
    RegexOption.IGNORE_CASE
)

private fun stripSubjectPrefix(title: String): String {
    var text = oneLine(title)
    while (true) {
        val match = subjectPrefix.find(text) ?: break
        text = text.substring(match.range.last + 1).trimStart()
    }
    return text
}

// Same stripping as subjectKey but keeps the original casing for display titles.
internal fun subjectDisplay(title: String): String = stripSubjectPrefix(title)

internal fun subjectKey(title: String): String = stripSubjectPrefix(title).lowercase()

// Members of the thread a thread page was opened for; the key is a normalized subject.
internal fun threadRowsFor(rows: List<InboxRow>, key: String): List<InboxRow> =
    if (key.isEmpty()) emptyList() else rows.filter { subjectKey(it.mail.title) == key }

// Local VIP filter: match the sender's validated lowercase key against every saved
// alias before subject threads are built, so non-VIP thread members never leak in.
internal fun vipRows(rows: List<InboxRow>, book: ContactBook): List<InboxRow> =
    rows.filter { row -> row.contactKey.isNotEmpty() && book.byEmail[row.contactKey]?.vip == true }

internal fun inboxDay(time: Long, today: Long, yesterday: Long): String = when {
    time >= today -> "今天"
    time >= yesterday -> "昨天"
    else -> "更早"
}

// Day boundaries are calculated once per filter change, not once per letter.
private fun dayBounds(now: Long): Pair<Long, Long> {
    val calendar = Calendar.getInstance().apply {
        timeInMillis = now
        set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0)
        set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
    }
    val today = calendar.timeInMillis
    calendar.add(Calendar.DAY_OF_MONTH, -1)
    return today to calendar.timeInMillis
}

private fun keepRow(x: Letter, filter: Int, query: String): Boolean {
    if ((filter == 1 && !x.unread) || (filter == 2 && !x.star)) return false
    if (query.isEmpty()) return true
    return x.title.contains(query, true) || x.from.contains(query, true) ||
        x.body?.contains(query, true) == true
}

internal fun inboxGroups(rows: List<InboxRow>, filter: Int, search: String,
                         now: Long = System.currentTimeMillis()): Map<String, List<InboxRow>> {
    val (today, yesterday) = dayBounds(now)
    val query = search.trim()
    val groups = linkedMapOf<String, MutableList<InboxRow>>()
    for (row in rows) {
        if (!keepRow(row.mail, filter, query)) continue
        groups.getOrPut(inboxDay(row.mail.time, today, yesterday)) { mutableListOf() }.add(row)
    }
    return groups
}

// Rows arrive time-descending. When aggregation is on, same-subject mails across
// mailboxes share one thread; mails with no subject stay on their own. A thread is
// filed under the day of its newest mail and keeps its members time-descending.
internal fun inboxThreadGroups(rows: List<InboxRow>, filter: Int, search: String,
                               now: Long = System.currentTimeMillis(),
                               aggregate: Boolean = false,
                               checkActive: () -> Unit = {}): Map<String, List<InboxThread>> {
    val (today, yesterday) = dayBounds(now)
    val query = search.trim()
    val kept = rows.filter { checkActive(); keepRow(it.mail, filter, query) }
    val threads = if (!aggregate) kept.map { InboxThread("m:${it.mail.identity}", listOf(it)) } else {
        val buckets = linkedMapOf<String, MutableList<InboxRow>>()
        for (row in kept) {
            val subject = subjectKey(row.mail.title)
            val key = if (subject.isEmpty()) "m:${row.mail.identity}" else "t:$subject"
            buckets.getOrPut(key) { mutableListOf() }.add(row)
        }
        buckets.map { (key, members) -> InboxThread(key, members) }
    }
    val groups = linkedMapOf<String, MutableList<InboxThread>>()
    for (thread in threads) {
        val day = inboxDay(thread.latest.mail.time, today, yesterday)
        groups.getOrPut(day) { mutableListOf() }.add(thread)
    }
    return groups
}

internal fun selectedThreadMail(groups: Map<String, List<InboxThread>>, ids: Set<Long>): List<Letter> =
    if (ids.isEmpty()) emptyList() else groups.values.asSequence().flatten()
        .flatMap { it.mails.asSequence() }.filter { it.identity in ids }
        .distinctBy { it.identity }.toList()

// Optimistic inbox state: apply the local change right away and let the server sync
// follow in the background. Rollback restores the persisted letter through withUpdated.
// Apply only read/star flags to a freshly loaded cached row, keeping body, HTML and headers.
internal fun Letter.withFlagsFrom(flags: Letter): Letter = copy(unread = flags.unread, star = flags.star)

internal fun InboxSnapshot.withUpdated(mail: Letter): InboxSnapshot =
    InboxSnapshot(accounts.map { acc ->
        if (acc.slot != mail.slot) acc else {
            val slotMail = mail.copy(slot = acc.slot)
            val exists = acc.messages.any { it.uid == mail.uid }
            val messages = if (exists) acc.messages.map { if (it.uid == mail.uid) slotMail else it }
                           else acc.messages + slotMail
            acc.copy(messages = messages)
        }
    })

internal fun InboxSnapshot.optimisticBatch(mails: List<Letter>, action: BatchAction): InboxSnapshot {
    if (mails.isEmpty()) return this
    val targets = mails.groupBy { it.slot }.mapValues { (_, list) -> list.mapTo(hashSetOf()) { it.uid } }
    return InboxSnapshot(accounts.map { acc ->
        val ids = targets[acc.slot] ?: return@map acc
        val messages = acc.messages.mapNotNull { if (it.uid in ids) it.afterBatch(action) else it }
        acc.copy(messages = messages)
    })
}
