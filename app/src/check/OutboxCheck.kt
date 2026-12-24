package app.shixin.mail
import java.util.Properties
import java.util.Base64
import javax.mail.Session
import javax.mail.Message.RecipientType
import javax.mail.internet.MimeMessage
fun main(){
    val draft=Draft(to="reader@example.org；user@example.com", cc="member@example.org",bcc="other@example.org",subject="试试中文",body="早上好！\n第二行。", parent="<message123@example.org>")
    val from="sender@example.org"
    val s=Session.getInstance(Properties())
    check(addresses(draft.to).size==2)
    check(replyAddress("\"Test Team\" <test@example.org>")=="test@example.org")
    check(replyAddress("first@example.org,second@example.org")=="")
    check(subjectFor("Re: 原文",false)=="Re: 原文")
    check(subjectFor("原文",true)=="Fwd: 原文")
    check(runCatching { draft.copy(to="someone").checked() }.isFailure)
    check(runCatching { draft.copy(subject="标题\r\nX-Extra: 1").checked() }.isFailure)
    check(runCatching { draft.copy(bcc="MEMBER@example.org").checked() }.isFailure)
    check(runCatching { draft.copy(body="   ").checked() }.isFailure)
    val msg=composeMime(s,from,draft);val recipients=msg.allRecipients
    check(recipients.size==4);msg.removeHeader("Bcc");check(msg.getHeader("Bcc")==null)
    check(msg.getHeader("In-Reply-To").single()==draft.parent)
    val json=String(gmailPayload(from,draft), Charsets.US_ASCII)
    val encoded=json.removePrefix("{\"raw\":\"").removeSuffix("\"}")
    val decoded=MimeMessage(s,Base64.getUrlDecoder().decode(encoded).inputStream())
    check(decoded.subject==draft.subject)
    check(decoded.getRecipients(RecipientType.BCC).single().toString()==draft.bcc)
    check((decoded.content as String).replace("\r\n","\n").trim()==draft.body)

    // Recipient parsing keeps quoted display names (including commas inside quotes) intact.
    val quoted="\"Doe, John\" <john@example.com>；jane@example.org, \"李, 明\" <li.ming@example.com>"
    val parsed=recipientTokens(quoted)
    check(parsed.size==3)
    check(parsed[0].raw=="\"Doe, John\" <john@example.com>" && parsed[0].address=="john@example.com")
    check(parsed[1].address=="jane@example.org")
    check(parsed[2].address=="li.ming@example.com" && parsed[2].raw.contains("李, 明"))
    check(recipientInputAddresses(quoted)==listOf("john@example.com","jane@example.org","li.ming@example.com"))
    check(recipientTokens("a@example.com，b@example.com；c@example.com;d@example.com").map { it.address }
        ==listOf("a@example.com","b@example.com","c@example.com","d@example.com"))
    check(recipientTail("a@example.com, \"王明\" <wang@example.com>, wm")=="wm")
    check(recipientTail("a@example.com, \"Doe, John\" <joh")=="joh")
    check(recipientTail("a@example.com, ") == "")

    // Recipient chips show only a compact display name, never the full address.
    val chipPlain = recipientTokens("a1921073494@example.com").single()
    check(recipientChipLabel(chipPlain) == "a1921073494")
    check(!recipientChipLabel(chipPlain).contains("@"))
    check(recipientChipLabel(chipPlain, alias = " 王明 ") == "王明")
    val chipNamed = recipientTokens("\"Cloudflare\" <cloudflare@example.com>").single()
    check(recipientChipLabel(chipNamed) == "Cloudflare")
    check(recipientChipLabel(recipientTokens("longlocalname123456789@example.com").single()) == "longlocalname12…")
    check(recipientChipLabel(chipPlain, alias = "member@example.org") == "a1921073494")
    val displayRaw = "成员甲 <alpha@example.com>, beta@example.org, 草稿"
    val displayTokens = recipientTokens(displayRaw)
    val displayLabels = displayTokens.map { if (it.address.isEmpty()) "" else recipientChipLabel(it) }
    val displayMap = RecipientDisplayMap(displayRaw, displayLabels)
    check(displayMap.display == "成员甲, beta, 草稿")
    check(displayMap.displayOffset(0) == 0)
    check(displayMap.displayOffset(displayRaw.length) == displayMap.display.length)
    check(displayMap.rawOffset(displayMap.display.length) == displayRaw.length)
    check((0..displayRaw.length).map { displayMap.displayOffset(it) }.zipWithNext().all { it.first <= it.second })
    check((0..displayMap.display.length).map { displayMap.rawOffset(it) }.zipWithNext().all { it.first <= it.second })
    val mismatchMap = RecipientDisplayMap("a@example.com, b", listOf("a"))
    check(mismatchMap.display == "a@example.com, b" && mismatchMap.displayOffset(3) == 3)

    // Compose recipients render committed addresses as inline chips and keep the trailing
    // text editable. These checks pin the data contract that split relies on: a separator
    // closes a token, a picker insert is already chip-ready and removal keeps the typed tail.
    fun chipsAndTail(raw: String, committed: Boolean): Pair<List<String>, String> {
        val tokens = recipientTokens(raw)
        val last = tokens.lastOrNull() ?: return emptyList<String>() to raw
        val separated = raw.trimEnd().length > last.end
        val lastIsChip = separated || (last.address.isNotEmpty() && committed)
        return if (lastIsChip) tokens.map { it.address.ifEmpty { it.raw } } to ""
        else tokens.dropLast(1).map { it.address.ifEmpty { it.raw } } to raw.substring(last.start)
    }
    check(chipsAndTail("a@example.com, b", committed = false) == listOf("a@example.com") to "b")
    check(chipsAndTail("a@example.com, b@example.com", committed = false)
        == listOf("a@example.com") to "b@example.com")
    check(chipsAndTail("a@example.com, b@example.com", committed = true)
        == listOf("a@example.com", "b@example.com") to "")
    check(chipsAndTail("a@example.com, ", committed = false) == listOf("a@example.com") to "")
    check(chipsAndTail("a@example.com", committed = false) == emptyList<String>() to "a@example.com")
    check(chipsAndTail("a@example.com", committed = true) == listOf("a@example.com") to "")
    check(chipsAndTail("", committed = true) == emptyList<String>() to "")
    check(chipsAndTail(" ,", committed = false) == emptyList<String>() to " ,")
    check(chipsAndTail("\"Doe, John\" <john@example.com>, rob", committed = false)
        == listOf("john@example.com") to "rob")
    check(chipsAndTail("a@example.com，b@example.com；c", committed = false)
        == listOf("a@example.com", "b@example.com") to "c")
    val pickedTail = pickRecipients("a@example.com, rob", listOf("rob@example.com"))
    check(pickedTail == "a@example.com, rob@example.com")
    check(chipsAndTail(pickedTail, committed = true) == listOf("a@example.com", "rob@example.com") to "")
    check(chipsAndTail(pickRecipients("", listOf("work@example.com", "home@example.org")), committed = true)
        == listOf("work@example.com", "home@example.org") to "")
    check(chipsAndTail(removeRecipient("a@example.com, b@example.com, rob", 1), committed = true)
        == listOf("a@example.com") to "rob")
    check(chipsAndTail(removeRecipient("a@example.com, b@example.com, rob", 0), committed = true)
        == listOf("b@example.com") to "rob")
    check(chipsAndTail(removeRecipient("a@example.com, b@example.com", 0), committed = true)
        == listOf("b@example.com") to "")
    check(chipsAndTail(removeRecipient("a@example.com", 0), committed = true) == emptyList<String>() to "")

    // Picking replaces an incomplete last item, appends after a complete one, and never drops earlier addresses.
    val replaced=pickRecipients("a@example.com, \"Doe, John\" <john@example.com>, rob",listOf("rob@example.com"))
    check(replaced=="a@example.com, \"Doe, John\" <john@example.com>, rob@example.com")
    check(pickRecipients("a@example.com",listOf("b@example.com"))=="a@example.com, b@example.com")
    check(pickRecipients("A@example.com",listOf("a@EXAMPLE.com","b@example.com"))=="A@example.com, b@example.com")
    check(pickRecipients("a@example.com, b",listOf("a@example.com"))=="a@example.com, b")
    check(pickRecipients("a@example.com;",listOf("b@example.com"))=="a@example.com; b@example.com")
    check(pickRecipients("a@example.com，",listOf("b@example.com"))=="a@example.com， b@example.com")
    check(pickRecipients("",listOf("b@example.com","c@example.com"))=="b@example.com, c@example.com")
    check(pickRecipients("a@example.com, bo",listOf("b@example.com","c@example.com"))
        =="a@example.com, b@example.com, c@example.com")
    // Local names/notes must never be inserted into the message recipients.
    check(pickRecipients("a@example.com, bo",listOf("王明","备注","b@example.com"))
        =="a@example.com, b@example.com")
    check(removeRecipient("a@example.com, \"Doe, John\" <john@example.com>, c@example.com",1)
        =="a@example.com, c@example.com")
    check(removeRecipient("a@example.com, b@example.com",0)=="b@example.com")
    check(removeRecipient("a@example.com, b@example.com",1)=="a@example.com")
    check(removeRecipient("a@example.com",0)=="")

    // Suggestions: VIP > saved > recent, lowercase dedupe, hidden recent filtered, multi-email contacts kept apart.
    val saved=listOf(
        RecipientCandidate("normal@example.com","普通","pu tong",saved=true),
        RecipientCandidate("vip@example.com","重要","zhong yao",vip=true,saved=true,primary=true),
        RecipientCandidate("vip2@example.com","重要别名","zhong yao",vip=true,saved=true)
    )
    val recent=listOf(
        RecipientCandidate("VIP@example.com","旧名","jiu ming"),
        RecipientCandidate("hidden@example.com","隐藏","yin cang"),
        RecipientCandidate("recent@example.com","近期","jin qi"),
        RecipientCandidate("RECENT@example.com","重复近期","chong fu")
    )
    val merged=buildRecipientCandidates(saved,recent,setOf("HIDDEN@example.com"))
    check(merged.map { it.address }==listOf("vip@example.com","vip2@example.com","normal@example.com","recent@example.com"))
    check(merged[0].vip && merged[0].saved && merged[0].name=="重要")
    check(merged[2].saved && !merged[2].vip)
    check(!merged[3].saved && !merged[3].vip)
    check(filterRecipientCandidates(merged,"重要").map { it.address }==listOf("vip@example.com","vip2@example.com"))
    check(filterRecipientCandidates(merged,"zy").map { it.address }==listOf("vip@example.com","vip2@example.com"))
    check(filterRecipientCandidates(merged,"PT").single().address=="normal@example.com")
    check(filterRecipientCandidates(merged,"RECENT@").single().address=="recent@example.com")
    check(filterRecipientCandidates(merged,"jq").single().address=="recent@example.com")
    check(filterRecipientCandidates(merged,"不存在").isEmpty())
    val multi=buildRecipientCandidates(listOf(
        RecipientCandidate("work@example.com","王明","wang ming",saved=true,primary=true),
        RecipientCandidate("home@example.com","王明","wang ming",saved=true)
    ),emptyList())
    check(multi.map { it.address }==listOf("work@example.com","home@example.com"))
    check(multi[0].primary && !multi[1].primary)
    check(filterRecipientCandidates(multi,"wm").size==2)

    // Multi-selection preserves quoted display names, appends every alias and dedupes.
    check(pickRecipients("\"Doe, John\" <john@example.com>, rob",
        listOf("work@example.com","home@example.org","WORK@example.com"))
        =="\"Doe, John\" <john@example.com>, work@example.com, home@example.org")
    check(pickRecipients("",listOf("work@example.com","home@example.org"))
        =="work@example.com, home@example.org")
    check(pickRecipients("a@example.com",listOf("A@EXAMPLE.COM","a@example.com","b@example.com"))
        =="a@example.com, b@example.com")
    check(pickRecipients("a@example.com, 王",listOf("b@example.com","b@example.com"))
        =="a@example.com, b@example.com")

    // Contact picker rules: pinyin letter grouping, stable order, alias rows, search, existing and selection.
    fun pickerPinyin(name: String): ContactPinyinFields = when (name) {
        "王明" -> ContactPinyinFields("wang ming", "wm", "W")
        "李华" -> ContactPinyinFields("li hua", "lh", "L")
        "Alice" -> ContactPinyinFields("alice", "a", "A")
        "1号" -> ContactPinyinFields("1hao", "1", "#")
        else -> contactPinyinFields(name)
    }
    val pickerPeople = listOf(
        SavedContact(id="p-wang", name="王明", emails=listOf("work@example.com","home@example.org"),
            company="Acme", note="重要客户", vip=true),
        SavedContact(id="p-li", name="李华", emails=listOf("li@example.com")),
        SavedContact(id="p-alice", name="Alice", emails=listOf("alice@example.com"), company="Beta"),
        SavedContact(id="p-num", name="1号", emails=listOf("noreply@example.com"))
    )
    val allPicker = buildRecipientPickerModel(pickerPeople, fieldsOf = ::pickerPinyin)
    check(allPicker.totalContacts == 4 && allPicker.totalEntries == 5)
    check(allPicker.groups.map { it.letter } == listOf("A", "L", "W", "#"))
    check(allPicker.anchors == listOf("A" to 0, "L" to 2, "W" to 4, "#" to 7))
    val wangGroup = allPicker.groups.first { it.letter == "W" }
    check(wangGroup.entries.map { it.address } == listOf("work@example.com", "home@example.org"))
    check(wangGroup.entries[0].primary && !wangGroup.entries[1].primary)
    check(wangGroup.entries.all { it.name == "王明" && it.vip && !it.added })
    val numEntry = allPicker.groups.first { it.letter == "#" }.entries.single()
    check(numEntry.notification && numEntry.address == "noreply@example.com")
    check(buildRecipientPickerModel(pickerPeople, "acme", fieldsOf = ::pickerPinyin).totalEntries == 2)
    check(buildRecipientPickerModel(pickerPeople, "重要", fieldsOf = ::pickerPinyin)
        .groups.single().letter == "W")
    check(buildRecipientPickerModel(pickerPeople, "wm", fieldsOf = ::pickerPinyin).totalEntries == 2)
    check(buildRecipientPickerModel(pickerPeople, "home@", fieldsOf = ::pickerPinyin).totalEntries == 2)
    check(buildRecipientPickerModel(pickerPeople, "不存在", fieldsOf = ::pickerPinyin).isEmpty)
    check(buildRecipientPickerModel(emptyList()).isEmpty)
    check(normalizePickerAddresses(listOf(" A@Example.COM ", "", "  ")) == setOf("a@example.com"))
    val onlyWork = buildRecipientPickerModel(
        pickerPeople, existing = setOf("WORK@example.com"), fieldsOf = ::pickerPinyin
    )
    val onlyWorkEntries = onlyWork.groups.first { it.letter == "W" }.entries
    check(onlyWorkEntries[0].added && !onlyWorkEntries[1].added)
    var selection = emptySet<String>()
    selection = toggleRecipientPickerSelection(selection, "work@example.com", selectable = true)
    check(selection == setOf("work@example.com"))
    val beforeSelection = selection
    check(toggleRecipientPickerSelection(selection, "work@example.com", selectable = false) == selection)
    selection = toggleRecipientPickerSelection(selection, "home@example.org", selectable = true)
    check(selection == setOf("work@example.com", "home@example.org"))
    check(beforeSelection == setOf("work@example.com"))
    check(chosenPickerAddresses(setOf("work@example.com", "home@example.org"), onlyWork)
        == listOf("home@example.org"))
    check(chosenPickerAddresses(setOf("home@example.org", "alice@example.com"), allPicker)
        == listOf("alice@example.com", "home@example.org"))
    selection = toggleRecipientPickerSelection(selection, "work@example.com", selectable = true)
    check(selection == setOf("home@example.org"))

    // Duplicate addresses — the same mailbox twice inside one contact, or two contacts
    // sharing a mailbox — must collapse to a single row: the picker keys its LazyColumn
    // items by address, so a repeated key crashed the dialog with
    // "Key ... was already used". A contact left with no unique address drops out.
    val duplicatePeople = listOf(
        SavedContact(id="d-one", name="Dana", emails=listOf("shared@example.com","SHARED@example.com","own@example.com")),
        SavedContact(id="d-two", name="Eve", emails=listOf("shared@example.com")),
        SavedContact(id="d-three", name="Frank", emails=listOf("  ","frank@example.com","FRANK@example.com"))
    )
    val duplicateModel = buildRecipientPickerModel(duplicatePeople)
    check(duplicateModel.totalEntries == 3) { "duplicate addresses must collapse to one row each" }
    check(duplicateModel.totalContacts == 2) { "a contact with only duplicate addresses drops out" }
    val duplicateRows = duplicateModel.groups.flatMap { group -> group.entries }
    val duplicateKeys = duplicateRows.map { it.key }
    check(duplicateKeys.size == duplicateKeys.toSet().size) { "picker keys must be unique: $duplicateKeys" }
    check(duplicateKeys.sorted() == listOf("frank@example.com","own@example.com","shared@example.com"))
    val sharedRow = duplicateRows.first { it.key == "shared@example.com" }
    check(sharedRow.contactId == "d-one" && sharedRow.address == "shared@example.com" && sharedRow.primary)
    val ownRow = duplicateRows.first { it.key == "own@example.com" }
    check(ownRow.contactId == "d-one" && !ownRow.primary)
    check(duplicateRows.none { it.key.isEmpty() }) { "blank addresses must never become a row" }
    check(chosenPickerAddresses(setOf("shared@example.com","frank@example.com"), duplicateModel)
        == listOf("shared@example.com","frank@example.com"))
    // Search matches the whole contact, so Dana keeps both unique rows and Eve (only a
    // duplicate address) stays out of the result.
    check(buildRecipientPickerModel(duplicatePeople, "shared").totalEntries == 2)
    check(buildRecipientPickerModel(duplicatePeople, "shared").totalContacts == 1)

    // Letter index column: every letter A-Z plus # is always offered, and letters
    // without a group resolve to no anchor so tapping them stays a no-op.
    check(recipientPickerIndexLetters.size == 27)
    check(recipientPickerIndexLetters.first() == "A")
    check(recipientPickerIndexLetters.last() == "#")
    check("Z" in recipientPickerIndexLetters)
    check(recipientPickerLetterAnchor("A", allPicker) == 0)
    check(recipientPickerLetterAnchor("L", allPicker) == 2)
    check(recipientPickerLetterAnchor("W", allPicker) == 4)
    check(recipientPickerLetterAnchor("#", allPicker) == 7)
    check(recipientPickerLetterAnchor("C", allPicker) == null)
    check(recipientPickerLetterAnchor("A", buildRecipientPickerModel(emptyList())) == null)

    // Pinyin readiness: uncached placeholders must not drive grouping or search;
    // once every label is cached off the main thread, letters and pinyin search work.
    var pickerPinyinCalls = 0
    val pickerCache = ContactPinyinCache { name ->
        pickerPinyinCalls++
        when (name) {
            "王明" -> "wang ming"
            "李华" -> "li hua"
            "Alice" -> "alice"
            else -> name
        }
    }
    val readyPeople = listOf(
        SavedContact(id="r-wang", name="王明", emails=listOf("wang@example.com")),
        SavedContact(id="r-li", name="李华", emails=listOf("li@example.com")),
        SavedContact(id="r-alice", name="Alice", emails=listOf("alice@example.com"))
    )
    val placeholderModel = buildRecipientPickerModel(readyPeople) { name ->
        pickerCache.cachedOrPlaceholder(name)
    }
    check(placeholderModel.groups.map { it.letter } == listOf("#"))
    check(pickerPinyinCalls == 0) { "placeholder model must not run transliteration" }
    check(buildRecipientPickerModel(readyPeople, "wm") { name ->
        pickerCache.cachedOrPlaceholder(name)
    }.isEmpty)
    for (person in readyPeople) pickerCache.fields(person.label)
    check(pickerPinyinCalls == 3)
    val readyModel = buildRecipientPickerModel(readyPeople) { name ->
        pickerCache.cachedOrPlaceholder(name)
    }
    check(readyModel.groups.map { it.letter } == listOf("A", "L", "W"))
    check(buildRecipientPickerModel(readyPeople, "wm") { name ->
        pickerCache.cachedOrPlaceholder(name)
    }.groups.single().entries.single().address == "wang@example.com")
    println("Outbox checks OK (local only)")
}
