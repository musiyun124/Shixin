package app.shixin.mail

import java.io.File
import java.time.Instant
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

private const val PAGE = 50
private data class RenderBudget(val entries: Int, val chars: Long, val hits: Long, val oldEvicted: Boolean, val newHit: Boolean)
private data class SearchRun(val result: MailResults, val requestedIds: List<Long>, val loaderCalls: Int, val returnedBodies: Int)
private data class ScaleData(
    val accounts: List<Account>,
    val ordered: List<Letter>,
    val oracle: List<Letter>,
    val book: ContactBook,
    val vipEmails: Set<String>,
    val stride: Int
)

private fun renderHtml(i: Int): String = "<p>mail-$i-${"x".repeat(120)}</p>"

private fun scaleData(size: Int, now: Long): ScaleData {
    val vipList = (0 until 10).map { "vip$it@example.com" }
    val people = (0 until 10).map { k -> SavedContact(id = "contact-vip-$k", name = "VIP $k", emails = listOf(vipList[k]), vip = true) } +
        SavedContact(id = "contact-regular", name = "Regular", emails = listOf("regular@example.com"), vip = false)
    val all = ArrayList<Letter>(size)
    for (i in 0 until size) {
        val address = when { i % 13 == 0 -> vipList[i % 10]; i % 17 == 0 -> "regular@example.com"; else -> "user$i@example.com" }
        val title = if (i % 5 == 0) "" else (if (i % 3 == 0) "Re: " else "") + "Topic ${i % 20}"
        all.add(Letter(uid = (i / 3 + 1).toLong(), from = "Sender $i <$address>", title = title, time = now - (i + 1) * 60_000L,
            unread = i % 2 == 0, star = i % 7 == 0, body = null, slot = i % 3, messageId = "msg-$i", preview = "preview $i compact snippet"))
    }
    val accounts = (0 until 3).map { slot -> Account(slot, "acct$slot@example.com", false, 0L, all.filter { it.slot == slot }) }
    return ScaleData(accounts, orderedInboxLetters(accounts), all.sortedByDescending { it.time }, ContactBook(people = people), vipList.toSet(), maxOf(1, size / 10))
}

// Independent oracle for the synthetic prefixes/addresses only; never calls production helpers.
private fun oracleSubjectKey(title: String): String {
    var text = title.trim()
    while (text.startsWith("Re: ", ignoreCase = true)) text = text.substring(4).trimStart()
    return text.lowercase()
}
private fun oracleVipAddress(from: String): String = if (from.endsWith(">")) from.substringAfter('<').substringBefore('>').lowercase() else ""
private fun groupLetters(groups: Map<String, List<InboxThread>>): List<Letter> = groups.values.flatten().flatMap { it.mails }
private fun pageIds(page: InboxPageData): List<Long> = groupLetters(page.groups).map { it.identity }
private fun digestOf(letters: List<Letter>): Long = letters.fold(17L) { acc, mail ->
    acc * 31L + mail.identity + (if (mail.unread) 7L else 0L) + (if (mail.star) 11L else 0L) + (mail.body?.length ?: 0)
}

private fun <T> measureCase(size: Int, name: String, cases: JSONArray, sink: LongArray, action: () -> T,
    verify: (T) -> Map<String, Long>, digest: (T) -> Long) {
    val first = action()
    val counters = LinkedHashMap(verify(first))
    counters["resultDigest"] = digest(first)
    var acc = digest(action())
    val samples = LongArray(3)
    for (i in 0 until 3) {
        val start = System.nanoTime()
        val value = action()
        samples[i] = System.nanoTime() - start
        acc = acc * 31L + digest(value)
    }
    sink[0] = sink[0] * 31L + acc
    val sorted = samples.sorted()
    val counterJson = JSONObject()
    for ((key, value) in counters) counterJson.put(key, value)
    cases.put(JSONObject().put("size", size).put("scenario", name)
        .put("samplesNs", JSONArray().put(samples[0]).put(samples[1]).put(samples[2]))
        .put("medianNs", sorted[1]).put("minNs", sorted.first()).put("maxNs", sorted.last())
        .put("counters", counterJson))
}

class InboxScaleEvaluationTest {
    @Test(timeout = 180_000L)
    fun evaluatesSyntheticInboxScaleBaselinesAndWritesReport() {
        val now = Instant.parse("2026-12-28T12:00:00Z").toEpochMilli()
        val sizes = listOf(100, 1000, 5000)
        val cases = JSONArray()
        val sink = LongArray(1)
        for (size in sizes) {
            val data = scaleData(size, now)
            val letters = data.ordered
            val oracle = data.oracle
            val oracleIds = oracle.map { it.identity }
            val book = data.book
            val pages = (size + PAGE - 1) / PAGE
            measureCase(size, "first_screen_50", cases, sink, action = {
                LocalInboxPager(letters, 0, book, false, PAGE, now).ensurePages(1)
            }, verify = { page ->
                val got = pageIds(page)
                assertEquals("orderedInboxLetters oracle order", oracleIds, letters.map { it.identity })
                assertEquals("first screen order", oracleIds.take(PAGE), got)
                assertTrue("first screen counts", page.loadedPages == 1 && page.loadedMails == PAGE && page.totalMails == size && page.hasMore == (size > PAGE))
                assertTrue("first screen unique", got.distinct().size == PAGE)
                linkedMapOf("loadedPages" to page.loadedPages.toLong(), "loadedMails" to page.loadedMails.toLong(), "totalMails" to page.totalMails.toLong(), "hasMore" to if (page.hasMore) 1L else 0L)
            }, digest = { page -> digestOf(groupLetters(page.groups)) })
            measureCase(size, "full_pagination", cases, sink, action = {
                val pager = LocalInboxPager(letters, 0, book, false, PAGE, now)
                var page = pager.ensurePages(1)
                for (p in 2..pages) page = pager.ensurePages(p)
                page
            }, verify = { page ->
                val got = pageIds(page)
                assertEquals("full pagination order", oracleIds, got)
                assertTrue("full pagination counts", page.loadedPages == pages && page.loadedMails == size && page.totalMails == size && !page.hasMore)
                assertTrue("full pagination unique", got.distinct().size == size)
                linkedMapOf("loadedPages" to page.loadedPages.toLong(), "loadedMails" to page.loadedMails.toLong(), "totalMails" to page.totalMails.toLong(), "hasMore" to if (page.hasMore) 1L else 0L)
            }, digest = { page -> digestOf(groupLetters(page.groups)) })
            measureCase(size, "subject_aggregation", cases, sink, action = {
                LocalInboxPager(letters, 0, book, true, PAGE, now).ensurePages(pages)
            }, verify = { page ->
                val expectedThreads = oracle.groupBy { mail ->
                    val key = oracleSubjectKey(mail.title)
                    if (key.isEmpty()) "m:${mail.identity}" else "t:$key"
                }
                val actualThreads = page.groups.values.flatten()
                assertTrue("aggregation count", actualThreads.size == expectedThreads.size)
                assertEquals("aggregation keys", expectedThreads.keys.toSet(), actualThreads.map { it.key }.toSet())
                assertTrue("aggregation no omission", actualThreads.sumOf { it.count } == size && actualThreads.flatMap { it.mails }.map { it.identity }.toSet() == oracleIds.toSet())
                assertTrue("aggregation latest order", actualThreads.map { it.latest.mail.time }.zipWithNext().all { (a, b) -> a >= b })
                for ((key, members) in expectedThreads) {
                    val thread = actualThreads.first { it.key == key }
                    assertEquals("aggregation members $key", members.map { it.identity }, thread.mails.map { it.identity })
                    assertEquals("aggregation latest $key", members.first().identity, thread.latest.mail.identity)
                }
                linkedMapOf("threads" to actualThreads.size.toLong(), "loadedMails" to page.loadedMails.toLong(), "totalMails" to page.totalMails.toLong(), "loadedPages" to page.loadedPages.toLong())
            }, digest = { page -> digestOf(groupLetters(page.groups)) })
            val vipLetters = oracle.filter { oracleVipAddress(it.from) in data.vipEmails }
            val vipPages = (vipLetters.size + PAGE - 1) / PAGE
            measureCase(size, "vip_filter", cases, sink, action = {
                LocalInboxPager(letters, 3, book, false, PAGE, now).ensurePages(vipPages)
            }, verify = { page ->
                val expectedIds = vipLetters.map { it.identity }
                val got = pageIds(page)
                assertEquals("vip order", expectedIds, got)
                assertTrue("vip counts", page.loadedMails == vipLetters.size && page.totalMails == vipLetters.size && page.loadedPages == vipPages && !page.hasMore)
                assertTrue("vip nonempty subset", vipLetters.isNotEmpty() && vipLetters.size < size && got.distinct().size == vipLetters.size)
                linkedMapOf("loadedPages" to page.loadedPages.toLong(), "loadedMails" to page.loadedMails.toLong(), "totalMails" to page.totalMails.toLong(), "hasMore" to if (page.hasMore) 1L else 0L)
            }, digest = { page -> digestOf(groupLetters(page.groups)) })
            val deleted = oracle.first()
            val flagTarget = oracle[1]
            val flagChanged = flagTarget.copy(unread = !flagTarget.unread, star = !flagTarget.star)
            val added = Letter(uid = 900_000L, from = "Added <added@example.com>", title = "New Arrival", time = now + 60_000L,
                unread = true, star = true, body = null, slot = 0, messageId = "added-msg", preview = "new preview")
            val updated = (oracle.filterNot { it.identity == deleted.identity }.map {
                if (it.identity == flagTarget.identity) flagChanged else it
            } + added).sortedByDescending { it.time }
            val expectedUpdatedIds = updated.take(PAGE * 2).map { it.identity }
            val updatedAccounts = (0 until 3).map { slot ->
                Account(slot, "acct$slot@example.com", false, 0L, updated.filter { it.slot == slot })
            }
            measureCase(size, "source_update", cases, sink, action = {
                val pager = LocalInboxPager(letters, 0, book, false, PAGE, now)
                pager.ensurePages(2)
                val page = pager.updateSource(updated)
                val snapshot = InboxSnapshot(data.accounts).reloaded(updatedAccounts)
                page to snapshot
            }, verify = { (page, snapshot) ->
                val got = pageIds(page)
                assertEquals("update order", expectedUpdatedIds, got)
                assertEquals("snapshot reloaded order", updated.map { it.identity }, snapshot.letters.map { it.identity })
                assertTrue("snapshot rows match", snapshot.rowsFor(-1).map { it.mail.identity } == updated.map { it.identity })
                assertTrue("update counts", page.loadedPages == 2 && page.loadedMails == PAGE * 2 && page.totalMails == size && page.hasMore == (size > PAGE * 2))
                assertTrue("update unique", got.distinct().size == PAGE * 2 && deleted.identity !in got && added.identity in got)
                val flagMail = groupLetters(page.groups).first { it.identity == flagTarget.identity }
                assertTrue("update flags", flagMail.unread == flagChanged.unread && flagMail.star == flagChanged.star)
                linkedMapOf("loadedPages" to page.loadedPages.toLong(), "loadedMails" to page.loadedMails.toLong(), "totalMails" to page.totalMails.toLong(), "hasMore" to if (page.hasMore) 1L else 0L)
            }, digest = { (page, snapshot) -> digestOf(groupLetters(page.groups)) + digestOf(snapshot.letters) })
            val stride = data.stride.toLong()
            val expectedSearch = oracle.filter { it.uid % stride == 0L }
            val loader: suspend (List<Letter>) -> Map<Long, String> = { missing ->
                val loaded = HashMap<Long, String>()
                for (mail in missing) if (mail.uid % stride == 0L) loaded[mail.identity] = "hidden needle body"
                loaded
            }
            measureCase(size, "fulltext_search", cases, sink, action = {
                var loaderCalls = 0
                var returnedBodies = 0
                val requestedIds = ArrayList<Long>()
                val trackedLoader: suspend (List<Letter>) -> Map<Long, String> = { missing ->
                    loaderCalls++
                    for (mail in missing) requestedIds.add(mail.identity)
                    val generated = loader(missing)
                    returnedBodies = generated.size
                    generated
                }
                val result = runBlocking {
                    searchLoadedLetters(letters, emptyList<FolderPage>(), MailTab.ALL, book, "needle", false,
                        debounceMillis = 0L, loadBodies = trackedLoader)
                }
                SearchRun(result, requestedIds.toList(), loaderCalls, returnedBodies)
            }, verify = { run ->
                val result = run.result
                val got = groupLetters(result.groups)
                assertEquals("search order", expectedSearch.map { it.identity }, got.map { it.identity })
                assertTrue("search folder empty", result.folder.isEmpty())
                assertTrue("search loader body", got.all { it.body == "hidden needle body" })
                assertTrue("search subset", got.size == expectedSearch.size && got.isNotEmpty() && got.size < size)
                assertTrue("search input bodyless", letters.all { it.body == null && it.preview != null })
                assertEquals("search requested all bodyless", letters.filter { it.body == null }.map { it.identity }, run.requestedIds)
                assertEquals("search loader calls", 1, run.loaderCalls)
                assertEquals("search returned bodies", expectedSearch.size, run.returnedBodies)
                linkedMapOf("requestedBodies" to run.requestedIds.size.toLong(), "returnedBodies" to run.returnedBodies.toLong(),
                    "matched" to got.size.toLong(), "loaderCalls" to run.loaderCalls.toLong(), "inputLetters" to size.toLong())
            }, digest = { run -> digestOf(groupLetters(run.result.groups)) })
            measureCase(size, "render_cache_budget", cases, sink, action = {
                val cache = RenderMemoryCache(maxChars = 4096L, maxEntries = 16)
                var hits = 0L
                for (i in 0 until size) {
                    val owner = "owner-${i % 3}"
                    val html = renderHtml(i)
                    val key = renderCacheKey(html, false)
                    val value = RenderedMail(html, 0, null)
                    cache.put(owner, key, value)
                    if (cache.get(owner, key) == value) hits++
                }
                val oldHtml = renderHtml(0)
                val newIndex = size - 1
                val newHtml = renderHtml(newIndex)
                val oldEvicted = cache.get("owner-0", renderCacheKey(oldHtml, false)) == null
                val newHit = cache.get("owner-${newIndex % 3}", renderCacheKey(newHtml, false)) == RenderedMail(newHtml, 0, null)
                RenderBudget(cache.size(), cache.totalChars(), hits, oldEvicted, newHit)
            }, verify = { budget ->
                val expectedChars = (size - 16 until size).sumOf { renderHtml(it).length.toLong() }
                assertEquals("render budget entries", 16, budget.entries)
                assertEquals("render budget chars", expectedChars, budget.chars)
                assertEquals("render hits", size.toLong(), budget.hits)
                assertTrue("render old evicted", budget.oldEvicted)
                assertTrue("render new hit", budget.newHit)
                linkedMapOf("entries" to budget.entries.toLong(), "totalChars" to budget.chars, "hits" to budget.hits)
            }, digest = { budget ->
                budget.entries * 31L + budget.chars + budget.hits + (if (budget.oldEvicted) 1L else 0L) + (if (budget.newHit) 2L else 0L)
            })
        }
        val root = JSONObject().put("schemaVersion", 1)
            .put("environment", JSONObject().put("jdk", System.getProperty("java.version") ?: "unknown")
                .put("os", System.getProperty("os.name") ?: "unknown"))
            .put("commit", System.getenv("GITHUB_SHA")?.takeIf { it.isNotBlank() } ?: "unknown")
            .put("config", JSONObject().put("sizes", JSONArray().put(100).put(1000).put(5000))
                .put("warmups", 1).put("samples", 3).put("pageSize", PAGE).put("nowEpochMs", now)
                .put("timezone", "UTC").put("accountCount", 3)
                .put("dataGeneration", "deterministic synthetic: 3 accounts across slots, 10 VIP + 1 regular contacts, index-derived subjects/flags/slots, bodyless input with previews"))
            .put("cases", cases)
            .put("limitations", JSONArray().put("not_android_benchmark").put("not_r8_runtime_test"))
            .put("resultDigest", sink[0])
        val report = File(System.getenv("SHIXIN_SCALE_REPORT")?.takeIf { it.isNotBlank() } ?: "build/reports/shixin-scale/inbox-scale.json")
        report.parentFile?.mkdirs()
        report.writeText(root.toString(2))
        assertTrue("report written", report.isFile && report.length() > 0L)
        val parsed = JSONObject(report.readText())
        assertTrue("report schema", parsed.getInt("schemaVersion") == 1)
        assertTrue("report cases", parsed.getJSONArray("cases").length() == 21)
        assertTrue("report digest", parsed.getLong("resultDigest") == sink[0])
    }
}
