package app.shixin.mail

import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode
import org.json.JSONObject

private fun googleIncrementalChunkCount(plan: GooglePlan): Int =
    (plan.subject + plan.body).count { it.translate }

private fun googleIncrementalResult(
    plan: GooglePlan,
    chunks: Map<Int, String>,
    failure: GoogleFailure? = null
): GoogleResult = GoogleResult(
    googlePlanSignature(plan), "", "", chunks.size, googleIncrementalChunkCount(plan),
    chunks.toMap(), failure
)

private fun googleIncrementalBodyChunkIndex(plan: GooglePlan, contains: String): Int {
    var index = plan.subject.count { it.translate }
    for (piece in plan.body) {
        if (!piece.translate) continue
        if (contains in piece.text) return index
        index++
    }
    error("Chunk not found: $contains")
}

private fun googleIncrementalTextNodes(doc: org.jsoup.nodes.Document): List<TextNode> {
    val out = mutableListOf<TextNode>()
    fun walk(node: Node) {
        for (child in node.childNodes()) {
            when (child) {
                is TextNode -> out += child
                is Element -> walk(child)
            }
        }
    }
    walk(doc.body())
    return out
}

private fun googleIncrementalApplyToHtml(html: String, edits: GoogleIncrementalEdits): String? {
    val doc = Jsoup.parseBodyFragment(html)
    doc.outputSettings().prettyPrint(false)
    val nodes = googleIncrementalTextNodes(doc)
    val applied = googleApplyEdits(nodes.map { it.wholeText }, edits) ?: return null
    nodes.forEachIndexed { index, node -> node.text(applied[index]) }
    return doc.body().html()
}

fun main() {
    // Helper script and CSP: fixed script only, nonce per page, no HTML parsing of translations.
    val nonceA = googleIncrementalNonce()
    val nonceB = googleIncrementalNonce()
    check(nonceA != nonceB && nonceA.matches(Regex("[0-9a-f]{32}")))
    val csp = googleIncrementalCsp(nonceA)
    listOf(
        "default-src 'none'", "img-src data:", "style-src 'unsafe-inline'",
        "script-src 'nonce-$nonceA'", "base-uri 'none'", "form-action 'none'"
    ).forEach { check(it in csp) { "Missing CSP directive: $it" } }
    val helperTag = googleIncrementalHelperTag(nonceA)
    check(helperTag.startsWith("<script nonce=\"$nonceA\">") && helperTag.endsWith("</script>"))
    check("window.__sxMail" in helperTag && "nodeValue" in helperTag)
    check("innerHTML" !in helperTag && "</script" !in GOOGLE_INCREMENTAL_HELPER_SCRIPT)
    check("tag === \"STYLE\"" in GOOGLE_INCREMENTAL_HELPER_SCRIPT)
    check("p.nodes !== state.nodes.length" in GOOGLE_INCREMENTAL_HELPER_SCRIPT)
    check("orig.slice(e.s, e.e) !== e.x" in GOOGLE_INCREMENTAL_HELPER_SCRIPT)
    check("return \"wait\"" in GOOGLE_INCREMENTAL_HELPER_SCRIPT)
    check("return \"fail\"" in GOOGLE_INCREMENTAL_HELPER_SCRIPT)
    check("state.nodes[i].nodeValue = text" in GOOGLE_INCREMENTAL_HELPER_SCRIPT)

    // Cross-inline fixture plus a leading <style> (DataNode in Jsoup, skipped by the helper).
    val html = "<style>.card{color:red}</style><table class=\"card\"><tr><td style=\"color:blue\">Cell</td></tr></table>" +
        "<p>Hello <b>world</b>!</p><p>Second paragraph</p><p>Mail user@example.com</p><p>Last line</p>"
    val plan = googleTextPlan("Hello subject", "", html)
    val count = requireNotNull(plan.nodeCount) { "HTML plan must have node count" }
    val originalDoc = Jsoup.parseBodyFragment(html)
    originalDoc.outputSettings().prettyPrint(false)
    val originalNodes = googleIncrementalTextNodes(originalDoc)
    check(originalNodes.size == count)
    val originals = originalNodes.map { it.wholeText }

    val inlineIndex = googleIncrementalBodyChunkIndex(plan, "Hello")
    val secondIndex = googleIncrementalBodyChunkIndex(plan, "Second")
    val lastIndex = googleIncrementalBodyChunkIndex(plan, "Last line")
    val inlinePiece = plan.body.single { it.translate && "Hello" in it.text }
    check(inlinePiece.slices.size == 3)

    // Partial chunks: only the completed block generates edits; others keep source.
    val partial = googleIncrementalResult(plan, mapOf(inlineIndex to "你好世界！"))
    val partialEdits = requireNotNull(googleIncrementalEdits(plan, partial))
    check(partialEdits.nodeCount == count)
    check(partialEdits.edits.size == 3)
    check(partialEdits.edits.map { it.replacement } == listOf("你好世界！", "", ""))
    check(partialEdits.edits.map { it.expect } == listOf("Hello ", "world", "!"))
    check(partialEdits.edits.map { it.node } == inlinePiece.slices.map { it.node })
    val partialApplied = requireNotNull(googleApplyEdits(originals, partialEdits))
    check(partialApplied[inlinePiece.slices[0].node].startsWith("你好世界！"))
    val secondNode = originals.indexOf("Second paragraph")
    check(secondNode >= 0 && partialApplied[secondNode] == "Second paragraph")
    val mailNode = originals.indexOf("Mail user@example.com")
    check(mailNode >= 0 && partialApplied[mailNode] == "Mail user@example.com")
    val partialHtml = requireNotNull(googleIncrementalApplyToHtml(html, partialEdits))
    check(partialHtml == googleTranslatedHtml(html, plan, partial))
    val partialDoc = Jsoup.parseBodyFragment(partialHtml)
    check(partialDoc.select("b").text().isEmpty())
    check(partialDoc.body().text().contains("你好世界！"))
    check(partialDoc.body().text().contains("Second paragraph"))
    check(partialDoc.body().text().contains("user@example.com"))

    // Only one completed block among several: later blocks must stay untouched.
    val onlySecond = googleIncrementalResult(plan, mapOf(secondIndex to "第二段"))
    val onlySecondEdits = requireNotNull(googleIncrementalEdits(plan, onlySecond))
    check(onlySecondEdits.edits.none { "Hello" in it.expect || "world" in it.expect })
    check(onlySecondEdits.edits.any { it.replacement == "第二段" && it.expect == "Second paragraph" })
    val onlySecondApplied = requireNotNull(googleApplyEdits(originals, onlySecondEdits))
    check(onlySecondApplied[inlinePiece.slices[0].node] == "Hello ")

    // All chunks: incremental node edits match googleTranslatedHtml byte for byte.
    val fullChunks = mutableMapOf<Int, String>()
    var chunkIndex = 0
    for (piece in plan.subject + plan.body) {
        if (piece.translate) fullChunks[chunkIndex++] = "译${chunkIndex}:${piece.text}"
    }
    val full = googleIncrementalResult(plan, fullChunks)
    val fullEdits = requireNotNull(googleIncrementalEdits(plan, full))
    check(fullEdits.nodeCount == count)
    val fullApplied = requireNotNull(googleApplyEdits(originals, fullEdits))
    check(fullApplied[secondNode] == "译${secondIndex + 1}:Second paragraph")
    check(fullApplied[mailNode].contains("user@example.com"))
    val fullHtml = requireNotNull(googleIncrementalApplyToHtml(html, fullEdits))
    check(fullHtml == googleTranslatedHtml(html, plan, full))
    // Literal pieces (protected emails/whitespace) never get edits, even when mapped to slices.
    check(plan.body.any { !it.translate && it.slices.isNotEmpty() })
    for (piece in plan.body.filter { !it.translate }) {
        for (slice in piece.slices) {
            check(fullEdits.edits.none { it.node == slice.node && it.start < slice.end && it.end > slice.start }) {
                "Literal slice edited: ${piece.text}"
            }
        }
    }

    // Subject chunks are counted first; they never shift body chunk mapping.
    val subjectPlan = googleTextPlan("Hello subject", "", "<p>Body text</p>")
    val subjectEdits = requireNotNull(googleIncrementalEdits(
        subjectPlan, googleIncrementalResult(subjectPlan, mapOf(0 to "主题", 1 to "正文"))
    ))
    check(subjectEdits.edits.size == 1)
    check(subjectEdits.edits[0].replacement == "正文" && subjectEdits.edits[0].expect == "Body text")
    val subjectOnly = requireNotNull(googleIncrementalEdits(
        subjectPlan, googleIncrementalResult(subjectPlan, mapOf(0 to "主题"))
    ))
    check(subjectOnly.edits.isEmpty())

    // Escaped translation text: JSON round-trip keeps every character, no raw markup survives.
    val tricky = "译文 </script><script>alert(1)</script> \"quoted\" \\slash\\\nline\u2028sep\u2029end & <b>tag</b> 😀"
    val escapePlan = googleTextPlan("", "", "<p>Alpha</p>")
    val escapeResult = googleIncrementalResult(escapePlan, mapOf(0 to tricky))
    val escapeEdits = requireNotNull(googleIncrementalEdits(escapePlan, escapeResult))
    val payload = googleIncrementalPayload(escapeEdits, 7)
    listOf('<', '>', '&', '\u2028', '\u2029').forEach { ch ->
        check(ch !in payload) { "Unescaped payload character: $ch" }
    }
    val parsed = JSONObject(payload)
    check(parsed.getInt("v") == GOOGLE_INCREMENTAL_VERSION)
    check(parsed.getInt("rev") == 7)
    check(parsed.getInt("nodes") == escapePlan.nodeCount)
    val parsedEdits = parsed.getJSONArray("edits")
    check(parsedEdits.length() == 1)
    val parsedEdit = parsedEdits.getJSONObject(0)
    check(parsedEdit.getString("r") == tricky)
    check(parsedEdit.getString("x") == "Alpha")
    check(googleIncrementalApplyScript(payload).contains(payload))
    check(googleIncrementalResetScript(8).contains("reset(8)"))
    val escapeApplied = requireNotNull(googleApplyEdits(listOf("Alpha"), escapeEdits))
    check(escapeApplied == listOf(tricky))

    // Empty/stale results restore the original without edits; unsupported plans fall back (null).
    check(googleIncrementalEdits(null, null) == null)
    val plainPlan = googleTextPlan("", "Plain body", null)
    check(googleIncrementalEdits(plainPlan, null) == null)
    val emptyEdits = requireNotNull(googleIncrementalEdits(plan, null))
    check(emptyEdits.edits.isEmpty() && emptyEdits.nodeCount == count)
    check(googleApplyEdits(originals, emptyEdits) == originals)
    val staleSignature = googleIncrementalEdits(plan, full.copy(signature = "stale"))
    check(staleSignature != null && staleSignature.edits.isEmpty())

    // Structure mismatches: malformed plan slices return null (reader falls back to full page).
    val translatable = plan.body.first { it.translate }
    val missingSlices = plan.copy(body = plan.body.map { if (it === translatable) it.copy(slices = emptyList()) else it })
    check(googleIncrementalEdits(missingSlices, full) == null)
    val badLength = plan.copy(body = plan.body.map { if (it === translatable) it.copy(text = it.text + "!") else it })
    check(googleIncrementalEdits(badLength, full) == null)
    val outOfRange = plan.copy(nodeCount = 1)
    check(googleIncrementalEdits(outOfRange, full) == null)

    // Runtime validation mirror: node-count, expected-slice, range and overlap failures return null.
    check(googleApplyEdits(originals, fullEdits.copy(nodeCount = count + 1)) == null)
    check(googleApplyEdits(originals.dropLast(1), fullEdits) == null)
    val altered = originals.toMutableList()
    check(altered[0].isNotEmpty())
    altered[0] = "X" + altered[0].drop(1)
    check(googleApplyEdits(altered, fullEdits) == null)
    val overlap = GoogleIncrementalEdits(2, listOf(
        GoogleNodeEdit(0, 0, 3, "a", "Hel"),
        GoogleNodeEdit(0, 1, 5, "b", "ello")
    ))
    check(googleApplyEdits(listOf("Hello", "x"), overlap) == null)
    val multi = GoogleIncrementalEdits(2, listOf(
        GoogleNodeEdit(0, 0, 1, "H", "H"),
        GoogleNodeEdit(0, 4, 5, "!", "o")
    ))
    check(googleApplyEdits(listOf("Hello", "x"), multi) == listOf("Hell!", "x"))
    check(googleApplyEdits(listOf("Hello"), GoogleIncrementalEdits(1, listOf(
        GoogleNodeEdit(0, 0, 1, "H", "X")
    ))) == null)

    println("Google incremental: partial edits, inline slices, literals, JSON safety, CSP nonce and fallback guards passed")
}
