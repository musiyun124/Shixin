package app.shixin.mail

import java.text.SimpleDateFormat
import java.util.Locale

internal fun pageSize(n: Int): Int = if (n in 1..100) n else 50

internal fun orderedInboxLetters(accounts: List<Account>): List<Letter> =
    accounts.flatMap { it.messages }.sortedByDescending { it.time }

internal fun matchesInboxFilter(mail: Letter, filter: Int, book: ContactBook?): Boolean = when (filter) {
    1 -> mail.unread
    2 -> mail.star
    3 -> {
        val key = contactFrom(mail.from)?.key.orEmpty()
        key.isNotEmpty() && book?.byEmail?.get(key)?.vip == true
    }
    else -> true
}

internal data class InboxPageData(
    val groups: Map<String, List<InboxThread>>,
    val loadedPages: Int,
    val loadedMails: Int,
    val totalMails: Int,
    val hasMore: Boolean
)

internal class LocalInboxPager(
    source: List<Letter>,
    private val filter: Int,
    private val book: ContactBook,
    private val aggregate: Boolean,
    private val pageSize: Int,
    private val now: Long = System.currentTimeMillis()
) {
    private var source: List<Letter>
    private var filtered: List<Letter>
    private var rows: List<InboxRow> = emptyList()
    private var started: Boolean = false

    init {
        require(pageSize > 0)
        this.source = source.toList()
        this.filtered = this.source.filter { matchesInboxFilter(it, filter, book) }
    }

    private fun pagesFor(loadedMails: Int): Int =
        if (loadedMails <= 0) 0 else (loadedMails + pageSize - 1) / pageSize

    private fun pageData(groups: Map<String, List<InboxThread>>): InboxPageData {
        val loaded = rows.size
        val total = filtered.size
        return InboxPageData(
            groups = groups,
            loadedPages = pagesFor(loaded),
            loadedMails = loaded,
            totalMails = total,
            hasMore = loaded < total
        )
    }

    @Synchronized
    fun ensurePages(pages: Int): InboxPageData {
        started = true
        val target = pages.coerceAtLeast(1)
        val total = filtered.size
        val wanted = (target.toLong() * pageSize).coerceAtMost(total.toLong()).toInt()
        if (rows.size < wanted) {
            val format = SimpleDateFormat("MM-dd HH:mm", Locale.CHINA)
            val next = ArrayList<InboxRow>(wanted)
            next.addAll(rows)
            for (i in rows.size until wanted) {
                val mail = filtered[i]
                next.add(InboxRow(mail, inboxRowStamp(mail.time, format)))
            }
            rows = next
        }
        val groups = inboxThreadGroups(rows, 0, "", now, aggregate)
        return pageData(groups)
    }

    @Synchronized
    fun updateSource(next: List<Letter>): InboxPageData {
        val previousPages = pagesFor(rows.size)
        source = next.toList()
        filtered = source.filter { matchesInboxFilter(it, filter, book) }
        if (!started) {
            rows = emptyList()
            return InboxPageData(
                groups = emptyMap(),
                loadedPages = 0,
                loadedMails = 0,
                totalMails = filtered.size,
                hasMore = filtered.isNotEmpty()
            )
        }
        val targetPages = previousPages.coerceAtLeast(1)
        val wanted = (targetPages.toLong() * pageSize).coerceAtMost(filtered.size.toLong()).toInt()
        val byId = rows.associateBy { it.mail.identity }
        val format = SimpleDateFormat("MM-dd HH:mm", Locale.CHINA)
        val rebuilt = ArrayList<InboxRow>(wanted)
        for (i in 0 until wanted) {
            val mail = filtered[i]
            val old = byId[mail.identity]
            rebuilt.add(when {
                old?.mail === mail -> old
                old != null && old.mail.sameContent(mail) -> InboxRow(mail, "", old)
                else -> InboxRow(mail, inboxRowStamp(mail.time, format))
            })
        }
        rows = rebuilt
        val groups = inboxThreadGroups(rows, 0, "", now, aggregate)
        return pageData(groups)
    }

    @Synchronized
    fun filteredLetters(): List<Letter> = filtered.toList()

    @get:Synchronized
    val hasMore: Boolean
        get() = rows.size < filtered.size

    @get:Synchronized
    val loadedPages: Int
        get() = pagesFor(rows.size)

    @get:Synchronized
    val totalMails: Int
        get() = filtered.size

    @get:Synchronized
    val loadedMails: Int
        get() = rows.size

    @Synchronized
    fun threadRows(key: String): List<InboxRow> {
        if (key.isEmpty()) return emptyList()
        val matches = filtered.filter { subjectKey(it.title) == key }
        if (matches.isEmpty()) return emptyList()
        val byId = rows.associateBy { it.mail.identity }
        val format = SimpleDateFormat("MM-dd HH:mm", Locale.CHINA)
        return matches.map { mail ->
            val old = byId[mail.identity]
            when {
                old?.mail === mail -> old
                old != null && old.mail.sameContent(mail) -> InboxRow(mail, "", old)
                else -> InboxRow(mail, inboxRowStamp(mail.time, format))
            }
        }
    }
}

internal fun inboxPreloadDue(lastVisibleItemIndex: Int, totalItemCount: Int, threshold: Int = 8): Boolean {
    if (totalItemCount <= 0 || lastVisibleItemIndex < 0) return false
    if (lastVisibleItemIndex >= totalItemCount - 1) return true
    if (threshold <= 0) return false
    return lastVisibleItemIndex >= totalItemCount - threshold
}
