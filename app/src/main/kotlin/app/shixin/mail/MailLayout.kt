package app.shixin.mail

import org.jsoup.nodes.Document
import org.jsoup.nodes.Element

internal const val MAIL_HTML_VERSION = "<!--sx5-->"
internal fun needsMailLayout(html: String?) = html == null || (html.isNotBlank() && !html.startsWith(MAIL_HTML_VERSION))

// Inline a bounded subset of email stylesheets before removing classes and ids.
private val selector = Regex("""[a-zA-Z0-9_.#-]{1,64}(?:\s*(?:>|\s)\s*[a-zA-Z0-9_.#-]{1,64}){0,3}""")
// Android ICU requires both literal braces to be escaped, unlike the desktop JDK.
private val sheetRule = Regex("""([^{}]+)\{([^{}]*)\}""")
private val comment = Regex("""/\*.*?\*/""", RegexOption.DOT_MATCHES_ALL)
private data class MailRule(val priority: Int, val target: String, val css: String, val limit: Int?)
internal fun applySheet(doc: Document) {
    doc.select("[data-sx-mobile]").removeAttr("data-sx-mobile")
    val rules = mutableListOf<MailRule>()
    var room = 48000
    for (sheet in doc.select("style")) {
        if (room <= 0) break
        val source = sheet.data().take(room)
        room -= source.length
        val css = comment.replace(source, "")
        var end = 0
        var depth = 0
        var limit: Int? = null
        for (m in sheetRule.findAll(css)) {
            for (i in end until m.range.first) when (css[i]) {
                '{' -> {
                    if (depth == 0) limit = mobileLimit(css.substring(end,i).trim().substringAfterLast(';').trim())
                    depth++
                }
                '}' -> { if (depth > 0) depth--; if (depth == 0) limit = null; end = i + 1 }
            }
            end = m.range.last + 1
            if (depth > 1 || (depth == 1 && limit == null)) continue
            val style = m.groupValues[2].trim().trimEnd(';')
            if (style.length !in 1..1800) continue
            val declarations = if (limit == null) style else mobileDeclarations(style)
            if (declarations.isEmpty()) continue
            for (part in m.groupValues[1].split(',')) {
                val sel = part.trim()
                if (rules.size >= 240 || sel.length > 130 || !selector.matches(sel)) continue
                val score = sel.count { it == '#' } * 100 + sel.count { it == '.' } * 10 +
                    sel.split(' ', '>').count { it.firstOrNull()?.isLetter() == true }
                rules.add(MailRule(score,sel,declarations,limit))
            }
        }
    }
    var left = 800
    // Prepending from highest to lowest priority keeps inline styles last.
    for ((_,sel,style,limit) in rules.sortedBy { it.priority }.asReversed()) {
        val elements = runCatching { doc.select(sel) }.getOrNull() ?: continue
        for (element in elements) {
            if (--left < 0) return
            if (limit == null) element.attr("style", style + ";" + element.attr("style"))
            else {
                val previous = element.attr("data-sx-mobile")
                val mobile = "$limit:$style" + if (previous.isEmpty()) "" else "|$previous"
                if (mobile.length <= 2048) element.attr("data-sx-mobile", mobile)
            }
        }
    }
}

private val offset = Regex("""-?(?:\d{1,4}(?:\.\d{1,4})?|\.\d{1,4})(?:px|%|em|rem|vw|vh)?""")
private val translation = Regex("""(?i)translate[xy]?\(\s*(-?[.\d]{1,9}(?:%|px)?)(?:\s*,\s*(-?[.\d]{1,9}(?:%|px)?))?\s*\)""")
internal fun layoutStyle(name: String, value: String): String? {
    val v = value.lowercase()
    return when (name) {
        "position" -> if (v in setOf("relative","absolute","static")) "position:$v" else null
        "top", "left", "right", "bottom" -> if (v == "auto" || offset.matches(v)) "$name:$v" else null
        "z-index" -> v.toIntOrNull()?.takeIf { it in -1000..1000 }?.let { "z-index:$it" }
        "transform", "-webkit-transform" -> if (translation.matches(v)) "transform:$v" else null
        "float", "clear" -> if (v in setOf("left","right","both","none")) "$name:$v" else null
        else -> null
    }
}

private val cssUrl = Regex("""(?i)url\(\s*(?:"[^"]*"|'[^']*'|[^()'"]*)\s*\)""")
private val bgToken = Regex("""(?i)#[a-f0-9]{3,8}|[a-z]+(?:-[a-z]+)*|-?[.\d]+(?:%|px|em|rem)?|/""")
// URLs are resolved separately by retainPictures. Keep the other parts of the shorthand.
internal fun backgroundParts(value: String): String? {
    val rest = cssUrl.replace(value," ").trim()
    if (rest.length > 180 || '(' in rest || ')' in rest) return null
    val parts = mutableListOf<String>()
    val position = mutableListOf<String>()
    val size = mutableListOf<String>()
    var afterSlash = false
    for (token in bgToken.findAll(rest)) {
        val t = token.value.lowercase()
        when {
            t == "/" -> afterSlash = true
            t in setOf("repeat","no-repeat","repeat-x","repeat-y") -> parts.add("background-repeat:$t")
            t.startsWith('#') || t in setOf("white","black","transparent") -> parts.add("background-color:$t")
            t in setOf("cover","contain","auto") || (afterSlash && offset.matches(t)) -> size.add(t)
            t in setOf("top","left","right","bottom","center") || offset.matches(t) -> position.add(t)
        }
    }
    if (position.size in 1..4) parts.add("background-position:" + position.joinToString(" "))
    if (size.size in 1..2) parts.add("background-size:" + size.joinToString(" "))
    return parts.joinToString(";").ifEmpty { null }
}

internal fun Element.property(name: String) = attr("style").split(';').lastOrNull { it.startsWith("$name:") }?.substringAfter(':')
private fun Element.fixedWidth(): Int? {
    val width = property("width") ?: attr("width")
    return width.removeSuffix("px").toFloatOrNull()?.toInt()?.takeIf { it in 320..1200 }
}

// Scale only fixed artwork with overlays or fixed-height backgrounds. Leave newsletters
// with fluid tables and ordinary text at the reader's preferred text size.
internal fun artworkWidth(doc: Document): Int? {
    val body = doc.body()
    for (el in body.select("[style]")) {
        val overlay = el.property("position") == "absolute"
        val background = el.hasAttr("data-sx") && el.tagName() != "img" &&
            (el.property("height")?.endsWith("px") == true || el.hasAttr("height"))
        if (!overlay && !background) continue
        var parent: Element? = if (overlay) el.parent() else el
        while (parent != null && parent !== body) {
            parent.fixedWidth()?.let { return it }
            parent = parent.parent()
        }
        if (overlay) el.parent()?.children()?.firstOrNull { it.tagName() == "img" }?.fixedWidth()?.let { return it }
    }
    return null
}

internal fun artworkStyle(width: Int?, available: Float): String {
    if (width == null || width !in 320..1200 || available <= 0f || !available.isFinite()) return ""
    val zoom = (available / width).coerceAtMost(1f)
    return "width:${width}px;max-width:none;margin:0 auto;zoom:$zoom;"
}
