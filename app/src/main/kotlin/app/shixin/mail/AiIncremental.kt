package app.shixin.mail

import org.jsoup.Jsoup

/**
 * Turns translated node values into whole-TextNode edits for the reader helper script.
 * Only translated nodes whose trimmed text changed produce edits; leading/trailing whitespace
 * of the source TextNode is preserved. Returns null when the plan has no DOM mapping (plain
 * bodies, malformed/unsupported structures) so the reader falls back to full-page handling.
 */
internal fun aiIncrementalEdits(plan: TextPlan?, values: List<String>?): GoogleIncrementalEdits? {
    if (plan == null || values == null) return null
    val mapping = plan.incrementalNodeIndices ?: return null
    val nodeCount = plan.domNodeCount ?: return null
    if (values.size != plan.originals.size || mapping.size != plan.originals.size) return null
    val edits = mutableListOf<GoogleNodeEdit>()
    for (i in plan.originals.indices) {
        val old = plan.originals[i]
        val translation = values[i]
        if (translation.isBlank() || translation.trim() == old.trim()) continue
        val node = mapping[i]
        if (node !in 0 until nodeCount) return null
        val leading = old.takeWhile { it.isWhitespace() }
        val trailing = old.takeLastWhile { it.isWhitespace() }
        val replacement = leading + translation.trim() + trailing
        if (replacement == old) continue
        edits += GoogleNodeEdit(
            node = node,
            start = 0,
            end = old.length,
            replacement = replacement,
            expect = old
        )
    }
    return GoogleIncrementalEdits(nodeCount, edits)
}

/**
 * Full-page fallback applied to the rendered (pictures-inlined) mail content. Returns
 * [baseContent] unchanged when the plan has no DOM mapping, the DOM node count changed, or
 * any expected node text no longer matches.
 */
internal fun aiTranslatedHtml(baseContent: String, plan: TextPlan?, values: List<String>?): String {
    if (baseContent.isEmpty() || plan == null || values == null) return baseContent
    val edits = aiIncrementalEdits(plan, values) ?: return baseContent
    if (edits.edits.isEmpty()) return baseContent
    val doc = Jsoup.parseBodyFragment(baseContent)
    doc.outputSettings().prettyPrint(false)
    val nodes = domTextNodes(doc.body())
    if (nodes.size != edits.nodeCount) return baseContent
    val applied = googleApplyEdits(nodes.map { it.wholeText }, edits) ?: return baseContent
    for (i in nodes.indices) {
        if (applied[i] != nodes[i].wholeText) nodes[i].text(applied[i])
    }
    return doc.body().html()
}

/** Plain-text body display: completed nodes use their translation, others stay original. */
internal fun aiDisplayPlain(original: String, plan: TextPlan?, values: List<String>?): String {
    if (plan == null || plan.rich || values == null || values.size != plan.originals.size) return original
    return runCatching { plan.plain(values, false) }.getOrDefault(original)
}
