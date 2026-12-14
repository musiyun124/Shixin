package app.shixin.mail

import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

// Prepared on the cache-loading worker. Lazy items may be disposed and reused many
// times during a fling; they should never parse headers or clean preview text.
internal class InboxRow(val mail: Letter, stamp: String) {
    val subject = oneLine(mail.title).ifBlank { "（无主题）" }
    val sender = senderLabel(mail.from)
    val snippet = mail.body?.let { inboxSnippet(it, subject) }.orEmpty()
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

// Calculate local day boundaries once per filter change, not once per letter.
internal fun inboxGroups(rows: List<InboxRow>, filter: Int, search: String,
                         now: Long = System.currentTimeMillis()): Map<String, List<InboxRow>> {
    val calendar = Calendar.getInstance().apply {
        timeInMillis = now
        set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0)
        set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
    }
    val today = calendar.timeInMillis
    calendar.add(Calendar.DAY_OF_MONTH, -1)
    val yesterday = calendar.timeInMillis
    val query = search.trim()
    val groups = linkedMapOf<String, MutableList<InboxRow>>()
    for (row in rows) {
        val x = row.mail
        if ((filter == 1 && !x.unread) || (filter == 2 && !x.star)) continue
        if (query.isNotEmpty() && !x.title.contains(query, true) && !x.from.contains(query, true) &&
            x.body?.contains(query, true) != true) continue
        val day = when {
            x.time >= today -> "今天"
            x.time >= yesterday -> "昨天"
            else -> "更早"
        }
        groups.getOrPut(day) { mutableListOf() }.add(row)
    }
    return groups
}
