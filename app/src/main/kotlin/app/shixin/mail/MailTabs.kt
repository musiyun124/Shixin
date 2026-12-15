package app.shixin.mail

internal enum class MailTab(val title: String, val inboxFilter: Int? = null, val filterLabel: String = title) {
    ALL("全部", 0, "全部邮件"), UNREAD("未读", 1, "未读邮件"), STARRED("星标", 2, "星标邮件"),
    TRASH("回收站"), SENT("已发送"), SPAM("垃圾箱"), DRAFTS("草稿");

    val remote get() = inboxFilter == null
    val heading get() = when (this) {
        DRAFTS -> "服务器草稿"
        else -> title
    }
}

// The single 筛选 menu: local quick filters first, then read-only server categories.
internal val MAIL_MORE_TABS = listOf(MailTab.SENT, MailTab.DRAFTS, MailTab.TRASH, MailTab.SPAM)
internal val FILTER_TABS = listOf(MailTab.ALL, MailTab.UNREAD, MailTab.STARRED) + MAIL_MORE_TABS

internal class MailTabLayout(selected: MailTab) {
    val items = FILTER_TABS
    val hasSelection = selected != MailTab.ALL
    // The button always names the current filter; default is 全部邮件.
    val buttonLabel = selected.filterLabel
}

internal data class FolderMessage(val mail: Letter, val ref: String, val path: String = "", val validity: Long = 0L) {
    val key get() = "remote:${mail.slot}:$ref"
}
internal data class FolderPage(val items: List<FolderMessage>, val next: String? = null)
internal fun FolderPage.appendPage(page: FolderPage): FolderPage =
    FolderPage((items + page.items).distinctBy { it.key }, page.next?.takeUnless { it == next })

internal fun folderResults(pages: Collection<FolderPage>, search: String): List<FolderMessage> {
    val query = search.trim()
    return pages.asSequence().flatMap { it.items.asSequence() }.filter {
        query.isEmpty() || it.mail.title.contains(query, true) || it.mail.from.contains(query, true)
    }.sortedByDescending { it.mail.time }.toList()
}
