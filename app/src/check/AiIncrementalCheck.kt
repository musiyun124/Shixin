package app.shixin.mail

import org.json.JSONObject
import org.jsoup.Jsoup

private fun applyEditsToHtml(html: String, edits: GoogleIncrementalEdits): String? {
    val doc = Jsoup.parseBodyFragment(html)
    doc.outputSettings().prettyPrint(false)
    val nodes = domTextNodes(doc.body())
    val applied = googleApplyEdits(nodes.map { it.wholeText }, edits) ?: return null
    nodes.forEachIndexed { index, node -> node.text(applied[index]) }
    return doc.body().html()
}

fun main() {
    // DOM traversal matches the helper script: inline <b> appears before the trailing "!".
    val inlineHtml = "<p>Hello <b>world</b>!</p>"
    val inlinePlan = TextPlan.make("Hello world!", inlineHtml)
    check(inlinePlan.rich && inlinePlan.incrementalAvailable)
    check(inlinePlan.originals == listOf("Hello ", "!", "world"))
    check(inlinePlan.domNodeCount == 3)
    check(inlinePlan.incrementalNodeIndices == listOf(0, 2, 1))
    val inlineDom = domTextNodes(Jsoup.parseBodyFragment(inlineHtml).body())
    check(inlineDom.map { it.wholeText } == listOf("Hello ", "world", "!"))

    // Partial values: only translated nodes get whole-node edits, pending nodes stay original.
    val partialValues = inlinePlan.originals.toMutableList()
    partialValues[0] = "你好"
    val partialEdits = requireNotNull(aiIncrementalEdits(inlinePlan, partialValues))
    check(partialEdits.nodeCount == 3)
    val firstEdit = partialEdits.edits.single()
    check(firstEdit.node == 0 && firstEdit.start == 0 && firstEdit.end == 6)
    check(firstEdit.expect == "Hello " && firstEdit.replacement == "你好 ")
    val partialApplied = requireNotNull(googleApplyEdits(inlineDom.map { it.wholeText }, partialEdits))
    check(partialApplied == listOf("你好 ", "world", "!"))

    // Translation text containing HTML stays plain text in edits and payload.
    partialValues[2] = "<b>世界</b>"
    val taggedEdits = requireNotNull(aiIncrementalEdits(inlinePlan, partialValues))
    val worldEdit = taggedEdits.edits.single { it.node == 1 }
    check(worldEdit.expect == "world" && worldEdit.replacement == "<b>世界</b>")
    val payload = googleIncrementalPayload(taggedEdits, 5)
    listOf('<', '>', '&').forEach { ch -> check(ch !in payload) }
    val parsedPayload = JSONObject(payload)
    check(parsedPayload.getInt("nodes") == 3 && parsedPayload.getInt("rev") == 5)
    val payloadEdits = parsedPayload.getJSONArray("edits")
    check(payloadEdits.length() == 2)
    val worldPayload = (0 until payloadEdits.length()).map { payloadEdits.getJSONObject(it) }
        .single { it.getInt("n") == 1 }
    check(worldPayload.getString("r") == "<b>世界</b>" && worldPayload.getString("x") == "world")
    val taggedApplied = requireNotNull(googleApplyEdits(inlineDom.map { it.wholeText }, taggedEdits))
    check(taggedApplied == listOf("你好 ", "<b>世界</b>", "!"))
    check(googleIncrementalApplyScript(payload).contains(payload))

    // Equal/untranslated/blank translations produce no edits.
    check(requireNotNull(aiIncrementalEdits(inlinePlan, inlinePlan.originals)).edits.isEmpty())
    check(requireNotNull(aiIncrementalEdits(inlinePlan, listOf("Hello ", "!", "world"))).edits.isEmpty())
    check(requireNotNull(aiIncrementalEdits(inlinePlan, listOf("  ", "!", "world"))).edits.isEmpty())

    // Leading/trailing whitespace is preserved around the trimmed translation.
    val spacedPlan = TextPlan.make("  Hello  ", "<p>  Hello  </p>")
    check(spacedPlan.originals == listOf("  Hello  "))
    val spacedEdits = requireNotNull(aiIncrementalEdits(spacedPlan, listOf(" 你好 ")))
    check(spacedEdits.edits.single().replacement == "  你好  ")
    check(spacedEdits.edits.single().expect == "  Hello  ")
    check(requireNotNull(aiIncrementalEdits(spacedPlan, listOf("  Hello "))).edits.isEmpty())

    // <pre> text stays in the DOM count but is never selected for translation.
    val codePlan = TextPlan.make("code\nHello", "<pre>code</pre><p>Hello</p>")
    check(codePlan.rich && codePlan.originals == listOf("Hello"))
    check(codePlan.domNodeCount == 2 && codePlan.incrementalNodeIndices == listOf(1))
    val codeEdits = requireNotNull(aiIncrementalEdits(codePlan, listOf("你好")))
    check(codeEdits.edits.single().node == 1 && codeEdits.edits.single().expect == "Hello")
    val codeHtml = "<pre>code</pre><p>Hello</p>"
    val codeAppliedHtml = aiTranslatedHtml(codeHtml, codePlan, listOf("你好"))
    val codeDoc = Jsoup.parseBodyFragment(codeAppliedHtml)
    check(codeDoc.selectFirst("pre")!!.text() == "code")
    check(codeDoc.selectFirst("p")!!.text() == "你好")

    // Full fallback on pictures-inlined baseContent preserves data URI images and escapes text.
    val imgHtml = "<p>Hello <img src=\"data:image/png;base64,AAAA\"> <b>world</b>!</p>"
    val imgPlan = TextPlan.make("Hello world!", imgHtml)
    check(imgPlan.rich && imgPlan.incrementalAvailable)
    check(imgPlan.domNodeCount == 4)
    check(imgPlan.originals == listOf("Hello ", "!", "world"))
    check(imgPlan.incrementalNodeIndices == listOf(0, 3, 2))
    val imgValues = listOf("你好", "！", "<b>世界</b>")
    val fullHtml = aiTranslatedHtml(imgHtml, imgPlan, imgValues)
    check(fullHtml != imgHtml)
    val fullDoc = Jsoup.parseBodyFragment(fullHtml)
    check(fullDoc.selectFirst("img")!!.attr("src") == "data:image/png;base64,AAAA")
    check(fullDoc.select("b").size == 1)
    check(fullDoc.selectFirst("b")!!.text() == "<b>世界</b>")
    check(fullDoc.body().text().contains("你好"))
    check("Hello" !in fullHtml && "world" !in fullHtml)
    check("&lt;b&gt;世界&lt;/b&gt;" in fullHtml)

    // Structure/text mismatches return the original baseContent unchanged.
    check(aiTranslatedHtml("<p>Other</p>", imgPlan, imgValues) == "<p>Other</p>")
    val altered = "<p>Hallo <img src=\"data:image/png;base64,AAAA\"> <b>world</b>!</p>"
    check(aiTranslatedHtml(altered, imgPlan, imgValues) == altered)
    check(aiTranslatedHtml(imgHtml, null, imgValues) == imgHtml)
    check(aiTranslatedHtml(imgHtml, imgPlan, listOf("only one")) == imgHtml)
    check(aiTranslatedHtml(imgHtml, imgPlan, imgPlan.originals) == imgHtml)

    // Unsupported DOM mapping (selected node inside <noscript>) returns null and marks fallback.
    val hiddenHtml = "<noscript>Hidden</noscript><p>Hello</p>"
    val hiddenPlan = TextPlan.make("Hidden Hello", hiddenHtml)
    check(hiddenPlan.rich)
    check("Hidden" in hiddenPlan.originals)
    check(hiddenPlan.domNodeCount == 1)
    check(hiddenPlan.incrementalNodeIndices == null && !hiddenPlan.incrementalAvailable)
    check(aiIncrementalEdits(hiddenPlan, hiddenPlan.originals.map { "译" }) == null)
    check(aiTranslatedHtml(hiddenHtml, hiddenPlan, hiddenPlan.originals.map { "译" }) == hiddenHtml)

    // Plain-text bodies use line-based display while values update in place.
    val plainPlan = TextPlan.make("Hello\nWorld", null)
    check(!plainPlan.rich && !plainPlan.incrementalAvailable)
    check(aiIncrementalEdits(plainPlan, plainPlan.originals) == null)
    val partialPlain = plainPlan.originals.toMutableList().also { it[0] = "你好" }
    check(aiDisplayPlain("Hello\nWorld", plainPlan, partialPlain) == "你好\nWorld")
    check(aiDisplayPlain("Hello\nWorld", plainPlan, plainPlan.originals) == "Hello\nWorld")
    check(aiDisplayPlain("Hello\nWorld", null, partialPlain) == "Hello\nWorld")
    check(aiDisplayPlain("Hello\nWorld", plainPlan, listOf("x")) == "Hello\nWorld")
    check(aiDisplayPlain("Hello\nWorld", inlinePlan, listOf("你好", "!", "world")) == "Hello\nWorld")

    // Applying AI edits through the pure mirror matches the full fallback byte for byte.
    val mirror = requireNotNull(applyEditsToHtml(imgHtml, requireNotNull(aiIncrementalEdits(imgPlan, imgValues))))
    check(mirror == fullHtml)

    println("AI incremental: DOM indices, whole-node edits, whitespace, HTML fallback, plain display OK")
}
