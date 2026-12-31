package app.shixin.mail

import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode

/** A slice of a visible source TextNode; offsets are UTF-16 indices, end exclusive. */
internal data class GoogleTextSlice(val node: Int, val start: Int, val end: Int)

/** Literal pieces never leave the device. No placeholder needs to survive translation. */
internal data class GooglePiece(
    val text: String,
    val translate: Boolean,
    val slices: List<GoogleTextSlice> = emptyList()
)
/**
 * [nodeCount] is null for plain-text bodies; otherwise it is the full TextNode count of the
 * parsed source body so write-back can reject mismatched structures before touching text.
 */
internal data class GooglePlan(
    val subject: List<GooglePiece>,
    val body: List<GooglePiece>,
    val nodeCount: Int? = null,
    val targetLanguage: String = "zh-CN"
)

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
    private data class PendingSegment(val start: Int, val end: Int, val node: Int, val nodeStart: Int)
    private val result = mutableListOf<GooglePiece>()
    private val pending = StringBuilder()
    private val pendingMap = mutableListOf<PendingSegment>()
    private var mapped = false
    val pieces: List<GooglePiece> get() { flush(); return result.toList() }
    private fun add(text: String, translate: Boolean, slices: List<GoogleTextSlice> = emptyList()) {
        if (text.isEmpty()) return
        result += GooglePiece(text, translate && text.isNotBlank(), slices)
    }
    fun literal(text: String) { flush(); add(text, false) }
    fun boundary() { flush() }
    fun text(text: String, node: Int = -1, nodeStart: Int = 0) {
        if (text.isEmpty()) return
        val start = pending.length
        pending.append(text)
        if (node >= 0) {
            mapped = true
            pendingMap += PendingSegment(start, pending.length, node, nodeStart)
        }
    }
    private fun slices(map: List<PendingSegment>, start: Int, end: Int): List<GoogleTextSlice> {
        if (!mapped || end <= start) return emptyList()
        val out = mutableListOf<GoogleTextSlice>()
        for (segment in map) {
            if (segment.end <= start) continue
            if (segment.start >= end) break
            val from = maxOf(start, segment.start) - segment.start
            val to = minOf(end, segment.end) - segment.start
            if (to > from) out += GoogleTextSlice(segment.node, segment.nodeStart + from, segment.nodeStart + to)
        }
        return out
    }
    private fun flush() {
        if (pending.isEmpty()) return
        val text = pending.toString()
        val map = pendingMap.toList()
        pending.setLength(0)
        pendingMap.clear()
        var at = 0
        googleProtectedText.findAll(text).forEach { match ->
            translatable(text, at, match.range.first, map)
            add(text.substring(match.range.first, match.range.last + 1), false,
                slices(map, match.range.first, match.range.last + 1))
            at = match.range.last + 1
        }
        translatable(text, at, text.length, map)
    }
    private fun translatable(text: String, start: Int, end: Int, map: List<PendingSegment>) {
        if (end <= start) return
        // Keep layout outside network responses: the service may normalize whitespace.
        val whitespace = Regex("[\\r\\n]+|^[ \\t]+|[ \\t]+$")
        val part = text.substring(start, end)
        var at = 0
        whitespace.findAll(part).forEach { match ->
            emitTranslatable(text, start + at, start + match.range.first, map)
            add(text.substring(start + match.range.first, start + match.range.last + 1), false,
                slices(map, start + match.range.first, start + match.range.last + 1))
            at = match.range.last + 1
        }
        emitTranslatable(text, start + at, end, map)
    }
    private fun emitTranslatable(text: String, start: Int, end: Int, map: List<PendingSegment>) {
        if (end <= start) return
        val part = text.substring(start, end)
        var cursor = start
        googleSplitText(part).forEach { chunk ->
            add(chunk, true, slices(map, cursor, cursor + chunk.length))
            cursor += chunk.length
        }
    }
    fun newline() {
        flush()
        if (result.isNotEmpty() && !result.last().text.endsWith('\n')) literal("\n")
    }
}

/** Kept for compatibility; extraction is best-effort and no longer refuses mail on complex CSS. */
internal class GoogleUnsafeHtmlException : IllegalArgumentException(
    "邮件含无法安全判断可见性的复杂样式，未发送正文；请查看原文"
)

private fun googleCssWithoutComments(css: String): String {
    val out = StringBuilder()
    var quote: Char? = null
    var at = 0
    while (at < css.length) {
        val ch = css[at]
        if (quote != null) {
            out.append(ch)
            if (ch == quote) quote = null
            at++
            continue
        }
        when {
            ch == '\\' -> {
                // Keep escape sequences verbatim; they are not decoded (best effort).
                out.append(ch)
                if (at + 1 < css.length) { out.append(css[at + 1]); at += 2 } else at++
            }
            ch == '\'' || ch == '"' -> { quote = ch; out.append(ch); at++ }
            css.startsWith("/*", at) -> {
                val close = css.indexOf("*/", at + 2)
                at = if (close < 0) css.length else close + 2
            }
            else -> { out.append(ch); at++ }
        }
    }
    return out.toString()
}

/** Best-effort: obvious hidden declarations are detected; unknown or dynamic values are ignored. */
private fun googleStyleHidden(raw: String, leaf: Boolean = false): Boolean {
    val style = googleCssWithoutComments(raw)
    val declarations = style.split(';').mapNotNull { declaration ->
        val colon = declaration.indexOf(':')
        if (colon <= 0) null else
            declaration.substring(0, colon).trim().lowercase() to
                declaration.substring(colon + 1).replace(Regex("(?i)!\\s*important\\s*$"), "").trim().lowercase()
    }
    fun zero(value: String) = value.matches(Regex("[+-]?(?:0+(?:\\.0*)?|\\.0+)(?:px|em|rem|%|pt)?"))
    return declarations.any { (property, value) ->
        when (property) {
            "display" -> value == "none"
            "visibility" -> value == "hidden" || value == "collapse"
            "content-visibility" -> value == "hidden"
            "opacity" -> zero(value)
            "mso-hide" -> value == "all"
            "width", "height", "max-height", "max-width" -> zero(value)
            // Zero font-size is often a layout trick (e.g. Patreon <td style="font-size:0px">)
            // whose children reset font-size; only hide text-only leaf elements.
            "font-size" -> leaf && zero(value)
            "clip" -> value.matches(Regex("rect\\(\\s*0(?:px)?(?:[ ,]+0(?:px)?){3}\\s*\\)"))
            "clip-path" -> value.replace(" ", "") in setOf("inset(50%)", "inset(100%)")
            "left", "top", "text-indent" -> value.matches(Regex("-[1-9][0-9]{2,}(?:px|em|rem|pt)"))
            else -> false
        }
    }
}

/** Best-effort: only top-level ordinary rules are collected; conditional or malformed blocks are skipped. */
private fun googleTopLevelRules(raw: String): List<Pair<String, String>> {
    val css = googleCssWithoutComments(raw)
    val rules = mutableListOf<Pair<String, String>>()
    var at = 0
    while (at < css.length) {
        while (at < css.length && css[at].isWhitespace()) at++
        if (at == css.length) break
        val open = css.indexOf('{', at)
        val semi = css.indexOf(';', at)
        if (semi in 0 until (if (open < 0) Int.MAX_VALUE else open)) { at = semi + 1; continue }
        if (open < 0) break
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
        if (depth != 0) break
        val body = css.substring(open + 1, end - 1)
        if (!selector.startsWith("@") && selector.isNotBlank() && '{' !in body && '}' !in body && ';' !in selector) {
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

private val googleUnsafeTags = "head,title,script,style,template,noscript,iframe,object,embed,applet,form,input,button,select,textarea,base,link,meta,svg,math,audio,video,canvas,img,picture,source"

private fun googleVisibleHtml(html: String): Pair<List<GooglePiece>, Int> {
    // parseBodyFragment matches pictures()/render output, and is deliberately offline.
    // Never fetch external CSS, images, or link targets.
    val doc = Jsoup.parseBodyFragment(html)
    val allTextNodes = mutableListOf<TextNode>()
    fun collectTextNodes(node: Node) {
        for (child in node.childNodes()) {
            when (child) {
                is TextNode -> allTextNodes += child
                is Element -> collectTextNodes(child)
            }
        }
    }
    collectTextNodes(doc.body())
    val nodeIndex = java.util.IdentityHashMap<TextNode, Int>()
    allTextNodes.forEachIndexed { index, textNode -> nodeIndex[textNode] = index }
    // External stylesheets are ignored (never fetched); only local top-level hiding rules are applied.
    doc.select("style").toList().forEach { sheet ->
        val media = sheet.attr("media").trim().lowercase()
        if (media == "print" || media == "only print") return@forEach
        if (media.isNotEmpty() && media != "all" && media != "screen") return@forEach
        googleTopLevelRules(sheet.data()).forEach { (selector, declarations) ->
            if (googleStyleHidden(declarations)) {
                if (Regex("(?i):(?:hover|focus|active|visited|target|checked|before|after)").containsMatchIn(selector)) return@forEach
                val _ = runCatching { doc.select(selector).remove() }
            }
        }
    }
    doc.select(googleUnsafeTags).remove()
    doc.allElements.toList().forEach { element ->
        val leaf = element.children().isEmpty()
        val hidden = element.hasAttr("hidden") || element.attr("aria-hidden").equals("true", true) ||
            googleStyleHidden(element.attr("style"), leaf) ||
            listOf("width", "height").any { element.hasAttr(it) && element.attr(it).trim().matches(Regex("0(?:px|%)?")) }
        if (hidden) element.remove()
    }
    val out = GooglePieces()
    fun visit(node: Node) {
        when (node) {
            is TextNode -> out.text(node.wholeText, nodeIndex[node] ?: -1, 0)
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
                        if (tag == "a") out.boundary()
                        node.childNodes().forEach(::visit)
                        if (tag == "a") {
                            val href = googleSafeLiteralHref(node.attr("href"))
                            // Literal text only: retain relative/cid links without resolving or executing.
                            if (href != null && href != node.text()) out.literal(" ($href)")
                            else out.boundary()
                        }
                        if (tag == "td" || tag == "th") out.literal("\t")
                        if (block) out.newline()
                    }
                }
            }
        }
    }
    visit(doc.body())
    return out.pieces to allTextNodes.size
}

internal fun googleTextPlan(subject: String, plain: String, html: String?, targetLanguage: String = "zh-CN"): GooglePlan {
    val title = GooglePieces().apply { text(subject) }.pieces
    if (!html.isNullOrBlank()) {
        val (body, nodeCount) = googleVisibleHtml(html)
        return GooglePlan(title, body, nodeCount, targetLanguage)
    }
    val body = GooglePieces().apply { text(plain) }.pieces
    return GooglePlan(title, body, targetLanguage = targetLanguage)
}
