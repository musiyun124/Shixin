package app.shixin.mail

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
