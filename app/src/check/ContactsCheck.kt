package app.shixin.mail

fun main() {
    fun letter(from:String,time:Long)=Letter(time,from,"",time,true,false,replyTo="alternate@example.net")
    val first=Account(0,"self@example.com",false,0L,listOf(
        letter("Old <same@example.com>",1), letter("王明 <user@example.com>",3),
        letter("SELF@EXAMPLE.COM",4), letter("bad",5), letter("p@example.org, q@example.org",6),
        letter("test@example.org\r\nBcc: b@example.org",7), letter("own2@example.com",8)))
    val second=Account(1,"own2@example.com",false,0L,listOf(letter("New <SAME@example.com>",9)))
    val accounts=listOf(first,second)
    val merged=recentContacts(accounts,-1)
    check(merged.map { it.name }==listOf("New","王明"))
    check(merged.first().address=="SAME@example.com")
    check(filterContacts(merged," EXAMPLE.COM ").size==2)
    check(filterContacts(merged,"明").single().address=="user@example.com")
    check(filterContacts(merged,"alternate").isEmpty())
    check(recentContacts(accounts,0).last().name=="Old")
    check(recentContacts(accounts,1).single().name=="New")
    check(recentContacts(emptyList(),-1).isEmpty())
    check(SettingsPage.ROOT.title==null && SettingsPage.MAILBOXES.title=="我的邮箱")
    check(AccountFormTarget().title=="添加邮箱")
    println("Contacts: names, addresses, latest per sender, scope, own addresses, invalid headers and mailbox titles OK")
}
