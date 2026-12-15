package app.shixin.mail

import org.jsoup.nodes.Document
import org.jsoup.nodes.Element

// Keep only simple mobile width conditions. Never pass a sender's selector or media
// expression to WebView. Only the generated rule number is used as a selector.
private val phoneQuery = Regex("""(?i)@media\s*(?:(?:only\s+)?(?:screen|all)\s+and\s*)?\(\s*max-(?:device-)?width\s*:\s*(\d{3,4})px\s*\)""")
internal fun mobileLimit(header: String): Int? = header.split(',').mapNotNull {
    phoneQuery.matchEntire(it.trim())?.groupValues?.get(1)?.toIntOrNull()?.takeIf { px -> px in 240..1200 }
}.maxOrNull()

private val metric = Regex("""(?:auto|0|\d{1,4}(?:\.\d{1,3})?(?:px|%|em|rem))(?: (?:auto|0|\d{1,4}(?:\.\d{1,3})?(?:px|%|em|rem))){0,3}""")
private val spacing = setOf("padding", "padding-left", "padding-right", "padding-top", "padding-bottom",
    "margin", "margin-left", "margin-right", "width", "max-width", "font-size", "line-height")
private val importantSuffix = Regex("""(?i)\s*!\s*important\s*$""")
private val whitespace = Regex("""\s+""")
internal fun mobileDeclarations(css: String): String = css.split(';').mapNotNull { part ->
    val name = part.substringBefore(':').trim().lowercase()
    val value = part.substringAfter(':', "").replace(importantSuffix, "").trim().lowercase().replace(whitespace, " ")
    when {
        name in spacing && value.length <= 48 && metric.matches(value) -> "$name:$value"
        name == "white-space" && value == "normal" -> "white-space:normal"
        name == "text-align" && value in setOf("left", "right", "center", "start", "end") -> "text-align:$value"
        name == "display" && value in setOf("block", "inline-block", "table-cell") -> "display:$value"
        else -> null
    }
}.joinToString(";")

// Run on the sanitized copy at display time, including existing cached messages.
internal fun prepareFlow(doc: Document) {
    val styles = linkedMapOf<String,Int>()
    markFlowWidths(doc)
    markReadingInsets(doc)
    markListEnds(doc)
    for (el in doc.select("[data-sx-mobile]")) {
        val rules = el.attr("data-sx-mobile").take(2048).split('|')
        el.removeAttr("data-sx-mobile")
        val ids = rules.mapNotNull { rule ->
            val limit = rule.substringBefore(':').toIntOrNull()?.takeIf { it in 240..1200 } ?: return@mapNotNull null
            val safe = mobileDeclarations(rule.substringAfter(':',""))
            val style = if (el.hasAttr("data-sx-gutter")) safe.split(';').joinToString(";") { preserveInset(it) } else safe
            if (style.isEmpty() || styles.size >= 240) return@mapNotNull null
            styles.getOrPut("$limit:$style") { styles.size }
        }
        if (ids.isNotEmpty()) el.attr("data-sx-rule", ids.joinToString(" "))
    }
    val css = StringBuilder()
    for ((key, id) in styles) {
        val limit = key.substringBefore(':')
        val values = key.substringAfter(':').split(';').joinToString("!important;", postfix="!important")
        css.append("@media(max-width:${limit}px){#sx-flow [data-sx-rule~='$id']{$values}}\n")
    }
    if (css.isNotEmpty()) doc.body().prependElement("style").appendText(css.toString())
}

// Keep vertical padding intact even when a narrow-screen rule clears both sides.
private fun preserveInset(declaration: String): String {
    val key = declaration.substringBefore(':')
    if (key !in setOf("padding", "padding-left", "padding-right")) return declaration
    val tokens = declaration.substringAfter(':').split(' ')
    fun inset(value: String) = if (value == "0" || value == "auto" || value.startsWith("0px")) "var(--sx-inset)" else value
    if (key != "padding") return "$key:${inset(tokens.first())}"
    val right = tokens.getOrElse(1) { tokens.first() }
    val bottom = tokens.getOrElse(2) { tokens.first() }
    val left = tokens.getOrElse(3) { right }
    if (inset(left) == left && inset(right) == right) return declaration
    return "padding:${tokens.first()} ${inset(right)} $bottom ${inset(left)}"
}

private fun markFlowWidths(doc: Document) {
    for (el in doc.select("table,td,th,col,div,section,center,p,span")) {
        val width = el.property("width") ?: el.attr("width")
        val wide = width.removeSuffix("px").toFloatOrNull()?.let { it >= 280 } == true
        if (wide) el.attr("data-sx-wide", "")
        if (el.tagName() == "table" && (wide || width == "100%")) el.attr("data-sx-fit", "")
    }
    // In an auto-layout table a nested 500px element can set the minimum column
    // width even with max-width:100%. Constrain enclosing layout tables as well.
    val processed = hashSetOf<Element>()
    for (el in doc.select("[data-sx-wide]")) {
        var p = el.parent()
        while (p != null && processed.add(p)) {
            if (p.tagName() == "table" && p.attr("width").isBlank() && p.property("width") == null) p.attr("data-sx-fit", "")
            p = p.parent()
        }
    }
}

private val textBlocks = setOf("div", "section", "article", "p", "h1", "h2", "h3", "h4", "h5", "h6")
private val nonCopy = setOf("header", "footer", "nav", "pre", "code", "button", "style")

private fun Element.hasSurface(): Boolean = hasAttr("bgcolor") ||
    listOf("background-color", "background").any { property(it)?.lowercase() !in listOf(null, "none", "transparent", "inherit") }

private fun Element.hasInset(): Boolean {
    if (hasAttr("data-sx-gutter") || (attr("cellpadding").toIntOrNull() ?: 0) > 0) return true
    for (name in listOf("padding-left", "padding-right", "padding", "margin-left", "margin-right", "margin")) {
        val values = property(name)?.trim()?.split(whitespace) ?: continue
        val horizontal = values.getOrNull(1) ?: values.first()
        if (!horizontal.startsWith('-') && horizontal.any { it in '1'..'9' }) return true
    }
    return false
}

// A card can have one row per sentence, or include another table for bullets.
// Walk upwards from real copy, stopping at its surface. Padding outside that
// surface belongs to the background. Keep independent columns and images intact.
private fun markReadingInsets(doc: Document) {
    val body = doc.body()
    val targets = linkedSetOf<Element>()
    val mixed = hashSetOf<Element>()
    val surfaces = hashMapOf<Element,Boolean>()
    val insets = hashMapOf<Element,Boolean>()
    for (image in body.select("img[data-sx],img[src]")) {
        var ancestor = image.parent()
        while (ancestor != null && mixed.add(ancestor)) ancestor = ancestor.parent()
    }
    for (leaf in body.getAllElements()) {
        if (leaf.tagName() in nonCopy || leaf.textNodes().none { t -> t.wholeText.any { it.isLetterOrDigit() } }) continue
        var el: Element? = leaf
        var block: Element? = null
        var cell: Element? = null
        var inLayout = false
        var skip = false
        while (el != null && el !== body) {
            val node = el
            val tag = node.tagName()
            val surface = surfaces.getOrPut(node) { node.hasSurface() }
            if (tag in nonCopy || el.property("position") == "absolute" || el.property("display") == "none") { skip = true; break }
            if (el.hasAttr("data-sx-fit") || el.hasAttr("data-sx-wide") || surface) inLayout = true
            if (tag != "li" && tag != "ul" && tag != "ol" && insets.getOrPut(node) { node.hasInset() }) { skip = true; break }
            if (tag == "td" || tag == "th") {
                val row = el.parent()
                if (row != null && row.childrenSize() > 1) {
                    if (row.children().any { it !== node && (it.hasText() || it.selectFirst("img") != null || (it.attr("width").toIntOrNull() ?: 0) >= 12) }) {
                        skip = true; break
                    }
                }
                if (cell == null && el !in mixed) cell = el
            }
            if (tag in textBlocks && el !in mixed && cell == null) block = el
            if (surface && (tag in textBlocks || tag == "table" || tag == "td" || tag == "th")) break
            el = el.parent()
        }
        val target = cell ?: block ?: continue
        if (skip || !inLayout || target.attr("align").equals("center", true) || target.property("text-align") == "center") continue
        if (target.children().singleOrNull()?.tagName() == "a" && target.ownText().isBlank()) continue
        targets.add(target)
    }
    for (target in targets) {
        if (target.parents().none { it in targets }) target.attr("data-sx-gutter", "")
    }
}

// Many email templates draw the bullet in a separate cell. Its width already
// supplies the start indent. Only supply the missing space at the reading end.
private val bulletGlyphs = setOf("•", "◦", "●", "○", "▪", "‣", "·", "⁃", "–", "—", "-")

private fun Element.hasEndSpace(rtl: Boolean): Boolean {
    if (hasAttr("data-sx-gutter") || hasAttr("data-sx-list-end") || (attr("cellpadding").toIntOrNull() ?: 0) >= 8) return true
    val side = if (rtl) "left" else "right"
    for (key in listOf("padding", "margin")) {
        val parts = property(key)?.trim()?.split(whitespace).orEmpty()
        val value = property("$key-$side") ?: (if (rtl) parts.getOrNull(3) else null)
            ?: parts.getOrNull(1) ?: parts.firstOrNull() ?: continue
        if (!value.startsWith('-') && value.any { it in '1'..'9' }) return true
    }
    return false
}

private fun markListEnds(doc: Document) {
    val candidates = linkedSetOf<Element>()
    for (row in doc.select("tr")) {
        if (row.childrenSize() !in 2..4) continue
        val cells = row.children()
        val marker = cells.indexOfFirst { it.text().trim() in bulletGlyphs }
        if (marker < 0 || marker == cells.lastIndex) continue
        val copy = cells.drop(marker + 1).firstOrNull { it.hasText() } ?: continue
        if (cells.any { it !== copy && it !== cells[marker] && (it.hasText() || it.selectFirst("img") != null) }) continue
        val lastCell = cells.last() ?: continue
        if (lastCell !== copy && (lastCell.attr("width").toIntOrNull() ?: 0) >= 12) continue
        candidates.add(copy)
    }
    candidates.addAll(doc.select("ul,ol"))
    for (target in candidates) {
        val parents = target.parents()
        val rtl = (target.attr("dir").ifEmpty { parents.firstOrNull { it.hasAttr("dir") }?.attr("dir").orEmpty() }).equals("rtl", true)
        if (target.hasEndSpace(rtl)) continue
        var layout = target.hasSurface() || target.hasAttr("data-sx-wide")
        for (parent in parents) {
            if (parent.tagName() in nonCopy || parent.hasEndSpace(rtl)) { layout = false; break }
            if (parent.hasAttr("data-sx-fit") || parent.hasAttr("data-sx-wide")) layout = true
            if (parent.hasSurface()) { layout = true; break }
        }
        if (layout) target.attr("data-sx-list-end", "")
    }
}

internal const val FLOW_STYLE = """
#sx-flow {--sx-inset:clamp(18px,7.5vw,32px);width:100%;min-width:0;box-sizing:border-box}
#sx-flow :is(table,td,th,div,center,section,article,p,ul,ol,li,blockquote,pre,img,a,span) {box-sizing:border-box;min-width:0;overflow-wrap:anywhere;word-break:normal}
#sx-flow :is(table,div,center,section,article,p,ul,ol,li,blockquote,pre,img,a,span) {max-width:100%}
#sx-flow :is(td,th,p,li,span,div,a)[style*='white-space:nowrap' i] {white-space:normal!important}
#sx-flow [style*='word-break:keep-all' i] {word-break:normal!important}
#sx-flow table[data-sx-fit] {width:100%!important;table-layout:fixed!important}
#sx-flow :is(td,th,col,span)[data-sx-wide] {width:auto!important}
#sx-flow :is(div,p,section,center)[data-sx-wide] {width:100%!important}
#sx-flow :where([data-sx-gutter]) {padding-inline:var(--sx-inset)!important}
#sx-flow :is(ul,ol) {padding-inline-start:1.6em}
#sx-flow :is(td,th,ul,ol)[data-sx-list-end] {padding-inline-end:var(--sx-inset)!important;overflow-wrap:anywhere}
#sx-flow pre {white-space:pre-wrap;overflow-wrap:anywhere}
"""
