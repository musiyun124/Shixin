package app.shixin.mail

internal data class MailContact(val name: String, val address: String)

// Local headers only. Keep the address shown in the list and the compose recipient identical.
internal fun recentContacts(accounts: List<Account>, slot: Int): List<MailContact> {
    val own = accounts.mapTo(hashSetOf()) { it.address.lowercase() }
    val latest = mutableMapOf<String, Pair<Long, MailContact>>()
    for (account in accounts) {
        if (slot >= 0 && slot != account.slot) continue
        for (message in account.messages) {
            val from = message.from
            if (from.length > 4096 || from.any { it == '\r' || it == '\n' }) continue
            val address = replyAddress(from)
            val key = address.lowercase()
            if (address.isBlank() || key in own) continue
            if ((latest[key]?.first ?: Long.MIN_VALUE) >= message.time) continue
            latest[key] = message.time to MailContact(senderLabel(from), address)
        }
    }
    return latest.values.sortedByDescending { it.first }.map { it.second }
}

internal fun filterContacts(contacts: List<MailContact>, search: String): List<MailContact> {
    val query = search.trim()
    return if (query.isEmpty()) contacts else contacts.filter {
        it.name.contains(query, true) || it.address.contains(query, true)
    }
}
