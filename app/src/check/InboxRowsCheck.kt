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
        // Subject threading: prefixes, cross-mailbox merge, day of newest mail, filters.
        check(subjectKey(" Re: Fwd： 回复: 周报 ") == "周报")
        check(subjectKey("FW: RE: Project Sync") == "project sync")
        check(subjectKey("回复：Re: 通知") == "通知")
        check(subjectKey("  ") == "" && subjectKey("Re: ") == "")
        val s1 = Letter(10L, "A", "Re: 项目同步", today + 5000, true, false, "latest body", slot = 0)
        val s2 = Letter(11L, "B", "项目同步", today + 4000, false, true, null, slot = 1)
        val s3 = Letter(12L, "C", "回复：项目同步", today + 3000, false, false, null, slot = 2)
        val s4 = Letter(13L, "D", "项目同步", today - 5000, false, false, null, slot = 1)
        val s5 = Letter(14L, "E", "", today + 2000, false, false, null, slot = 0)
        val s6 = Letter(15L, "F", "  ", today - 9000, false, false, null, slot = 0)
        val ts = InboxSnapshot(listOf(
            Account(0, "first", false, 0, listOf(s1, s5, s6)),
            Account(1, "second", false, 0, listOf(s2, s4)),
            Account(2, "third", false, 0, listOf(s3))))
        val rows2 = ts.rowsFor(-1)
        val plain = inboxThreadGroups(rows2, 0, "", today)
        check(plain.values.flatten().size == 6 && plain.values.flatten().none { it.isThread })
        val threaded = inboxThreadGroups(rows2, 0, "", today, true)
        check(threaded.keys.toList() == listOf("今天", "昨天"))
        val todayThreads = threaded.getValue("今天")
        check(todayThreads.size == 2)
        val thread = todayThreads.first()
        check(thread.key == "t:项目同步" && thread.count == 4 && thread.isThread)
        check(thread.mails.map { it.uid } == listOf(10L, 11L, 12L, 13L))
        check(thread.mails.map { it.slot } == listOf(0, 1, 2, 1))
        check(thread.unread && thread.starred && !thread.allStarred)
        check(todayThreads[1].key == "m:${s5.identity}" && !todayThreads[1].isThread)
        check(threaded.getValue("昨天").single().mails.single().uid == 15L)
        val unreadOnly = inboxThreadGroups(rows2, 1, "", today, true).getValue("今天").single()
        check(unreadOnly.count == 1 && !unreadOnly.isThread && unreadOnly.latest.mail.uid == 10L)
        val searched = inboxThreadGroups(rows2, 0, "项目", today, true).getValue("今天")
        check(searched.size == 1 && searched.single().count == 4)
        val picked = selectedThreadMail(threaded, setOf(s1.identity, s2.identity, s4.identity))
        check(picked.map { it.uid } == listOf(10L, 11L, 13L))
        check(selectedThreadMail(threaded, emptySet()).isEmpty())
        // Thread detail page helpers: display title keeps case, members resolve across mailboxes.
        check(subjectDisplay(" Re: Fwd： 项目同步 ") == "项目同步")
        check(subjectDisplay("回复：Re: Meeting") == "Meeting")
        check(threadRowsFor(rows2, "项目同步").map { it.mail.uid } == listOf(10L, 11L, 12L, 13L))
        check(threadRowsFor(rows2, "project sync").isEmpty())
        check(threadRowsFor(rows2, "").isEmpty())
        // VIP rows: validated local keys, saved aliases, pre-aggregation filtering.
        val book = ContactBook(people = listOf(
            SavedContact(name = "Alice VIP", emails = listOf("Alice@Example.com", "ALIAS@Example.org"), vip = true),
            SavedContact(name = "Bob", emails = listOf("bob@example.com")),
            SavedContact(name = "Former", emails = listOf("former@example.com"), vip = false)))
        val v1 = Letter(20L, "Alice <ALICE@Example.COM>", "Re: 项目同步", today + 6000, false, true, null, slot = 0)
        val v2 = Letter(21L, "Alias <alias@example.org>", "项目同步", today + 5500, true, false, null, slot = 1)
        val v3 = Letter(22L, "Bob <bob@example.com>", "项目同步", today + 5000, true, true, null, slot = 1)
        val v4 = Letter(23L, "Lookalike <alice@example.com.evil>", "Other", today + 4500, false, true, null, slot = 0)
        val v5 = Letter(24L, "Invalid alice@example.com\r\nBcc: x@example.com", "Bad", today + 4000, false, true, null, slot = 0)
        val v6 = Letter(25L, "Alice", "Report", today + 3500, false, false, null, slot = 0)
        val v7 = Letter(26L, "Former <former@example.com>", "Starred non-VIP", today + 3000, true, true, null, slot = 2)
        val vs = InboxSnapshot(listOf(
            Account(0, "first", false, 0, listOf(v1, v4, v5, v6)),
            Account(1, "second", false, 0, listOf(v2, v3)),
            Account(2, "third", false, 0, listOf(v7))))
        val vipAll = vs.rowsFor(-1)
        check(vipAll.map { it.mail.uid } == listOf(20L, 21L, 22L, 23L, 24L, 25L, 26L))
        check(vipAll.first { it.mail.uid == 20L }.contactKey == "alice@example.com")
        check(vipAll.first { it.mail.uid == 21L }.contactKey == "alias@example.org")
        check(vipAll.first { it.mail.uid == 24L }.contactKey.isEmpty())
        check(vipAll.first { it.mail.uid == 25L }.contactKey.isEmpty())
        val filtered = vipRows(vipAll, book)
        check(filtered.map { it.mail.uid } == listOf(20L, 21L))
        check(filtered[0] === vipAll[0] && filtered[1] === vipAll[1])
        check(vipRows(vipAll, ContactBook()).isEmpty())
        check(vipRows(emptyList(), book).isEmpty())
        // Same-subject thread: non-VIP members are removed before grouping and cannot leak in.
        val vipThread = inboxThreadGroups(filtered, MailTab.VIP.inboxFilter!!, "", today, true).getValue("今天").single()
        check(vipThread.key == "t:项目同步" && vipThread.count == 2)
        check(vipThread.mails.map { it.uid } == listOf(20L, 21L))
        check(threadRowsFor(filtered, "项目同步").map { it.mail.uid } == listOf(20L, 21L))
        check(threadRowsFor(vipAll, "项目同步").map { it.mail.uid } == listOf(20L, 21L, 22L))
        val withoutAlias = ContactBook(people = listOf(SavedContact(name = "Alice", emails = listOf("alice@example.com"), vip = true)))
        val singleVip = vipRows(vipAll, withoutAlias)
        check(singleVip.map { it.mail.uid } == listOf(20L))
        val singleThread = inboxThreadGroups(singleVip, MailTab.VIP.inboxFilter!!, "", today, true).getValue("今天").single()
        check(singleThread.count == 1 && singleThread.latest.mail.uid == 20L)
        check(threadRowsFor(singleVip, "项目同步").map { it.mail.uid } == listOf(20L))
        // Starred stays independent of VIP: unstarred VIP is only in VIP; starred non-VIP stays in starred.
        val starred = inboxGroups(vipAll, MailTab.STARRED.inboxFilter!!, "", today).values.flatten()
        check(starred.map { it.mail.uid } == listOf(20L, 22L, 23L, 24L, 26L))
        check(starred.map { it.contactKey }.contains("former@example.com"))
        check("alias@example.org" !in starred.map { it.contactKey })
        check(vipRows(starred, book).map { it.mail.uid } == listOf(20L))
        // Optimistic local state: flag flips apply instantly, trash removes and rollback can restore.
        val optimistic = ts.withUpdated(s1.copy(unread = false, star = true))
        val flipped = optimistic.rowsFor(-1).first { it.mail.uid == 10L }.mail
        check(!flipped.unread && flipped.star && flipped.slot == 0)
        check(optimistic.rowsFor(-1).size == rows2.size)
        val trashed = ts.optimisticBatch(listOf(s1, s2), BatchAction.TRASH)
        check(trashed.rowsFor(-1).map { it.mail.uid } == listOf(12L, 14L, 13L, 15L))
        val readBatch = ts.optimisticBatch(listOf(s2), BatchAction.READ)
        check(readBatch.rowsFor(-1).first { it.mail.uid == 11L }.mail.unread == false)
        val restored = trashed.withUpdated(s1).withUpdated(s2)
        check(restored.rowsFor(-1).map { it.mail.uid }.containsAll(listOf(10L, 11L)))
        check(restored.rowsFor(-1).size == rows2.size)
        // Flag-only persistence must keep a freshly downloaded body/HTML and headers.
        val cachedBody = Letter(30L, "a@example.org", "t", 1L, unread = true, star = false,
            body = "正文", slot = 2, html = "<p>正文</p>", replyTo = "r@example.org", messageId = "mid")
        val flagsOnly = cachedBody.withFlagsFrom(cachedBody.copy(unread = false, star = true))
        check(!flagsOnly.unread && flagsOnly.star && flagsOnly.slot == 2)
        check(flagsOnly.body == "正文" && flagsOnly.html == "<p>正文</p>")
        check(flagsOnly.replyTo == "r@example.org" && flagsOnly.messageId == "mid")
        // Logo alt text must not become the inbox preview; fall back to the readable HTML text.
        check(isImageAltBoilerplate("Cloudflare logo") && isImageAltBoilerplate("ACME Logo") && !isImageAltBoilerplate("Cloudflare security update"))
        check(inboxSnippet("Cloudflare logo\nWe're emailing to let you know", "Updates to our Terms and Privacy Policy") == "We're emailing to let you know")
        val cloudflare = "<!--sx6--><html><head><style>p{color:red}</style></head><body><img alt=\"Cloudflare logo\" src=\"https://x\"><h1>Updates to our Terms and Privacy Policy</h1><p>We're emailing to let you know that we are updating our terms.</p></body></html>"
        check(inboxSnippet("Cloudflare logo", "Updates to our Terms and Privacy Policy", cloudflare) == "We're emailing to let you know that we are updating our terms.")
        check(parseBody("<body><img alt=\"Cloudflare logo\" src=\"https://x\"><p>We're emailing</p></body>", true).plain.trim().startsWith("We're emailing"))
        println("Inbox: 48 checks OK (order, multi-account keys, row reuse, preview, dates, filters, subject threads, thread page, optimistic state, flag merge and logo alt preview)")
    } finally {
        TimeZone.setDefault(zone)
    }
}
