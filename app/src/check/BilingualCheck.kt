package app.shixin.mail

import org.json.JSONArray
import org.jsoup.Jsoup

private var biAssertCount = 0

private fun expectBi(cond: Boolean, msg: () -> Any = { "BilingualCheck assertion failed" }) {
    biAssertCount++
    if (!cond) {
        val line = Throwable().stackTrace.firstOrNull { it.methodName == "main" }?.lineNumber
        throw AssertionError("[line $line] ${msg()}")
    }
}

private fun allGoogleChunks(plan: GooglePlan, map: (String) -> String): Map<Int, String> {
    val out = LinkedHashMap<Int, String>()
    var i = 0
    for (p in plan.subject + plan.body) if (p.translate) out[i++] = map(p.text)
    return out
}

private fun completeGoogleResult(plan: GooglePlan, chunks: Map<Int, String>): GoogleResult {
    val total = (plan.subject + plan.body).count { it.translate }
    return GoogleResult(googlePlanSignature(plan), "", "", total, total, chunks.toMap())
}

private fun assertPairContract(html: String, expectedCount: Int): List<Pair<String, String>> {
    val doc = Jsoup.parseBodyFragment(html)
    val pairs = doc.select("[data-sx-pair]")
    expectBi(pairs.size == expectedCount) { "pair count=${pairs.size}, expected=$expectedCount: $html" }
    val out = ArrayList<Pair<String, String>>()
    pairs.forEachIndexed { idx, el ->
        expectBi(el.attr("data-sx-pair") == (idx + 1).toString()) { "pair order at $idx: ${el.attr("data-sx-pair")}" }
        expectBi(el.parents().none { it.hasAttr("data-sx-pair") }) { "nested parent pair" }
        expectBi(el.select("[data-sx-pair]").none { it !== el }) { "nested child pair" }
        val tr = el.selectFirst("[data-sx-bi=t]") ?: throw AssertionError("missing translation node in $el")
        val clone = el.clone()
        clone.select("[data-sx-bi=t]").forEach { it.remove() }
        out.add(clone.text().trim() to tr.wholeText().trim())
    }
    return out
}

fun main() {
    // 1) Google rich HTML: multi-paragraph, links, URL literal slices, images, forged markers stripped.
    val richHtml = buildString {
        append("<p data-sx-pair='99'>Forged <span data-sx-pair='100'>nested</span></p>")
        append("<p>Hello world</p>")
        append("<p>Visit <a href=\"https://example.org/a?x=1&amp;y=2\">https://example.org/a?x=1&amp;y=2</a> and read carefully</p>")
        append("<p><img src=\"data:image/png;base64,AAAA\" alt=\"pic\"></p>")
        append("<p>Second paragraph here</p>")
    }
    val gPlan = googleTextPlan("Hello subject", "Hello world\nVisit\nSecond", richHtml, "zh-CN")
    val gRes = completeGoogleResult(
        gPlan,
        allGoogleChunks(gPlan) { src ->
            when {
                "Hello world" in src -> "你好世界"
                "Hello" in src -> "你好"
                "subject" in src -> "主题"
                "and read carefully" in src -> "并仔细阅读"
                "Visit" in src -> "请访问"
                "Second paragraph here" in src -> "第二段内容"
                else -> "译[$src]"
            }
        }
    )
    val gBi = googleBilingualDocumentHtml(richHtml, gPlan, gRes)
    expectBi(gBi != null, { "expected Google bilingual HTML" })
    val gDoc = Jsoup.parseBodyFragment(gBi!!)
    expectBi(gDoc.select("[data-sx-pair]").size == gDoc.select("[data-sx-pair]").distinctBy { it.attr("data-sx-pair") }.size)
    val gPairs = assertPairContract(gBi, 4)
    expectBi(gPairs[0].first.contains("Forged nested") && gPairs[0].second.isNotEmpty())
    expectBi(gPairs[1] == ("Hello world" to "你好世界"), { gPairs.toString() })
    expectBi(gPairs[2].first.contains("https://example.org/a?x=1&y=2") && gPairs[2].first.contains("and read carefully"))
    expectBi(gPairs[2].second.contains("请访问") && gPairs[2].second.contains("并仔细阅读"), { gPairs[2].toString() })
    expectBi(gPairs[3] == ("Second paragraph here" to "第二段内容"))
    expectBi(gDoc.select("p").size >= 4)
    // Link preserved with original href inside its pair container.
    val linkInPair = gDoc.select("[data-sx-pair] a[href=\"https://example.org/a?x=1&y=2\"]")
    expectBi(linkInPair.size == 1, { "link count=${linkInPair.size}" })
    // Image-only literal block never gets a fabricated translation pair.
    expectBi(gDoc.select("img[src=\"data:image/png;base64,AAAA\"]").size == 1)
    val imgPairAncestor = gDoc.selectFirst("img[src=\"data:image/png;base64,AAAA\"]")!!.parents().firstOrNull { it.hasAttr("data-sx-pair") }
    expectBi(imgPairAncestor == null, { "decorative/image-only block was given a fabricated pair" })
    // Escaped model output cannot inject HTML/script.
    val evilChunks = allGoogleChunks(gPlan) { src -> "<script>alert(1)</script><b>$src</b>" }
    val evilBi = googleBilingualDocumentHtml("<p>Hello world</p>", googleTextPlan("", "Hello world", "<p>Hello world</p>"), run {
        val p = googleTextPlan("", "Hello world", "<p>Hello world</p>")
        completeGoogleResult(p, allGoogleChunks(p) { "<script>alert(1)</script>你好" })
    })
    expectBi(evilBi != null)
    val evilDoc = Jsoup.parseBodyFragment(evilBi!!)
    expectBi(evilDoc.select("script").isEmpty() && evilDoc.select("b").isEmpty())
    expectBi(evilDoc.selectFirst("[data-sx-bi=t]")!!.text().contains("<script>"))
    expectBi("&lt;script&gt;" in evilBi)

    // 2) Google failures: signature mismatch, partial chunks, missing subject chunk, wrong nodeCount, source change.
    expectBi(googleBilingualDocumentHtml(richHtml, gPlan, gRes.copy(signature = "bad")) == null)
    expectBi(googleBilingualDocumentHtml(richHtml, gPlan, gRes.copy(completed = gRes.completed - 1, chunks = gRes.chunks - (gRes.chunks.keys.maxOrNull() ?: 0))) == null)
    val subjectCount = gPlan.subject.count { it.translate }
    if (subjectCount > 0) {
        expectBi(googleBilingualDocumentHtml(richHtml, gPlan, gRes.copy(chunks = gRes.chunks - 0, completed = gRes.total - 1)) == null)
    }
    expectBi(googleBilingualDocumentHtml(richHtml + "<span>extra</span>", gPlan, gRes) == null)
    expectBi(googleBilingualDocumentHtml(richHtml.replace("Hello world", "Changed world"), gPlan, gRes) == null)
    expectBi(googleBilingualDocumentHtml(richHtml, gPlan.copy(nodeCount = null), gRes) == null)
    expectBi(googleBilingualDocumentHtml(richHtml, null, gRes) == null)
    expectBi(googleBilingualDocumentHtml(richHtml, gPlan, null) == null)
    // Bilingual failure never affects translated-only HTML availability.
    val onlyTranslated = googleTranslatedHtml(richHtml, gPlan, gRes)
    expectBi("你好世界" in Jsoup.parseBodyFragment(onlyTranslated).text())
    expectBi("Hello world" !in Jsoup.parseBodyFragment(onlyTranslated).select("p").text())

    // 3) Tables: cells paired per td without <tr>/<table> nesting violations.
    val tableHtml = "<table><tr><td>Alpha</td><td>Beta</td></tr><tr><td>Gamma</td><td>Delta</td></tr></table>"
    val tPlan = googleTextPlan("", "Alpha Beta Gamma Delta", tableHtml)
    val tRes = completeGoogleResult(tPlan, allGoogleChunks(tPlan) { "中_" + it })
    val tBi = googleBilingualDocumentHtml(tableHtml, tPlan, tRes)
    expectBi(tBi != null)
    val tDoc = Jsoup.parseBodyFragment(tBi!!)
    expectBi(tDoc.select("table").size == 1 && tDoc.select("td").size == 4)
    val tPairs = assertPairContract(tBi, 4)
    expectBi(tPairs.map { it.first } == listOf("Alpha", "Beta", "Gamma", "Delta"), { tPairs.toString() })
    expectBi(tDoc.select("td")[0].select("[data-sx-pair]").size == 1)

    // 4) AI rich HTML: exact node mapping, links/images kept, HTML escaped, wrong source/count/structure rejected.
    val aiHtml = "<div><p>Hello <b>world</b></p><p>https://example.org</p><p><a href=\"https://a.example\">Open link</a></p><img src=\"data:image/png;base64,BBBB\"></div>"
    val aiPlan = TextPlan.make("Hello world Open link https://example.org", aiHtml)
    expectBi(aiPlan.rich && aiPlan.originals.isNotEmpty())
    val aiVals = aiPlan.originals.map { o ->
        when {
            "Hello" in o -> "你好"
            o.trim() == "world" -> "世界"
            "Open link" in o -> "打开链接"
            else -> o
        }
    }
    val aiBi = aiBilingualDocumentHtml(aiHtml, aiPlan, aiVals)
    expectBi(aiBi != null)
    val aiPairs = assertPairContract(aiBi!!, 2)
    expectBi(aiPairs.any { it.first.contains("Hello") && it.second.contains("你好") })
    expectBi(aiPairs.any { it.first.contains("Open link") && it.second.contains("打开链接") })
    val aiDoc = Jsoup.parseBodyFragment(aiBi)
    expectBi(aiDoc.select("a[href=\"https://a.example\"]").size == 1)
    expectBi(aiDoc.select("img[src]").size == 1)
    expectBi(aiDoc.select("p").size == 3)
    // AI same count different source -> rejected in memory cache and HTML.
    val swappedOriginalsPlan = TextPlan.make("World hello Click link https://example.org", "<p>World <b>hello</b></p><p>https://example.org</p><p><a href=\"https://a.example\">Click link</a></p>")
    expectBi(swappedOriginalsPlan.originals.size == aiPlan.originals.size)
    val memSameCountWrongText = ExportTranslationMemory(
        engine = "ai", aiPlan = swappedOriginalsPlan, aiValues = aiVals, aiComplete = true, language = "简体中文"
    )
    expectBi(exportMemoryAiData(memSameCountWrongText, "Hello world Open link https://example.org", aiHtml, "简体中文") == null)
    expectBi(exportMemoryAiData(memSameCountWrongText, aiHtml, null, "简体中文") == null) // rich vs plain mismatch
    expectBi(aiBilingualDocumentHtml(aiHtml.replace("world", "WORLD"), aiPlan, aiVals) == null)
    expectBi(aiBilingualDocumentHtml(aiHtml, aiPlan, aiVals.dropLast(1)) == null)
    expectBi(aiBilingualDocumentHtml(aiHtml, aiPlan, aiVals, complete = false) == null)
    expectBi(aiBilingualDocumentHtml("<div><p>Open link</p><p>Hello <b>world</b></p><p>https://example.org</p><img src=\"data:image/png;base64,BBBB\"></div>", aiPlan, aiVals) == null)
    val aiEvil = aiBilingualDocumentHtml(aiHtml, aiPlan, aiPlan.originals.map { "<img src=x onerror=evil()>" })
    expectBi(aiEvil != null)
    expectBi(Jsoup.parseBodyFragment(aiEvil!!).select("img[src=x]").isEmpty())
    expectBi("&lt;img" in aiEvil)

    // 5) AI plain text: multi-paragraph with blank lines, literals, long lines (>2400 chars).
    val plainSrc = "First line\n\nhttps://example.org/literal\n\nSecond line here\nThird line"
    val aiPlainPlan = TextPlan.make(plainSrc, null)
    expectBi(!aiPlainPlan.rich)
    val aiPlainVals = aiPlainPlan.originals.map { l ->
        when {
            l.contains("First line") -> "第一行"
            l.contains("Second line here") -> "第二行内容"
            l.contains("Third line") -> "第三行"
            else -> l
        }
    }
    val aiPlainHtml = aiBilingualPlainHtml(plainSrc, aiPlainPlan, aiPlainVals)
    expectBi(aiPlainHtml != null, { "AI plain with blank lines + URL literal failed" })
    val aiPlainPairs = assertPairContract(aiPlainHtml!!, 3)
    expectBi(aiPlainPairs[0].first.contains("First line") && aiPlainPairs[0].first.contains("https://example.org/literal") && aiPlainPairs[0].second == "第一行", { aiPlainPairs.toString() })
    expectBi(aiPlainPairs[1].first.contains("Second line here") && aiPlainPairs[1].second == "第二行内容")
    expectBi(aiPlainPairs[2] == ("Third line" to "第三行"), { aiPlainPairs.toString() })
    val readerAiPlain = readerBilingualPlain(plainSrc, null, null, aiPlainPlan, aiPlainVals)
    expectBi(readerAiPlain != null)
    expectBi(readerAiPlain!!.indexOf("First line") < readerAiPlain.indexOf("第一行") &&
        readerAiPlain.indexOf("第一行") < readerAiPlain.indexOf("Second line here") &&
        readerAiPlain.indexOf("Second line here") < readerAiPlain.indexOf("第二行内容"))
    // AI plain: complete=false or partial empty value returns null, never raw original.
    expectBi(aiBilingualPlainHtml(plainSrc, aiPlainPlan, aiPlainVals, complete = false) == null)
    expectBi(readerBilingualPlain(plainSrc, null, null, aiPlainPlan, aiPlainPlan.originals) == null)
    expectBi(readerBilingualPlain(plainSrc, null, null, aiPlainPlan, listOf("仅一条")) == null)

    // Long line > 2400 chars forces TextPlan plain fallback split at spaces.
    val word = "alpha beta gamma delta epsilon zeta eta theta "
    val longPlain = (word.repeat(90)).trim() + "\n\nShort tail paragraph"
    val longPlan = TextPlan.make(longPlain, null)
    expectBi(longPlan.originals.size >= 3)
    val longVals = longPlan.originals.mapIndexed { i, s -> "第${i}段译文内容" }
    val longHtml = aiBilingualPlainHtml(longPlain, longPlan, longVals)
    expectBi(longHtml != null, { "long line mapping failed" })
    assertPairContract(longHtml!!, 2)
    val longReader = readerBilingualPlain(longPlain, null, null, longPlan, longVals)
    expectBi(longReader != null && longReader.contains("Short tail paragraph") && longReader.contains("第0段译文内容"))

    // 6) Google plain text multi-paragraph, literal URL line, cross-language/same-count mismatch.
    val gPlainText = "Hello world today\n\nhttps://example.org\n\nGoodbye friends now"
    val gPPlan = googleTextPlan("Hi", gPlainText, null, "zh-CN")
    val gPRes = completeGoogleResult(
        gPPlan,
        allGoogleChunks(gPPlan) { src ->
            when {
                "Hello world today" in src -> "今天你好世界"
                "Goodbye friends now" in src -> "再见朋友们"
                else -> "译:" + src
            }
        }
    )
    val readerG = readerBilingualPlain(gPlainText, gPPlan, gPRes, null, null)
    expectBi(readerG != null, { "Google plain mapping failed" })
    expectBi(readerG!!.contains("Hello world today") && readerG.contains("今天你好世界") &&
        readerG.contains("Goodbye friends now") && readerG.contains("再见朋友们") &&
        readerG.indexOf("今天你好世界") < readerG.indexOf("Goodbye friends now"), { readerG })
    val gPlainHtmlOut = googleBilingualPlainHtml(gPlainText, gPPlan, gPRes)
    expectBi(gPlainHtmlOut != null)
    assertPairContract(gPlainHtmlOut!!, 2)

    // Cross-engine plan/result mixing returns null.
    expectBi(readerBilingualPlain(gPlainText, gPPlan, null, aiPlainPlan, aiPlainVals) == null)
    expectBi(readerBilingualPlain(gPlainText, null, gPRes, aiPlainPlan, aiPlainVals) == null)
    expectBi(readerBilingualPlain(gPlainText, null, null, null, null) == null)
    // Wrong language label vs Google plan target rejects bilingual in buildExportTranslation.
    val gWrongLang = buildExportTranslation(
        ExportTranslationData.Google(gPPlan, gPRes), null, gPlainText, "Hi", "英语"
    )
    expectBi(gWrongLang.bilingualBodyHtml == null, { "cross-language Google plan should not export bilingual" })
    expectBi(gWrongLang.translatedBodyHtml != null)

    // 7) buildExportTranslation: bilingual null on unpairable but translatedBodyHtml still available.
    val structureMismatch = buildExportTranslation(
        ExportTranslationData.Google(gPlan, gRes), "<p>Completely different</p>", "plain", "Hello subject", "zh-CN"
    )
    expectBi(structureMismatch.bilingualBodyHtml == null, { "mismatched structure must yield null bilingualBodyHtml" })
    // Only-translation for plan.nodeCount mismatch falls back safely without pretending success.
    expectBi(structureMismatch.bilingualBodyHtml == null)

    val aiRichExport = buildExportTranslation(
        ExportTranslationData.Ai(aiPlan, aiVals), aiHtml, "Hello world Open link https://example.org", "T", "简体中文"
    )
    expectBi(aiRichExport.bilingualBodyHtml != null && aiRichExport.translatedBodyHtml != null)
    assertPairContract(aiRichExport.bilingualBodyHtml!!, 2)

    // ExportTranslationMemory language field defaults & engine/language guards.
    expectBi(ExportTranslationMemory().language == "")
    val validMem = ExportTranslationMemory(
        engine = "ai", aiPlan = aiPlainPlan, aiValues = aiPlainVals, aiComplete = true, language = "zh-CN"
    )
    expectBi(exportMemoryAiData(validMem, plainSrc, null, language = "简体中文") != null)
    expectBi(exportMemoryAiData(validMem, plainSrc, null, language = "英语") == null)
    expectBi(exportMemoryAiData(validMem.copy(engine = "google"), plainSrc, null, language = "zh-CN") == null)
    expectBi(exportMemoryAiData(validMem, plainSrc + " extra", null, language = "zh-CN") == null)

    // decodeAiExportValues checks size and non-blank translated items.
    val encodedOk = "[" + aiPlainVals.joinToString(",") { "\"" + it + "\"" } + "]"
    expectBi(decodeAiExportValues(aiPlainPlan, encodedOk) == aiPlainVals)
    expectBi(decodeAiExportValues(aiPlainPlan, "[\"only-one\"]") == null)
    expectBi(decodeAiExportValues(aiPlainPlan, "not-json") == null)

    // ExportHtmlBuilder compatibility: C validates data-sx-pair strictly incrementing without self-select issue in ours.
    val exContent = ExportTranslationContent(subject = null, translatedBodyHtml = "<p>译</p>", bilingualBodyHtml = gBi)
    val cfgBilingual = ExportConfig(content = ExportContent.BILINGUAL)
    val builtHtml = buildExportHtml(cfgBilingual, ExportHeader("标题", "A", "T"), richHtml, null, exContent)
    expectBi("data-sx-pair=\"1\"" in builtHtml)

    // Reader gate pure helpers: complete only, never fabricate on partial.
    expectBi(!readerBilingualResultUsable(gPPlan, gPRes.copy(completed = 0), null, null, false, true))
    expectBi(readerBilingualResultUsable(gPPlan, gPRes, null, null, false, true))
    val partialGate = resolveReaderBilingualHtml(richHtml, gPlan, gRes.completeOverrideFalse(), aiPlan, aiVals, true, true)
    expectBi(!partialGate.usable && partialGate.html == null)

    // 8) Mixed inline + block containers: own contiguous inline runs are anchored independently and
    // never swallow unrelated <p> blocks, URL-literal blocks, or images (both bare and inside outer <div>).
    val mixedCases = listOf(
        "Hello Tom!<p>First content</p><p>Second content</p>Goodbye friend!" to false,
        "<div>Hello Tom!<p>First content</p><p>Second content</p>Goodbye friend!</div>" to true,
        "Hello Tom!<p>First content</p><p>https://example.org/keep</p><p>Second content</p>" +
            "<img src=\"https://img.example/keep.png\">Goodbye friend!" to false,
        "<div><section>Hello Tom!<p>First content</p><p>https://example.org/keep</p><p>Second content</p>" +
            "<img src=\"https://img.example/keep.png\">Goodbye friend!</section></div>" to true,
    )
    val mixedTrMap = mapOf(
        "Hello Tom!" to "你好，汤姆！",
        "First content" to "第一段内容",
        "Second content" to "第二段内容",
        "Goodbye friend!" to "再见朋友！",
    )
    for ((mixedHtml, wrapped) in mixedCases) {
        val hasUrlImg = mixedHtml.contains("https://")
        // Google
        val mgPlan = googleTextPlan("Hi subject", "", mixedHtml, "zh-CN")
        val mgRes = completeGoogleResult(mgPlan, allGoogleChunks(mgPlan) { src ->
            mixedTrMap.entries.firstOrNull { it.key in src }?.value
                ?: if ("subject" in src) "主题" else "不应翻译:$src"
        })
        val mgBi = googleBilingualDocumentHtml(mixedHtml, mgPlan, mgRes)
        expectBi(mgBi != null, { "Google mixed bilingual returned null: $mixedHtml" })
        val mgPairs = assertPairContract(mgBi!!, 4)
        expectBi(mgPairs.map { it.first } == listOf("Hello Tom!", "First content", "Second content", "Goodbye friend!"), {
            "Google mixed pair originals crossed blocks: $mgPairs for $mixedHtml"
        })
        expectBi(mgPairs.map { it.second } == listOf("你好，汤姆！", "第一段内容", "第二段内容", "再见朋友！"), {
            "Google mixed pair translations mismatched: $mgPairs"
        })
        val mgDoc = Jsoup.parseBodyFragment(mgBi)
        val mgBlocks = mgDoc.select("p")
        expectBi(mgBlocks.size == (if (hasUrlImg) 3 else 2))
        expectBi(mgBlocks.getOrNull(0)?.attr("data-sx-pair") == "2" && mgBlocks.getOrNull(0)?.selectFirst("[data-sx-bi=t]")?.text() == "第一段内容")
        expectBi(mgBlocks.lastOrNull()?.attr("data-sx-pair") == "3" && mgBlocks.lastOrNull()?.selectFirst("[data-sx-bi=t]")?.text() == "第二段内容")
        // Outer wrapper div/section itself is never stamped as a pair.
        if (wrapped) {
            expectBi(mgDoc.body().children().firstOrNull()?.hasAttr("data-sx-pair") == false, { "outer div stamped: $mgBi" })
        }
        // Inline pair wrappers never contain another pair or block paragraph.
        mgDoc.select("div.sx-bi-pair-wrap").forEach { w ->
            expectBi(w.select("p").isEmpty() && w.select("[data-sx-pair]").none { it !== w })
        }

        // AI
        val maPlain = "Hello Tom!\nFirst content\nSecond content\nGoodbye friend!"
        val maPlan = TextPlan.make(maPlain, mixedHtml)
        val maVals = maPlan.originals.map { o -> mixedTrMap[o.trim()] ?: o }
        val maBi = aiBilingualDocumentHtml(mixedHtml, maPlan, maVals)
        expectBi(maBi != null, { "AI mixed bilingual returned null: $mixedHtml" })
        val maPairs = assertPairContract(maBi!!, 4)
        expectBi(maPairs.map { it.first } == listOf("Hello Tom!", "First content", "Second content", "Goodbye friend!"), {
            "AI mixed pair originals crossed blocks: $maPairs vals=$maVals for $mixedHtml"
        })
        expectBi(maPairs.map { it.second } == listOf("你好，汤姆！", "第一段内容", "第二段内容", "再见朋友！"), {
            "AI mixed pair translations mismatched: $maPairs"
        })
        val maDoc = Jsoup.parseBodyFragment(maBi)
        val maBlocks = maDoc.select("p")
        expectBi(maBlocks.size == (if (hasUrlImg) 3 else 2))
        expectBi(maBlocks.getOrNull(0)?.attr("data-sx-pair") == "2" && maBlocks.getOrNull(0)?.selectFirst("[data-sx-bi=t]")?.text() == "第一段内容")
        expectBi(maBlocks.lastOrNull()?.attr("data-sx-pair") == "3" && maBlocks.lastOrNull()?.selectFirst("[data-sx-bi=t]")?.text() == "第二段内容")
        if (wrapped) {
            expectBi(maDoc.body().children().firstOrNull()?.hasAttr("data-sx-pair") == false)
        }
        maDoc.select("div.sx-bi-pair-wrap").forEach { w ->
            expectBi(w.select("p").isEmpty() && w.select("[data-sx-pair]").none { it !== w })
        }
        if (hasUrlImg) {
            // URL-only paragraph and bare image are never swallowed into neighboring pairs or wrappers.
            for (doc in listOf(mgDoc, maDoc)) {
                val urlP = doc.select("p").firstOrNull { it.text().contains("https://example.org/keep") }
                expectBi(urlP != null && urlP!!.parents().none { it.hasAttr("data-sx-pair") }, { "URL block swallowed: ${doc.body().html()}" })
                expectBi(urlP!!.select("[data-sx-bi=t]").isEmpty())
                val img = doc.selectFirst("img[src=\"https://img.example/keep.png\"]")
                expectBi(img != null && img!!.parents().none { it.hasAttr("data-sx-pair") || it.hasClass("sx-bi-pair-wrap") }, {
                    "Image swallowed into a pair: ${doc.body().html()}"
                })
            }
        }
    }

    // Adjacent inline elements in one loose run share one pair wrapper without pulling in block neighbors.
    val inlineRunHtml = "Dear <b>Tom</b>,<p>Body one</p>Best <span>regards</span>"
    val irPlan = googleTextPlan("", "", inlineRunHtml, "zh-CN")
    val irRes = completeGoogleResult(irPlan, allGoogleChunks(irPlan) { s ->
        when {
            "Dear" in s -> "亲爱的汤姆，"
            "Body one" in s -> "正文一"
            "regards" in s -> "祝好"
            else -> s
        }
    })
    val irBi = googleBilingualDocumentHtml(inlineRunHtml, irPlan, irRes)
    expectBi(irBi != null)
    val irDoc = Jsoup.parseBodyFragment(irBi!!)
    expectBi(irDoc.select("[data-sx-pair]").size == 3)
    expectBi(irDoc.select("div.sx-bi-pair-wrap").size == 2)
    expectBi(irDoc.select("div.sx-bi-pair-wrap").getOrNull(0)?.text()?.contains("Dear Tom,") == true)
    expectBi(irDoc.select("div.sx-bi-pair-wrap").getOrNull(1)?.text()?.contains("Best regards") == true)
    expectBi(irDoc.select("p[data-sx-pair]").firstOrNull()?.text()?.contains("Body one") == true)

    // Fail-closed on unpairable inline runs inside non-wrappable table structure: never return partial pairs.
    val partialTableHtml = "<table><tr><td>Alpha</td></tr>loose tail</table><p>Second content</p>"
    val ptPlan = googleTextPlan("", "", partialTableHtml, "zh-CN")
    val ptRes = completeGoogleResult(ptPlan, allGoogleChunks(ptPlan) { s ->
        when {
            "Alpha" in s -> "甲"
            "loose tail" in s -> "尾部"
            "Second content" in s -> "第二段内容"
            else -> s
        }
    })
    expectBi(googleBilingualDocumentHtml(partialTableHtml, ptPlan, ptRes) == null,
        { "unpairable inline piece in table must fail closed instead of returning partial bilingual" })

    // Hidden preheaders (the kind Patreon puts before the hero image) must not be sent to AI
    // and must never get a visible sibling translation in bilingual mode.
    val hiddenHtml = "<span style=\"width:0;opacity:0;max-height:0;mso-hide:all;overflow:hidden;float:left;display:none !important;\">Preview summary text</span>" +
        "<span style=\"display:none;max-height:0;overflow:hidden\">filler</span>" +
        "<div><p>Title</p><p>First body</p></div>"
    val hiddenPlan = TextPlan.make("Preview summary text filler Title First body", hiddenHtml)
    expectBi("Preview summary text" in hiddenPlan.originals)
    expectBi(hiddenPlan.batches().flatten().none { hiddenPlan.originals[it].contains("Preview") })
    expectBi(hiddenPlan.batches().flatten().any { hiddenPlan.originals[it] == "First body" })
    val hiddenValues = hiddenPlan.originals.map {
        when {
            it.contains("Preview") -> "摘要译文"
            it == "Title" -> "标题译文"
            it == "First body" -> "正文译文"
            else -> it
        }
    }
    val hiddenBi = aiBilingualDocumentHtml(hiddenHtml, hiddenPlan, hiddenValues)
    expectBi(hiddenBi != null)
    val hiddenDoc = Jsoup.parseBodyFragment(hiddenBi!!)
    expectBi(hiddenDoc.select("span").firstOrNull()?.text() == "Preview summary text")
    expectBi(hiddenDoc.select(".sx-bi-t").none { it.text().contains("摘要译文") })
    expectBi(hiddenDoc.select("[data-sx-pair]").size == 2)
    expectBi(hiddenDoc.select(".sx-bi-t").any { it.text() == "标题译文" } &&
        hiddenDoc.select(".sx-bi-t").any { it.text() == "正文译文" })
    // Zero font-size layout parents must not hide visible children that restore their own size.
    val zeroFontLayout = "<table><tr><td style=\"font-size:0;padding:0\"><p style=\"font-size:16px\">Visible body</p></td></tr></table>"
    val zeroPlan = TextPlan.make("Visible body", zeroFontLayout)
    expectBi(zeroPlan.batches().flatten().size == 1 && zeroPlan.originals[zeroPlan.batches().flatten().single()] == "Visible body")

    println("BilingualCheck OK: $biAssertCount assertions passed")
}

private fun GoogleResult.completeOverrideFalse(): GoogleResult = copy(completed = 0)
