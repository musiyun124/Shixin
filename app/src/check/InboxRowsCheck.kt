package app.shixin.mail

import java.util.Calendar
import java.util.TimeZone

fun main() {
    val zone = TimeZone.getDefault()
    try {
        // The previous day had 23 hours. Grouping must not subtract a fixed 24h.
        TimeZone.setDefault(TimeZone.getTimeZone("America/New_York"))
        val today = Calendar.getInstance().apply {
            clear(); set(2026, Calendar.MARCH, 9, 0, 0, 0)
        }.timeInMillis
        val yesterday = today - 23L * 3600 * 1000
        val a = Letter(1L, "Alice", "  New\n mail ", today, true, false, "New mail: text\npreview")
        val b = Letter(1L, "Bob", "Other", yesterday, false, true, null, slot = 1)
        val c = a.copy(uid = 2L, title = "Older", time = yesterday - 1L,
            body = "x".repeat(640) + "SearchBeyondPreview", unread = false)
        val d = b.copy(uid = 2L, title = "", time = 0L)
        val snapshot = InboxSnapshot(listOf(
            Account(0, "first", false, 0, listOf(c, a)),
            Account(1, "second", false, 0, listOf(d, b))))
        val all = snapshot.rowsFor(-1)
        check(all.map { it.mail } == listOf(a,b,c,d))
        check(all.map { it.mail.identity }.distinct().size == 4)
        check(snapshot.rowsFor(1).map { it.mail } == listOf(b,d))
        check(snapshot.rowsFor(0).first() === all.first())
        check(all.first().subject == "New mail" && all.first().snippet == "text preview")
        check(all.first().time == "00:00" && all[2].date == "03-07")
        check(all.last().date.isEmpty() && all.last().time.isEmpty())
        check(all.last().subject == "（无主题）" && all.last().snippet.isEmpty())
        val groups = inboxGroups(all, 0, "", today)
        check(groups.keys.toList() == listOf("今天", "昨天", "更早"))
        check(groups.values.map { it.size } == listOf(1, 1, 2))
        check(inboxGroups(all, 1, "", today).values.flatten() == listOf(all.first()))
        check(inboxGroups(all, 2, " bOb ", today).values.flatten() == listOf(all[1], all[3]))
        check(inboxGroups(all, 0, "searchbeyondpreview", today).values.flatten().single().mail == c)
        check(inboxGroups(all, 0, "zzz", today).isEmpty())
        check(InboxSnapshot(emptyList()).rowsFor(-1).isEmpty())
        println("Inbox: 15 checks OK (order, multi-account keys, row reuse, preview, dates and filters)")
    } finally {
        TimeZone.setDefault(zone)
    }
}
