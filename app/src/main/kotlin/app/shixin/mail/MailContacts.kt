package app.shixin.mail

import org.json.JSONArray
import org.json.JSONObject

internal data class MailContact(val name: String, val address: String) {
    // List keys stay stable without lowercasing on every scroll frame.
    val key = address.lowercase()
}

// A cheap identity for "this contact set is unchanged". The inbox snapshot is a new
// object on every refresh; keying the derivation on this string keeps an idle refresh
// from replacing the whole list while the user is scrolling.
internal fun contactSignature(accounts: List<Account>, slot: Int): String =
    accounts.asSequence()
        .filter { slot < 0 || it.slot == slot }
        .sortedBy { it.slot }
        .joinToString("|") { "${it.slot}:${it.messages.size}:${it.last}" }

// Local headers only. Keep the address shown in the list and the compose recipient identical.
internal fun recentContacts(accounts: List<Account>, slot: Int): List<MailContact> =
    recentContacts(accounts, slot, ContactBook())

internal fun filterContacts(contacts: List<MailContact>, search: String): List<MailContact> {
    val query = search.trim()
    return if (query.isEmpty()) contacts else contacts.filter {
        it.name.contains(query, true) || it.address.contains(query, true)
    }
}

// A trusted single From header, or null for blank/multi-address/group/control input.
// The address keeps the header's original case for display; ContactBook lookup normalizes.
internal fun contactFrom(raw: String): MailContact? {
    if (raw.isBlank() || raw.length > 4096) return null
    if (raw.any { it == '\r' || it == '\n' || Character.isISOControl(it) }) return null
    val address = replyAddress(raw)
    if (address.isBlank()) return null
    return MailContact(senderLabel(raw), address)
}

// Recently seen senders, minus addresses the user hid. Saved contacts can rename a
// recent sender (including via an alias address) but never hide it without hide().
internal fun recentContacts(accounts: List<Account>, slot: Int, book: ContactBook): List<MailContact> {
    val own = accounts.mapTo(hashSetOf()) { it.address.lowercase() }
    val hidden = book.hidden.mapTo(hashSetOf()) { it.trim().lowercase() }
    val latest = mutableMapOf<String, Pair<Long, MailContact>>()
    for (account in accounts) {
        if (slot >= 0 && slot != account.slot) continue
        for (message in account.messages) {
            val contact = contactFrom(message.from) ?: continue
            val key = contact.address.lowercase()
            if (key in own || key in hidden) continue
            if ((latest[key]?.first ?: Long.MIN_VALUE) >= message.time) continue
            val name = book.byEmail[key]?.label ?: contact.name
            latest[key] = message.time to MailContact(name, contact.address)
        }
    }
    return latest.values.sortedByDescending { it.first }.map { it.second }
}

internal data class SavedContact(
    val id: String = java.util.UUID.randomUUID().toString(),
    val name: String = "",
    val emails: List<String> = emptyList(),
    val company: String = "",
    val note: String = "",
    val phone: String = "",
    val vip: Boolean = false
) {
    // Name when present, otherwise the first (default) email address.
    val label: String get() = name.ifBlank { emails.firstOrNull().orEmpty() }
}

internal data class ContactBook(
    val people: List<SavedContact> = emptyList(),
    val hidden: Set<String> = emptySet()
) {
    // Lowercase email -> owner, computed once per immutable book revision.
    val byEmail: Map<String, SavedContact> = buildMap {
        for (person in people) {
            for (email in person.emails) put(email.trim().lowercase(), person)
        }
    }

    // Only a validated single From header can resolve a contact.
    fun lookup(from: String): SavedContact? {
        val contact = contactFrom(from) ?: return null
        return byEmail[contact.address.trim().lowercase()]
    }
}

private const val CONTACT_NAME_MAX = 100
private const val CONTACT_COMPANY_MAX = 100
private const val CONTACT_PHONE_MAX = 40
private const val CONTACT_NOTE_MAX = 1000
private const val CONTACT_EMAIL_MAX = 20
private const val CONTACT_BOOK_VERSION = 1

internal const val CONTACT_BOOK_OWNER = "local-contacts"
internal const val CONTACT_BOOK_KIND = "contact_book"
internal const val CONTACT_BOOK_REF = "book"
internal const val CONTACT_BOOK_MAX_BYTES = 900_000

private val contactUnsafeChars = Regex("[\\p{Cc}\\p{Cf}\\p{Zl}\\p{Zp}]")

internal class ContactStorageException(message: String, cause: Throwable? = null) : IllegalStateException(message, cause)
internal class ContactValidationException(message: String, cause: Throwable? = null) : IllegalArgumentException(message, cause)

private inline fun contactRequire(value: Boolean, lazyMessage: () -> String) {
    if (!value) throw ContactValidationException(lazyMessage())
}

private fun normalizeContactEmail(raw: String): String {
    contactRequire(raw.isNotEmpty()) { "邮箱地址不能为空" }
    contactRequire(!contactUnsafeChars.containsMatchIn(raw)) { "邮箱地址包含无效字符" }
    val email = raw.trim()
    contactRequire(email.isNotEmpty()) { "邮箱地址不能为空" }
    contactRequire(email.length <= 254) { "邮箱地址过长" }
    val parsed = try {
        addresses(email)
    } catch (e: Exception) {
        throw ContactValidationException("邮箱地址格式不正确", e)
    }
    contactRequire(parsed.size == 1 && parsed[0] == email) { "邮箱地址格式不正确" }
    return email
}

private fun cleanContactText(raw: String, field: String, max: Int): String {
    contactRequire(!contactUnsafeChars.containsMatchIn(raw)) { "${field}包含无效字符" }
    val value = raw.trim()
    contactRequire(value.length <= max) { "${field}不能超过${max}个字符" }
    return value
}

private fun SavedContact.checkedContact(): SavedContact {
    contactRequire(id.isNotBlank()) { "联系人标识不能为空" }
    contactRequire(id == id.trim() && id.length <= 100 && !contactUnsafeChars.containsMatchIn(id)) { "联系人标识无效" }
    val cleanName = cleanContactText(name, "姓名", CONTACT_NAME_MAX)
    val cleanCompany = cleanContactText(company, "公司", CONTACT_COMPANY_MAX)
    val cleanPhone = cleanContactText(phone, "电话", CONTACT_PHONE_MAX)
    val noteInput = note.replace("\r\n", "\n").replace('\r', '\n')
    contactRequire(!contactUnsafeChars.containsMatchIn(noteInput.replace("\n", "").replace("\t", ""))) { "备注包含无效字符" }
    val cleanNote = noteInput.trim()
    contactRequire(cleanNote.length <= CONTACT_NOTE_MAX) { "备注不能超过${CONTACT_NOTE_MAX}个字符" }
    contactRequire(emails.isNotEmpty()) { "请至少填写一个邮箱地址" }
    contactRequire(emails.size <= CONTACT_EMAIL_MAX) { "邮箱数量不能超过${CONTACT_EMAIL_MAX}个" }
    val seen = HashSet<String>(emails.size)
    val cleanEmails = ArrayList<String>(emails.size)
    for (raw in emails) {
        val email = normalizeContactEmail(raw)
        contactRequire(seen.add(email.lowercase())) { "同一联系人不能重复填写相同邮箱" }
        cleanEmails.add(email)
    }
    return copy(
        id = id,
        name = cleanName,
        emails = cleanEmails,
        company = cleanCompany,
        note = cleanNote,
        phone = cleanPhone,
        vip = vip
    )
}

private fun ContactBook.checkedBook(): ContactBook {
    val cleanPeople = ArrayList<SavedContact>(people.size)
    val ids = HashSet<String>(people.size)
    val usedEmails = HashSet<String>()
    for (person in people) {
        val clean = person.checkedContact()
        contactRequire(ids.add(clean.id)) { "联系人标识重复" }
        for (email in clean.emails) {
            contactRequire(usedEmails.add(email.lowercase())) { "该邮箱已属于其他联系人" }
        }
        cleanPeople.add(clean)
    }
    val cleanHidden = LinkedHashSet<String>(hidden.size)
    for (email in hidden) cleanHidden.add(normalizeContactEmail(email).lowercase())
    return ContactBook(cleanPeople, cleanHidden)
}

internal fun ContactBook.upsert(person: SavedContact): ContactBook {
    val base = checkedBook()
    val clean = person.checkedContact()
    val index = base.people.indexOfFirst { it.id == clean.id }
    val nextPeople = ArrayList<SavedContact>(base.people.size + if (index < 0) 1 else 0)
    nextPeople.addAll(base.people)
    if (index >= 0) nextPeople[index] = clean else nextPeople.add(clean)
    val owners = HashMap<String, String>()
    for (person in nextPeople) {
        for (email in person.emails) {
            val owner = owners.put(email.lowercase(), person.id)
            contactRequire(owner == null || owner == person.id) { "该邮箱已属于其他联系人" }
        }
    }
    return ContactBook(nextPeople, base.hidden)
}

internal fun ContactBook.remove(id: String): ContactBook {
    if (id.isEmpty()) return this
    val next = people.filterNot { it.id == id }
    return if (next.size == people.size) this else copy(people = next)
}

internal fun ContactBook.hide(email: String): ContactBook {
    val clean = normalizeContactEmail(email).lowercase()
    if (clean in hidden) return this
    return copy(hidden = hidden + clean)
}

private fun encodeContactBook(book: ContactBook): String {
    val people = JSONArray()
    for (person in book.people) {
        val emails = JSONArray()
        for (email in person.emails) emails.put(email)
        people.put(
            JSONObject()
                .put("id", person.id)
                .put("name", person.name)
                .put("emails", emails)
                .put("company", person.company)
                .put("note", person.note)
                .put("phone", person.phone)
                .put("vip", person.vip)
        )
    }
    val hidden = JSONArray()
    for (email in book.hidden.sorted()) hidden.put(email)
    return JSONObject()
        .put("version", CONTACT_BOOK_VERSION)
        .put("people", people)
        .put("hidden", hidden)
        .toString()
}

private fun readContactString(obj: JSONObject, key: String): String {
    if (!obj.has(key) || obj.isNull(key)) return ""
    val value = obj.opt(key)
    if (value !is String) throw ContactStorageException("联系人数据已损坏")
    return value
}

private fun readContactBoolean(obj: JSONObject, key: String): Boolean {
    if (!obj.has(key) || obj.isNull(key)) return false
    val value = obj.opt(key)
    if (value !is Boolean) throw ContactStorageException("联系人数据已损坏")
    return value
}

private fun decodeContactBook(raw: String): ContactBook {
    val root = try {
        JSONObject(raw)
    } catch (e: Exception) {
        throw ContactStorageException("联系人数据已损坏", e)
    }
    val version = root.opt("version")
    if (version !is Int || version != CONTACT_BOOK_VERSION) {
        throw ContactStorageException("联系人数据版本不受支持")
    }
    val peopleArray = root.optJSONArray("people") ?: throw ContactStorageException("联系人数据已损坏")
    val people = ArrayList<SavedContact>(peopleArray.length())
    for (i in 0 until peopleArray.length()) {
        val item = peopleArray.optJSONObject(i) ?: throw ContactStorageException("联系人数据已损坏")
        val emailsArray = item.optJSONArray("emails") ?: throw ContactStorageException("联系人数据已损坏")
        val emails = ArrayList<String>(emailsArray.length())
        for (j in 0 until emailsArray.length()) {
            val email = emailsArray.opt(j)
            if (email !is String) throw ContactStorageException("联系人数据已损坏")
            emails.add(email)
        }
        people.add(
            SavedContact(
                id = readContactString(item, "id"),
                name = readContactString(item, "name"),
                emails = emails,
                company = readContactString(item, "company"),
                note = readContactString(item, "note"),
                phone = readContactString(item, "phone"),
                vip = readContactBoolean(item, "vip")
            )
        )
    }
    val hiddenSet = LinkedHashSet<String>()
    if (root.has("hidden") && !root.isNull("hidden")) {
        val hiddenArray = root.optJSONArray("hidden") ?: throw ContactStorageException("联系人数据已损坏")
        for (i in 0 until hiddenArray.length()) {
            val email = hiddenArray.opt(i)
            if (email !is String) throw ContactStorageException("联系人数据已损坏")
            hiddenSet.add(email)
        }
    }
    return try {
        ContactBook(people, hiddenSet).checkedBook()
    } catch (e: IllegalArgumentException) {
        throw ContactStorageException("联系人数据已损坏", e)
    }
}

// Independent encrypted LocalVault row. A corrupt/unsupported payload throws so callers
// never replace unreadable data with an empty book.
internal fun loadContactBook(vault: LocalVault): ContactBook {
    val raw = try {
        vault.read(CONTACT_BOOK_OWNER, CONTACT_BOOK_KIND, CONTACT_BOOK_REF)
    } catch (e: Exception) {
        throw ContactStorageException("读取联系人数据失败", e)
    } ?: return ContactBook()
    return try {
        decodeContactBook(raw)
    } catch (e: ContactStorageException) {
        throw e
    } catch (e: Exception) {
        throw ContactStorageException("联系人数据已损坏", e)
    }
}

internal fun saveContactBook(vault: LocalVault, book: ContactBook) {
    val payload = encodeContactBook(book.checkedBook())
    contactRequire(payload.toByteArray(Charsets.UTF_8).size < CONTACT_BOOK_MAX_BYTES) { "联系人数据过大，无法保存" }
    vault.atomic {
        vault.write(CONTACT_BOOK_OWNER, CONTACT_BOOK_KIND, CONTACT_BOOK_REF, payload)
    }
}
