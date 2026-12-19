package app.shixin.mail

import org.jsoup.Jsoup

private fun googleChunkCount(plan: GooglePlan): Int = (plan.subject + plan.body).count { it.translate }

private fun googleResultFor(
    plan: GooglePlan,
    chunks: Map<Int, String>,
    failure: GoogleFailure? = null
): GoogleResult {
    val total = googleChunkCount(plan)
    return GoogleResult(googlePlanSignature(plan), "", "", chunks.size, total, chunks.toMap(), failure)
}

private fun googleAllChunks(plan: GooglePlan, transform: (String) -> String): Map<Int, String> {
    val out = mutableMapOf<Int, String>()
    var index = 0
    for (piece in plan.subject + plan.body) {
        if (piece.translate) out[index++] = transform(piece.text)
    }
    return out
}

private fun googleChunkIndex(plan: GooglePlan, contains: String): Int {
    var index = plan.subject.count { it.translate }
    for (piece in plan.body) {
        if (!piece.translate) continue
        if (contains in piece.text) return index
        index++
    }
    error("Chunk not found: $contains")
}

private fun verifySlices(plan: GooglePlan) {
    val count = requireNotNull(plan.nodeCount) { "HTML plan must have node count" }
    for (piece in plan.body) {
        if (piece.slices.isEmpty()) continue
        check(piece.slices.all { it.node in 0 until count && it.start >= 0 && it.end > it.start })
        check(piece.slices.sumOf { it.end - it.start } == piece.text.length) { "Slice length mismatch: ${piece.text}" }
    }
}

fun main() {
    // Cross-inline mapping and write-back: translation lands at the first source slice, never appended.
    val inlineHtml = "<p>Hello <b>world</b>!</p>"
    val inlinePlan = googleTextPlan("", "", inlineHtml)
    verifySlices(inlinePlan)
    val inlinePiece = inlinePlan.body.single { it.translate }
    check(inlinePiece.text == "Hello world!" && inlinePiece.slices.size == 3)
    val inlineResult = googleResultFor(inlinePlan, mapOf(0 to "你好世界！"))
    val inlineOut = googleTranslatedHtml(inlineHtml, inlinePlan, inlineResult)
    val inlineDoc = Jsoup.parseBodyFragment(inlineOut)
    check(inlineDoc.body().text() == "你好世界！")
    check(inlineDoc.select("b").size == 1)
    check("Hello" !in inlineOut && "world" !in inlineOut && "你好世界！" !in inlineDoc.select("b").text())
    check(!inlineOut.trimEnd().endsWith("</p>你好世界！")) { "Translation must not be appended" }

    // Links: anchor text is translated inside the link, href stays literal/not uploaded and clickable.
    val linkHtml = "<p>Please <a href=\"https://example.org/doc?token=1\">click here</a> now.</p>"
    val linkPlan = googleTextPlan("", "", linkHtml)
    verifySlices(linkPlan)
    val linkUploads = linkPlan.body.filter { it.translate }.joinToString("") { it.text }
    check("https://" !in linkUploads && "example.org" !in linkUploads)
    check(linkPlan.body.any { !it.translate && it.text.contains("https://example.org/doc?token=1") })
    val linkChunks = googleAllChunks(linkPlan) { text ->
        when {
            "Please" in text -> "请"
            "click here" in text -> "点击这里"
            "now." in text -> "现在。"
            else -> "译:$text"
        }
    }
    val linkOut = googleTranslatedHtml(linkHtml, linkPlan, googleResultFor(linkPlan, linkChunks))
    val linkDoc = Jsoup.parseBodyFragment(linkOut)
    val anchor = linkDoc.selectFirst("a")!!
    check(anchor.attr("href") == "https://example.org/doc?token=1")
    check(anchor.text() == "点击这里")
    check(linkDoc.body().text() == "请 点击这里 现在。")

    // Protected email/URL/code literals are never uploaded and remain untouched on write-back.
    val literalHtml = "<p>Mail user@example.com or <a href=\"https://example.org/private?q=1\">site</a>.</p>" +
        "<pre>code secret 123</pre><p>Final line</p>"
    val literalPlan = googleTextPlan("", "", literalHtml)
    verifySlices(literalPlan)
    val literalUploads = literalPlan.body.filter { it.translate }.joinToString("") { it.text }
    listOf("user@example.com", "https://", "example.org", "code secret", "123").forEach {
        check(it !in literalUploads) { "Protected content uploaded: $it" }
    }
    val literalChunks = googleAllChunks(literalPlan) { text ->
        if ("Final line" in text) "<script>alert(\"x\")</script> & <b>bold</b>" else "译:$text"
    }
    val literalOut = googleTranslatedHtml(literalHtml, literalPlan, googleResultFor(literalPlan, literalChunks))
    val literalDoc = Jsoup.parseBodyFragment(literalOut)
    check("user@example.com" in literalDoc.text())
    check(literalDoc.selectFirst("a")!!.attr("href") == "https://example.org/private?q=1")
    check(literalDoc.selectFirst("pre")!!.text() == "code secret 123")
    check(literalDoc.select("script").isEmpty())
    check(literalDoc.select("b").isEmpty())
    check("&lt;script&gt;" in literalOut && "&lt;/script&gt;" in literalOut)
    check("&amp;" in literalOut && "&lt;b&gt;bold&lt;/b&gt;" in literalOut)
    check("<script>" !in literalOut && "<b>bold</b>" !in literalOut)
    check(literalDoc.body().text().contains("<script>alert(\"x\")</script> & <b>bold</b>"))

    // Partial chunks keep untranslated blocks as source; full chunks replace every block in place.
    val twoHtml = "<style>.card{color:red}</style><table class=\"card\"><tr><td style=\"color:blue\">Cell</td></tr></table>" +
        "<p>First paragraph</p><p>Second paragraph</p>"
    val renderedWithData = "<style>.card{color:red}</style><table class=\"card\"><tr><td style=\"color:blue\">" +
        "<img src=\"data:image/png;base64,AAAA\">Cell</td></tr></table><p>First paragraph</p><p>Second paragraph</p>"
    val twoPlan = googleTextPlan("", "", twoHtml)
    verifySlices(twoPlan)
    val firstIndex = googleChunkIndex(twoPlan, "First paragraph")
    val secondIndex = googleChunkIndex(twoPlan, "Second paragraph")
    val partialChunks = mapOf(firstIndex to "第一段")
    val partialOut = googleTranslatedHtml(renderedWithData, twoPlan, googleResultFor(twoPlan, partialChunks))
    val partialDoc = Jsoup.parseBodyFragment(partialOut)
    check(partialDoc.select("p").map { it.text() } == listOf("第一段", "Second paragraph"))
    check("第一段" in partialDoc.selectFirst("p")!!.text())
    check("Second paragraph" !in partialDoc.selectFirst("p")!!.text())
    check("src=\"data:image/png;base64,AAAA\"" in partialOut)
    check("color:red" in partialOut && "color:blue" in partialOut && partialDoc.select("table.card").size == 1)
    check("【" !in partialOut && "尚未翻译" !in partialOut)
    val fullChunks = mapOf(firstIndex to "第一段", secondIndex to "第二段")
    val fullOut = googleTranslatedHtml(renderedWithData, twoPlan, googleResultFor(twoPlan, fullChunks))
    val fullDoc = Jsoup.parseBodyFragment(fullOut)
    check(fullDoc.select("p").map { it.text() } == listOf("第一段", "第二段"))
    check(fullDoc.select("td").text() == "Cell")
    check("src=\"data:image/png;base64,AAAA\"" in fullOut)
    check(fullDoc.body().text().indexOf("第一段") < fullDoc.body().text().indexOf("第二段"))

    // Structure mismatch and missing plan mapping fall back to the exact original HTML.
    val mismatch = "<p>First paragraph changed</p><p>Second paragraph</p>"
    check(googleTranslatedHtml(mismatch, twoPlan, googleResultFor(twoPlan, fullChunks)) == mismatch)
    val extraNode = "<p>First paragraph</p><p>Second paragraph</p><span>extra</span>"
    check(googleTranslatedHtml(extraNode, twoPlan, googleResultFor(twoPlan, fullChunks)) == extraNode)
    val plainPlan = googleTextPlan("", "First paragraph", null)
    check(googleTranslatedHtml(twoHtml, plainPlan, googleResultFor(plainPlan, mapOf(0 to "第一段"))) == twoHtml)

    // Hidden content is not part of the mapped slices and stays hidden/untouched.
    val hiddenHtml = "<div hidden>hidden secret</div><p>Visible line</p>"
    val hiddenPlan = googleTextPlan("", "", hiddenHtml)
    verifySlices(hiddenPlan)
    check(hiddenPlan.body.none { "hidden secret" in it.text })
    val hiddenOut = googleTranslatedHtml(
        hiddenHtml, hiddenPlan,
        googleResultFor(hiddenPlan, googleAllChunks(hiddenPlan) { "可见译文" })
    )
    val hiddenDoc = Jsoup.parseBodyFragment(hiddenOut)
    check(hiddenDoc.selectFirst("div[hidden]")!!.text() == "hidden secret")
    check(hiddenDoc.selectFirst("p")!!.text() == "可见译文")

    // Zero font-size layout containers keep their children and write translations back in place.
    val zeroFontHtml = "<table><tr><td style=\"direction:ltr;font-size:0px;padding:0\">" +
        "<div style=\"font-size:18px\"><p>Visible body</p></div></td></tr></table>" +
        "<p style=\"font-size:0px\">Zero leaf</p>"
    val zeroFontPlan = googleTextPlan("", "", zeroFontHtml)
    verifySlices(zeroFontPlan)
    check(zeroFontPlan.body.single { it.translate }.text == "Visible body")
    check(zeroFontPlan.body.none { "Zero leaf" in it.text })
    val zeroFontOut = googleTranslatedHtml(
        zeroFontHtml, zeroFontPlan,
        googleResultFor(zeroFontPlan, googleAllChunks(zeroFontPlan) { "可见正文" })
    )
    val zeroFontDoc = Jsoup.parseBodyFragment(zeroFontOut)
    val zeroFontPs = zeroFontDoc.select("p")
    check(zeroFontPs.map { it.text() } == listOf("可见正文", "Zero leaf"))
    check(zeroFontPs[0].attr("style").isEmpty())
    check(zeroFontPs[1].attr("style") == "font-size:0px")
    check(zeroFontDoc.selectFirst("td")!!.attr("style").contains("font-size:0px"))
    check(zeroFontDoc.selectFirst("div")!!.attr("style").contains("font-size:18px"))
    check(zeroFontDoc.select("table tr").size == 1)

    // Plain-text body display: partial keeps untranslated source, complete replaces all chunks.
    val plainOriginal = "Hello world.\n\nVisit https://example.org today or mail a@example.com."
    val plainBodyPlan = googleTextPlan("", plainOriginal, null)
    check(plainBodyPlan.nodeCount == null)
    val plainUploads = plainBodyPlan.body.filter { it.translate }.joinToString("") { it.text }
    listOf("https://", "example.org", "a@example.com").forEach { check(it !in plainUploads) }
    val helloIndex = googleChunkIndex(plainBodyPlan, "Hello world.")
    val plainPartial = googleDisplayPlain(
        plainOriginal, plainBodyPlan,
        googleResultFor(plainBodyPlan, mapOf(helloIndex to "你好世界。"))
    )
    check(plainPartial.startsWith("你好世界。") && "Hello world." !in plainPartial)
    check("https://example.org" in plainPartial && "a@example.com" in plainPartial)
    val plainFull = googleDisplayPlain(
        plainOriginal, plainBodyPlan,
        googleResultFor(plainBodyPlan, googleAllChunks(plainBodyPlan) { text ->
            if ("Hello world." in text) "你好世界。" else "其余译文"
        })
    )
    check("你好世界。" in plainFull && "Hello world." !in plainFull)
    check("https://example.org" in plainFull && "a@example.com" in plainFull)
    check(googleDisplayPlain(plainOriginal, plainBodyPlan, null) == plainOriginal)
    check(googleDisplayPlain(plainOriginal, null, null) == plainOriginal)

    // Subject: complete replacement keeps literals; partial/failed subject falls back to original.
    val subjectPlan = googleTextPlan("Hi https://example.org/path Bye", "Body", null)
    check(subjectPlan.subject.filter { it.translate }.map { it.text } == listOf("Hi", "Bye"))
    val hiIndex = 0
    val byeIndex = 1
    val subjectPartial = googleDisplaySubject(
        "Hi https://example.org/path Bye", subjectPlan,
        googleResultFor(subjectPlan, mapOf(hiIndex to "你好"))
    )
    check(subjectPartial == "Hi https://example.org/path Bye")
    val subjectFull = googleDisplaySubject(
        "Hi https://example.org/path Bye", subjectPlan,
        googleResultFor(subjectPlan, mapOf(hiIndex to "你好", byeIndex to "再见"))
    )
    check(subjectFull == "你好 https://example.org/path 再见")
    check(googleDisplaySubject("Original", subjectPlan, null) == "Original")
    val simpleSubjectPlan = googleTextPlan("Hello", "Body", null)
    check(googleDisplaySubject("Hello", simpleSubjectPlan, googleResultFor(simpleSubjectPlan, mapOf(0 to "你好"))) == "你好")
    check(googleDisplaySubject("Hello", simpleSubjectPlan, googleResultFor(simpleSubjectPlan, emptyMap())) == "Hello")
    check(googleDisplaySubject("Hello", simpleSubjectPlan, googleResultFor(simpleSubjectPlan, mapOf(0 to "你好")).copy(signature = "bad")) == "Hello")

    // Old engine signatures are rejected by both decode and display/write-back helpers.
    val legacySig = fingerprint("google-gtx-v1", "zh-CN",
        inlinePlan.subject.joinToString("") { "${it.translate}:${it.text.length}:${it.text}" },
        inlinePlan.body.joinToString("") { "${it.translate}:${it.text.length}:${it.text}" })
    val legacyRaw = org.json.JSONObject().put("signature", legacySig)
        .put("chunks", org.json.JSONArray().put(org.json.JSONObject().put("index", 0).put("text", "旧译文"))).toString()
    check(decodeGoogleResult(inlinePlan, legacyRaw) == null)
    check(googleTranslatedHtml(inlineHtml, inlinePlan, inlineResult.copy(signature = legacySig)) == inlineHtml)

    // Results from another target language are rejected by every display/write-back helper.
    val inlineEnPlan = googleTextPlan("", "", inlineHtml, "en")
    check(googlePlanSignature(inlineEnPlan) != inlineResult.signature)
    check(googleTranslatedHtml(inlineHtml, inlineEnPlan, inlineResult) == inlineHtml)
    val simpleEnPlan = googleTextPlan("Hello", "Body", null, "en")
    check(googleDisplaySubject("Hello", simpleEnPlan, googleResultFor(simpleSubjectPlan, mapOf(0 to "你好"))) == "Hello")
    val plainEnPlan = googleTextPlan("", plainOriginal, null, "en")
    val plainZhResult = googleResultFor(plainBodyPlan, googleAllChunks(plainBodyPlan) { "译文" })
    check(googleDisplayPlain(plainOriginal, plainEnPlan, plainZhResult) == plainOriginal)

    println("Google HTML translation: mapping slices, inline write-back, links/literals, partial/full, data URI, escaping, fallback, plain/subject OK")
}
