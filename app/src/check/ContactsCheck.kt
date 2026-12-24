package app.shixin.mail

private fun expectIllegal(block: () -> Unit): String {
    try {
        block()
    } catch (e: IllegalArgumentException) {
        return e.message.orEmpty()
    }
    error("expected IllegalArgumentException")
}

private fun expectStorageError(block: () -> Unit): String {
    try {
        block()
    } catch (e: ContactStorageException) {
        return e.message.orEmpty()
    }
    error("expected ContactStorageException")
}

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
    // Both recent-contact entry points share contactFrom and reject control characters.
    val controlAccount = Account(2, "self@example.com", false, 0L, listOf(
        letter("ctrl@example.org\u0001", 12), letter("ok@example.org", 11)))
    check(recentContacts(listOf(controlAccount), -1).single().address == "ok@example.org")
    check(recentContacts(listOf(controlAccount), -1, ContactBook()).single().address == "ok@example.org")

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

    // Local VIP contact book: pure CRUD, normalization, aliases, hiding and validation.
    val emptyBook = ContactBook()
    check(emptyBook.people.isEmpty() && emptyBook.hidden.isEmpty() && emptyBook.byEmail.isEmpty())
    check(emptyBook.lookup("alice@example.com") == null)
    check(SavedContact().id.isNotBlank() && SavedContact().id != SavedContact().id)
    check(SavedContact().vip.not() && SavedContact().label.isEmpty())

    val aliceRaw = SavedContact(
        id = "c-alice",
        name = " 王小明 ",
        emails = listOf("  Alice@Example.COM ", "alias@Example.org"),
        company = " 拾信 ",
        note = " 同学\n第二行 ",
        phone = " 13800000001 ",
        vip = true
    )
    val b1 = emptyBook.upsert(aliceRaw)
    val alice = b1.people.single()
    check(alice.id == "c-alice" && alice.name == "王小明")
    check(alice.emails == listOf("Alice@Example.COM", "alias@Example.org"))
    check(alice.company == "拾信" && alice.note == "同学\n第二行" && alice.phone == "13800000001" && alice.vip)
    check(alice.label == "王小明")
    check(b1.byEmail.keys == setOf("alice@example.com", "alias@example.org"))
    check(b1.byEmail["alice@example.com"] == alice && b1.byEmail["alias@example.org"] == alice)
    check(b1.lookup("王小明 <ALICE@EXAMPLE.COM>")?.id == "c-alice")
    check(b1.lookup("alias@example.org")?.id == "c-alice")
    check(b1.lookup("其他名字 <Alias@Example.ORG>")?.id == "c-alice")
    check(b1.lookup("alice@example.com, alias@example.org") == null)
    check(b1.lookup("王小明 <alice@example.com>\r\nBcc: x@example.com") == null)
    check(b1.lookup("not-an-address") == null)
    check(b1.lookup("") == null)
    check(emptyBook.people.isEmpty()) // upsert is pure

    val noNameRaw = SavedContact(id = "c-noname", name = "   ", emails = listOf("NoName@Example.NET"))
    val b2 = b1.upsert(noNameRaw)
    val noName = b2.people.last()
    check(noName.name.isEmpty())
    check(noName.label == "NoName@Example.NET")
    check(noName.emails == listOf("NoName@Example.NET"))
    check(!noName.vip)
    check(b2.people.size == 2 && b2.people.first().id == "c-alice")
    check(b2.lookup("nobody <NONAME@EXAMPLE.NET>")?.id == "c-noname")
    // Reordering aliases changes the default label only because the name is empty.
    val reordered = b2.upsert(noName.copy(emails = listOf("second@example.org", "noname@example.net")))
    val noName2 = reordered.people.last()
    check(noName2.label == "second@example.org")
    check(reordered.byEmail.keys.containsAll(setOf("second@example.org", "noname@example.net")))
    check(reordered.byEmail["noname@example.net"]?.id == "c-noname")
    // Updating by id replaces in place; old email aliases stop resolving.
    val aliceUpdated = b2.upsert(alice.copy(name = "王小明2", emails = listOf("alias@example.org"), vip = false))
    check(aliceUpdated.people.size == 2)
    check(aliceUpdated.people.first().id == "c-alice" && aliceUpdated.people.first().name == "王小明2")
    check(aliceUpdated.people.first().emails == listOf("alias@example.org") && !aliceUpdated.people.first().vip)
    check(aliceUpdated.lookup("alice@example.com") == null)
    check(aliceUpdated.lookup("王小明2 <ALIAS@example.org>")?.id == "c-alice")

    check(expectIllegal { b2.upsert(SavedContact(id = "c-other", emails = listOf("ALIAS@example.org"))) }.contains("已属于"))
    check(expectIllegal { aliceUpdated.upsert(SavedContact(id = "c-alice", emails = listOf("NONAME@example.net"))) }.contains("已属于"))
    check(expectIllegal { b2.upsert(SavedContact(id = "c-dup", emails = listOf("x@example.com", "X@EXAMPLE.COM"))) }.contains("重复"))
    check(expectIllegal { b2.upsert(SavedContact(id = "c-empty", emails = emptyList())) }.contains("至少"))
    check(expectIllegal { b2.upsert(SavedContact(id = "c-bad", emails = listOf("bad"))) }.contains("格式"))
    check(expectIllegal { b2.upsert(SavedContact(id = "c-list", emails = listOf("a@example.com,b@example.org"))) }.contains("格式"))
    // InternetAddress.validate throws AddressException (not IllegalArgumentException).
    check(expectIllegal { b2.upsert(SavedContact(id = "c-dot", emails = listOf(".a@example.com"))) }.contains("格式"))
    check(expectIllegal { b2.upsert(SavedContact(id = "c-dotdot", emails = listOf("a..b@example.com"))) }.contains("格式"))
    check(expectIllegal { b2.upsert(SavedContact(id = "c-inject", emails = listOf("a@example.com\r\nBcc: b@example.org"))) }.contains("无效"))
    check(expectIllegal { b2.upsert(SavedContact(id = "c-name", name = "A\nB", emails = listOf("ctrl@example.com"))) }.contains("姓名"))
    check(expectIllegal { b2.upsert(SavedContact(id = " ", emails = listOf("space@example.com"))) }.contains("标识"))
    check(expectIllegal { b2.upsert(SavedContact(id = "c-long", emails = listOf("long@example.com"), note = "x".repeat(1001))) }.contains("备注"))
    check(expectIllegal { b2.upsert(SavedContact(id = "c-phone", emails = listOf("phone@example.com"), phone = "1".repeat(41))) }.contains("电话"))

    // Hiding is normalized, idempotent and independent from saved contacts/list changes.
    val bHidden = aliceUpdated.hide("  NoName@Example.NET ")
    check(bHidden.hidden == setOf("noname@example.net"))
    check(bHidden.people == aliceUpdated.people)
    check(bHidden.lookup("noname@example.net")?.id == "c-noname")
    check(bHidden.hide("NONAME@example.net") == bHidden)
    check(expectIllegal { bHidden.hide("not-an-email") }.contains("格式"))
    check(expectIllegal { bHidden.hide("   ") }.contains("不能为空"))
    val bHiddenAdded = bHidden.upsert(SavedContact(id = "c-new", emails = listOf("new@example.com")))
    check(bHiddenAdded.hidden == setOf("noname@example.net"))
    val bHiddenRemoved = bHiddenAdded.remove("c-new")
    check(bHiddenRemoved.hidden == setOf("noname@example.net"))
    check(bHiddenRemoved.people.none { it.id == "c-new" })
    check(bHiddenRemoved.remove("missing") == bHiddenRemoved)
    check(bHiddenRemoved.remove("") == bHiddenRemoved)

    // Adding/removing contacts never mutates cached letters or the original legacy list.
    val lettersBefore = accounts.map { account -> account.messages.map { it.from to it.time } }
    val recentBefore = recentContacts(accounts, -1)
    val bNoAlice = aliceUpdated.remove("c-alice")
    check(bNoAlice.people.map { it.id } == listOf("c-noname"))
    check(bNoAlice.hidden == aliceUpdated.hidden)
    check(aliceUpdated.people.size == 2 && aliceUpdated.people.first().id == "c-alice")
    check(accounts.map { account -> account.messages.map { it.from to it.time } } == lettersBefore)
    check(recentContacts(accounts, -1) == recentBefore)

    // Recent senders: hidden addresses disappear, saved labels (including aliases) apply.
    val recentBook = ContactBook(
        people = listOf(
            SavedContact(id = "r-same", name = "综合联系人", emails = listOf("SAME@example.com"), vip = true),
            SavedContact(id = "r-user", name = "", emails = listOf("user@example.com"))
        ),
        hidden = setOf("user@example.com")
    )
    val visibleRecent = recentContacts(accounts, -1, recentBook)
    check(visibleRecent.size == 1)
    check(visibleRecent.single().name == "综合联系人")
    check(visibleRecent.single().address == "SAME@example.com")
    check(visibleRecent.single().key == "same@example.com")
    check(recentBook.lookup(visibleRecent.single().address)?.vip == true)
    check(recentContacts(accounts, -1, recentBook.hide("same@example.com")).isEmpty())
    check(recentContacts(accounts, -1).size == 2)
    val userVisible = recentContacts(accounts, -1, ContactBook(people = listOf(noName.copy(name = "", emails = listOf("user@example.com")))))
    check(userVisible.single { it.address == "user@example.com" }.name == "user@example.com")

    // Single trusted From extraction rejects lists, groups, controls and oversized input.
    val parsedContact = contactFrom("王明 <User@Example.COM>")
    check(parsedContact != null && parsedContact.name == "王明" && parsedContact.address == "User@Example.COM")
    check(contactFrom("plain@example.com")?.address == "plain@example.com")
    check(contactFrom("") == null && contactFrom("   ") == null)
    check(contactFrom("bad") == null)
    check(contactFrom("a@example.com, b@example.org") == null)
    check(contactFrom("Group: a@example.com;") == null)
    check(contactFrom("a@example.com\r\nBcc: b@example.org") == null)
    check(contactFrom("a@example.com\n") == null)
    check(contactFrom("a@example.com\u0000") == null)
    check(contactFrom("x".repeat(4097)) == null)

    // Independent LocalVault owner: save, reload full fields/VIP/aliases/hidden, replace, empty.
    val vault = LocalVault()
    check(loadContactBook(vault) == ContactBook())
    vault.write("app", "settings", "theme", "dark")
    vault.write("other-owner", "other_kind", "other-ref", "untouched")
    val rich = ContactBook(
        people = listOf(
            SavedContact(
                id = "p-zhang",
                name = "张三",
                emails = listOf("Zhang@Example.com", "zhang.work@example.org"),
                company = "拾信",
                note = "第一行\n第二行",
                phone = "13800000001",
                vip = true
            ),
            SavedContact(id = "p-anon", name = "", emails = listOf("anon@example.net"))
        ),
        hidden = setOf("hidden@example.com")
    )
    saveContactBook(vault, rich)
    val loaded = loadContactBook(vault)
    check(loaded == rich)
    check(loaded.people.first().emails == listOf("Zhang@Example.com", "zhang.work@example.org"))
    check(loaded.byEmail.keys == setOf("zhang@example.com", "zhang.work@example.org", "anon@example.net"))
    check(loaded.lookup("张三 <ZHANG@EXAMPLE.COM>")?.id == "p-zhang")
    check(loaded.lookup("张三 <ZHANG.WORK@example.org>")?.vip == true)
    check(loaded.byEmail["anon@example.net"]?.label == "anon@example.net")
    check(loaded.hidden == setOf("hidden@example.com"))
    check(vault.refs(CONTACT_BOOK_OWNER, CONTACT_BOOK_KIND) == listOf(CONTACT_BOOK_REF))
    check(vault.read("app", "settings", "theme") == "dark")
    check(vault.read("other-owner", "other_kind", "other-ref") == "untouched")
    // Saved email case survives a round trip; lookup and hidden keys remain lowercase.
    val caseBook = ContactBook(
        people = listOf(SavedContact(id = "p-case", emails = listOf("MiXeD@Example.COM"))),
        hidden = setOf("Hidden@Example.COM")
    )
    saveContactBook(vault, caseBook)
    val loadedCase = loadContactBook(vault)
    check(loadedCase.people.single().emails == listOf("MiXeD@Example.COM"))
    check(loadedCase.byEmail.keys == setOf("mixed@example.com"))
    check(loadedCase.hidden == setOf("hidden@example.com"))
    val richEdited = loaded.remove("p-zhang").upsert(
        SavedContact(id = "p-new", name = "李四", emails = listOf("li@example.com"), vip = true)
    )
    saveContactBook(vault, richEdited)
    check(loadContactBook(vault) == richEdited)
    check(loadContactBook(vault).people.none { it.id == "p-zhang" } && loadContactBook(vault).people.any { it.vip })
    saveContactBook(vault, ContactBook())
    check(loadContactBook(vault) == ContactBook())

    // Corrupt payloads fail closed and never overwrite/delete the stored row.
    val corruptVault = LocalVault()
    val badPayloads = listOf(
        "{not json",
        "[]",
        "{}",
        """{"version":2,"people":[],"hidden":[]}""",
        """{"version":1,"people":{},"hidden":[]}""",
        """{"version":1,"people":[{"id":"x","name":"A","emails":[]}],"hidden":[]}""",
        """{"version":1,"people":[{"id":"x","name":"A","emails":["not-an-email"]}],"hidden":[]}""",
        """{"version":1,"people":[{"id":"x","name":"A","emails":["a@example.com"]},{"id":"y","name":"B","emails":["A@EXAMPLE.COM"]}],"hidden":[]}""",
        """{"version":1,"people":[{"id":"x","name":"A","emails":["a@example.com"]},{"id":"x","name":"B","emails":["b@example.com"]}],"hidden":[]}""",
        """{"version":1,"people":[{"id":"x","name":"A","emails":[123]}],"hidden":[]}""",
        """{"version":1,"people":[{"id":"x","name":"A","emails":["a@example.com"]}],"hidden":["bad"]}"""
    )
    for (bad in badPayloads) {
        corruptVault.write(CONTACT_BOOK_OWNER, CONTACT_BOOK_KIND, CONTACT_BOOK_REF, bad)
        val message = expectStorageError { loadContactBook(corruptVault) }
        check(message.isNotEmpty())
        check(message.contains("联系人数据") || message.contains("损坏") || message.contains("版本") || message.contains("失败"))
        check(corruptVault.read(CONTACT_BOOK_OWNER, CONTACT_BOOK_KIND, CONTACT_BOOK_REF) == bad)
    }
    // Invalid book writes are rejected before touching the existing payload.
    corruptVault.write(CONTACT_BOOK_OWNER, CONTACT_BOOK_KIND, CONTACT_BOOK_REF, """{"version":1,"people":[],"hidden":[]}""")
    val validBefore = corruptVault.read(CONTACT_BOOK_OWNER, CONTACT_BOOK_KIND, CONTACT_BOOK_REF)
    val invalidBook = ContactBook(
        people = listOf(
            SavedContact(id = "dup-a", emails = listOf("dup@example.com")),
            SavedContact(id = "dup-b", emails = listOf("DUP@example.com"))
        )
    )
    check(expectIllegal { saveContactBook(corruptVault, invalidBook) }.contains("已属于"))
    check(corruptVault.read(CONTACT_BOOK_OWNER, CONTACT_BOOK_KIND, CONTACT_BOOK_REF) == validBefore)
    check(loadContactBook(corruptVault) == ContactBook())

    // Contact edit email rules: first non-blank row is default, edits preserve text,
    // blank rows never take default, and saving still trims/drops blank rows.
    val savedForEdit = SavedContact(
        id = "c-edit-rules",
        name = "编辑规则",
        emails = listOf("keep@example.com"),
        note = "原备注"
    )
    val savedForEditEmails = savedForEdit.emails
    val editedDrafts = contactEmailDrafts(savedForEditEmails).add()
    check(editedDrafts.values == listOf("keep@example.com", ""))
    check(editedDrafts.defaultIndex == 0 && editedDrafts.defaultId == editedDrafts.items[0].id)
    check(editedDrafts.makeDefaultById(editedDrafts.items[1].id) == editedDrafts)
    check(editedDrafts.removeById(editedDrafts.items[0].id).values == listOf(""))
    check(editedDrafts.removeById(editedDrafts.items[0].id).values.let(::contactEmailDefaultIndex) == -1)
    check(savedForEdit.emails == savedForEditEmails) // draft edits never mutate the saved contact

    check(contactEmailAddressesForSave(listOf("", "  ", " A@Example.COM ", "\t", "b@example.org"))
        == listOf("A@Example.COM", "b@example.org"))
    check(contactEmailAddressesForSave(listOf("", "   ")).isEmpty())
    check(contactEmailDefaultIndex(emptyList()) == -1)
    check(contactEmailDefaultIndex(listOf("", "  ")) == -1)
    check(contactEmailDefaultIndex(listOf("", "   ", "a@example.com", "b@example.org")) == 2)
    check(contactEmailDefaultIndex(listOf(" first@example.com ", "second@example.com")) == 0)

    // A single row is never removable; with multiple rows any row, including default, can go.
    val singleAddress = listOf("only@example.com")
    val singleBlank = listOf("")
    check(removeContactEmail(singleAddress, 0) == singleAddress)
    check(removeContactEmail(singleBlank, 0) == singleBlank)
    check(removeContactEmail(listOf("a@example.com", "b@example.org"), 5)
        == listOf("a@example.com", "b@example.org"))
    val leadingBlankDefault = listOf("", "a@example.com", "b@example.org")
    check(contactEmailDefaultIndex(leadingBlankDefault) == 1)
    val afterDeleteLeadingBlankDefault = removeContactEmail(leadingBlankDefault, 1)
    check(afterDeleteLeadingBlankDefault == listOf("", "b@example.org"))
    check(contactEmailDefaultIndex(afterDeleteLeadingBlankDefault) == 1)
    val defaultFirst = listOf("a@example.com", "", "b@example.org")
    val afterDeleteFirstDefault = removeContactEmail(defaultFirst, 0)
    check(afterDeleteFirstDefault == listOf("", "b@example.org"))
    check(contactEmailDefaultIndex(afterDeleteFirstDefault) == 1)
    val singleBlankLeft = removeContactEmail(afterDeleteFirstDefault, 1)
    check(singleBlankLeft == listOf(""))
    check(contactEmailDefaultIndex(singleBlankLeft) == -1)
    check(removeContactEmail(singleBlankLeft, 0) == singleBlankLeft)
    val keepDefault = removeContactEmail(listOf("a@example.com", "b@example.org", "c@example.com"), 2)
    check(keepDefault == listOf("a@example.com", "b@example.org"))
    check(contactEmailDefaultIndex(keepDefault) == 0)
    check(removeContactEmail(listOf("a@example.com", "b@example.org"), 0) == listOf("b@example.org"))

    // Make-default only moves a non-blank, non-default row; blanks/already-default are no-ops.
    val blankLeading = listOf("", "a@example.com", "b@example.org")
    check(makeContactEmailDefault(blankLeading, 0) == blankLeading)
    check(makeContactEmailDefault(blankLeading, 1) == blankLeading)
    check(makeContactEmailDefault(blankLeading, -1) == blankLeading)
    check(makeContactEmailDefault(blankLeading, 9) == blankLeading)
    val movedSecond = makeContactEmailDefault(blankLeading, 2)
    check(movedSecond == listOf("b@example.org", "", "a@example.com"))
    check(contactEmailDefaultIndex(movedSecond) == 0)
    check(blankLeading == listOf("", "a@example.com", "b@example.org"))
    check(makeContactEmailDefault(listOf("a@example.com", "b@example.org"), 0)
        == listOf("a@example.com", "b@example.org"))
    val spacedEmails = listOf(" A@Example.COM ", "", " b@example.org ")
    val movedSpaced = makeContactEmailDefault(spacedEmails, 2)
    check(movedSpaced == listOf(" b@example.org ", " A@Example.COM ", ""))
    check(spacedEmails == listOf(" A@Example.COM ", "", " b@example.org "))

    val addBase = listOf("", "a@example.com")
    val addedEmail = addContactEmail(addBase)
    check(addedEmail == listOf("", "a@example.com", ""))
    check(addBase == listOf("", "a@example.com"))
    check(addContactEmail(addBase, limit = 2) == addBase)
    check(addContactEmail(listOf("a@example.com"), limit = 1) == listOf("a@example.com"))
    val fullEmails = List(CONTACT_EMAIL_LIMIT) { "u$it@example.com" }
    check(addContactEmail(fullEmails) == fullEmails)

    // Stable draft ids survive add/update/move/delete so text-field state never jumps rows.
    val drafts = contactEmailDrafts(listOf("", " a@example.com ", "b@example.org"))
    val draftIds = drafts.items.map { it.id }
    check(draftIds.toSet().size == 3)
    check(drafts.defaultIndex == 1 && drafts.defaultId == drafts.items[1].id)
    val draftsAdded = drafts.add()
    check(draftsAdded.items.take(3).map { it.id } == draftIds)
    check(draftsAdded.items.last().value.isEmpty() && draftsAdded.items.last().id !in draftIds)
    check(draftsAdded.defaultIndex == 1 && draftsAdded.defaultId == drafts.defaultId)
    val draftsTyped = draftsAdded.updateById(draftsAdded.items.last().id, " new@example.org ")
    check(draftsTyped.items.last().value == " new@example.org ")
    check(draftsTyped.items.take(3).map { it.id } == draftIds)
    val movedId = draftsTyped.items[2].id
    val draftsMoved = draftsTyped.makeDefaultById(movedId)
    check(draftsMoved.items.first().id == movedId && draftsMoved.defaultId == movedId)
    check(draftsMoved.items.first().value == "b@example.org")
    check(draftsMoved.items.drop(1).map { it.id }
        == draftsTyped.items.filter { it.id != movedId }.map { it.id })
    check(draftsMoved.items.drop(1).map { it.value }
        == listOf("", " a@example.com ", " new@example.org "))
    val draftsRemovedDefault = draftsMoved.removeById(movedId)
    check(draftsRemovedDefault.defaultId == drafts.items[1].id)
    check(draftsRemovedDefault.defaultIndex == 1)
    check(draftsRemovedDefault.items.map { it.value }
        == listOf("", " a@example.com ", " new@example.org "))
    val draftsOneBlank = draftsRemovedDefault
        .removeById(drafts.items[1].id)
        .removeById(draftsTyped.items.last().id)
    check(draftsOneBlank.items.size == 1 && draftsOneBlank.items.single().id == drafts.items[0].id)
    check(draftsOneBlank.defaultIndex == -1 && draftsOneBlank.defaultId == null)
    check(draftsOneBlank.removeById(drafts.items[0].id) == draftsOneBlank)
    val draftsBlankAdded = draftsOneBlank.add()
    check(draftsBlankAdded.defaultIndex == -1 && draftsBlankAdded.defaultId == null)
    val draftsLastFilled = draftsBlankAdded.updateById(draftsBlankAdded.items.last().id, "last@example.org")
    check(draftsLastFilled.defaultIndex == 1 && draftsLastFilled.defaultId == draftsBlankAdded.items.last().id)
    check(draftsLastFilled.makeDefaultById(draftsLastFilled.items.first().id) == draftsLastFilled)
    check(contactEmailAddressesForSave(draftsLastFilled.values) == listOf("last@example.org"))
    check(draftsLastFilled.items.first().value.isEmpty()) // save filtering does not rewrite the live draft
    val draftsReplaced = drafts.replaceValues(
        listOf("x@example.org", " a@example.com ", "b@example.org", "y@example.org")
    )
    check(draftsReplaced.items.take(3).map { it.id } == draftIds)
    check(draftsReplaced.items.last().id !in draftIds)
    check(draftsReplaced.values == listOf("x@example.org", " a@example.com ", "b@example.org", "y@example.org"))
    check(drafts.values == listOf("", " a@example.com ", "b@example.org"))
    var draftsAtLimit = contactEmailDrafts(emptyList())
    repeat(CONTACT_EMAIL_LIMIT) { draftsAtLimit = draftsAtLimit.add() }
    check(draftsAtLimit.items.size == CONTACT_EMAIL_LIMIT)
    check(draftsAtLimit.add() == draftsAtLimit)

    println("Contacts: names, addresses, latest per sender, scope, own addresses, invalid headers, stable keys and refresh signature OK")
    println("Contacts: local VIP CRUD, labels, aliases, normalization, hiding, injection, vault reload/corruption checks OK")
    println("Contacts: compact edit email rules, default shift, blank handling, stable row ids and save filtering OK")
}
