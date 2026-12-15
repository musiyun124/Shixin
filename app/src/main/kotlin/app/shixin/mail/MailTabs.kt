package app.shixin.mail

internal enum class MailTab(val title: String, val inboxFilter: Int? = null) {
    ALL("全部", 0), UNREAD("未读", 1), STARRED("星标", 2),
    TRASH("回收站"), SENT("已发送"), SPAM("垃圾箱"), DRAFTS("草稿");

    val remote get() = inboxFilter == null
    val heading get() = when (this) {
        DRAFTS -> "服务器草稿"
        else -> title
    }
}

internal val MAIL_MORE_TABS = listOf(MailTab.SENT, MailTab.DRAFTS, MailTab.TRASH, MailTab.SPAM)

internal class MailTabLayout(selected: MailTab) {
    val overflow = MAIL_MORE_TABS
    val menuSelection = selected.takeIf { it in overflow }
    val buttonLabel = menuSelection?.title ?: "更多"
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
