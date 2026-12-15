package app.shixin.mail

fun main() {
    val standard=MailTab.entries.toList()
    check(standard.map { it.title }==listOf("全部","未读","星标","回收站","已发送","垃圾箱","草稿"))
    check(standard.mapNotNull { it.inboxFilter }==listOf(0,1,2))
    check(listOf(MailTab.TRASH,MailTab.SENT,MailTab.SPAM).all { it.title==it.heading })
    check(standard.drop(3).all { it.remote })
    check(MAIL_MORE_TABS==listOf(MailTab.SENT,MailTab.DRAFTS,MailTab.TRASH,MailTab.SPAM))
    for (selected in standard) {
        val layout=MailTabLayout(selected)
        check(layout.overflow==listOf(MailTab.SENT,MailTab.DRAFTS,MailTab.TRASH,MailTab.SPAM))
        val inMenu=selected in layout.overflow
        check(layout.menuSelection==selected.takeIf { inMenu })
        check(layout.buttonLabel==if(inMenu)selected.title else "更多")
    }
    val a=FolderMessage(Letter(0,"Alice","Report",10,true,false,slot=0),"one")
    val b=FolderMessage(a.mail.copy(time=20,slot=1,title="Next"),"one")
    val c=FolderMessage(a.mail.copy(time=30,from="Bob"),"two")
    val page=FolderPage(listOf(a),"p").appendPage(FolderPage(listOf(a,c),"p"))
    check(page.items==listOf(a,c) && page.next==null)
    val pages=listOf(page,FolderPage(listOf(b)))
    check(folderResults(pages,"")==listOf(c,b,a))
    check(folderResults(pages,"ALICE")==listOf(b,a))
    check(folderResults(pages,"report")==listOf(c,a))
    check(a.key!=b.key && a.key!=c.key)
    println("Mail tabs OK: fixed more order, menu selection, scoped keys, paging and search")
}
