package app.shixin.mail

import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

// Prepared on the cache-loading worker. Lazy items may be disposed and reused many
// times during a fling; they should never parse headers or clean preview text.
internal class InboxRow @JvmOverloads constructor(val mail: Letter, stamp: String, reuse: InboxRow? = null) {
    val contactKey: String = reuse?.contactKey ?: contactFrom(mail.from)?.key.orEmpty()
    val subject: String = reuse?.subject ?: oneLine(mail.title).ifBlank { "（无主题）" }
    val sender: String = reuse?.sender ?: senderLabel(mail.from)
    val snippet: String = reuse?.snippet ?: mail.body?.let { inboxSnippet(it, subject, mail.html) } ?: mail.preview.orEmpty()
    val date: String = reuse?.date ?: stamp.take(5)
    val time: String = reuse?.time ?: stamp.takeLast(5)
}

internal fun Letter.sameSource(other: Letter): Boolean = slot == other.slot && uid == other.uid &&
    messageId == other.messageId && time == other.time && from == other.from && title == other.title

internal fun Letter.sameContent(other: Letter): Boolean =
    sameSource(other) && body == other.body && html == other.html && preview == other.preview

// An absent row is a deletion only if its UID was explicitly requested.
internal fun mergeMailRows(previous: List<Letter>, requested: Set<Long>, found: Map<Long, Letter>): List<Letter> {
    if (requested.isEmpty()) return previous
    val remaining = requested.toMutableSet()
    val result = previous.mapNotNullTo(ArrayList<Letter>(previous.size)) { mail ->
        if (!remaining.remove(mail.uid)) mail else found[mail.uid]?.let { if (mail == it) mail else it }
    }
    if (remaining.isNotEmpty()) {
        remaining.mapNotNullTo(result) { found[it] }
        result.sortByDescending { it.uid }
    }
    return result
}

internal data class MailBaseline(val snapshot: InboxSnapshot, val version: Long)

internal fun inboxRowStamp(time: Long, format: SimpleDateFormat): String =
    if (time == 0L) "" else format.format(Date(time))

internal fun inboxRowStamp(time: Long): String =
    if (time == 0L) "" else SimpleDateFormat("MM-dd HH:mm", Locale.CHINA).format(Date(time))

private fun prepareRows(accounts: List<Account>, previous: List<InboxRow>): List<InboxRow> {
    val byId = previous.associateBy { it.mail.identity }
    val format by lazy(LazyThreadSafetyMode.NONE) { SimpleDateFormat("MM-dd HH:mm", Locale.CHINA) }
    // Stable time sort retains account order and per-account UID order for ties.
    return accounts.flatMap { it.messages }.sortedByDescending { it.time }.map { mail ->
        val old = byId[mail.identity]
        when {
            old?.mail === mail -> old
            old != null && old.mail.sameContent(mail) -> InboxRow(mail, "", old)
            else -> InboxRow(mail, inboxRowStamp(mail.time, format))
        }
    }
}

internal class InboxSnapshot private constructor(
    val accounts: List<Account>,
    val letters: List<Letter>,
    private var previousRows: List<InboxRow>? = null,
    private var previousSnapshot: java.lang.ref.WeakReference<InboxSnapshot>? = null,
    initialRows: List<InboxRow>? = null
) {
    constructor(accounts: List<Account>) : this(accounts, orderedInboxLetters(accounts))

    @Volatile private var materialized: List<InboxRow>? = initialRows

    fun lettersFor(slot: Int): List<Letter> =
        if (slot < 0) letters else letters.filter { it.slot == slot }

    private fun materialize(): List<InboxRow> {
        materialized?.let { return it }
        synchronized(this) {
            materialized?.let { return it }
            val prior = previousRows ?: previousSnapshot?.get()?.materialized
            val built = prepareRows(accounts, prior ?: emptyList())
            materialized = built
            previousRows = null
            previousSnapshot = null
            return built
        }
    }

    fun rowsFor(slot: Int): List<InboxRow> {
        val all = materialize()
        return if (slot < 0) all else all.filter { it.mail.slot == slot }
    }

    fun reloaded(next: List<Account>): InboxSnapshot {
        val oldRows = materialized
        val nextLetters = orderedInboxLetters(next)
        if (oldRows == null) {
            return InboxSnapshot(next, nextLetters, previousSnapshot = java.lang.ref.WeakReference(this))
        }
        // UID/flag changes usually preserve the exact ordering. Reuse the
        // prepared rows even on the worker, without sorting the whole inbox.
        val edits = mutableMapOf<Long, Letter>()
        val sameOrder = accounts.size == next.size && accounts.indices.all { i ->
            val before = accounts[i].messages
            val after = next[i].messages
            before === after || (before.size == after.size && before.indices.all { j ->
                val old = before[j]
                val mail = after[j]
                if (old !== mail) edits[mail.identity] = mail
                old.identity == mail.identity && old.time == mail.time
            })
        }
        if (!sameOrder) return InboxSnapshot(next, nextLetters, previousRows = oldRows)
        if (edits.isEmpty()) return InboxSnapshot(next, nextLetters, initialRows = oldRows)
        val patched = oldRows.map { row ->
            val mail = edits[row.mail.identity] ?: return@map row
            if (row.mail.sameContent(mail)) InboxRow(mail, "", row)
            else InboxRow(mail, if (mail.time == 0L) "" else "${row.date} ${row.time}")
        }
        return InboxSnapshot(next, nextLetters, initialRows = patched)
    }

    // Flags and removals cannot change time order. Patch both views with the
    // same Letter objects, without sorting or parsing previews on the UI thread.
    fun optimisticBatch(mails: List<Letter>, action: BatchAction): InboxSnapshot {
        if (mails.isEmpty()) return this
        val targets = mails.groupBy { it.slot }.mapValues { (_, list) -> list.associateBy { it.uid } }
        val edits = mutableMapOf<Long, Letter?>()
        val next = accounts.map { acc ->
            val ids = targets[acc.slot] ?: return@map acc
            acc.copy(messages = acc.messages.mapNotNull { mail ->
                val target = ids[mail.uid]
                if (target == null || !mail.sameSource(target)) mail
                else mail.afterBatch(action).also { edits[mail.identity] = it }
            })
        }
        val nextLetters = letters.mapNotNull { mail ->
            if (mail.identity in edits) edits[mail.identity] else mail
        }
        val oldRows = materialized
        if (oldRows == null) {
            return InboxSnapshot(next, nextLetters, previousSnapshot = java.lang.ref.WeakReference(this))
        }
        val patched = oldRows.mapNotNull { row ->
            if (row.mail.identity !in edits) row else edits[row.mail.identity]?.let { InboxRow(it, "", row) }
        }
        return InboxSnapshot(next, nextLetters, initialRows = patched)
    }

    internal fun updated(mail: Letter): InboxSnapshot {
        val next = accounts.map { acc ->
            if (acc.slot != mail.slot) acc else {
                val slotMail = mail.copy(slot = acc.slot)
                val exists = acc.messages.any { it.uid == mail.uid }
                val messages = if (exists) acc.messages.map { if (it.uid == mail.uid) slotMail else it }
                               else acc.messages + slotMail
                acc.copy(messages = messages)
            }
        }
        val nextLetters = orderedInboxLetters(next)
        val oldRows = materialized
        return if (oldRows != null) InboxSnapshot(next, nextLetters, previousRows = oldRows)
               else InboxSnapshot(next, nextLetters, previousSnapshot = java.lang.ref.WeakReference(this))
    }
}

// Main-thread FIFO. The server writer is serialized by syncMutex. On partial
// failure replay later intentions, not stale complete rows (including ABA edits).
internal class OptimisticInbox {
    class Edit(val targets: List<Letter>, val action: BatchAction)
    private val pending = ArrayDeque<Edit>()
    private var settled: InboxSnapshot? = null

    fun begin(current: InboxSnapshot, edit: Edit): InboxSnapshot {
        if (pending.isEmpty()) settled = current
        pending.addLast(edit)
        return current.optimisticBatch(edit.targets, edit.action)
    }

    // A cancelled waiter need not be at the head. Any writes already committed
    // will also be delivered by the bus once optimistic operations drain.
    fun cancel(edit: Edit): InboxSnapshot {
        check(pending.remove(edit))
        val before = checkNotNull(settled)
        if (pending.isEmpty()) settled = null
        return pending.fold(before) { state, later -> state.optimisticBatch(later.targets, later.action) }
    }

    fun finish(current: InboxSnapshot, edit: Edit, failed: Set<Long>): InboxSnapshot {
        check(pending.removeFirst() === edit)
        val before = checkNotNull(settled)
        settled = null
        if (pending.isEmpty() && failed.isEmpty()) return current
        val confirmed = before.optimisticBatch(edit.targets.filterNot { it.identity in failed }, edit.action)
        if (pending.isNotEmpty()) settled = confirmed
        if (failed.isEmpty()) return current
        return pending.fold(confirmed) { state, later -> state.optimisticBatch(later.targets, later.action) }
    }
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

// Apply both flags only when both fields are intentionally being replaced.
internal fun Letter.withFlagsFrom(flags: Letter): Letter = copy(unread = flags.unread, star = flags.star)

internal fun InboxSnapshot.withUpdated(mail: Letter): InboxSnapshot = updated(mail)
