package app.shixin.mail

import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode

/** Literal pieces never leave the device. No placeholder needs to survive translation. */
internal data class GooglePiece(val text: String, val translate: Boolean)
internal data class GooglePlan(val subject: List<GooglePiece>, val body: List<GooglePiece>)

/** Conservative percent-encoded UTF-8 budget; a local strategy, not a service limit. */
internal fun googleEncodedLength(text: String): Int {
    var total = 0
    for (byte in text.toByteArray(Charsets.UTF_8)) {
        val c = byte.toInt() and 255
        total += if (c in 65..90 || c in 97..122 || c in 48..57 || c == 45 || c == 46 || c == 95) 1 else 3
    }
    return total
}

/** Lossless boundaries: concatenating the returned strings always yields the input. */
internal fun googleSplitText(text: String, maxEncodedBytes: Int = 1800): List<String> {
    require(maxEncodedBytes >= 12) // One Unicode scalar may consume 12 encoded bytes.
    if (text.isEmpty()) return emptyList()
    val out = mutableListOf<String>()
    var start = 0
    while (start < text.length) {
        var end = start
        var budget = 0
        var paragraph = -1
        var sentence = -1
        var space = -1
        while (end < text.length) {
            val count = Character.charCount(text.codePointAt(end))
            val next = end + count
            val cost = googleEncodedLength(text.substring(end, next))
            if (budget + cost > maxEncodedBytes) break
            budget += cost
            val cp = text.codePointAt(end)
            end = next
            if (cp == 10 || cp == 13) paragraph = end
            if (cp == 46 || cp == 33 || cp == 63 || cp == 0x3002 || cp == 0xff01 || cp == 0xff1f || cp == 59) sentence = end
            if (Character.isWhitespace(cp)) space = end
        }
        check(end > start)
        if (end < text.length) {
            val halfway = start + (end - start) / 2
            end = when {
                paragraph > halfway -> paragraph
                sentence > halfway -> sentence
                space > halfway -> space
                else -> end
            }
        }
        out += text.substring(start, end)
        start = end
    }
    return out
}

// Code first, then addresses: matched spans are emitted literally, not uploaded.
private val googleProtectedText = Regex(
    "(?ms)^([ \\t]*)(```|~~~)[^\\r\\n]*\\r?\\n.*?(?:^\\1\\2[^\\r\\n]*(?:\\r?\\n|\\z)|\\z)" +
        "|(?m)^(?: {4}|\\t)[^\\r\\n]*(?:\\r?\\n|$)" +
        "|`+[^`\\r\\n]+`+" +
        "|(?i:(?:https?://|ftp://|mailto:|tel:|www\\.)[^\\s<>\\\"'`]+)" +
        "|(?i:[a-z0-9.!#$%&'*+/=?^_`{|}~-]+@[a-z0-9](?:[a-z0-9.-]*[a-z0-9])?\\.[a-z]{2,})"
)

private class GooglePieces {
    private val result = mutableListOf<GooglePiece>()
    private val pending = StringBuilder()
    val pieces: List<GooglePiece> get() { flush(); return result.toList() }
    private fun add(text: String, translate: Boolean) {
        if (text.isEmpty()) return
        result += GooglePiece(text, translate && text.isNotBlank())
    }
    fun literal(text: String) { flush(); add(text, false) }
    fun text(text: String) { pending.append(text) }
    private fun flush() {
        if (pending.isEmpty()) return
        val text = pending.toString()
        pending.setLength(0)
        var at = 0
        googleProtectedText.findAll(text).forEach { match ->
            translatable(text.substring(at, match.range.first))
            literal(match.value)
            at = match.range.last + 1
        }
        translatable(text.substring(at))
    }
    private fun translatable(text: String) {
        // Keep layout outside network responses: the service may normalize whitespace.
        val whitespace = Regex("[\\r\\n]+|^[ \\t]+|[ \\t]+$")
        var at = 0
        whitespace.findAll(text).forEach { match ->
            googleSplitText(text.substring(at, match.range.first)).forEach { add(it, true) }
            literal(match.value)
            at = match.range.last + 1
        }
        googleSplitText(text.substring(at)).forEach { add(it, true) }
    }
    fun newline() {
        flush()
        if (result.isNotEmpty() && !result.last().text.endsWith('\n')) literal("\n")
    }
}

/** Fail closed rather than uploading content whose visibility we cannot safely determine. */
internal class GoogleUnsafeHtmlException : IllegalArgumentException(
    "邮件含无法安全判断可见性的复杂样式，未发送正文；请查看原文"
)

private fun googleCssWithoutComments(css: String): String {
    val out = StringBuilder()
    var quote: Char? = null
    var at = 0
    while (at < css.length) {
        val ch = css[at]
        if (ch == '\\') throw GoogleUnsafeHtmlException() // CSS escapes need a full CSS parser.
        if (quote != null) {
            out.append(ch)
            if (ch == quote) quote = null
            at++
        } else if (ch == '\'' || ch == '"') {
            quote = ch; out.append(ch); at++
        } else if (css.startsWith("/*", at)) {
            val end = css.indexOf("*/", at + 2)
            if (end < 0) throw GoogleUnsafeHtmlException()
            at = end + 2
        } else { out.append(ch); at++ }
    }
    if (quote != null) throw GoogleUnsafeHtmlException()
    return out.toString()
}

private fun googleStyleHidden(raw: String): Boolean {
    val style = googleCssWithoutComments(raw)
    val declarations = style.split(';').filter { it.isNotBlank() }.map { declaration ->
        val colon = declaration.indexOf(':')
        if (colon <= 0) throw GoogleUnsafeHtmlException()
        declaration.substring(0, colon).trim().lowercase() to
            declaration.substring(colon + 1).replace(Regex("(?i)!\\s*important\\s*$"), "").trim().lowercase()
    }
    fun zero(value: String) = value.matches(Regex("[+-]?(?:0+(?:\\.0*)?|\\.0+)(?:px|em|rem|%|pt)?"))
    return declarations.any { (property, value) ->
        if ((property in setOf("display", "visibility", "opacity", "width", "height", "max-height", "max-width", "font-size", "clip", "clip-path", "transform", "position", "left", "top") &&
                ("var(" in value || "calc(" in value)) || property.startsWith("--")) throw GoogleUnsafeHtmlException()
        when (property) {
            "display" -> value == "none"
            "visibility" -> value == "hidden" || value == "collapse"
            "content-visibility" -> value == "hidden"
            "opacity" -> zero(value)
            "mso-hide" -> value == "all"
            "width", "height", "max-height", "max-width", "font-size" -> zero(value)
            "clip" -> when {
                value == "auto" -> false
                value.matches(Regex("rect\\(\\s*0(?:px)?(?:[ ,]+0(?:px)?){3}\\s*\\)")) -> true
                else -> throw GoogleUnsafeHtmlException()
            }
            "clip-path" -> when (value.replace(" ", "")) {
                "none" -> false
                "inset(50%)", "inset(100%)" -> true
                else -> throw GoogleUnsafeHtmlException()
            }
            "filter", "-webkit-filter", "mask", "mask-image", "-webkit-mask", "animation", "animation-name" ->
                if (value != "none") throw GoogleUnsafeHtmlException() else false
            "left", "top", "text-indent" -> value.matches(Regex("-[1-9][0-9]{2,}(?:px|em|rem|pt)"))
            "transform" -> if (value != "none") throw GoogleUnsafeHtmlException() else false
            else -> false
        }
    }
}

/** Only top-level ordinary rules are applied; conditional rules are never promoted. */
private fun googleTopLevelRules(raw: String): List<Pair<String, String>> {
    val css = googleCssWithoutComments(raw)
    val rules = mutableListOf<Pair<String, String>>()
    var at = 0
    while (at < css.length) {
        while (at < css.length && css[at].isWhitespace()) at++
        if (at == css.length) break
        val open = css.indexOf('{', at)
        if (open < 0) throw GoogleUnsafeHtmlException()
        val selector = css.substring(at, open).trim()
        var depth = 1
        var quote: Char? = null
        var end = open + 1
        while (end < css.length && depth > 0) {
            val ch = css[end]
            if (quote != null) { if (ch == quote) quote = null }
            else when (ch) {
                '\'', '"' -> quote = ch
                '{' -> depth++
                '}' -> depth--
            }
            end++
        }
        if (depth != 0 || quote != null) throw GoogleUnsafeHtmlException()
        val body = css.substring(open + 1, end - 1)
        if (selector.startsWith("@")) {
            // Print-only CSS cannot affect the on-screen body. Other conditions are unknown.
            if (!selector.matches(Regex("(?i)@media\\s+(?:only\\s+)?print"))) throw GoogleUnsafeHtmlException()
        } else {
            if ('{' in body || '}' in body || '@' in selector || ';' in selector || selector.isBlank()) throw GoogleUnsafeHtmlException()
            rules += selector to body
        }
        at = end
    }
    return rules
}

private fun googleSafeLiteralHref(raw: String): String? {
    val href = raw.trim()
    if (href.isEmpty() || href.any { it.code < 32 || it.code == 127 }) return null
    val scheme = Regex("^([A-Za-z][A-Za-z0-9+.-]*):").find(href)?.groupValues?.get(1)?.lowercase()
    return if (scheme in setOf("javascript", "vbscript", "data", "file", "blob", "intent")) null else href
}

private val googleUnsafeTags = "head,script,style,template,noscript,iframe,object,embed,applet,form,input,button,select,textarea,base,link,meta,svg,math,audio,video,canvas,img,picture,source"

private fun googleVisibleHtml(html: String): List<GooglePiece> {
    // parse() is deliberately offline. Never fetch external CSS, images, or link targets.
    val doc = Jsoup.parse(html)
    // Never fetch external styles; their visibility effects cannot be established offline.
    if (doc.select("link[rel=stylesheet]").isNotEmpty()) throw GoogleUnsafeHtmlException()
    doc.select("style").toList().forEach { sheet ->
        val media = sheet.attr("media").trim().lowercase()
        if (media == "print" || media == "only print") return@forEach
        if (media.isNotEmpty() && media != "all" && media != "screen") throw GoogleUnsafeHtmlException()
        googleTopLevelRules(sheet.data()).forEach { (selector, declarations) ->
            if (googleStyleHidden(declarations)) {
                // Stateful selectors are not determinable by an offline text extractor.
                if (Regex("(?i):(?:hover|focus|active|visited|target|checked|before|after)").containsMatchIn(selector)) throw GoogleUnsafeHtmlException()
                try { doc.select(selector).remove() }
                catch (_: org.jsoup.select.Selector.SelectorParseException) { throw GoogleUnsafeHtmlException() }
            }
        }
    }
    doc.select(googleUnsafeTags).remove()
    doc.allElements.toList().forEach { element ->
        val hidden = element.hasAttr("hidden") || element.attr("aria-hidden").equals("true", true) ||
            googleStyleHidden(element.attr("style")) ||
            listOf("width", "height").any { element.hasAttr(it) && element.attr(it).trim().matches(Regex("0(?:px|%)?")) }
        if (hidden) element.remove()
    }
    val out = GooglePieces()
    fun visit(node: Node) {
        when (node) {
            is TextNode -> out.text(node.wholeText)
            is Element -> {
                val tag = node.normalName()
                when {
                    tag == "details" && !node.hasAttr("open") -> {
                        node.children().firstOrNull { it.normalName() == "summary" }?.let(::visit)
                        out.newline()
                    }
                    tag == "br" -> out.literal("\n")
                    tag == "pre" || tag == "code" -> {
                        if (tag == "pre") out.newline()
                        out.literal(node.wholeText())
                        if (tag == "pre") out.newline()
                    }
                    else -> {
                        val block = node.tag().isBlock && tag != "body"
                        if (block) out.newline()
                        node.childNodes().forEach(::visit)
                        if (tag == "a") {
                            val href = googleSafeLiteralHref(node.attr("href"))
                            // Literal text only: retain relative/cid links without resolving or executing.
                            if (href != null && href != node.text()) out.literal(" ($href)")
                        }
                        if (tag == "td" || tag == "th") out.literal("\t")
                        if (block) out.newline()
                    }
                }
            }
        }
    }
    visit(doc.body())
    return out.pieces
}

internal fun googleTextPlan(subject: String, plain: String, html: String?): GooglePlan {
    val title = GooglePieces().apply { text(subject) }.pieces
    val body = if (!html.isNullOrBlank()) googleVisibleHtml(html)
        else GooglePieces().apply { text(plain) }.pieces
    return GooglePlan(title, body)
}
