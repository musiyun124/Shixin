package app.shixin.mail

import javax.mail.internet.MimeUtility

// Display-only formatting. The reader, local search and stored headers use the originals.
private val listSpaces = Regex("[\\s\\p{Z}\\u200B\\uFEFF]+")
internal fun oneLine(value: String) = value.replace(listSpaces, " ").trim()

internal fun senderLabel(raw: String): String {
    val header = oneLine(raw)
    val namePart = header.substringBeforeLast('<', "")
    val decoded = runCatching { MimeUtility.decodeText(namePart) }.getOrDefault(namePart)
    val name = oneLine(decoded).trim(' ', '"', '\\', '\'')
    if (name.isNotBlank() && '@' !in name) return name

    // A quoted email in the display-name field is not a second name.
    val address = header.substringAfterLast('<').substringBefore('>').trim(' ', '"', '\\')
    if ('@' !in address) {
        return oneLine(runCatching { MimeUtility.decodeText(address) }.getOrDefault(address))
            .trim(' ', '"', '\\').ifBlank { "未知发件人" }
    }
    val local = address.substringBeforeLast('@').trim(' ', '"', '\\')
    val domain = address.substringAfterLast('@')
    if (local.isBlank()) return domain.ifBlank { "未知发件人" }
    // Generic mailboxes are more useful identified by domain than by “no-reply”.
    if (domain.isNotBlank() && local.lowercase() in setOf("noreply", "no-reply", "do-not-reply", "notifications", "support")) return domain
    return if (local.length > 14) local.take(9) + "…" + local.takeLast(3) else local
}

internal fun inboxSnippet(body: String, subject: String): String {
    val line = oneLine(body.take(600))
    if (line == subject) return ""
    if (subject.isNotBlank() && line.startsWith(subject) && line.getOrNull(subject.length) in listOf(' ', '：', ':', '｜', '|')) {
        return line.drop(subject.length).trimStart(' ', ':', '：', '｜', '|')
    }
    return line
}
