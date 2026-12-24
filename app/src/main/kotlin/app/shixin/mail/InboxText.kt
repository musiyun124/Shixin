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

// Image alt text such as "Cloudflare logo" is decoration, not readable content.
internal fun isImageAltBoilerplate(alt: String): Boolean {
    val text = oneLine(alt)
    if (text.isEmpty()) return true
    val lower = text.lowercase()
    if (text.length <= 60 && lower.endsWith(" logo") && text.count { it.isWhitespace() } <= 3) return true
    if (text.length <= 60 && lower == "logo") return true
    return false
}

private fun isBoilerplateLine(line: String): Boolean {
    val text = oneLine(line)
    if (text.isEmpty()) return true
    if (text.length > 80) return false
    if (isImageAltBoilerplate(text)) return true
    val lower = text.lowercase()
    return lower.startsWith("view this email in your browser") ||
        lower.startsWith("view in browser") ||
        lower.startsWith("view online") ||
        lower.startsWith("email not displaying correctly") ||
        lower.startsWith("having trouble viewing this email") ||
        lower.startsWith("if you can't see this email") ||
        lower.startsWith("if you cannot see this email") ||
        lower.startsWith("if you can't view this email") ||
        lower.startsWith("if you cannot view this email")
}

// Some senders' plain text starts with logo alt text; keep the real paragraph.
private val leadingLogo = Regex("(?i)^(?:[\\p{L}\\p{N}.&'’-]+\\s+){0,2}logo\\s*")

private fun previewText(body: String, subject: String): String {
    val kept = body.replace("\r\n", "\n").replace('\r', '\n').take(6000).split('\n')
        .map { it.trim() }.filterNot { isBoilerplateLine(it) }
    var line = oneLine(kept.joinToString(" ")).take(600)
    val stripped = leadingLogo.replace(line, "").trimStart(' ', ':', '：', '-', '｜', '|')
    if (stripped.isNotEmpty()) line = stripped
    if (line == subject) return ""
    if (subject.isNotBlank() && line.startsWith(subject) &&
        line.getOrNull(subject.length) in listOf(' ', '：', ':', '｜', '|')) {
        return line.drop(subject.length).trimStart(' ', ':', '：', '｜', '|')
    }
    return line
}

private fun htmlPreview(html: String?): String {
    if (html.isNullOrBlank()) return ""
    val body = html.substringAfter("-->", html).take(20000)
    return runCatching {
        val doc = org.jsoup.Jsoup.parse(body)
        doc.select("script,style,noscript,template,svg,head").remove()
        oneLine(doc.body().text())
    }.getOrDefault("")
}

internal fun inboxSnippet(body: String, subject: String, html: String? = null): String {
    var line = previewText(body, subject)
    if (line.isEmpty()) {
        val fromHtml = htmlPreview(html).take(600)
        if (fromHtml.isNotEmpty()) line = previewText(fromHtml, subject)
    }
    return line.take(600)
}
