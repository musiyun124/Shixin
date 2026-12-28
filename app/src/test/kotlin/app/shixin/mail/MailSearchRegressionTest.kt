package app.shixin.mail

import java.util.Calendar
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private fun fixedSearchNow(): Long = Calendar.getInstance().apply {
    clear()
    set(2026, Calendar.DECEMBER, 28, 12, 0, 0)
}.timeInMillis

class MailSearchRegressionTest {
    @Test(timeout = 10_000L)
    fun loadedMailCancelsBeforeIteratingSupersededRows() {
        runBlocking {
            val first = Letter(1L, "Alice", "Project", 12L, true, false, "x".repeat(800) + "needle")
            val second = first.copy(uid = 2L, time = 10L, unread = false)
            val rows = listOf(first, second).map { InboxRow(it, "") }
            val remote = FolderMessage(first, "server:1")
            val pages = listOf(FolderPage(listOf(remote)))
            var visited = false
            val guarded = object : AbstractList<InboxRow>() {
                override val size get() = rows.size
                override fun get(index: Int): InboxRow {
                    visited = true
                    return rows[index]
                }
            }
            val abandoned = launch(start = CoroutineStart.UNDISPATCHED) {
                searchLoadedMail(guarded, pages, MailTab.ALL, "previous", false)
                error("superseded search completed")
            }
            withTimeout(5_000L) { abandoned.cancelAndJoin() }
            assertFalse(visited)
        }
    }

    @Test(timeout = 10_000L)
    fun loadedMailLocalFullTextGroupingUnreadAndFolderScope() {
        runBlocking {
            val first = Letter(1L, "Alice", "Project", 12L, true, false, "x".repeat(800) + "needle")
            val second = first.copy(uid = 2L, time = 10L, unread = false)
            val rows = listOf(first, second).map { InboxRow(it, "") }
            val remote = FolderMessage(first, "server:1")
            val pages = listOf(FolderPage(listOf(remote)))
            val grouped = searchLoadedMail(rows, pages, MailTab.ALL, "NEEDLE", true)
            assertTrue(grouped.folder.isEmpty())
            assertEquals(listOf(first, second), grouped.groups.values.flatten().single().mails)
            val unread = searchLoadedMail(rows, pages, MailTab.UNREAD, "project", false, debounceMillis = 0L)
            assertEquals(listOf(first), unread.groups.values.flatten().single().mails)
            val folder = searchLoadedMail(rows, pages, MailTab.SENT, "alice", false)
            assertTrue(folder.groups.isEmpty() && folder.folder == listOf(remote))
            assertTrue(searchLoadedMail(rows, pages, MailTab.SENT, "needle", false).folder.isEmpty())
        }
    }

    @Test(timeout = 10_000L)
    fun loadedMailLoadsMissingBodiesAfterUnreadPrefilter() {
        runBlocking {
            val first = Letter(1L, "Alice", "Project", 12L, true, false, "x".repeat(800) + "needle")
            val second = first.copy(uid = 2L, time = 10L, unread = false)
            val rows = listOf(first, second).map { InboxRow(it, "") }
            val pages = listOf(FolderPage(emptyList()))
            val bodyless = Letter(3L, "Bob", "Other", 9L, true, false, body = null, slot = 0, preview = "preview only")
            var requested: List<Long> = emptyList()
            val loader: suspend (List<Letter>) -> Map<Long, String> = { mails ->
                requested = mails.map { it.uid }
                mails.associate { it.identity to "hidden needle body" }
            }
            val loaded = searchLoadedMail(
                rows + InboxRow(bodyless, ""), pages, MailTab.ALL, "hidden", false,
                debounceMillis = 0L, loadBodies = loader
            )
            assertEquals(listOf(3L), requested)
            assertEquals(
                "hidden needle body",
                loaded.groups.values.flatten().single().mails.single().body
            )
            requested = emptyList()
            val filtered = searchLoadedMail(
                listOf(InboxRow(bodyless.copy(unread = false), "")), pages, MailTab.UNREAD,
                "hidden", false, debounceMillis = 0L, loadBodies = loader
            )
            assertTrue(requested.isEmpty())
            assertTrue(filtered.groups.isEmpty())
        }
    }

    @Test(timeout = 10_000L)
    fun loadedMailCancelsWhileAwaitingBodyLoader() {
        runBlocking {
            val first = Letter(1L, "Alice", "Project", 12L, true, false, "x".repeat(800) + "needle")
            val rows = listOf(InboxRow(first, ""))
            val pages = listOf(FolderPage(emptyList()))
            val bodyless = Letter(3L, "Bob", "Other", 9L, true, false, body = null, slot = 0)
            val entered = CompletableDeferred<Unit>()
            val never = CompletableDeferred<Map<Long, String>>()
            val loader: suspend (List<Letter>) -> Map<Long, String> = {
                entered.complete(Unit)
                never.await()
            }
            val job = launch(start = CoroutineStart.UNDISPATCHED) {
                searchLoadedMail(
                    rows + InboxRow(bodyless, ""), pages, MailTab.ALL, "hidden", false,
                    debounceMillis = 0L, loadBodies = loader
                )
                error("cancelled body load completed")
            }
            withTimeout(5_000L) { entered.await() }
            withTimeout(5_000L) { job.cancelAndJoin() }
            assertTrue(job.isCancelled)
        }
    }

    @Test(timeout = 10_000L)
    fun loadedLettersFullTextBodyLoaderAndAggregation() {
        runBlocking {
            val now = fixedSearchNow()
            val book = ContactBook(people = listOf(
                SavedContact(name = "Alice VIP", emails = listOf("Alice@Example.com", "ALIAS@Example.org"), vip = true),
                SavedContact(name = "Bob", emails = listOf("bob@example.com"), vip = false)
            ))
            val l1 = Letter(1L, "Alice <alice@example.com>", "Re: Project Alpha", now - 1000L, true, false, body = null, slot = 0)
            val l2 = Letter(2L, "Bob <bob@example.com>", "Weekly Needle Report", now - 2000L, false, true, body = null, slot = 0)
            val l3 = Letter(3L, "Carol <carol@example.com>", "Re: Project Alpha", now - 3000L, false, false, body = "already needle loaded", slot = 0)
            val l4 = Letter(4L, "Needle Sender <needle@example.org>", "Hello", now - 4000L, true, false, body = null, slot = 1)
            val l5 = Letter(5L, "Eve <eve@example.com>", "Misc", now - 5000L, false, false, body = null, slot = 0)
            val l6 = Letter(6L, "Frank <frank@example.com>", "Other", now - 6000L, false, false, body = "plain", slot = 0)
            val letters = listOf(l1, l2, l3, l4, l5, l6)
            val remote = FolderMessage(l1, "server:1")
            val pages = listOf(FolderPage(listOf(remote)))
            var requestedUids: List<Long> = emptyList()
            val letterLoader: suspend (List<Letter>) -> Map<Long, String> = { mails ->
                requestedUids = mails.map { it.uid }
                buildMap<Long, String> {
                    for (mail in mails) {
                        when (mail.uid) {
                            1L -> put(mail.identity, "hidden needle body")
                            5L -> put(mail.identity, "no match here")
                        }
                    }
                }
            }
            val fullText = searchLoadedLetters(
                letters, pages, MailTab.ALL, book, "  NEEDLE  ", false,
                debounceMillis = 0L, loadBodies = letterLoader
            )
            assertEquals(listOf(1L, 2L, 4L, 5L), requestedUids)
            assertTrue(fullText.folder.isEmpty())
            val fullThreads = fullText.groups.values.flatten()
            assertEquals(listOf(1L, 2L, 3L, 4L), fullThreads.map { it.mails.single().uid })
            val fullByUid = fullThreads.associateBy { it.mails.single().uid }
            assertEquals(setOf(1L, 2L, 3L, 4L), fullByUid.keys)
            assertEquals("hidden needle body", fullByUid.getValue(1L).mails.single().body)
            assertNull(fullByUid.getValue(2L).mails.single().body)
            assertEquals("already needle loaded", fullByUid.getValue(3L).mails.single().body)
            assertNull(fullByUid.getValue(4L).mails.single().body)
            requestedUids = emptyList()
            val aggregatedLetters = searchLoadedLetters(
                letters, pages, MailTab.ALL, book, "needle", true,
                debounceMillis = 0L, loadBodies = letterLoader
            )
            assertEquals(listOf(1L, 2L, 4L, 5L), requestedUids)
            assertTrue(aggregatedLetters.folder.isEmpty())
            val aggThreads = aggregatedLetters.groups.values.flatten()
            assertEquals(3, aggThreads.size)
            val projectThread = aggThreads.single { it.key == "t:project alpha" }
            assertEquals(listOf(1L, 3L), projectThread.mails.map { it.uid })
            assertEquals(1L, projectThread.latest.mail.uid)
            assertTrue(projectThread.count == 2 && projectThread.isThread)
            assertEquals(4, aggThreads.flatMap { it.mails }.map { it.uid }.distinct().size)
            assertEquals(setOf(1L, 2L, 3L, 4L), aggThreads.flatMap { it.mails }.map { it.uid }.toSet())
        }
    }

    @Test(timeout = 10_000L)
    fun loadedLettersUnreadStarredAndVipFiltersRunBeforeBodyLoading() {
        runBlocking {
            val now = fixedSearchNow()
            val book = ContactBook(people = listOf(
                SavedContact(name = "Alice VIP", emails = listOf("Alice@Example.com", "ALIAS@Example.org"), vip = true),
                SavedContact(name = "Bob", emails = listOf("bob@example.com"), vip = false)
            ))
            val f10 = Letter(10L, "Alice <alice@example.com>", "Status", now - 1000L, true, false, body = null, slot = 0)
            val f11 = Letter(11L, "Alice <alice@example.com>", "Status read", now - 2000L, false, true, body = null, slot = 0)
            val f12 = Letter(12L, "Bob <bob@example.com>", "Starred", now - 3000L, true, true, body = null, slot = 0)
            val f13 = Letter(13L, "Alias <alias@example.org>", "Alias", now - 4000L, false, false, body = null, slot = 1)
            val f14 = Letter(14L, "Bob <bob@example.com>", "Nothing", now - 5000L, false, false, body = null, slot = 0)
            val f15 = Letter(15L, "Lookalike <alice@example.com.evil>", "Forged", now - 6000L, true, true, body = null, slot = 0)
            val f16 = Letter(16L, "Alice <alice@example.com>\r\nBcc: x@example.org>", "Invalid", now - 7000L, true, false, body = null, slot = 0)
            val filterLetters = listOf(f10, f11, f12, f13, f14, f15, f16)
            val pages = listOf(FolderPage(emptyList()))
            var filterRequested: List<Long> = emptyList()
            val filterLoader: suspend (List<Letter>) -> Map<Long, String> = { mails ->
                filterRequested = mails.map { it.uid }
                mails.associate { it.identity to "needle body" }
            }
            val unreadLetters = searchLoadedLetters(
                filterLetters, pages, MailTab.UNREAD, book, "needle", false,
                debounceMillis = 0L, loadBodies = filterLoader
            )
            assertEquals(listOf(10L, 12L, 15L, 16L), filterRequested)
            assertEquals(
                setOf(10L, 12L, 15L, 16L),
                unreadLetters.groups.values.flatten().map { it.mails.single().uid }.toSet()
            )
            assertTrue(
                unreadLetters.groups.values.flatten().none { it.mails.single().uid in setOf(11L, 13L, 14L) }
            )
            val starredLetters = searchLoadedLetters(
                filterLetters, pages, MailTab.STARRED, book, "needle", false,
                debounceMillis = 0L, loadBodies = filterLoader
            )
            assertEquals(listOf(11L, 12L, 15L), filterRequested)
            assertEquals(
                setOf(11L, 12L, 15L),
                starredLetters.groups.values.flatten().map { it.mails.single().uid }.toSet()
            )
            val vipLetters = searchLoadedLetters(
                filterLetters, pages, MailTab.VIP, book, "needle", false,
                debounceMillis = 0L, loadBodies = filterLoader
            )
            assertEquals(listOf(10L, 11L, 13L), filterRequested)
            assertEquals(
                setOf(10L, 11L, 13L),
                vipLetters.groups.values.flatten().map { it.mails.single().uid }.toSet()
            )
            assertTrue(
                vipLetters.groups.values.flatten().none { it.mails.single().uid in setOf(12L, 14L, 15L, 16L) }
            )
        }
    }

    @Test(timeout = 10_000L)
    fun loadedLettersCancelBeforeIterationAndWhileAwaitingBodyLoader() {
        runBlocking {
            val now = fixedSearchNow()
            val book = ContactBook(people = listOf(
                SavedContact(name = "Alice VIP", emails = listOf("Alice@Example.com", "ALIAS@Example.org"), vip = true),
                SavedContact(name = "Bob", emails = listOf("bob@example.com"), vip = false)
            ))
            val l1 = Letter(1L, "Alice <alice@example.com>", "Re: Project Alpha", now - 1000L, true, false, body = null, slot = 0)
            val l2 = Letter(2L, "Bob <bob@example.com>", "Weekly Needle Report", now - 2000L, false, true, body = null, slot = 0)
            val letters = listOf(l1, l2)
            val pages = listOf(FolderPage(emptyList()))
            var letterVisited = false
            val guardedLetters = object : AbstractList<Letter>() {
                override val size get() = 2
                override fun get(index: Int): Letter {
                    letterVisited = true
                    return letters[index]
                }
            }
            val abandonedLetters = launch(start = CoroutineStart.UNDISPATCHED) {
                searchLoadedLetters(guardedLetters, pages, MailTab.ALL, book, "previous", false)
                error("superseded letter search completed")
            }
            withTimeout(5_000L) { abandonedLetters.cancelAndJoin() }
            assertFalse(letterVisited)
            val entered = CompletableDeferred<Unit>()
            val never = CompletableDeferred<Map<Long, String>>()
            val loader: suspend (List<Letter>) -> Map<Long, String> = {
                entered.complete(Unit)
                never.await()
            }
            val job = launch(start = CoroutineStart.UNDISPATCHED) {
                searchLoadedLetters(
                    letters, pages, MailTab.ALL, book, "hidden", false,
                    debounceMillis = 0L, loadBodies = loader
                )
                error("cancelled letter body load completed")
            }
            withTimeout(5_000L) { entered.await() }
            withTimeout(5_000L) { job.cancelAndJoin() }
            assertTrue(job.isCancelled)
        }
    }

    @Test(timeout = 10_000L)
    fun loadedLettersFolderScopeReturnsFolderPageWithoutCallingBodyLoader() {
        runBlocking {
            val now = fixedSearchNow()
            val book = ContactBook(people = listOf(
                SavedContact(name = "Alice VIP", emails = listOf("Alice@Example.com", "ALIAS@Example.org"), vip = true),
                SavedContact(name = "Bob", emails = listOf("bob@example.com"), vip = false)
            ))
            val l1 = Letter(1L, "Alice <alice@example.com>", "Re: Project Alpha", now - 1000L, true, false, body = null, slot = 0)
            val l2 = Letter(2L, "Bob <bob@example.com>", "Weekly Needle Report", now - 2000L, false, true, body = null, slot = 0)
            val letters = listOf(l1, l2)
            val remote = FolderMessage(l1, "server:1")
            val pages = listOf(FolderPage(listOf(remote)))
            var remoteLoaderCalled = false
            val remoteNoLoad: suspend (List<Letter>) -> Map<Long, String> = {
                remoteLoaderCalled = true
                emptyMap()
            }
            val remoteLetters = searchLoadedLetters(
                letters, pages, MailTab.SENT, book, "alice", false,
                debounceMillis = 0L, loadBodies = remoteNoLoad
            )
            assertFalse(remoteLoaderCalled)
            assertTrue(remoteLetters.groups.isEmpty() && remoteLetters.folder == listOf(remote))
            assertTrue(
                searchLoadedLetters(
                    letters, pages, MailTab.SENT, book, "needle", false, debounceMillis = 0L
                ).folder.isEmpty()
            )
        }
    }
}
