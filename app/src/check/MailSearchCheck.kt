package app.shixin.mail

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking

fun main() = runBlocking {
    val first = Letter(1L, "Alice", "Project", 12L, true, false, "x".repeat(800) + "needle")
    val second = first.copy(uid = 2L, time = 10L, unread = false)
    val rows = listOf(first, second).map { InboxRow(it, "") }
    val remote = FolderMessage(first, "server:1")
    val pages = listOf(FolderPage(listOf(remote)))
    var visited = false
    val guarded = object : AbstractList<InboxRow>() {
        override val size get() = rows.size
        override fun get(index: Int): InboxRow { visited = true; return rows[index] }
    }
    val abandoned = launch(start = CoroutineStart.UNDISPATCHED) {
        searchLoadedMail(guarded, pages, MailTab.ALL, "previous", false)
        error("superseded search completed")
    }
    abandoned.cancelAndJoin()
    check(!visited)
    val grouped = searchLoadedMail(rows, pages, MailTab.ALL, "NEEDLE", true)
    check(grouped.folder.isEmpty())
    check(grouped.groups.values.flatten().single().mails == listOf(first, second))
    val unread = searchLoadedMail(rows, pages, MailTab.UNREAD, "project", false, debounceMillis = 0L)
    check(unread.groups.values.flatten().single().mails == listOf(first))
    val folder = searchLoadedMail(rows, pages, MailTab.SENT, "alice", false)
    check(folder.groups.isEmpty() && folder.folder == listOf(remote))
    check(searchLoadedMail(rows, pages, MailTab.SENT, "needle", false).folder.isEmpty())
    val bodyless = Letter(3L, "Bob", "Other", 9L, true, false, body = null, slot = 0, preview = "preview only")
    var requested: List<Long> = emptyList()
    val loader: suspend (List<Letter>) -> Map<Long, String> = { mails ->
        requested = mails.map { it.uid }
        mails.associate { it.identity to "hidden needle body" }
    }
    val loaded = searchLoadedMail(rows + InboxRow(bodyless, ""), pages, MailTab.ALL, "hidden", false,
        debounceMillis = 0L, loadBodies = loader)
    check(requested == listOf(3L))
    check(loaded.groups.values.flatten().single().mails.single().mail.body == "hidden needle body")
    val filtered = searchLoadedMail(listOf(InboxRow(bodyless.copy(unread = false), "")), pages, MailTab.UNREAD,
        "hidden", false, debounceMillis = 0L, loadBodies = loader)
    check(requested == listOf(3L) && filtered.groups.isEmpty())
    println("MailSearch: debounce cancellation, local body, encrypted body loader, grouping, filters and folder scope OK")
}
