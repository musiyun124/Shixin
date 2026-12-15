package app.shixin.mail

import org.jsoup.nodes.Document

// v6 keeps the sender's original <style>/class markup; older caches are re-rendered on open.
internal const val MAIL_HTML_VERSION = "<!--sx6-->"
internal fun needsMailLayout(html: String?) = html == null || (html.isNotBlank() && !html.startsWith(MAIL_HTML_VERSION))

private val mediaQuery = Regex("""(?is)@media[^{]*max-(?:device-)?width""")
private val cssWidth = Regex("""(?i)(?:^|;)\s*width\s*:\s*(\d{1,4})\s*px""")

// Fixed-width desktop templates without responsive max-width rules: render at their
// own layout width through the viewport so the WebView scales them uniformly, instead
// of rewriting individual tables/cells.
internal fun mailDesignWidth(doc: Document): Int? {
    val styles = doc.select("style").joinToString("\n") { it.data() }
    if (mediaQuery.containsMatchIn(styles)) return null
    var width: Int? = null
    for (el in doc.select("table,td,th,div,section,center")) {
        val attr = el.attr("width").trim().removeSuffix("px").toFloatOrNull()?.toInt()
        val css = cssWidth.find(el.attr("style"))?.groupValues?.get(1)?.toIntOrNull()
        val candidate = attr ?: css ?: continue
        if (candidate in 320..1200 && (width == null || candidate > width)) width = candidate
    }
    return width
}
