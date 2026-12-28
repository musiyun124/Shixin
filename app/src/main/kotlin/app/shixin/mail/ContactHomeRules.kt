package app.shixin.mail

import java.util.concurrent.ConcurrentHashMap

internal const val CONTACT_INDEX_MIN_PEOPLE = 8

// Persisted view state for the contact home page. The fold flag lives in the same
// "sample" SharedPreferences file the app already uses for its other preferences.
internal const val CONTACT_RECENT_FOLD_KEY = "contactRecentCollapsed"
internal const val CONTACT_RECENT_FOLD_DEFAULT = false

internal enum class ContactAction { NEW, MAILBOXES, TOGGLE_RECENT }

// Pure account gate for every "new contact" boundary (top bar, empty states, row/section
// actions, overlay detail/picker/new/edit, and save). Creating a contact requires at least
// one configured mailbox account; viewing and editing already saved contacts never does.
// The single predicate keeps UI visibility and execution checks from drifting apart.
internal fun canCreateContact(accountCount: Int): Boolean = accountCount > 0

internal const val CONTACT_CREATE_NEEDS_ACCOUNT = "请先添加邮箱账户，再新建联系人。"

// Existing saved contacts remain editable even after every account is removed; only new
// drafts (originalId == null) are gated on account presence.
internal fun contactSaveAllowed(canCreate: Boolean, isNew: Boolean): Boolean = !isNew || canCreate

internal fun contactCreateDeniedMessage(canCreate: Boolean): String? =
    if (canCreate) null else CONTACT_CREATE_NEEDS_ACCOUNT

// When the last account disappears while a new-only overlay (new draft or picker) is open,
// the overlay should leave just that new flow; saved details/edits stay open.
internal fun shouldCloseNewContactDraft(canCreate: Boolean, isNewDraft: Boolean): Boolean =
    !canCreate && isNewDraft

// Pure fold controller for the home recent section. Defaults to expanded so all
// unsaved recent addresses are visible without a secondary page.
internal data class ContactRecentFoldState(val collapsed: Boolean = false) {
    fun toggle(): ContactRecentFoldState = copy(collapsed = !collapsed)
    val actionLabel: String get() = recentToggleLabel(collapsed)
}

internal fun recentToggleLabel(collapsed: Boolean): String = if (collapsed) "展开" else "收起"

internal sealed interface ContactListEntry {
    val key: String
}

internal data class StatusEntry(
    override val key: String,
    val text: String,
    val error: Boolean,
    val showRetry: Boolean,
    val showClear: Boolean
) : ContactListEntry

internal data class HeaderEntry(
    override val key: String,
    val title: String,
    val meta: String? = null,
    val anchor: String? = null,
    val vip: Boolean = false,
    val actionKey: ContactAction? = null,
    val actionLabel: String? = null
) : ContactListEntry

internal data class RowEntry(
    override val key: String,
    val name: String,
    val address: String,
    val summary: String,
    val vip: Boolean,
    val savedId: String?,
    val recent: Boolean,
    val notification: Boolean,
    val first: Boolean,
    val last: Boolean
) : ContactListEntry

internal data class MessageEntry(
    override val key: String,
    val text: String,
    val primaryKey: ContactAction? = null,
    val primaryLabel: String? = null,
    val secondaryKey: ContactAction? = null,
    val secondaryLabel: String? = null
) : ContactListEntry

internal data class ContactListModel(
    val entries: List<ContactListEntry>,
    val anchors: List<Pair<String, Int>>,
    val showIndex: Boolean
)

internal data class ContactPinyinFields(val compact: String, val initials: String, val letter: String)

private fun defaultPinyinOf(name: String): String {
    val trimmed = name.trim().lowercase()
    val out = StringBuilder(trimmed.length)
    var separator = false
    for (c in trimmed) {
        if (c in 'a'..'z' || c in '0'..'9') {
            if (separator && out.isNotEmpty()) out.append(' ')
            out.append(c)
            separator = false
        } else {
            separator = true
        }
    }
    return out.toString()
}

internal fun contactPinyinFields(
    name: String,
    pinyinOf: (String) -> String = ::defaultPinyinOf
): ContactPinyinFields {
    val trimmed = name.trim()
    val py = runCatching { pinyinOf(trimmed) }.getOrDefault("").trim().lowercase()
    val syllables = if (py.isNotEmpty()) {
        py.split(' ').filter { it.isNotEmpty() }
    } else {
        trimmed.lowercase().split(' ').filter { it.isNotEmpty() }
    }
    val initials = buildString {
        syllables.forEach { token -> token.firstOrNull()?.let { append(it) } }
    }
    val compact = if (py.isNotEmpty()) py.replace(" ", "") else syllables.joinToString("")
    val firstChar = syllables.firstOrNull()?.firstOrNull() ?: trimmed.firstOrNull()
    val letter = when {
        firstChar == null -> "#"
        firstChar in 'a'..'z' -> firstChar.uppercaseChar().toString()
        firstChar in 'A'..'Z' -> firstChar.uppercaseChar().toString()
        else -> "#"
    }
    return ContactPinyinFields(compact, initials, letter)
}

// Thread-safe cache shared by the contacts page and contact detail views.
// Callers must only invoke fields()/ICU transliteration off the main thread;
// composition-time lightweight mapping uses cached()/cachedOrPlaceholder().
internal class ContactPinyinCache(private val pinyinOf: (String) -> String) {
    private val values = ConcurrentHashMap<String, ContactPinyinFields>()

    fun fields(name: String): ContactPinyinFields {
        val key = name.trim()
        return values[key] ?: contactPinyinFields(key, pinyinOf).also { values.putIfAbsent(key, it) }
    }

    fun cached(name: String): ContactPinyinFields? = values[name.trim()]

    // Cache-only lookup: never triggers ICU transliteration during composition.
    fun cachedOrPlaceholder(name: String): ContactPinyinFields =
        values[name.trim()] ?: ContactPinyinFields("", "", "#")
}

internal fun normalizeContactAddress(address: String): String = address.trim().lowercase()

internal fun contactScopeKey(accounts: List<Account>, slot: Int): String {
    val scoped = accounts.asSequence()
        .filter { slot < 0 || it.slot == slot }
        .sortedBy { it.slot }
        .joinToString("|") { "${it.slot}:${it.address.trim().lowercase()}" }
    return "$slot|$scoped"
}

internal fun savedEmailKeys(people: List<SavedContact>): Set<String> {
    val keys = HashSet<String>()
    for (person in people) {
        for (email in person.emails) {
            val key = normalizeContactAddress(email)
            if (key.isNotEmpty()) keys.add(key)
        }
    }
    return keys
}

private val notificationLocalParts = setOf("noreply", "donotreply")

// Conservative: only an explicit no-reply local-part counts. Company/domain names,
// generic "notify"/"notification" words and partial local-part matches never do.
internal fun isNotificationAddress(address: String): Boolean {
    val trimmed = address.trim()
    val plain = trimmed.substringAfterLast('<').substringBeforeLast('>').trim()
    val at = plain.indexOf('@')
    if (at <= 0 || at == plain.lastIndex) return false
    val local = plain.substring(0, at).trim().lowercase()
    if (local.isEmpty() || local.any { it.isWhitespace() }) return false
    val base = local.substringBefore('+')
    val compact = buildString {
        for (ch in base) {
            if (ch.isLetterOrDigit()) append(ch)
        }
    }
    return compact in notificationLocalParts
}

internal data class SavedContactIndex(
    val person: SavedContact,
    val label: String,
    val address: String,
    val addressKey: String,
    val emailsLower: List<String>,
    val pinyinCompact: String,
    val initials: String,
    val letter: String,
    val labelLower: String,
    val companyLower: String,
    val noteLower: String
)

internal fun savedContactIndex(
    person: SavedContact,
    fieldsOf: (String) -> ContactPinyinFields = { contactPinyinFields(it) }
): SavedContactIndex {
    val label = person.label.ifBlank { person.emails.firstOrNull().orEmpty() }
    val address = person.emails.firstOrNull().orEmpty()
    val fields = fieldsOf(label)
    return SavedContactIndex(
        person = person,
        label = label,
        address = address,
        addressKey = normalizeContactAddress(address),
        emailsLower = person.emails.map { normalizeContactAddress(it) },
        pinyinCompact = fields.compact,
        initials = fields.initials,
        letter = fields.letter,
        labelLower = label.lowercase(),
        companyLower = person.company.lowercase(),
        noteLower = person.note.lowercase()
    )
}

internal fun indexSavedContacts(
    people: List<SavedContact>,
    fieldsOf: (String) -> ContactPinyinFields = { contactPinyinFields(it) }
): List<SavedContactIndex> {
    val result = ArrayList<SavedContactIndex>(people.size)
    for (person in people) result.add(savedContactIndex(person, fieldsOf))
    return result
}

internal data class RecentContactRow(
    val address: String,
    val addressKey: String,
    val label: String,
    val labelLower: String,
    val savedId: String?,
    val vip: Boolean,
    val notification: Boolean,
    val pinyinCompact: String,
    val initials: String
)

internal fun indexRecentContacts(
    recent: List<MailContact>,
    book: ContactBook,
    fieldsOf: (String) -> ContactPinyinFields = { contactPinyinFields(it) }
): List<RecentContactRow> {
    val seen = HashSet<String>()
    val rows = ArrayList<RecentContactRow>(recent.size)
    for (contact in recent) {
        val address = contact.address.trim()
        if (address.isEmpty()) continue
        val key = normalizeContactAddress(address)
        if (key.isEmpty() || !seen.add(key)) continue
        val saved = book.byEmail[key] ?: book.lookup(address)
        val label = saved?.label?.takeIf { it.isNotBlank() }
            ?: contact.name.trim().ifEmpty { address }
        val fields = fieldsOf(label)
        rows.add(
            RecentContactRow(
                address = address,
                addressKey = key,
                label = label,
                labelLower = label.lowercase(),
                savedId = saved?.id,
                vip = saved?.vip == true,
                notification = isNotificationAddress(address),
                pinyinCompact = fields.compact,
                initials = fields.initials
            )
        )
    }
    return rows
}

// Rebuild lightweight saved-contact fields from the current book revision while
// reusing pinyin already computed for an unchanged label. This keeps a VIP/name
// update visible immediately without dropping the list into a loading state.
internal fun alignSavedIndex(
    entries: List<SavedContactIndex>,
    people: List<SavedContact>,
    fieldsOf: (String) -> ContactPinyinFields = { contactPinyinFields(it) }
): List<SavedContactIndex> {
    val previous = HashMap<String, SavedContactIndex>(entries.size)
    for (entry in entries) previous[entry.person.id] = entry
    val result = ArrayList<SavedContactIndex>(people.size)
    for (person in people) {
        val label = person.label.ifBlank { person.emails.firstOrNull().orEmpty() }
        val address = person.emails.firstOrNull().orEmpty()
        val old = previous[person.id]
        val fields = if (old != null && old.label == label) {
            ContactPinyinFields(old.pinyinCompact, old.initials, old.letter)
        } else {
            fieldsOf(label)
        }
        result.add(
            SavedContactIndex(
                person = person,
                label = label,
                address = address,
                addressKey = normalizeContactAddress(address),
                emailsLower = person.emails.map { normalizeContactAddress(it) },
                pinyinCompact = fields.compact,
                initials = fields.initials,
                letter = fields.letter,
                labelLower = label.lowercase(),
                companyLower = person.company.lowercase(),
                noteLower = person.note.lowercase()
            )
        )
    }
    return if (result == entries) entries else result
}

internal fun savedIndexForSource(
    source: List<SavedContact>?,
    entries: List<SavedContactIndex>?,
    people: List<SavedContact>,
    fieldsOf: (String) -> ContactPinyinFields = { contactPinyinFields(it) }
): List<SavedContactIndex>? {
    if (source == null || entries == null) return null
    if (source == people) return entries
    return alignSavedIndex(entries, people, fieldsOf)
}

// Rebuild recent rows from the current recent source and current book, reusing
// pinyin for labels that did not change. Callers must reject a mismatched recent
// source before calling this so rows from another account can never leak in.
// Callers on the main thread must pass a cache-only fieldsOf.
internal fun alignRecentRows(
    recent: List<MailContact>,
    oldRows: List<RecentContactRow>,
    book: ContactBook,
    fieldsOf: (String) -> ContactPinyinFields = { contactPinyinFields(it) }
): List<RecentContactRow> {
    val fieldsByLabel = HashMap<String, ContactPinyinFields>(oldRows.size)
    for (row in oldRows) {
        fieldsByLabel[row.label] = ContactPinyinFields(row.pinyinCompact, row.initials, "#")
    }
    val built = indexRecentContacts(recent, book) { label ->
        fieldsByLabel[label] ?: fieldsOf(label)
    }
    return if (built == oldRows) oldRows else built
}

internal fun recentIndexForSource(
    sourceRecent: List<MailContact>?,
    sourcePeople: List<SavedContact>?,
    rows: List<RecentContactRow>?,
    recent: List<MailContact>,
    book: ContactBook,
    fieldsOf: (String) -> ContactPinyinFields = { contactPinyinFields(it) }
): List<RecentContactRow>? {
    if (sourceRecent == null || sourcePeople == null || rows == null) return null
    if (sourceRecent != recent) return null
    if (sourcePeople == book.people) return rows
    return alignRecentRows(recent, rows, book, fieldsOf)
}

// Scope-aware mapping used by the hoisted contact-home container. A different
// account scope never reuses rows from the previous scope; the same scope keeps
// its rows across tab switches (recentReady=false) and remaps changed content
// or book revisions through the cache-only fieldsOf callback.
internal fun recentRowsForScope(
    sourceScopeKey: String?,
    scopeKey: String,
    sourceRecent: List<MailContact>?,
    sourcePeople: List<SavedContact>?,
    rows: List<RecentContactRow>?,
    recent: List<MailContact>,
    recentReady: Boolean,
    book: ContactBook,
    fieldsOf: (String) -> ContactPinyinFields = { contactPinyinFields(it) }
): List<RecentContactRow>? {
    if (sourceScopeKey == null || sourceScopeKey != scopeKey) return null
    if (sourceRecent == null || sourcePeople == null || rows == null) return null
    val targetRecent = if (recentReady) recent else sourceRecent
    if (targetRecent == sourceRecent && sourcePeople == book.people) return rows
    return alignRecentRows(targetRecent, rows, book, fieldsOf)
}

internal fun hiddenAddressKeys(hidden: Set<String>): Set<String> =
    hidden.mapTo(HashSet()) { normalizeContactAddress(it) }

internal fun SavedContactIndex.matchesQuery(rawQuery: String): Boolean {
    val q = rawQuery.trim().lowercase()
    if (q.isEmpty()) return true
    if (labelLower.contains(q) || emailsLower.any { it.contains(q) } ||
        companyLower.contains(q) || noteLower.contains(q)
    ) return true
    val compact = q.filterNot { it.isWhitespace() }
    return compact.isNotEmpty() && (pinyinCompact.contains(compact) || initials.contains(compact))
}

internal fun RecentContactRow.matchesQuery(rawQuery: String): Boolean {
    val q = rawQuery.trim().lowercase()
    if (q.isEmpty()) return true
    if (labelLower.contains(q) || addressKey.contains(q)) return true
    val compact = q.filterNot { it.isWhitespace() }
    return compact.isNotEmpty() && (pinyinCompact.contains(compact) || initials.contains(compact))
}

internal fun filterRecentContacts(
    rows: List<RecentContactRow>,
    hidden: Set<String>,
    query: String = "",
    savedAliases: Set<String> = emptySet()
): List<RecentContactRow> {
    val hiddenKeys = hiddenAddressKeys(hidden)
    val savedKeys = savedAliases.mapTo(HashSet()) { normalizeContactAddress(it) }
    val q = query.trim()
    val seen = HashSet<String>()
    val result = ArrayList<RecentContactRow>(rows.size)
    for (row in rows) {
        if (row.addressKey in hiddenKeys) continue
        if (row.savedId != null || row.addressKey in savedKeys) continue
        if (!seen.add(row.addressKey)) continue
        if (q.isNotEmpty() && !row.matchesQuery(q)) continue
        result.add(row)
    }
    return result
}

internal val contactIndexComparator = compareBy<SavedContactIndex>(
    { if (it.letter == "#") "\uFFFF" else it.letter },
    { it.pinyinCompact.ifEmpty { it.labelLower } },
    { it.labelLower }
)

private fun savedRowEntry(
    key: String,
    index: SavedContactIndex,
    first: Boolean,
    last: Boolean,
    notifiedKeys: Set<String>
): RowEntry {
    val name = index.label.ifBlank { "未命名联系人" }
    val summary = index.address.ifBlank {
        index.person.company.ifBlank { "未填写邮箱" }
    }
    return RowEntry(
        key = key,
        name = name,
        address = index.address,
        summary = summary,
        vip = index.person.vip,
        savedId = index.person.id,
        recent = false,
        notification = index.addressKey in notifiedKeys,
        first = first,
        last = last
    )
}

private fun recentRowEntry(
    key: String,
    row: RecentContactRow,
    first: Boolean,
    last: Boolean,
    notifiedKeys: Set<String>
): RowEntry = RowEntry(
    key = key,
    name = row.label.ifBlank { "未命名联系人" },
    address = row.address,
    summary = row.address,
    vip = row.vip,
    savedId = row.savedId,
    recent = true,
    notification = row.addressKey in notifiedKeys,
    first = first,
    last = last
)

internal fun ContactBook.withRowVipToggled(row: RowEntry): ContactBook {
    val address = row.address.trim()
    val addressKey = normalizeContactAddress(address)
    val savedId = row.savedId
    val name = row.name.trim().take(100)
    return if (savedId != null) {
        val latest = people.firstOrNull { it.id == savedId }
        if (latest == null) this else upsert(latest.copy(vip = !latest.vip))
    } else {
        val existing = if (addressKey.isEmpty()) null else {
            byEmail[addressKey]
                ?: people.firstOrNull { person ->
                    person.emails.any { normalizeContactAddress(it) == addressKey }
                }
        }
        when {
            existing != null -> if (existing.vip) this else upsert(existing.copy(vip = true))
            addressKey.isEmpty() -> this
            else -> upsert(
                SavedContact(
                    name = name,
                    emails = listOf(address),
                    vip = true
                )
            )
        }
    }
}

internal fun buildContactListModel(
    savedIndex: List<SavedContactIndex>,
    recentRows: List<RecentContactRow>,
    hidden: Set<String>,
    query: String,
    accountsEmpty: Boolean,
    ready: Boolean,
    error: String?,
    indexReady: Boolean,
    notified: Set<String> = emptySet(),
    recentReady: Boolean = true,
    recentCollapsed: Boolean = false
): ContactListModel {
    val entries = ArrayList<ContactListEntry>()
    val errorText = error?.trim().orEmpty()
    if (errorText.isNotEmpty()) {
        entries.add(StatusEntry(
            key = "status",
            text = errorText,
            error = true,
            showRetry = !ready,
            showClear = ready
        ))
    }
    // Loading never inserts a status hint or an empty-state message: first load
    // only shows the top bar/search. Storage errors above stay visible.
    if (!ready || !indexReady) {
        return ContactListModel(entries, emptyList(), false)
    }

    val notifiedKeys = notified.mapTo(HashSet()) { normalizeContactAddress(it) }
    val hiddenKeys = hiddenAddressKeys(hidden)
    val savedAliases = HashSet<String>()
    for (index in savedIndex) {
        for (email in index.emailsLower) {
            if (email.isNotEmpty()) savedAliases.add(email)
        }
    }
    val visibleRecent = filterRecentContacts(recentRows, hiddenKeys, "", savedAliases)
    val q = query.trim()
    var savedSectionGrouped = false
    if (q.isNotEmpty()) {
        val seen = HashSet<String>()
        val savedHits = ArrayList<SavedContactIndex>()
        for (index in savedIndex.filter { it.matchesQuery(q) }.sortedWith(contactIndexComparator)) {
            val keys = index.emailsLower.filter { it.isNotEmpty() }
                .ifEmpty { listOf("id:" + index.person.id) }
            if (keys.any { it in seen }) continue
            seen.addAll(keys)
            savedHits.add(index)
        }
        val recentHits = ArrayList<RecentContactRow>()
        for (row in visibleRecent) {
            if (!row.matchesQuery(q)) continue
            if (row.addressKey in seen || row.addressKey in savedAliases) continue
            seen.add(row.addressKey)
            recentHits.add(row)
        }
        val total = savedHits.size + recentHits.size
        if (total == 0) {
            if (recentReady) {
                // Without a mailbox account there is no NEW action; only the mailbox guide.
                entries.add(MessageEntry(
                    key = "msg:search-empty",
                    text = "没有匹配的联系人",
                    primaryKey = null,
                    primaryLabel = null,
                    secondaryKey = if (accountsEmpty) ContactAction.MAILBOXES else null,
                    secondaryLabel = if (accountsEmpty) "我的邮箱" else null
                ))
            }
        } else {
            entries.add(HeaderEntry(
                key = "h:search",
                title = "搜索结果",
                meta = total.toString()
            ))
            var position = 0
            for (index in savedHits) {
                entries.add(savedRowEntry(
                    key = "search:s:" + index.person.id,
                    index = index,
                    first = position == 0,
                    last = position == total - 1,
                    notifiedKeys = notifiedKeys
                ))
                position++
            }
            for (row in recentHits) {
                entries.add(recentRowEntry(
                    key = "search:r:" + row.addressKey,
                    row = row,
                    first = position == 0,
                    last = position == total - 1,
                    notifiedKeys = notifiedKeys
                ))
                position++
            }
        }
    } else {
        if (visibleRecent.isNotEmpty()) {
            entries.add(HeaderEntry(
                key = "h:recent",
                title = "最近联系人",
                meta = visibleRecent.size.toString(),
                actionKey = ContactAction.TOGGLE_RECENT,
                actionLabel = recentToggleLabel(recentCollapsed)
            ))
            if (!recentCollapsed) {
                visibleRecent.forEachIndexed { position, row ->
                    entries.add(recentRowEntry(
                        key = "recent:" + row.addressKey,
                        row = row,
                        first = position == 0,
                        last = position == visibleRecent.lastIndex,
                        notifiedKeys = notifiedKeys
                    ))
                }
            }
        }

        val vip = savedIndex.filter { it.person.vip }.sortedWith(contactIndexComparator)
        if (vip.isNotEmpty()) {
            entries.add(HeaderEntry(
                key = "h:vip",
                title = "VIP 联系人",
                meta = vip.size.toString(),
                vip = true
            ))
            vip.forEachIndexed { position, index ->
                entries.add(savedRowEntry(
                    key = "vip:" + index.person.id,
                    index = index,
                    first = position == 0,
                    last = position == vip.lastIndex,
                    notifiedKeys = notifiedKeys
                ))
            }
        }

        val allSaved = savedIndex.sortedWith(contactIndexComparator)
        if (allSaved.isNotEmpty()) {
            entries.add(HeaderEntry(
                key = "h:all",
                title = "全部联系人",
                meta = allSaved.size.toString()
            ))
            savedSectionGrouped = allSaved.size >= CONTACT_INDEX_MIN_PEOPLE
            if (savedSectionGrouped) {
                val grouped = allSaved.groupBy { it.letter }
                val letters = grouped.keys.sortedWith(
                    compareBy<String> { if (it == "#") "\uFFFF" else it }
                )
                for (letter in letters) {
                    entries.add(HeaderEntry(
                        key = "g:$letter",
                        title = letter,
                        anchor = letter
                    ))
                    val group = grouped.getValue(letter)
                    group.forEachIndexed { position, index ->
                        entries.add(savedRowEntry(
                            key = "all:" + index.person.id,
                            index = index,
                            first = position == 0,
                            last = position == group.lastIndex,
                            notifiedKeys = notifiedKeys
                        ))
                    }
                }
            } else {
                allSaved.forEachIndexed { position, index ->
                    entries.add(savedRowEntry(
                        key = "all:" + index.person.id,
                        index = index,
                        first = position == 0,
                        last = position == allSaved.lastIndex,
                        notifiedKeys = notifiedKeys
                    ))
                }
            }
        }

        if (savedIndex.isEmpty() && visibleRecent.isEmpty() && recentReady) {
            val canCreate = !accountsEmpty
            entries.add(MessageEntry(
                key = "msg:empty",
                text = if (accountsEmpty) "添加邮箱并收信后，这里会显示最近联系人。"
                       else "暂无已保存的联系人或最近联系人。",
                primaryKey = if (canCreate) ContactAction.NEW else null,
                primaryLabel = if (canCreate) "新建联系人" else null,
                secondaryKey = if (accountsEmpty) ContactAction.MAILBOXES else null,
                secondaryLabel = if (accountsEmpty) "我的邮箱" else null
            ))
        }
    }

    val anchors = entries.mapIndexedNotNull { index, entry ->
        val header = entry as? HeaderEntry ?: return@mapIndexedNotNull null
        val anchor = header.anchor ?: return@mapIndexedNotNull null
        anchor to index
    }
    val showIndex = q.isEmpty() && savedSectionGrouped &&
        savedIndex.size >= CONTACT_INDEX_MIN_PEOPLE && anchors.size >= 2
    return ContactListModel(entries, anchors, showIndex)
}
