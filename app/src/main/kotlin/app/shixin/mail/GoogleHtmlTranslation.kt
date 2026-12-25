package app.shixin.mail

import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode

private data class GoogleHtmlEdit(val start: Int, val end: Int, val replacement: String)

private fun collectGoogleTextNodes(node: Node, out: MutableList<TextNode>) {
    for (child in node.childNodes()) {
        when (child) {
            is TextNode -> out += child
            is Element -> collectGoogleTextNodes(child, out)
        }
    }
}

/** Rebuilds a mapped piece's source text from the current DOM; null means the structure moved. */
private fun googlePieceSource(piece: GooglePiece, nodes: List<TextNode>): String? {
    if (piece.slices.isEmpty()) return null
    val source = StringBuilder()
    var lastNode = -1
    var lastEnd = -1
    for (slice in piece.slices) {
        if (slice.node !in nodes.indices || slice.node < lastNode) return null
        if (slice.node == lastNode && slice.start < lastEnd) return null
        val text = nodes[slice.node].wholeText
        if (slice.start < 0 || slice.end < slice.start || slice.end > text.length) return null
        source.append(text, slice.start, slice.end)
        lastNode = slice.node
        lastEnd = slice.end
    }
    return source.toString()
}

/**
 * Subject translation replaces the header title only when every translatable subject piece has a
 * chunk; partial/failed subjects fall back to the original title instead of a truncated line.
 */
internal fun googleDisplaySubject(original: String, plan: GooglePlan?, result: GoogleResult?): String {
    if (plan == null || result == null || result.signature != googlePlanSignature(plan)) return original
    if (plan.subject.none { it.translate }) return original
    var index = 0
    val out = StringBuilder()
    for (piece in plan.subject) {
        if (!piece.translate) {
            out.append(piece.text)
            continue
        }
        val text = result.chunks[index++]
        if (text.isNullOrBlank()) return original
        out.append(text)
    }
    val translated = out.toString()
    return if (translated.isBlank()) original else translated
}

/** Plain-text bodies keep untranslated pieces as source and replace completed chunks in place. */
internal fun googleDisplayPlain(original: String, plan: GooglePlan?, result: GoogleResult?): String {
    if (plan == null || plan.nodeCount != null) return original
    val chunks = result?.takeIf { it.signature == googlePlanSignature(plan) }?.chunks ?: emptyMap()
    val subjectCount = plan.subject.count { it.translate }
    var index = subjectCount
    val out = StringBuilder()
    for (piece in plan.body) {
        if (!piece.translate) {
            out.append(piece.text)
            continue
        }
        val text = chunks[index++]
        out.append(if (!text.isNullOrBlank()) text else piece.text)
    }
    return out.toString()
}

/**
 * Applies completed Google chunks to their mapped TextNode slices of the rendered mail HTML.
 * Untranslated/failed pieces keep their source text; literals and attributes are untouched.
 * A structure mismatch returns the original HTML unchanged so the reader never corrupts a mail.
 */
internal fun googleTranslatedHtml(html: String, plan: GooglePlan?, result: GoogleResult?): String {
    if (html.isEmpty() || plan == null || plan.nodeCount == null || result == null) return html
    if (result.signature != googlePlanSignature(plan)) return html
    val chunks = result.chunks
    if (chunks.isEmpty()) return html
    val subjectCount = plan.subject.count { it.translate }
    var chunkIndex = subjectCount
    val translated = mutableListOf<Pair<GooglePiece, String>>()
    for (piece in plan.body) {
        if (!piece.translate) continue
        val index = chunkIndex++
        val text = chunks[index]
        if (!text.isNullOrBlank()) translated += piece to text
    }
    if (translated.isEmpty()) return html
    val doc = Jsoup.parseBodyFragment(html)
    doc.outputSettings().prettyPrint(false)
    val nodes = mutableListOf<TextNode>()
    collectGoogleTextNodes(doc.body(), nodes)
    if (nodes.size != plan.nodeCount) return html
    for (piece in plan.body) {
        if (piece.slices.isEmpty()) {
            if (piece.translate) return html
            continue
        }
        val source = googlePieceSource(piece, nodes) ?: return html
        if (source != piece.text) return html
    }
    val edits = HashMap<Int, MutableList<GoogleHtmlEdit>>()
    for ((piece, translation) in translated) {
        if (piece.slices.isEmpty()) return html
        piece.slices.forEachIndexed { sliceIndex, slice ->
            edits.getOrPut(slice.node) { mutableListOf() } +=
                GoogleHtmlEdit(slice.start, slice.end, if (sliceIndex == 0) translation else "")
        }
    }
    for ((nodeIndex, list) in edits) {
        val node = nodes[nodeIndex]
        var text = node.wholeText
        val ordered = list.sortedWith(compareByDescending<GoogleHtmlEdit> { it.start }.thenByDescending { it.end })
        var limit = text.length
        for (edit in ordered) {
            if (edit.start < 0 || edit.end < edit.start || edit.end > limit) return html
            text = text.substring(0, edit.start) + edit.replacement + text.substring(edit.end)
            limit = edit.start
        }
        // Translation text is always written as a TextNode and escaped by Jsoup on serialization.
        node.text(text)
    }
    return doc.body().html()
}

/**
 * Google 版「原文+译文」HTML：与 googleTranslatedHtml 相同的切片校验；每段原文保留，其后追加 <br> 与译文；
 * 结构不匹配/无译文时返回原 html。
 */
internal fun googleBilingualHtml(html: String, plan: GooglePlan?, result: GoogleResult?): String {
    if (html.isEmpty() || plan == null || plan.nodeCount == null || result == null) return html
    if (result.signature != googlePlanSignature(plan)) return html
    val chunks = result.chunks
    if (chunks.isEmpty()) return html
    val doc = Jsoup.parseBodyFragment(html)
    doc.outputSettings().prettyPrint(false)
    val nodes = mutableListOf<TextNode>()
    collectGoogleTextNodes(doc.body(), nodes)
    if (nodes.size != plan.nodeCount) return html
    for (piece in plan.body) {
        if (piece.slices.isEmpty()) {
            if (piece.translate) return html
            continue
        }
        val source = googlePieceSource(piece, nodes) ?: return html
        if (source != piece.text) return html
    }
    // 同一原文块（如 <p>/<td>/<div>）内的所有译文集中追加到块尾，避免切片（URL/邮箱字面量）截断原文。
    val byBlock = java.util.IdentityHashMap<Element, MutableList<String>>()
    val order = ArrayList<Element>()
    var chunkIndex = plan.subject.count { it.translate }
    for (piece in plan.body) {
        if (!piece.translate) continue
        val text = chunks[chunkIndex++]
        if (text.isNullOrBlank()) continue
        if (piece.slices.isEmpty()) return html
        var anchor: Element? = nodes[piece.slices.last().node].parent() as? Element
        while (anchor != null && anchor != doc.body() && !anchor.tag().isBlock) {
            anchor = anchor.parent() as? Element
        }
        val target = anchor ?: doc.body()
        val list = byBlock[target]
        if (list == null) {
            byBlock[target] = mutableListOf(text)
            order += target
        } else {
            list += text
        }
    }
    if (order.isEmpty()) return html
    for (target in order) {
        val translations = byBlock[target].orEmpty()
        if (translations.isEmpty()) continue
        target.appendChild(Element("br"))
        translations.forEachIndexed { i, text ->
            if (i > 0) target.appendChild(Element("br"))
            target.appendChild(TextNode(text))
        }
    }
    return doc.body().html()
}
