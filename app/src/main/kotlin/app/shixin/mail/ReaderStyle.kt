package app.shixin.mail

/**
 * Filter applied to the whole mail body in dark mode.
 *
 * Inverting + rotating the hue by 180 degrees maps light sender backgrounds (white, #f5f5f5)
 * to dark ones and dark sender text (#202124, #474747, rgba(0,0,0,.87)) to light text,
 * preserving each sender's contrast relationships. Images and embedded media receive the
 * same filter a second time so their original colors are restored.
 */
internal const val READER_DARK_FILTER = "invert(1) hue-rotate(180deg)"

/**
 * Injected base styles for the reader WebView.
 *
 * Both html and body are transparent with !important so the WebView never paints a white
 * sheet (or a white card edge) over the reader background, even when the sender's own
 * <style> declares a white body background. Base ink and link colors are the light-theme
 * values; in dark mode [READER_DARK_FILTER] inverts the rendered body (and restores media).
 */
internal fun readerMobileStyle(size: Int, dark: Boolean): String {
    val darkRules = if (dark) """
body{filter:$READER_DARK_FILTER}
img,picture,video,canvas,svg{filter:$READER_DARK_FILTER}
""" else ""
    return """
html{font-size:${size}px;-webkit-text-size-adjust:100%;background:transparent!important}
body{margin:0;color:#202124;background:transparent!important;overflow-wrap:anywhere;font:1rem/1.55 sans-serif}
img{max-width:100%;height:auto;vertical-align:middle}img:not([src]){display:none}
table{max-width:100%!important}
td,th{overflow-wrap:anywhere}
pre{white-space:pre-wrap}
a{color:#0868cb}
$darkRules"""
}

/**
 * How much leading top whitespace the reader trims from the first visible mail block.
 *
 * Newsletter templates wrap the body in an outer `td style="padding:12px 0"` plus an inner
 * `td style="...padding-top:16px"` (~28dp of empty space inside the WebView). The reader already
 * draws its own title/sender/segment stack above the body, so that leading band is dead space:
 * trimming 22dp leaves ~6dp of the sender's own padding and lands the body ~8dp below the
 * segment control. Only the leading chain is touched, only inline `padding-top`/`margin-top`
 * (longhand or shorthand) in `px` is reduced, and the total reduction is capped.
 */
internal const val READER_LEADING_TOP_TRIM_PX = 22

/** Elements with their own background keep at least this much top padding so text never touches the edge. */
internal const val READER_LEADING_BG_FLOOR_PX = 6f

private val READER_STYLE_ATTR = Regex("""(?i)\bstyle\s*=\s*(?:"([^"]*)"|'([^']*)')""")
private val READER_PX_VALUE = Regex("""^(\d+(?:\.\d+)?)px$""")

/**
 * Reader-only removal of the leading top whitespace of the first visible block.
 *
 * Walks only the leading element chain (`body` -> first element -> its first element ...), stops
 * at the first visible text, closing tag or void element, and skips comments, declarations and
 * `<style>`/`<script>` blocks. Inline top padding is reduced first, then the top margin, until
 * [maxTrimPx] is used up. Anything unparsable is left byte-identical, so the function never
 * invents layout: when it cannot prove there is leading whitespace the content is returned as is.
 */
internal fun trimReaderLeadingTopSpace(content: String, maxTrimPx: Int = READER_LEADING_TOP_TRIM_PX): String {
    if (content.isEmpty() || maxTrimPx <= 0) return content
    val out = StringBuilder(content.length + 8)
    var copied = 0
    var i = 0
    var remaining = maxTrimPx.toFloat()
    var changed = false
    while (i < content.length && remaining > 0f) {
        val c = content[i]
        if (c.isWhitespace()) { i++; continue }
        if (c != '<') break
        if (content.startsWith("<!--", i)) {
            val end = content.indexOf("-->", i + 4)
            if (end < 0) break
            i = end + 3
            continue
        }
        if (content.startsWith("<!", i) || content.startsWith("<?", i)) {
            val end = content.indexOf('>', i + 2)
            if (end < 0) break
            i = end + 1
            continue
        }
        if (content.startsWith("</", i)) break
        val end = readerTagEnd(content, i)
        if (end < 0) break
        val tag = content.substring(i, end + 1)
        val name = readerTagName(tag)
        if (name.isEmpty()) break
        if (name == "style" || name == "script" || name == "head" || name == "title") {
            val close = content.indexOf("</$name", end + 1, ignoreCase = true)
            if (close < 0) break
            val closeEnd = content.indexOf('>', close)
            if (closeEnd < 0) break
            i = closeEnd + 1
            continue
        }
        val trimmed = readerTrimTagTopSpacing(tag, remaining)
        if (trimmed.second > 0f) {
            out.append(content, copied, i).append(trimmed.first)
            copied = end + 1
            remaining -= trimmed.second
            changed = true
        }
        if (name == "img" || name == "br" || name == "hr" || name == "input" || name == "meta" ||
            name == "link" || name == "wbr" || tag.trimEnd().endsWith("/>")
        ) break
        i = end + 1
    }
    if (!changed) return content
    out.append(content, copied, content.length)
    return out.toString()
}

private fun readerTagEnd(s: String, start: Int): Int {
    var i = start + 1
    var quote = '\u0000'
    while (i < s.length) {
        val c = s[i]
        if (quote != '\u0000') {
            if (c == quote) quote = '\u0000'
        } else if (c == '"' || c == '\'') {
            quote = c
        } else if (c == '>') {
            return i
        }
        i++
    }
    return -1
}

private fun readerTagName(tag: String): String {
    val sb = StringBuilder()
    var i = 1
    while (i < tag.length) {
        val c = tag[i]
        if (c.isWhitespace() || c == '>' || c == '/') break
        sb.append(c.lowercaseChar())
        i++
    }
    return sb.toString()
}

private fun readerCssPx(raw: String): Float? {
    val v = raw.trim().lowercase()
    if (v == "0") return 0f
    val m = READER_PX_VALUE.matchEntire(v) ?: return null
    return m.groupValues[1].toFloatOrNull()
}

private fun readerPxText(value: Float): String =
    if (value <= 0f) "0" else if (value == value.toInt().toFloat()) "${value.toInt()}px" else "${value}px"

/** Returns the rewritten tag plus the amount of top spacing removed from it (never above [budget]). */
private fun readerTrimTagTopSpacing(tag: String, budget: Float): Pair<String, Float> {
    val match = READER_STYLE_ATTR.find(tag) ?: return tag to 0f
    val raw = match.groupValues[1].ifEmpty { match.groupValues[2] }
    if (raw.isBlank()) return tag to 0f
    val declarations = raw.split(';').map { it.trim() }.filter { it.isNotEmpty() }
    if (declarations.isEmpty()) return tag to 0f
    val hasBackground = declarations.any { d ->
        val n = d.substringBefore(':').trim().lowercase()
        val v = d.substringAfter(':', "").replace("!important", "", ignoreCase = true).trim().lowercase()
        n.startsWith("background") && v.isNotEmpty() && v != "none" && v != "transparent" &&
            v != "initial" && v != "inherit" && v != "unset"
    }
    var remaining = budget
    var used = 0f
    val rebuilt = StringBuilder()
    for (d in declarations) {
        val colon = d.indexOf(':')
        if (colon < 0) {
            rebuilt.append(d).append(';')
            continue
        }
        val name = d.substring(0, colon).trim().lowercase()
        val value = d.substring(colon + 1).trim()
        val important = value.contains("!important", ignoreCase = true)
        val suffix = if (important) " !important" else ""
        val parts = value.replace("!important", "", ignoreCase = true).trim()
            .split(' ').filter { it.isNotEmpty() }
        val isPadding = name == "padding" || name == "padding-top"
        val isMargin = name == "margin" || name == "margin-top"
        val top = if (remaining > 0f && (isPadding || isMargin) && parts.isNotEmpty()) readerCssPx(parts[0]) else null
        if (top == null) {
            rebuilt.append(name).append(':').append(value).append(';')
            continue
        }
        val floor = if (isPadding && hasBackground) READER_LEADING_BG_FLOOR_PX else 0f
        val cut = minOf(top - floor, remaining)
        if (cut <= 0f) {
            rebuilt.append(name).append(':').append(value).append(';')
            continue
        }
        val left = readerPxText(top - cut)
        remaining -= cut
        used += cut
        if (name == "padding-top" || name == "margin-top") {
            rebuilt.append(name).append(':').append(left).append(suffix).append(';')
        } else {
            val p = parts.map { it.replace("!important", "", ignoreCase = true) }
            val right: String
            val bottom: String
            val leftSide: String
            when (p.size) {
                1 -> { right = p[0]; bottom = p[0]; leftSide = p[0] }
                2 -> { right = p[1]; bottom = p[0]; leftSide = p[1] }
                3 -> { right = p[1]; bottom = p[2]; leftSide = p[1] }
                else -> { right = p[1]; bottom = p[2]; leftSide = p[3] }
            }
            rebuilt.append(name).append("-top:").append(left).append(suffix).append(';')
            rebuilt.append(name).append("-right:").append(right).append(suffix).append(';')
            rebuilt.append(name).append("-bottom:").append(bottom).append(suffix).append(';')
            rebuilt.append(name).append("-left:").append(leftSide).append(suffix).append(';')
        }
    }
    if (used <= 0f) return tag to 0f
    val replacement = "style=\"" + rebuilt.toString() + "\""
    val newTag = tag.substring(0, match.range.first) + replacement + tag.substring(match.range.last + 1)
    return newTag to used
}
