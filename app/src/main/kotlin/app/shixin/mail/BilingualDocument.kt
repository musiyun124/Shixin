package app.shixin.mail

import java.util.IdentityHashMap
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode

/**
 * Shared, pure-JVM bilingual paragraph mapping for reader projection and long-image export.
 * Every pair container carries a unique, non-nested data-sx-pair="1".."N" in document order
 * and contains the preserved original DOM (images/tables/links/literals) + its translation.
 */
internal const val SX_PAIR_ATTR = "data-sx-pair"
internal const val SX_BI_ROLE_ATTR = "data-sx-bi"

internal data class BilingualPlainUnit(val original: String, val translation: String)

/** Normalized language key so labels ("简体中文") and codes ("zh-CN") compare consistently. */
internal fun bilingualLanguageKey(raw: String): String {
    val v = raw.trim().lowercase()
    return when (v) {
        "简体中文", "zh-cn", "zh-hans", "zh-hans-cn", "zh" -> "zh"
        "繁体中文", "zh-tw", "zh-hant", "zh-hk", "zh-hant-tw" -> "zh-tw"
        "英语", "英文", "en", "en-us", "en-gb" -> "en"
        "日语", "日文", "ja", "ja-jp" -> "ja"
        "韩语", "韩文", "ko", "ko-kr" -> "ko"
        "法语", "fr", "fr-fr" -> "fr"
        "德语", "de", "de-de" -> "de"
        "西班牙语", "es", "es-es" -> "es"
        "意大利语", "it", "it-it" -> "it"
        "葡萄牙语", "pt", "pt-br", "pt-pt" -> "pt"
        else -> v
    }
}

internal fun bilingualLanguageMatches(requested: String, actual: String): Boolean {
    if (requested.isBlank() || actual.isBlank()) return true
    val a = bilingualLanguageKey(requested)
    val b = bilingualLanguageKey(actual)
    if (a == b) return true
    // Allow zh-cn vs zh-hans family equivalence handled above; otherwise exact normalized match.
    return false
}

private val biUrlOnly = Regex("""(?i)^\s*(?:https?|ftp)://\S+\s*$""")
private val biEmailOnly = Regex("""^\s*[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}\s*$""")
private val biCodeFence = Regex("""(?s)^\s*(?:```|~~~).*$""")

/** Pure literal blocks (URLs, emails, fenced code, bare numbers/symbols) never get fabricated translations. */
internal fun bilingualIsLiteralOnly(text: String): Boolean {
    val t = text.trim()
    if (t.isEmpty()) return true
    if (biUrlOnly.matches(t) || biEmailOnly.matches(t) || biCodeFence.matches(t)) return true
    // No letters (or only CJK-free digits/punctuation) and not a sentence.
    return t.none { it.isLetter() }
}

private val PAIR_LEAF_TAGS = setOf(
    "p", "li", "h1", "h2", "h3", "h4", "h5", "h6",
    "td", "th", "dt", "dd", "figcaption", "blockquote", "div", "section",
    "article", "aside", "header", "footer", "main", "center", "figure"
)

private val PAIR_SKIP_TAGS = setOf("pre", "code", "script", "style", "noscript", "template")

/** Nearest block ancestor up to body; null when inside pre/code/hidden tags or detached. */
private fun nearestBlockAncestor(start: Node?, body: Element): Element? {
    var cur: Node? = start
    while (cur != null) {
        if (cur === body) return if (cur is Element) cur else null
        if (cur is Element) {
            if (cur.normalName() in PAIR_SKIP_TAGS) return null
            if (cur.tag().isBlock) return cur
        }
        cur = cur.parent()
    }
    return null
}

private fun isPairLeafBlock(el: Element): Boolean =
    el.normalName() in PAIR_LEAF_TAGS &&
        el.getAllElements().none { it !== el && it.tag().isBlock }

private val PAIR_RUN_BREAK_TAGS = setOf(
    "br", "hr", "img", "picture", "svg", "video", "audio", "canvas", "iframe", "object", "embed"
)

private fun isInlineRunBreak(node: Node): Boolean {
    if (node !is Element) return false
    if (mailNodeExplicitlyHidden(node)) return true
    if (node.tag().isBlock || node.normalName() in PAIR_RUN_BREAK_TAGS) return true
    return node.getAllElements().any { it !== node && it.tag().isBlock }
}

private class BilingualPieceItem(
    val nodeIndices: List<Int>,
    val translation: String,
) {
    val minNode: Int get() = nodeIndices.min()
    val maxNode: Int get() = nodeIndices.max()
}

/**
 * Target for a translated piece: a pure leaf block stamped in place, or a maximal contiguous run of
 * direct inline children under a mixed/block parent (body or a container holding block children).
 * Inline runs never cross or wrap block children, so unrelated paragraphs/divs stay independent.
 */
private sealed class PairTarget {
    class Block(val el: Element) : PairTarget() {
        override fun equals(other: Any?): Boolean = other is Block && other.el === el
        override fun hashCode(): Int = System.identityHashCode(el)
    }

    class InlineRun(val parent: Element, val start: Int, val end: Int, val kids: List<Node>) : PairTarget() {
        override fun equals(other: Any?): Boolean =
            other is InlineRun && other.parent === parent && other.start == start && other.end == end
        override fun hashCode(): Int = (System.identityHashCode(parent) * 31 + start) * 31 + end
    }
}

/** Resolves an item's target from its text nodes; null when it must not be paired (never spans blocks). */
private fun pairTargetForNodes(idxs: List<Int>, nodes: List<TextNode>, body: Element): PairTarget? {
    if (idxs.isEmpty()) return null
    val parent = nearestBlockAncestor(nodes[idxs.first()].parent(), body) ?: return null
    for (idx in idxs) {
        if (nearestBlockAncestor(nodes[idx].parent(), body) !== parent) return null
    }
    if (isPairLeafBlock(parent)) return PairTarget.Block(parent)

    val children = parent.childNodes().toList()
    var pMin = Int.MAX_VALUE
    var pMax = -1
    for (idx in idxs) {
        var cur: Node? = nodes[idx]
        while (cur != null && cur.parent() !== parent) cur = cur.parent()
        val pos = children.indexOf(cur)
        if (pos < 0 || isInlineRunBreak(children[pos])) return null
        if (pos < pMin) pMin = pos
        if (pos > pMax) pMax = pos
    }
    var start = pMin
    while (start > 0 && !isInlineRunBreak(children[start - 1])) start--
    var end = pMax
    while (end + 1 < children.size && !isInlineRunBreak(children[end + 1])) end++
    if (start !in children.indices || end !in children.indices || start > end) return null
    return PairTarget.InlineRun(parent, start, end, children.subList(start, end + 1).toList())
}

private fun isAncestorOrSelf(anc: Node, node: Node): Boolean {
    var cur: Node? = node
    while (cur != null) {
        if (cur === anc) return true
        cur = cur.parent()
    }
    return false
}

private fun collectAllTextNodes(node: Node, out: MutableList<TextNode>) {
    for (child in node.childNodes()) {
        when (child) {
            is TextNode -> out += child
            is Element -> collectAllTextNodes(child, out)
        }
    }
}

private fun hasNestedPairAttr(el: Element): Boolean {
    for (d in el.getAllElements()) {
        if (d !== el && d.hasAttr(SX_PAIR_ATTR)) return true
    }
    return false
}

private fun joinBilingualPieces(parts: List<String>): String {
    val sb = StringBuilder()
    for (part in parts) {
        val clean = part.trim()
        if (clean.isEmpty()) continue
        if (sb.isNotEmpty()) {
            val prev = sb.last()
            val next = clean.first()
            val latinBoundary = (prev.isLetterOrDigit() && prev.code < 0x2e80) ||
                (next.isLetterOrDigit() && next.code < 0x2e80)
            if (latinBoundary && !prev.isWhitespace() && !next.isWhitespace()) sb.append(' ')
            else sb.append(' ')
        }
        sb.append(clean)
    }
    return sb.toString()
}

/**
 * Stamps non-overlapping, non-nested containers. Pure leaf blocks are stamped in place (never merged with
 * other blocks); inline runs directly under a mixed/block parent wrap only their own contiguous inline
 * siblings (never swallowing adjacent paragraphs/divs/images/other pairs).
 */
private fun emitHtmlPairs(
    doc: Document, items: List<BilingualPieceItem>, nodes: List<TextNode>,
): String? {
    if (items.isEmpty()) return null
    val body = doc.body()
    doc.select("[$SX_PAIR_ATTR]").forEach { it.removeAttr(SX_PAIR_ATTR) }
    doc.select("[$SX_BI_ROLE_ATTR]").forEach { it.removeAttr(SX_BI_ROLE_ATTR) }
    doc.outputSettings().prettyPrint(false)

    // Hidden preheaders and similar DOM nodes must never get a visible sibling translation,
    // even when an older cache still contains a translated value for them.
    val visibleItems = items.filter { item ->
        item.nodeIndices.isNotEmpty() && item.nodeIndices.all { idx ->
            idx in nodes.indices && !mailNodeExplicitlyHidden(nodes[idx])
        }
    }
    if (visibleItems.isEmpty()) return null

    // 1. Resolve each item's target (leaf block or direct inline run); refuse partial pairing on failure.
    val byTarget = LinkedHashMap<PairTarget, MutableList<BilingualPieceItem>>()
    for (item in visibleItems) {
        if (item.nodeIndices.isEmpty()) return null
        val target = pairTargetForNodes(item.nodeIndices, nodes, body) ?: return null
        if (target is PairTarget.InlineRun &&
            target.parent.normalName() in setOf("table", "thead", "tbody", "tfoot", "tr")) return null
        byTarget.getOrPut(target) { ArrayList() }.add(item)
    }
    if (byTarget.isEmpty()) return null

    // 2. Order groups by document position of their owning parent / first node.
    data class PlannedGroup(val target: PairTarget, val items: List<BilingualPieceItem>, val firstNode: Int)
    val planned = byTarget.entries.map { (t, list) ->
        val sorted = list.sortedBy { it.minNode }
        PlannedGroup(t, sorted, sorted.minOf { it.minNode })
    }.sortedBy { it.firstNode }
    if (planned.size > 4096) return null

    // Verify interval order & non-overlap among planned groups (never cross blocks).
    for (i in 1 until planned.size) {
        val aMax = planned[i - 1].items.maxOf { it.maxNode }
        val bMin = planned[i].items.minOf { it.minNode }
        if (bMin <= aMax) return null
    }

    // 3. Materialize inline-run wrappers deepest-first and right-to-left under each parent so sibling
    // positions stay valid and wrappers never contain another pair container.
    data class FinalPair(val items: List<BilingualPieceItem>, var container: Element)
    val finals = planned.map {
        val c = when (val t = it.target) {
            is PairTarget.Block -> t.el
            is PairTarget.InlineRun -> t.parent
        }
        FinalPair(it.items, c)
    }.toMutableList()
    val runIndices = planned.indices.filter { planned[it].target is PairTarget.InlineRun }
        .sortedWith(
            compareByDescending<Int> { runParentDepth(planned[it].target as PairTarget.InlineRun, body) }
                .thenByDescending { (planned[it].target as PairTarget.InlineRun).start }
        )
    for (idx in runIndices) {
        val run = planned[idx].target as PairTarget.InlineRun
        val parent = run.parent
        val curKids = parent.childNodes().toList()
        // Re-locate run boundaries from original node identities in case siblings before it already moved.
        val anchorStart = run.kids.first()
        val anchorEnd = run.kids.last()
        val p1 = curKids.indexOf(anchorStart)
        val p2 = curKids.indexOf(anchorEnd)
        if (p1 < 0 || p2 < p1) return null
        val slice = curKids.subList(p1, p2 + 1).toList()
        if (slice.any { it is Element && (it.tag().isBlock || it.hasAttr(SX_PAIR_ATTR) || hasNestedPairAttr(it)) }) return null
        // Must be a single contiguous slice with no non-member element/text mixed in.
        if (slice.size != run.kids.size || slice.indices.any { slice[it] !== run.kids[it] }) return null
        val wrapper = Element("div").attr("class", "sx-bi-pair-wrap")
        slice.first().before(wrapper)
        for (n in slice) wrapper.appendChild(n)
        finals[idx].container = wrapper
    }

    // 4. Stamp in DOM order, enforcing non-nesting among all containers.
    val postOrder = IdentityHashMap<Element, Int>()
    var cSeq = 0
    fun countEls(n: Node) {
        for (c in n.childNodes()) {
            if (c is Element) {
                postOrder[c] = cSeq++
                countEls(c)
            }
        }
    }
    countEls(body)
    val finalSorted = finals.sortedBy { postOrder[it.container] ?: Int.MAX_VALUE }

    val stampedCheck = IdentityHashMap<Element, Boolean>()
    for (f in finalSorted) {
        val c = f.container
        if (stampedCheck.containsKey(c)) return null
        var p = c.parent()
        while (p != null && p !== body) {
            if (p is Element && (p.hasAttr(SX_PAIR_ATTR) || stampedCheck.containsKey(p))) return null
            p = p.parent()
        }
        stampedCheck[c] = true
    }

    finalSorted.forEachIndexed { idx, f ->
        val c = f.container
        c.attr(SX_PAIR_ATTR, (idx + 1).toString())
        val tSpan = Element("span")
        tSpan.attr(SX_BI_ROLE_ATTR, "t")
        tSpan.attr("class", "sx-bi-t")
        tSpan.attr("style", "display:block;margin-top:0.35em;opacity:0.8;")
        val texts = f.items.map { it.translation.trim() }.filter { it.isNotEmpty() }
        if (texts.isEmpty()) return null
        tSpan.appendChild(TextNode(joinBilingualPieces(texts)))
        c.appendChild(tSpan)
    }

    val stamped = body.select("[$SX_PAIR_ATTR]")
    if (stamped.size != finalSorted.size) return null
    stamped.forEachIndexed { i, el ->
        if (el.attr(SX_PAIR_ATTR) != (i + 1).toString()) return null
        if (el.parents().any { it.hasAttr(SX_PAIR_ATTR) }) return null
        if (hasNestedPairAttr(el)) return null
        val t = el.selectFirst("[$SX_BI_ROLE_ATTR=t]") ?: return null
        if (t.wholeText().isBlank()) return null
        val origCheck = el.clone()
        origCheck.select("[$SX_BI_ROLE_ATTR=t]").remove()
        if (origCheck.text().isBlank() && origCheck.select("img[src],img[srcset],svg,table").isEmpty()) return null
    }
    return body.html()
}

private fun runParentDepth(run: PairTarget.InlineRun, body: Element): Int {
    var depth = 0
    var cur: Node? = run.parent
    while (cur != null && cur !== body) {
        depth++
        cur = cur.parent()
    }
    return depth
}

/**
 * Strictly validates Google signature, complete chunks (including subject offset), DOM node count,
 * and every body piece's DOM slices before projecting bilingual HTML. Returns null on mismatch.
 */
internal fun googleBilingualDocumentHtml(html: String, plan: GooglePlan?, result: GoogleResult?): String? {
    if (html.isBlank() || plan == null || result == null) return null
    val nodeCount = plan.nodeCount ?: return null
    if (!bilingualGoogleComplete(plan, result)) return null

    val doc = Jsoup.parseBodyFragment(html)
    doc.outputSettings().prettyPrint(false)
    val nodes = ArrayList<TextNode>()
    collectAllTextNodes(doc.body(), nodes)
    if (nodes.size != nodeCount) return null

    val pieceNodeIndices = ArrayList<List<Int>>(plan.body.size)
    for (piece in plan.body) {
        if (piece.slices.isEmpty()) {
            if (piece.translate) return null
            pieceNodeIndices.add(emptyList())
            continue
        }
        var lastNode = -1
        var lastEnd = -1
        val sb = StringBuilder()
        val idxs = ArrayList<Int>()
        for (slice in piece.slices) {
            if (slice.node !in nodes.indices || slice.node < lastNode) return null
            if (slice.node == lastNode && slice.start < lastEnd) return null
            val text = nodes[slice.node].wholeText
            if (slice.start < 0 || slice.end <= slice.start || slice.end > text.length) return null
            sb.append(text, slice.start, slice.end)
            if (slice.node !in idxs) idxs.add(slice.node)
            lastNode = slice.node
            lastEnd = slice.end
        }
        if (sb.toString() != piece.text) return null
        pieceNodeIndices.add(idxs)
    }

    val body = doc.body()
    val items = ArrayList<BilingualPieceItem>()
    var chunkIndex = plan.subject.count { it.translate }
    for (pIdx in plan.body.indices) {
        val piece = plan.body[pIdx]
        if (!piece.translate) continue
        val value = result.chunks[chunkIndex++]?.trim() ?: return null
        val idxs = pieceNodeIndices[pIdx]
        if (idxs.isEmpty()) return null
        val orig = piece.text.trim()
        if (orig.isEmpty()) continue
        val parents = idxs.mapNotNull { nodes[it].parent()?.normalName() }.toSet()
        if (parents.all { it == "pre" || it == "code" } || bilingualIsLiteralOnly(orig)) continue
        items.add(BilingualPieceItem(idxs.distinct(), value))
    }
    if (items.isEmpty()) return null
    return emitHtmlPairs(doc, items, nodes)
}

internal fun bilingualGoogleComplete(plan: GooglePlan, result: GoogleResult): Boolean {
    if (result.signature != googlePlanSignature(plan)) return false
    if (!result.complete || result.failure != null) return false
    val total = (plan.subject + plan.body).count { it.translate }
    if (total <= 0 || result.total != total || result.completed != total) return false
    if (result.chunks.keys.any { it !in 0 until total }) return false
    for (i in 0 until total) {
        if (result.chunks[i].isNullOrBlank()) return false
    }
    return true
}

/**
 * Plain-text Google bilingual HTML with strict piece-index mapping.
 * Walks plan.body in exact order, splitting only at non-translatable newline separators, so each
 * original paragraph/line is paired immediately with its own translated pieces (never whole-text concat).
 */
internal fun googleBilingualPlainHtml(original: String, plan: GooglePlan?, result: GoogleResult?): String? {
    if (original.isBlank() || plan == null || result == null || plan.nodeCount != null) return null
    if (!bilingualGoogleComplete(plan, result)) return null
    val norm = original.replace("\r\n", "\n").replace('\r', '\n')
    if (plan.body.joinToString("") { it.text } != norm && plan.body.joinToString("") { it.text } != original) return null

    data class LineAcc(val orig: StringBuilder, val trans: StringBuilder)
    val blocks = ArrayList<LineAcc>()
    var cur = LineAcc(StringBuilder(), StringBuilder())
    fun flush() {
        if (cur.orig.isNotBlank()) {
            val o = cur.orig.toString().trim()
            val t = cur.trans.toString().trim()
            if (o.isNotEmpty() && t.isNotEmpty()) blocks.add(cur)
        }
        cur = LineAcc(StringBuilder(), StringBuilder())
    }
    var ci = plan.subject.count { it.translate }
    for (piece in plan.body) {
        if (piece.translate) {
            val t = result.chunks[ci++] ?: return null
            cur.orig.append(piece.text)
            cur.trans.append(t)
        } else {
            val text = piece.text
            val parts = text.split(Regex("\r?\n"))
            for (i in parts.indices) {
                cur.orig.append(parts[i])
                cur.trans.append(parts[i])
                if (i < parts.lastIndex) flush()
            }
        }
    }
    flush()

    val units = ArrayList<BilingualPlainUnit>()
    val pendingLiteral = StringBuilder()
    for (b in blocks) {
        val o = b.orig.toString().trim()
        val tr = b.trans.toString().trim()
        if (bilingualIsLiteralOnly(o)) {
            if (units.isEmpty()) pendingLiteral.append(o).append('\n')
            else {
                val prev = units.removeAt(units.lastIndex)
                units.add(BilingualPlainUnit(prev.original + "\n" + o, prev.translation))
            }
            continue
        }
        val fullOrig = (pendingLiteral.toString() + o).trim()
        pendingLiteral.setLength(0)
        // Untranslated echo for non-literal multi-word source is not a reliable translation.
        if (tr == o && o.split(Regex("\\s+")).size >= 3) return null
        units.add(BilingualPlainUnit(fullOrig, tr))
    }
    if (units.isEmpty()) return null
    return bilingualPlainHtml(units)
}

internal fun bilingualPlainHtml(units: List<BilingualPlainUnit>): String {
    val doc = Document("https://mail.invalid/")
    doc.outputSettings().prettyPrint(false)
    val body = doc.body()
    units.forEachIndexed { idx, unit ->
        val box = Element("div")
        box.attr(SX_PAIR_ATTR, (idx + 1).toString())
        box.attr("class", "sx-bi-pair")
        val orig = Element("p")
        orig.attr(SX_BI_ROLE_ATTR, "o")
        orig.attr("class", "sx-bi-o")
        orig.appendChild(TextNode(unit.original))
        val tr = Element("p")
        tr.attr(SX_BI_ROLE_ATTR, "t")
        tr.attr("class", "sx-bi-t")
        tr.attr("style", "display:block;margin-top:0.35em;opacity:0.8;")
        tr.appendChild(TextNode(unit.translation))
        box.appendChild(orig)
        box.appendChild(tr)
        body.appendChild(box)
    }
    return body.html()
}

/** Strictly validates AI TextPlan + complete values + rendered baseContent and emits data-sx-pair HTML. */
internal fun aiBilingualDocumentHtml(
    baseContent: String,
    plan: TextPlan?,
    values: List<String>?,
    complete: Boolean = true,
): String? {
    if (baseContent.isBlank() || plan == null || values == null || !complete) return null
    if (!plan.rich || values.isEmpty() || values.size != plan.originals.size) return null
    val mapping = plan.incrementalNodeIndices ?: return null
    val nodeCount = plan.domNodeCount ?: return null
    if (mapping.size != plan.originals.size) return null

    val doc = Jsoup.parseBodyFragment(baseContent)
    doc.outputSettings().prettyPrint(false)
    val nodes = domTextNodes(doc.body())
    if (nodes.size != nodeCount) return null
    for (i in plan.originals.indices) {
        val idx = mapping[i]
        if (idx !in nodes.indices) return null
        if (nodes[idx].wholeText != plan.originals[i]) return null
    }
    if (mapping.toSet().size != mapping.size) return null

    val body = doc.body()
    val items = ArrayList<BilingualPieceItem>()
    for (i in plan.originals.indices) {
        val node = nodes[mapping[i]]
        val orig = plan.originals[i].trim()
        val value = values[i].trim()
        if (orig.isEmpty()) continue
        val parentTag = node.parent()?.normalName()
        if (parentTag == "pre" || parentTag == "code" || bilingualIsLiteralOnly(orig)) continue
        if (mailNodeExplicitlyHidden(node)) continue
        if (value.isEmpty()) return null
        if (value == orig) continue // untranslated echo is never fabricated into a pair
        items.add(BilingualPieceItem(listOf(mapping[i]), value))
    }
    if (items.isEmpty()) return null
    return emitHtmlPairs(doc, items, nodes)
}

internal fun aiBilingualPlainHtml(
    sourcePlain: String,
    plan: TextPlan?,
    values: List<String>?,
    complete: Boolean = true,
): String? {
    if (!complete || sourcePlain.isBlank() || plan == null || values == null) return null
    if (plan.rich || values.isEmpty() || values.size != plan.originals.size) return null

    val norm = sourcePlain.replace("\r\n", "\n").replace('\r', '\n')
    var idx = 0
    val units = ArrayList<BilingualPlainUnit>()
    val pendingLiteral = StringBuilder()

    for (line in norm.split('\n')) {
        val origLineSb = StringBuilder()
        val transLineSb = StringBuilder()
        var pos = 0
        while (line.length - pos > 2400) {
            var end = pos + 2400
            val space = line.lastIndexOf(' ', end - 1)
            if (space > pos + 1600) end = space + 1
            if (line[end - 1].isHighSurrogate()) end--
            val expected = line.substring(pos, end)
            if (plan.originals.getOrNull(idx) != expected) return null
            val v = values[idx]
            origLineSb.append(expected)
            transLineSb.append(v)
            pos = end
            idx++
        }
        // TextPlan.make always appends the tail segment, even for empty lines.
        val tail = line.substring(pos)
        if (plan.originals.getOrNull(idx) != tail) return null
        val tailValue = values[idx]
        origLineSb.append(tail)
        transLineSb.append(tailValue)
        idx++

        val origLine = origLineSb.toString().trim()
        if (origLine.isEmpty()) continue
        val trLine = transLineSb.toString().trim()
        if (bilingualIsLiteralOnly(origLine)) {
            if (units.isEmpty()) pendingLiteral.append(origLine).append('\n')
            else {
                val prev = units.removeAt(units.lastIndex)
                units.add(BilingualPlainUnit(prev.original + "\n" + origLine, prev.translation))
            }
            continue
        }
        if (trLine.isEmpty() || (trLine == origLine && origLine.split(Regex("\\s+")).size >= 3)) return null
        val fullOrig = (pendingLiteral.toString() + origLine).trim()
        pendingLiteral.setLength(0)
        units.add(BilingualPlainUnit(fullOrig, trLine))
    }
    if (idx != plan.originals.size || units.isEmpty()) return null
    return bilingualPlainHtml(units)
}

private fun bilingualHtmlToPlainText(html: String): String? {
    val doc = Jsoup.parseBodyFragment(html)
    val pairs = doc.select("[$SX_PAIR_ATTR]")
    if (pairs.isEmpty()) return null
    val out = ArrayList<String>()
    pairs.forEachIndexed { idx, el ->
        if (el.attr(SX_PAIR_ATTR) != (idx + 1).toString()) return null
        if (el.select("[$SX_PAIR_ATTR]").any { it !== el }) return null
        if (el.parents().any { it.hasAttr(SX_PAIR_ATTR) }) return null
        val trEl = el.selectFirst("[$SX_BI_ROLE_ATTR=t]") ?: return null
        val clone = el.clone()
        clone.select("[$SX_BI_ROLE_ATTR=t]").forEach { it.remove() }
        val origText = clone.text().trim()
        val trText = trEl.wholeText().trim()
        if (origText.isEmpty() || trText.isEmpty()) return null
        out.add("$origText\n$trText")
    }
    return out.joinToString("\n\n")
}

/**
 * Plain-text reader bilingual string: paragraph/line-by-line original followed by its translation.
 * Returns null when incomplete or unmappable; never returns untranslated original as success.
 */
internal fun readerBilingualPlain(
    original: String,
    googlePlan: GooglePlan?,
    googleResult: GoogleResult?,
    aiPlan: TextPlan?,
    aiValues: List<String>?,
): String? {
    if (original.isBlank()) return null
    if (googlePlan != null || googleResult != null) {
        val plan = googlePlan ?: return null
        val result = googleResult ?: return null
        val html = googleBilingualPlainHtml(original, plan, result) ?: return null
        return bilingualHtmlToPlainText(html)
    }
    if (aiPlan != null || aiValues != null) {
        val plan = aiPlan ?: return null
        val values = aiValues ?: return null
        val html = aiBilingualPlainHtml(original, plan, values, complete = true) ?: return null
        return bilingualHtmlToPlainText(html)
    }
    return null
}
