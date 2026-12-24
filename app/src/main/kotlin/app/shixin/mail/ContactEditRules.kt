package app.shixin.mail

// Pure contact-email editing rules. Keep this file free of Compose/Android
// dependencies so check-mail.sh can compile it with ContactsCheck on the JVM.

internal const val CONTACT_EMAIL_LIMIT = 20

// Save payload: trim every row, keep input order/case, drop blank rows.
internal fun contactEmailAddressesForSave(emails: List<String>): List<String> =
    emails.map { it.trim() }.filter { it.isNotEmpty() }

// The first row with non-blank text is the default sending address.
internal fun contactEmailDefaultIndex(emails: List<String>): Int =
    emails.indexOfFirst { it.trim().isNotEmpty() }

internal fun addContactEmail(emails: List<String>, limit: Int = CONTACT_EMAIL_LIMIT): List<String> =
    if (emails.size >= limit) emails else emails + ""

// A single row is never removable, including the only remaining blank row.
internal fun removeContactEmail(emails: List<String>, index: Int): List<String> {
    if (emails.size <= 1 || index !in emails.indices) return emails
    return emails.filterIndexed { i, _ -> i != index }
}

// Only a non-blank, non-default row moves. Existing text and relative order of
// every other row are preserved; blanks never become default.
internal fun makeContactEmailDefault(emails: List<String>, index: Int): List<String> {
    if (index !in emails.indices) return emails
    if (emails[index].trim().isEmpty()) return emails
    if (contactEmailDefaultIndex(emails) == index) return emails
    val next = emails.toMutableList()
    val value = next.removeAt(index)
    next.add(0, value)
    return next
}

// Stable row ids keep BasicTextField state attached to the right email when
// rows are added, removed or moved to become the default.
internal data class ContactEmailDraft(val id: Long, val value: String)

internal data class ContactEmailDraftList(
    val items: List<ContactEmailDraft>,
    val nextId: Long
) {
    val values: List<String> get() = items.map { it.value }
    val defaultIndex: Int get() = items.indexOfFirst { it.value.trim().isNotEmpty() }
    val defaultId: Long? get() = items.getOrNull(defaultIndex)?.id

    fun update(index: Int, value: String): ContactEmailDraftList {
        if (index !in items.indices || items[index].value == value) return this
        return copy(items = items.mapIndexed { i, row ->
            if (i == index) row.copy(value = value) else row
        })
    }

    fun updateById(id: Long, value: String): ContactEmailDraftList =
        update(items.indexOfFirst { it.id == id }, value)

    fun add(limit: Int = CONTACT_EMAIL_LIMIT): ContactEmailDraftList {
        if (items.size >= limit) return this
        return copy(
            items = items + ContactEmailDraft(nextId, ""),
            nextId = nextId + 1
        )
    }

    fun remove(index: Int): ContactEmailDraftList {
        if (items.size <= 1 || index !in items.indices) return this
        return copy(items = items.filterIndexed { i, _ -> i != index })
    }

    fun removeById(id: Long): ContactEmailDraftList =
        remove(items.indexOfFirst { it.id == id })

    fun makeDefault(index: Int): ContactEmailDraftList {
        if (index !in items.indices) return this
        if (items[index].value.trim().isEmpty()) return this
        if (defaultIndex == index) return this
        val row = items[index]
        return copy(items = listOf(row) + items.filterIndexed { i, _ -> i != index })
    }

    fun makeDefaultById(id: Long): ContactEmailDraftList =
        makeDefault(items.indexOfFirst { it.id == id })

    fun replaceValues(values: List<String>): ContactEmailDraftList {
        val nextValues = values.ifEmpty { listOf("") }
        if (nextValues == this.values) return this
        var id = nextId
        val nextItems = nextValues.mapIndexed { index, value ->
            val existing = items.getOrNull(index)
            if (existing != null) existing.copy(value = value)
            else ContactEmailDraft(id++, value)
        }
        return ContactEmailDraftList(nextItems, id)
    }
}

internal fun contactEmailDrafts(initial: List<String>): ContactEmailDraftList {
    val values = initial.ifEmpty { listOf("") }
    return ContactEmailDraftList(
        items = values.mapIndexed { index, value -> ContactEmailDraft(index.toLong(), value) },
        nextId = values.size.toLong()
    )
}
