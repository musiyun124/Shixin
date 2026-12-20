package app.shixin.mail

import org.jsoup.Jsoup
import org.jsoup.nodes.Document

// v6 keeps the sender's original <style>/class markup; older caches are re-rendered on open.
internal const val MAIL_HTML_VERSION = "<!--sx6-->"
internal fun needsMailLayout(html: String?): Boolean {
    if (html == null) return true
    if (html.isBlank()) return false
    if (!html.startsWith(MAIL_HTML_VERSION)) return true
    return !hasRenderableMailHtml(html)
}

/**
 * True when the HTML contains something visible after comments, non-rendered elements and
 * whitespace are ignored. Image-only and background-image mails count as content so they are
 * never misclassified as empty and replaced by plain text.
 */
internal fun hasRenderableMailHtml(html: String?): Boolean {
    if (html.isNullOrBlank()) return false
    val body = Jsoup.parseBodyFragment(html).body()
    body.select("script,style,noscript,template,head,title,meta,link,base").remove()
    if (body.text().isNotBlank()) return true
    if (body.select("img[src],img[srcset],picture").isNotEmpty()) return true
    if (body.select("[data-sx]").isNotEmpty()) return true
    if (body.select("hr").isNotEmpty()) return true
    if (body.select("[background]").any { it.attr("background").isNotBlank() }) return true
    if (body.select("[style]").any { it.attr("style").contains("background-image", true) }) return true
    return false
}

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
