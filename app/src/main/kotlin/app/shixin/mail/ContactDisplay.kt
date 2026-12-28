package app.shixin.mail

internal data class ContactDisplay(
    val name: String,
    val saved: SavedContact?,
    val contact: MailContact?
)

// Resolve only a validated single From header; a bare display name can never
// impersonate a saved contact. Own mailbox addresses are never contact targets.
internal fun contactFor(raw: String, own: Set<String>): MailContact? {
    val parsed = contactFrom(raw) ?: return null
    if (parsed.key.isEmpty() || parsed.key in own) return null
    return parsed
}

internal fun contactDisplay(
    raw: String,
    fallbackName: String,
    book: ContactBook,
    own: Set<String>
): ContactDisplay {
    val fallback = fallbackName.ifBlank { "未知发件人" }
    val contact = contactFor(raw, own) ?: return ContactDisplay(fallback, null, null)
    val saved = book.byEmail[contact.key]
    val name = saved?.label?.takeIf { it.isNotBlank() } ?: contact.name.ifBlank { fallback }
    return ContactDisplay(name, saved, contact)
}
