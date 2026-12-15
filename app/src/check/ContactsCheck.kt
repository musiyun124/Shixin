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
    // List keys are precomputed, so scrolling never lowercases an address again.
    check(merged.first().key=="same@example.com")
    check(merged.none { it.key != it.address.lowercase() })

    // A refresh that only hands over a new snapshot object must not look different.
    val again=listOf(first.copy(messages=first.messages.toList()),second.copy(messages=second.messages.toList()))
    check(contactSignature(accounts,-1)==contactSignature(again,-1))
    check(contactSignature(accounts,0)!=contactSignature(accounts,-1))
    check(contactSignature(accounts,0)==contactSignature(again,0))
    check(contactSignature(listOf(first),-1)==contactSignature(listOf(first),0))
    // New mail, a new account or a newer refresh stamp must invalidate the cache.
    check(contactSignature(accounts,-1)!=contactSignature(listOf(first.copy(last=99L),second),-1))
    check(contactSignature(accounts,-1)!=contactSignature(listOf(first.copy(messages=first.messages+letter("x@example.org",10)),second),-1))
    check(contactSignature(accounts,-1)!=contactSignature(accounts+listOf(Account(9,"nine@example.com",false,0L,emptyList())),-1))
    check(contactSignature(emptyList(),-1).isEmpty())

    check(SettingsPage.ROOT.title==null && SettingsPage.MAILBOXES.title=="我的邮箱")
    check(AccountFormTarget().title=="添加邮箱")
    println("Contacts: names, addresses, latest per sender, scope, own addresses, invalid headers, stable keys and refresh signature OK")
}
