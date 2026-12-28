package app.shixin.mail

fun main() {
    fun saved(
        id: String,
        name: String,
        emails: List<String>,
        vip: Boolean = false,
        company: String = "",
        note: String = ""
    ) = SavedContact(id = id, name = name, emails = emails, company = company, note = note, vip = vip)

    fun recent(name: String, address: String) = MailContact(name, address)

    fun entriesOf(model: ContactListModel) = model.entries

    fun headersOf(model: ContactListModel) = model.entries.filterIsInstance<HeaderEntry>()

    check(CONTACT_INDEX_MIN_PEOPLE == 8)

    // Notification classification is conservative and only looks at explicit local-parts.
    val notificationTrue = listOf(
        "noreply@example.com",
        "NO-REPLY@Example.COM",
        "do-not-reply@example.net",
        "Do_Not_Reply@example.org",
        "donotreply@example.org",
        "no.reply@example.org",
        "noreply+tag@example.com",
        "Service <noreply@example.com>",
        " noreply@example.com "
    )
    for (address in notificationTrue) {
        check(isNotificationAddress(address)) { "expected notification address: $address" }
    }
    val notificationFalse = listOf(
        "",
        "not-an-email",
        "noreply@",
        "@example.com",
        "notify@example.com",
        "notifications@example.com",
        "notification@example.com",
        "noreply-team@example.com",
        "no-replyx@example.com",
        "noreply.fan@example.com",
        "mynoreply@example.com",
        "notno-reply@example.com",
        "reply@example.com",
        "support@noreply.example.com",
        "sender@noreply.com",
        "notify-noreply@example.com",
        "user+notify@example.com",
        "noreply <user@example.com>",
        "Service <notify@example.com>"
    )
    for (address in notificationFalse) {
        check(!isNotificationAddress(address)) { "false positive notification address: $address" }
    }

    val book = ContactBook(
        people = listOf(
            saved(
                "vip-a",
                "Alice",
                listOf("Alice@Example.COM", "alice.work@example.org"),
                vip = true,
                company = "Acme",
                note = "核心"
            ),
            saved("bob", "Bob", listOf("bob@example.com")),
            saved("carol", "Carol", listOf("carol@example.com"), vip = true)
        )
    )
    val savedIndex = indexSavedContacts(book.people)
    val recentInput = listOf(
        recent("同名", "same1@example.com"),
        recent("同名", "same2@example.com"),
        recent("Old Label", "ALICE@example.com"),
        recent("Duplicate Case", " alice@example.com "),
        recent("Hidden Sender", "hidden@example.com"),
        recent("Bob Sender", "bob@example.com"),
        recent("No Reply", "noreply@example.com"),
        recent("Notify", "notify@example.com")
    )
    val hidden = setOf(" Hidden@Example.COM ")
    val recentRows = indexRecentContacts(recentInput, book)

    // Recent rows dedupe by normalized address only; same names never merge.
    check(recentRows.size == 7) { "normalized recent count should be 7, got ${recentRows.size}" }
    check(recentRows.map { it.addressKey }.distinct().size == recentRows.size)
    check(recentRows.count { it.label == "同名" } == 2)
    val aliceRecent = recentRows.first { it.addressKey == "alice@example.com" }
    check(aliceRecent.label == "Alice")
    check(aliceRecent.vip && aliceRecent.savedId == "vip-a")
    check(aliceRecent.address == "ALICE@example.com")
    check(!aliceRecent.notification)
    check(recentRows.first { it.addressKey == "noreply@example.com" }.notification)
    check(!recentRows.first { it.addressKey == "notify@example.com" }.notification)

    val savedAliases = savedEmailKeys(book.people)
    check(savedAliases == setOf(
        "alice@example.com",
        "alice.work@example.org",
        "bob@example.com",
        "carol@example.com"
    ))

    // Recent list excludes hidden addresses and every saved email alias.
    val visibleRecent = filterRecentContacts(recentRows, hidden, "", savedAliases)
    check(visibleRecent.size == 4) { "unsaved recent count should be 4, got ${visibleRecent.size}" }
    check(visibleRecent.map { it.addressKey } == listOf(
        "same1@example.com",
        "same2@example.com",
        "noreply@example.com",
        "notify@example.com"
    ))
    check(visibleRecent.none { it.addressKey == "hidden@example.com" })
    check(visibleRecent.none { it.addressKey in savedAliases })
    check(visibleRecent.count { it.label == "同名" } == 2)
    check(visibleRecent.size == 4)
    check(filterRecentContacts(recentRows, hidden, "同名", savedAliases).size == 2)
    check(filterRecentContacts(recentRows, hidden, "SAME2", savedAliases).single().addressKey == "same2@example.com")
    check(filterRecentContacts(recentRows, hidden, "hidden", savedAliases).isEmpty())
    check(filterRecentContacts(recentRows, hidden, "alice", savedAliases).isEmpty())
    check(filterRecentContacts(recentRows, hidden, "bob", savedAliases).isEmpty())
    check(filterRecentContacts(recentRows, hidden, "noreply", savedAliases).single().addressKey == "noreply@example.com")
    // A stale row without savedId is still excluded when its address is a saved alias.
    val staleAliasRow = aliceRecent.copy(savedId = null, vip = false)
    check(filterRecentContacts(recentRows + staleAliasRow, hidden, "", savedAliases)
        .none { it.addressKey == "alice@example.com" })

    val model = buildContactListModel(
        savedIndex,
        recentRows,
        hidden,
        "",
        accountsEmpty = false,
        ready = true,
        error = null,
        indexReady = true
    )
    val headers = headersOf(model)
    check(headers.map { it.title } == listOf("最近联系人", "VIP 联系人", "全部联系人"))
    check(headers[0].meta == "4") { "recent section counts deduped unsaved, non-hidden addresses" }
    check(headers[0].actionKey == ContactAction.TOGGLE_RECENT)
    check(headers[0].actionLabel == "收起")
    check(headers[1].meta == "2" && headers[1].vip)
    check(headers[2].meta == "3") { "all section counts every saved person including VIP aliases once" }

    val recentHeaderAt = model.entries.indexOfFirst { it.key == "h:recent" }
    val vipHeaderAt = model.entries.indexOfFirst { it.key == "h:vip" }
    val allHeaderAt = model.entries.indexOfFirst { it.key == "h:all" }
    check(recentHeaderAt >= 0 && vipHeaderAt > recentHeaderAt && allHeaderAt > vipHeaderAt)

    val recentSection = model.entries.subList(recentHeaderAt + 1, vipHeaderAt).filterIsInstance<RowEntry>()
    check(recentSection.size == 4) { "expanded recent section must show every unsaved recent address" }
    check(recentSection.map { normalizeContactAddress(it.address) } ==
        listOf("same1@example.com", "same2@example.com", "noreply@example.com", "notify@example.com"))
    check(recentSection.count { it.name == "同名" } == 2)
    check(recentSection.filter { it.name == "同名" }.map { it.key }.toSet().size == 2)
    check(recentSection.all { it.recent && it.savedId == null && !it.vip })
    check(recentSection.none { normalizeContactAddress(it.address) in savedAliases })
    check(recentSection.none { normalizeContactAddress(it.address) == "hidden@example.com" })
    check(recentSection.first().first && recentSection.last().last)

    val vipSection = model.entries.subList(vipHeaderAt + 1, allHeaderAt).filterIsInstance<RowEntry>()
    check(vipSection.size == 2)
    check(vipSection.all { it.vip && it.savedId != null && !it.recent })
    check(vipSection.mapNotNull { it.savedId }.toSet() == setOf("vip-a", "carol"))
    check(vipSection.first().first && vipSection.last().last)

    val savedSection = model.entries.drop(allHeaderAt + 1).filterIsInstance<RowEntry>()
    check(savedSection.size == 3) { "all contacts must include every saved person including VIP" }
    check(savedSection.mapNotNull { it.savedId }.toSet() == setOf("vip-a", "bob", "carol"))
    check(savedSection.count { it.vip } == 2)
    check(savedSection.none { it.recent })
    check(savedSection.first().first && savedSection.last().last)
    check(model.entries.filterIsInstance<RowEntry>().none {
        normalizeContactAddress(it.address) == "hidden@example.com"
    })
    check(model.entries.filterIsInstance<RowEntry>().none {
        normalizeContactAddress(it.address) in savedAliases && it.recent
    })
    check(headers.filter { it.actionLabel != null }.map { it.actionLabel } == listOf("收起"))
    check(headers.filter { it.actionKey != null }.map { it.actionKey } == listOf(ContactAction.TOGGLE_RECENT))

    // Pure fold state: default expanded, toggles collapsed/expanded labels.
    var fold = ContactRecentFoldState()
    check(!fold.collapsed && fold.actionLabel == "收起")
    fold = fold.toggle()
    check(fold.collapsed && fold.actionLabel == "展开")
    fold = fold.toggle()
    check(!fold.collapsed && fold.actionLabel == "收起")

    // Persisted fold preference: expanded by default and stored under a stable key so
    // an existing install keeps reading the same SharedPreferences entry.
    check(!CONTACT_RECENT_FOLD_DEFAULT)
    check(CONTACT_RECENT_FOLD_KEY == "contactRecentCollapsed")
    check(ContactRecentFoldState(collapsed = CONTACT_RECENT_FOLD_DEFAULT).actionLabel == "收起")
    // A restored preference (collapsed = true read back from SharedPreferences) must
    // show the 展开 action and keep every recent row hidden.
    val restoredFold = ContactRecentFoldState(collapsed = true)
    check(restoredFold.collapsed && restoredFold.actionLabel == "展开")
    val restoredCollapsedModel = buildContactListModel(
        savedIndex, recentRows, hidden, "",
        accountsEmpty = false, ready = true, error = null, indexReady = true,
        recentCollapsed = restoredFold.collapsed
    )
    check(headersOf(restoredCollapsedModel).first { it.key == "h:recent" }.actionLabel == "展开")
    check(restoredCollapsedModel.entries.filterIsInstance<RowEntry>().none { it.recent })
    check(restoredCollapsedModel.entries.none { it.key.startsWith("recent:") })

    // Collapsed recent section keeps its header/action and hides only recent rows.
    val collapsedModel = buildContactListModel(
        savedIndex, recentRows, hidden, "",
        accountsEmpty = false, ready = true, error = null, indexReady = true,
        recentCollapsed = true
    )
    val collapsedHeaders = headersOf(collapsedModel)
    check(collapsedHeaders.map { it.title } == listOf("最近联系人", "VIP 联系人", "全部联系人"))
    check(collapsedHeaders[0].meta == "4")
    check(collapsedHeaders[0].actionKey == ContactAction.TOGGLE_RECENT)
    check(collapsedHeaders[0].actionLabel == "展开")
    val collapsedRecentAt = collapsedModel.entries.indexOfFirst { it.key == "h:recent" }
    val collapsedVipAt = collapsedModel.entries.indexOfFirst { it.key == "h:vip" }
    check(collapsedRecentAt >= 0 && collapsedVipAt > collapsedRecentAt)
    check(collapsedModel.entries.subList(collapsedRecentAt + 1, collapsedVipAt).isEmpty())
    check(collapsedModel.entries.filterIsInstance<RowEntry>().none { it.recent })
    check(collapsedModel.entries.filterIsInstance<RowEntry>().size == 5) { "VIP and all rows stay visible when recent collapses" }
    val collapsedRecentOnly = buildContactListModel(
        emptyList(), recentRows, hidden, "",
        accountsEmpty = false, ready = true, error = null, indexReady = true,
        recentCollapsed = true
    )
    check(collapsedRecentOnly.entries.filterIsInstance<HeaderEntry>().single().let {
        it.key == "h:recent" && it.actionLabel == "展开" && it.meta == "4"
    })
    check(collapsedRecentOnly.entries.filterIsInstance<RowEntry>().isEmpty())
    check(collapsedRecentOnly.entries.none { it is MessageEntry })
    val reexpandedModel = buildContactListModel(
        savedIndex, recentRows, hidden, "",
        accountsEmpty = false, ready = true, error = null, indexReady = true,
        recentCollapsed = false
    )
    check(reexpandedModel.entries.filterIsInstance<RowEntry>().count { it.recent } == 4)

    // Home search includes VIP saved contacts and excludes saved aliases from recent hits.
    val searchModel = buildContactListModel(
        savedIndex, recentRows, hidden, "同名",
        accountsEmpty = false, ready = true, error = null, indexReady = true
    )
    val searchHeader = headersOf(searchModel).single()
    check(searchHeader.key == "h:search" && searchHeader.title == "搜索结果" && searchHeader.meta == "2")
    val searchHits = searchModel.entries.filterIsInstance<RowEntry>()
    check(searchHits.size == 2 && searchHits.all { it.name == "同名" })
    check(searchHits[0].key != searchHits[1].key)

    val aliceSearch = buildContactListModel(
        savedIndex, recentRows, hidden, "Alice",
        accountsEmpty = false, ready = true, error = null, indexReady = true
    )
    val aliceHits = aliceSearch.entries.filterIsInstance<RowEntry>()
    check(aliceHits.size == 1) { "saved VIP search hit should not duplicate its recent alias" }
    check(aliceHits.single().savedId == "vip-a" && aliceHits.single().vip && !aliceHits.single().recent)

    val aliasSearch = buildContactListModel(
        savedIndex, recentRows, hidden, "alice.work",
        accountsEmpty = false, ready = true, error = null, indexReady = true
    )
    check(aliasSearch.entries.filterIsInstance<RowEntry>().single().savedId == "vip-a")

    val bobSearch = buildContactListModel(
        savedIndex, recentRows, hidden, "bob",
        accountsEmpty = false, ready = true, error = null, indexReady = true
    )
    check(bobSearch.entries.filterIsInstance<RowEntry>().single().savedId == "bob")

    // Broad search keeps one saved hit per identity (incl VIP) and only unsaved recent hits.
    val broadSearch = buildContactListModel(
        savedIndex, recentRows, hidden, "example",
        accountsEmpty = false, ready = true, error = null, indexReady = true
    )
    val broadHits = broadSearch.entries.filterIsInstance<RowEntry>()
    check(broadHits.size == 7)
    check(broadHits.map { it.key }.distinct().size == broadHits.size)
    check(broadHits.count { it.savedId == "vip-a" } == 1)
    check(broadHits.mapNotNull { it.savedId }.toSet() == setOf("vip-a", "bob", "carol"))
    check(broadHits.filter { it.recent }.map { normalizeContactAddress(it.address) }.toSet() ==
        setOf("same1@example.com", "same2@example.com", "noreply@example.com", "notify@example.com"))

    val notifySearch = buildContactListModel(
        savedIndex, recentRows, hidden, "notify",
        accountsEmpty = false, ready = true, error = null, indexReady = true
    )
    check(notifySearch.entries.filterIsInstance<RowEntry>().single().let {
        it.savedId == null && normalizeContactAddress(it.address) == "notify@example.com"
    })

    val hiddenSearch = buildContactListModel(
        savedIndex, recentRows, hidden, "hidden@example.com",
        accountsEmpty = false, ready = true, error = null, indexReady = true
    )
    check(hiddenSearch.entries.single() is MessageEntry)
    val notReadySearch = buildContactListModel(
        emptyList(), emptyList(), emptySet(), "missing",
        accountsEmpty = false, ready = true, error = null, indexReady = true,
        recentReady = false
    )
    check(notReadySearch.entries.isEmpty()) { "search empty state must wait for recentReady" }

    // Saved people with the same name but different addresses stay separate rows.
    val sameNameBook = ContactBook(
        people = listOf(
            saved("same-a", "同名", listOf("same-a@example.com")),
            saved("same-b", "同名", listOf("same-b@example.com"))
        )
    )
    val sameNameModel = buildContactListModel(
        indexSavedContacts(sameNameBook.people), emptyList(), emptySet(), "",
        accountsEmpty = false, ready = true, error = null, indexReady = true
    )
    check(sameNameModel.entries.filterIsInstance<RowEntry>().count { it.name == "同名" } == 2)
    check(headersOf(sameNameModel).single().meta == "2")

    // VIP toggling updates the VIP section and the all-contacts duplicate; empty VIP hides.
    val promotedBook = book.withRowVipToggled(savedSection.single { it.savedId == "bob" })
    check(promotedBook.people.single { it.id == "bob" }.vip)
    val promotedModel = buildContactListModel(
        indexSavedContacts(promotedBook.people), recentRows, hidden, "",
        accountsEmpty = false, ready = true, error = null, indexReady = true
    )
    val promotedHeaders = headersOf(promotedModel)
    check(promotedHeaders.map { it.title } == listOf("最近联系人", "VIP 联系人", "全部联系人"))
    check(promotedHeaders[0].meta == "4")
    check(promotedHeaders[1].meta == "3")
    check(promotedHeaders[2].meta == "3")
    val promotedVipIds = promotedModel.entries
        .drop(promotedModel.entries.indexOfFirst { it.key == "h:vip" } + 1)
        .takeWhile { it.key != "h:all" }
        .filterIsInstance<RowEntry>()
        .mapNotNull { it.savedId }
    check(promotedVipIds.toSet() == setOf("vip-a", "bob", "carol"))
    val promotedAllIds = promotedModel.entries
        .drop(promotedModel.entries.indexOfFirst { it.key == "h:all" } + 1)
        .filterIsInstance<RowEntry>()
        .mapNotNull { it.savedId }
    check(promotedAllIds.toSet() == setOf("vip-a", "bob", "carol"))

    val aliceVipRow = vipSection.first { it.savedId == "vip-a" }
    val demotedBook = book.withRowVipToggled(aliceVipRow)
    check(!demotedBook.people.single { it.id == "vip-a" }.vip)
    val demotedModel = buildContactListModel(
        indexSavedContacts(demotedBook.people), recentRows, hidden, "",
        accountsEmpty = false, ready = true, error = null, indexReady = true
    )
    val demotedHeaders = headersOf(demotedModel)
    check(demotedHeaders.map { it.title } == listOf("最近联系人", "VIP 联系人", "全部联系人"))
    check(demotedHeaders[0].meta == "4")
    check(demotedHeaders[1].meta == "1")
    check(demotedHeaders[2].meta == "3")
    val demotedVipIds = demotedModel.entries
        .drop(demotedModel.entries.indexOfFirst { it.key == "h:vip" } + 1)
        .takeWhile { it.key != "h:all" }
        .filterIsInstance<RowEntry>()
        .mapNotNull { it.savedId }
    check(demotedVipIds == listOf("carol"))
    val demotedSavedRows = demotedModel.entries
        .drop(demotedModel.entries.indexOfFirst { it.key == "h:all" } + 1)
        .filterIsInstance<RowEntry>()
    check(demotedSavedRows.mapNotNull { it.savedId }.toSet() == setOf("vip-a", "bob", "carol"))
    check(demotedSavedRows.count { it.vip } == 1)

    // Empty VIP section is hidden; all-VIP book still shows all contacts.
    val noVipBook = ContactBook(people = listOf(saved("bob", "Bob", listOf("bob@example.com"))))
    val noVip = buildContactListModel(
        indexSavedContacts(noVipBook.people), emptyList(), emptySet(), "",
        accountsEmpty = false, ready = true, error = null, indexReady = true
    )
    check(headersOf(noVip).map { it.title } == listOf("全部联系人"))
    check(entriesOf(noVip).none { it.key == "h:vip" })
    check(headersOf(noVip).single().meta == "1")

    val allVipBook = ContactBook(
        people = listOf(saved("carol", "Carol", listOf("carol@example.com"), vip = true))
    )
    val allVip = buildContactListModel(
        indexSavedContacts(allVipBook.people), emptyList(), emptySet(), "",
        accountsEmpty = false, ready = true, error = null, indexReady = true
    )
    check(headersOf(allVip).map { it.title } == listOf("VIP 联系人", "全部联系人"))
    check(entriesOf(allVip).count { it.key == "h:all" } == 1)
    val allVipAllRows = entriesOf(allVip)
        .drop(entriesOf(allVip).indexOfFirst { it.key == "h:all" } + 1)
        .filterIsInstance<RowEntry>()
    check(allVipAllRows.single().savedId == "carol" && allVipAllRows.single().vip)

    // Recent section hides when every sender is saved or hidden, even when collapsed.
    val onlySavedRecent = indexRecentContacts(
        listOf(recent("Alice", "alice@example.com"), recent("Bob", "bob@example.com"), recent("Hidden", "hidden@example.com")),
        book
    )
    val noRecentModel = buildContactListModel(
        savedIndex, onlySavedRecent, hidden, "",
        accountsEmpty = false, ready = true, error = null, indexReady = true,
        recentCollapsed = true
    )
    check(headersOf(noRecentModel).map { it.title } == listOf("VIP 联系人", "全部联系人"))
    check(noRecentModel.entries.none { it.key == "h:recent" })
    check(noRecentModel.entries.filterIsInstance<RowEntry>().none { it.recent })

    // Custom-domain addresses resolve as notice without an inbox cache entry, while
    // manual normal overrides remove them. The home page must build its notified set
    // from resolver.isNotice over visible addresses, not only noticeAddresses.
    val customDomainResolver = buildNoticeResolver(emptyList(), NoticeOverrides())
    check(customDomainResolver.isNotice("ordinary@company.example"))
    check("ordinary@company.example" !in customDomainResolver.noticeAddresses)
    val manualNormalResolver = buildNoticeResolver(
        emptyList(),
        NoticeOverrides(mapOf("ordinary@company.example" to false))
    )
    check(!manualNormalResolver.isNotice("ordinary@company.example"))
    check(manualNormalResolver.noticeAddresses.isEmpty())
    val manualNoticeResolver = buildNoticeResolver(
        emptyList(),
        NoticeOverrides(mapOf("friend@gmail.com" to true))
    )
    check(manualNoticeResolver.isNotice("friend@gmail.com"))
    check(manualNoticeResolver.noticeAddresses == setOf("friend@gmail.com"))

    // Notification flags come from the resolver's notified address set for both
    // saved and unsaved rows; the old local-part classifier is not read as stale UI state.
    val notifyBook = ContactBook(
        people = listOf(saved("saved-notify", "No Reply", listOf("noreply@example.com")))
    )
    val notifyRecent = indexRecentContacts(
        listOf(
            recent("Service", "noreply@example.com"),
            recent("Notify", "notify@example.com"),
            recent("Do Not", "do-not-reply@example.org")
        ),
        notifyBook
    )
    val notified = setOf("noreply@example.com", " NOTIFY@Example.COM ")
    val notifyModel = buildContactListModel(
        indexSavedContacts(notifyBook.people), notifyRecent, emptySet(), "",
        accountsEmpty = false, ready = true, error = null, indexReady = true,
        notified = notified
    )
    val notifyRows = notifyModel.entries.filterIsInstance<RowEntry>()
    val notifySaved = notifyRows.first { !it.recent && normalizeContactAddress(it.address) == "noreply@example.com" }
    check(notifySaved.notification && notifySaved.savedId == "saved-notify")
    val notifyUnsaved = notifyRows.first { it.recent && normalizeContactAddress(it.address) == "notify@example.com" }
    check(notifyUnsaved.notification && notifyUnsaved.savedId == null)
    val notifyAutoOnly = notifyRows.first { it.recent && normalizeContactAddress(it.address) == "do-not-reply@example.org" }
    check(!notifyAutoOnly.notification) { "auto classifier must not mark a row without resolver notice set" }
    check(notifyRows.none { it.recent && normalizeContactAddress(it.address) == "noreply@example.com" }) {
        "saved alias is excluded from recent rows"
    }

    val clearedNoticeModel = buildContactListModel(
        indexSavedContacts(notifyBook.people), notifyRecent, emptySet(), "",
        accountsEmpty = false, ready = true, error = null, indexReady = true,
        notified = emptySet()
    )
    check(clearedNoticeModel.entries.filterIsInstance<RowEntry>().none { it.notification })

    val notifySearchModel = buildContactListModel(
        indexSavedContacts(notifyBook.people), notifyRecent, emptySet(), "notify",
        accountsEmpty = false, ready = true, error = null, indexReady = true,
        notified = notified
    )
    check(notifySearchModel.entries.filterIsInstance<RowEntry>().single().notification)
    val savedNotifySearch = buildContactListModel(
        indexSavedContacts(notifyBook.people), notifyRecent, emptySet(), "noreply",
        accountsEmpty = false, ready = true, error = null, indexReady = true,
        notified = notified
    )
    check(savedNotifySearch.entries.filterIsInstance<RowEntry>().single().let {
        it.savedId == "saved-notify" && it.notification
    })

    // Fewer than 8 saved people: one continuous card, no letter headers or side index.
    val seven = (0 until 7).map { index ->
        saved("s$index", "${'A' + index} User", listOf("s$index@example.com"))
    }
    val sevenModel = buildContactListModel(
        indexSavedContacts(seven), emptyList(), emptySet(), "",
        accountsEmpty = false, ready = true, error = null, indexReady = true
    )
    check(headersOf(sevenModel).map { it.title } == listOf("全部联系人"))
    check(sevenModel.entries.none { it.key.startsWith("g:") })
    check(sevenModel.anchors.isEmpty() && !sevenModel.showIndex)
    val sevenRows = sevenModel.entries.filterIsInstance<RowEntry>()
    check(sevenRows.size == 7)
    check(sevenRows.first().first && sevenRows.last().last)
    check(sevenRows.drop(1).dropLast(1).all { !it.first && !it.last })

    // At the existing 8-person threshold, pinyin letter groups and the side index activate.
    val eight = (0 until 8).map { index ->
        saved("p$index", "${'A' + index} User", listOf("p$index@example.com"))
    }
    val eightModel = buildContactListModel(
        indexSavedContacts(eight), emptyList(), emptySet(), "",
        accountsEmpty = false, ready = true, error = null, indexReady = true
    )
    val eightHeaders = headersOf(eightModel)
    check(eightHeaders.map { it.title } == listOf("全部联系人", "A", "B", "C", "D", "E", "F", "G", "H"))
    check(eightHeaders.filter { it.anchor != null }.map { it.anchor } == listOf("A", "B", "C", "D", "E", "F", "G", "H"))
    check(eightModel.anchors.size == 8 && eightModel.showIndex)
    check(eightModel.entries.filterIsInstance<RowEntry>().size == 8)

    // Loading states insert no status hint and no empty state; storage errors stay visible.
    val loadingModel = buildContactListModel(
        emptyList(), emptyList(), emptySet(), "",
        accountsEmpty = true, ready = false, error = null, indexReady = false
    )
    check(loadingModel.entries.isEmpty()) { "initial loading must not show status hints or empty state" }
    val indexingModel = buildContactListModel(
        emptyList(), emptyList(), emptySet(), "",
        accountsEmpty = false, ready = true, error = null, indexReady = false
    )
    check(indexingModel.entries.isEmpty()) { "indexing must not show status hints or empty state" }
    val notRecentReadyModel = buildContactListModel(
        emptyList(), emptyList(), emptySet(), "",
        accountsEmpty = false, ready = true, error = null, indexReady = true,
        recentReady = false
    )
    check(notRecentReadyModel.entries.isEmpty()) { "empty state must wait for recentReady" }
    // No rows means the page renders zero LazyColumn items: the trailing "end" spacer
    // is only added when the model has entries, so a cold-start empty list cannot
    // anchor the first real rows to the bottom of the list.
    val emptyModel = buildContactListModel(
        emptyList(), emptyList(), emptySet(), "",
        accountsEmpty = false, ready = false, error = null, indexReady = false
    )
    check(emptyModel.entries.isEmpty())
    check(emptyModel.anchors.isEmpty() && !emptyModel.showIndex)
    val emptyReadyModel = buildContactListModel(
        emptyList(), emptyList(), emptySet(), "",
        accountsEmpty = true, ready = true, error = null, indexReady = true
    )
    check(emptyReadyModel.entries.none { it.key == "end" })
    check(emptyReadyModel.entries.single() is MessageEntry)
    val retainedSaved = buildContactListModel(
        indexSavedContacts(noVipBook.people), emptyList(), emptySet(), "",
        accountsEmpty = false, ready = true, error = null, indexReady = true,
        recentReady = false
    )
    check(headersOf(retainedSaved).map { it.title } == listOf("全部联系人"))
    check(retainedSaved.entries.none { it is MessageEntry })
    val trulyEmpty = buildContactListModel(
        emptyList(), emptyList(), emptySet(), "",
        accountsEmpty = false, ready = true, error = null, indexReady = true,
        recentReady = true
    )
    check(trulyEmpty.entries.filterIsInstance<MessageEntry>().single().let {
        it.key == "msg:empty" && it.primaryKey == ContactAction.NEW &&
            it.primaryLabel == "新建联系人" && it.secondaryKey == null && it.secondaryLabel == null
    })
    val trulyEmptyNoAccounts = buildContactListModel(
        emptyList(), emptyList(), emptySet(), "",
        accountsEmpty = true, ready = true, error = null, indexReady = true,
        recentReady = true
    )
    check(trulyEmptyNoAccounts.entries.filterIsInstance<MessageEntry>().single().let {
        it.key == "msg:empty" && it.primaryKey == null && it.primaryLabel == null &&
            it.secondaryKey == ContactAction.MAILBOXES && it.secondaryLabel == "我的邮箱"
    })
    val noAccountSearchEmpty = buildContactListModel(
        emptyList(), emptyList(), emptySet(), "missing",
        accountsEmpty = true, ready = true, error = null, indexReady = true
    )
    check(noAccountSearchEmpty.entries.filterIsInstance<MessageEntry>().single().let {
        it.key == "msg:search-empty" && it.primaryKey == null && it.primaryLabel == null &&
            it.secondaryKey == ContactAction.MAILBOXES && it.secondaryLabel == "我的邮箱"
    })
    val accountSearchEmpty = buildContactListModel(
        emptyList(), emptyList(), emptySet(), "missing",
        accountsEmpty = false, ready = true, error = null, indexReady = true
    )
    check(accountSearchEmpty.entries.filterIsInstance<MessageEntry>().single().let {
        it.key == "msg:search-empty" && it.primaryKey == null && it.secondaryKey == null
    })
    check(!canCreateContact(0) && canCreateContact(1))
    check(!contactSaveAllowed(canCreate = false, isNew = true))
    check(contactSaveAllowed(canCreate = false, isNew = false))
    check(contactSaveAllowed(canCreate = true, isNew = true))
    check(contactCreateDeniedMessage(false) == CONTACT_CREATE_NEEDS_ACCOUNT)
    check(contactCreateDeniedMessage(true) == null)
    check(shouldCloseNewContactDraft(false, isNewDraft = true))
    check(!shouldCloseNewContactDraft(false, isNewDraft = false))
    check(!shouldCloseNewContactDraft(true, isNewDraft = true))

    val errorModel = buildContactListModel(
        emptyList(), emptyList(), emptySet(), "",
        accountsEmpty = true, ready = true, error = " 读取失败 ", indexReady = true
    )
    val errorEntry = errorModel.entries.filterIsInstance<StatusEntry>().single()
    check(errorEntry.error && errorEntry.text == "读取失败" && !errorEntry.showRetry && errorEntry.showClear)
    val loadErrorModel = buildContactListModel(
        emptyList(), emptyList(), emptySet(), "",
        accountsEmpty = true, ready = false, error = "加载失败", indexReady = false
    )
    val loadErrorEntry = loadErrorModel.entries.filterIsInstance<StatusEntry>().single()
    check(loadErrorEntry.error && loadErrorEntry.showRetry && !loadErrorEntry.showClear)
    check(loadErrorModel.entries.none { it is MessageEntry })
    check(loadErrorEntry.text == "加载失败")

    // VIP toggling stays pure and works for unsaved recent rows.
    val toggleRow = RowEntry(
        key = "recent:noreply@example.com",
        name = "No Reply",
        address = "noreply@example.com",
        summary = "noreply@example.com",
        vip = false,
        savedId = null,
        recent = true,
        notification = true,
        first = true,
        last = true
    )
    val toggledBook = ContactBook().withRowVipToggled(toggleRow)
    val created = toggledBook.people.single()
    check(created.vip && created.name == "No Reply" && created.emails == listOf("noreply@example.com"))
    val toggledOff = toggledBook.withRowVipToggled(toggleRow.copy(savedId = created.id, vip = true))
    check(toggledOff.people.single().let { it.id == created.id && !it.vip })

    // Source validation: equal-content copies stay ready under structural effect keys.
    val sourcePeople = listOf(
        saved("src-a", "Alice", listOf("alice@example.com")),
        saved("src-b", "Bob", listOf("bob@example.com"))
    )
    val sourceBook = ContactBook(sourcePeople)
    val sourceSaved = indexSavedContacts(sourcePeople)
    val sourceRecent = listOf(
        recent("Alice Sender", "alice@example.com"),
        recent("Bob Sender", "bob@example.com")
    )
    val sourceRecentRows = indexRecentContacts(sourceRecent, sourceBook)
    val equalPeopleCopy = sourcePeople.map { it.copy() }
    check(equalPeopleCopy == sourcePeople && equalPeopleCopy !== sourcePeople)
    val equalRecentCopy = sourceRecent.map { it.copy() }
    check(equalRecentCopy == sourceRecent && equalRecentCopy !== sourceRecent)
    check(savedIndexForSource(sourcePeople, sourceSaved, equalPeopleCopy) === sourceSaved)
    val equalRecentReady = recentIndexForSource(
        sourceRecent, sourcePeople, sourceRecentRows, equalRecentCopy, ContactBook(equalPeopleCopy)
    )
    check(equalRecentReady === sourceRecentRows)

    // Scope identity distinguishes accounts/slots but tolerates equal-content copies.
    val scopeAccounts = listOf(
        Account(0, "self0@example.com", false, 0L, emptyList()),
        Account(1, "self1@example.com", false, 0L, emptyList())
    )
    val scopeCopy = scopeAccounts.map {
        Account(it.slot, it.address, it.more, it.last, it.messages.toList())
    }
    check(scopeAccounts == scopeCopy && scopeAccounts !== scopeCopy)
    check(contactScopeKey(scopeAccounts, -1) == contactScopeKey(scopeCopy, -1))
    check(contactScopeKey(scopeAccounts, 0) == contactScopeKey(scopeCopy, 0))
    check(contactScopeKey(scopeAccounts, 0) != contactScopeKey(scopeAccounts, 1))
    check(contactScopeKey(scopeAccounts, -1) != contactScopeKey(scopeAccounts.take(1), -1))

    // Scope-aware recent mapping retains same-scope rows across tab switches,
    // rejects another scope, and remaps changed content or book revisions.
    val sameScopeReady = recentRowsForScope(
        "all", "all", sourceRecent, sourcePeople, sourceRecentRows,
        equalRecentCopy, true, ContactBook(equalPeopleCopy)
    )
    check(sameScopeReady === sourceRecentRows) { "same scope/content copy must not reset recent index" }
    val sameScopeNotReady = recentRowsForScope(
        "all", "all", sourceRecent, sourcePeople, sourceRecentRows,
        emptyList(), false, sourceBook
    )
    check(sameScopeNotReady === sourceRecentRows) { "tab switch keeps retained same-scope rows" }
    check(recentRowsForScope(
        "slot0", "slot1", sourceRecent, sourcePeople, sourceRecentRows,
        sourceRecent, true, sourceBook
    ) == null) { "different scope must never reuse previous rows" }
    check(recentRowsForScope(
        null, "all", sourceRecent, sourcePeople, sourceRecentRows,
        sourceRecent, true, sourceBook
    ) == null)
    val emptyReady = recentRowsForScope(
        "all", "all", sourceRecent, sourcePeople, sourceRecentRows,
        emptyList(), true, sourceBook
    )
    check(emptyReady != null && emptyReady.isEmpty()) {
        "ready same-scope empty content becomes empty, not null"
    }
    val changedRecent = listOf(recent("Carol Sender", "carol@example.com"), recent("Dan Sender", "dan@example.com"))
    val changedScopeRows = recentRowsForScope(
        "all", "all", sourceRecent, sourcePeople, sourceRecentRows,
        changedRecent, true, sourceBook
    )
    check(changedScopeRows != null)
    check(changedScopeRows!!.map { it.addressKey }.toSet() == setOf("carol@example.com", "dan@example.com"))
    check(changedScopeRows.none { it.addressKey == "alice@example.com" })

    // Same-size updates refresh name/VIP immediately and reuse pinyin for unchanged labels.
    val editedPeople = listOf(
        saved("src-a", "Alice Renamed", listOf("alice@example.com"), vip = true),
        saved("src-b", "Bob", listOf("bob@example.com"))
    )
    check(editedPeople.size == sourcePeople.size)
    val editedBook = ContactBook(editedPeople)
    val pinyinLookups = ArrayList<String>()
    val editedSaved = savedIndexForSource(sourcePeople, sourceSaved, editedPeople) { label ->
        pinyinLookups.add(label)
        ContactPinyinFields(label.lowercase(), label.first().lowercase().toString(), label.first().uppercase())
    }
    check(editedSaved != null && editedSaved.size == 2)
    val editedAlice = editedSaved!!.single { it.person.id == "src-a" }
    check(editedAlice.person.vip && editedAlice.label == "Alice Renamed")
    check(editedAlice.labelLower == "alice renamed")
    check(pinyinLookups == listOf("Alice Renamed")) { "only renamed labels may recompute pinyin" }
    check(editedSaved.single { it.person.id == "src-b" }.pinyinCompact == "bob")

    val recentLookups = ArrayList<String>()
    val editedRecent = recentIndexForSource(
        sourceRecent, sourcePeople, sourceRecentRows, sourceRecent, editedBook
    ) { label ->
        recentLookups.add(label)
        ContactPinyinFields(label.lowercase(), label.first().lowercase().toString(), label.first().uppercase())
    }
    check(editedRecent != null)
    check(recentLookups == listOf("Alice Renamed")) { "only renamed recent labels may recompute pinyin" }
    val editedAliceRecent = editedRecent!!.single { it.addressKey == "alice@example.com" }
    check(editedAliceRecent.vip && editedAliceRecent.label == "Alice Renamed")
    check(editedAliceRecent.savedId == "src-a")
    check(!editedRecent.single { it.addressKey == "bob@example.com" }.vip)

    val scopedLookups = ArrayList<String>()
    val scopedEdited = recentRowsForScope(
        "all", "all", sourceRecent, sourcePeople, sourceRecentRows,
        sourceRecent, true, editedBook
    ) { label ->
        scopedLookups.add(label)
        ContactPinyinFields("", "", "#")
    }
    check(scopedEdited != null)
    check(scopedLookups == listOf("Alice Renamed"))
    check(scopedEdited!!.single { it.addressKey == "alice@example.com" }.let { it.vip && it.label == "Alice Renamed" })

    // Same-size replacement cannot retain removed people or a previous scope's rows.
    val replacedPeople = listOf(
        saved("src-a", "Alice", listOf("alice@example.com")),
        saved("src-c", "Carol", listOf("carol@example.com"), vip = true)
    )
    val replacedSaved = savedIndexForSource(sourcePeople, sourceSaved, replacedPeople)
    check(replacedSaved != null && replacedSaved.size == 2)
    check(replacedSaved!!.map { it.person.id }.toSet() == setOf("src-a", "src-c"))
    check(replacedSaved.none { it.person.id == "src-b" })
    check(replacedSaved.single { it.person.id == "src-c" }.person.vip)

    val otherRecent = listOf(
        recent("Carol Sender", "carol@example.com"),
        recent("Dan Sender", "dan@example.com")
    )
    check(otherRecent.size == sourceRecent.size)
    check(recentIndexForSource(
        sourceRecent, sourcePeople, sourceRecentRows, otherRecent, sourceBook
    ) == null)
    val otherRows = indexRecentContacts(otherRecent, sourceBook)
    val otherReady = recentIndexForSource(
        otherRecent, sourcePeople, otherRows, otherRecent, ContactBook(replacedPeople)
    )
    check(otherReady != null)
    check(otherReady!!.map { it.addressKey }.toSet() == setOf("carol@example.com", "dan@example.com"))
    check(otherReady.none { it.addressKey == "alice@example.com" })
    check(otherReady.single { it.addressKey == "carol@example.com" }.vip)

    // Removing a saved contact restores the current recent sender name instead of a stale label.
    val removedBook = ContactBook(listOf(saved("src-b", "Bob", listOf("bob@example.com"))))
    val removedRecent = recentIndexForSource(
        sourceRecent, sourcePeople, sourceRecentRows, sourceRecent, removedBook
    )
    check(removedRecent != null)
    val removedAlice = removedRecent!!.single { it.addressKey == "alice@example.com" }
    check(removedAlice.savedId == null && !removedAlice.vip && removedAlice.label == "Alice Sender")

    var pinyinCalls = 0
    val pinyinCache = ContactPinyinCache {
        pinyinCalls++
        "zhang san"
    }
    check(pinyinCache.cached("张三") == null)
    check(pinyinCache.cachedOrPlaceholder("张三") == ContactPinyinFields("", "", "#"))
    check(pinyinCalls == 0) { "cache-only placeholder must not run transliteration" }
    val cached = pinyinCache.fields("张三")
    check(pinyinCalls == 1)
    check(pinyinCache.cached(" 张三 ") == cached)
    check(pinyinCache.cachedOrPlaceholder(" 张三 ") === cached)
    check(pinyinCache.fields(" 张三 ") == cached)
    check(pinyinCalls == 1) { "shared cache must reuse already computed pinyin" }

    println("ContactHome: recent -> VIP -> all(saved incl VIP), full unsaved recent, collapse toggle, alias/hidden exclusion OK")
    println("ContactHome: VIP/all duplication, search dedup, notified labels, loading/empty gating, scope retention and source validation OK")
}
