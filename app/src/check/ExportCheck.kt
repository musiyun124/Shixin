package app.shixin.mail

import org.jsoup.Jsoup

private var exportAssertionCount = 0
private fun expect(cond: Boolean, lazyMessage: () -> Any = { "ExportCheck assertion failed" }) {
    exportAssertionCount++
    if (!cond) {
        val line = Throwable().stackTrace.firstOrNull { it.methodName == "main" }?.lineNumber
        throw AssertionError("[line $line] " + lazyMessage().toString())
    }
}

private fun exportGoogleResult(plan: GooglePlan, chunks: Map<Int, String>): GoogleResult {
    val total = (plan.subject + plan.body).count { it.translate }
    val result = GoogleResult(googlePlanSignature(plan), "", "", chunks.size, total, chunks.toMap())
    expect(result.complete)
    return result
}

private fun googleAllExportChunks(plan: GooglePlan, map: (String) -> String): Map<Int, String> {
    val out = LinkedHashMap<Int, String>()
    var i = 0
    for (piece in plan.subject + plan.body) if (piece.translate) out[i++] = map(piece.text)
    return out
}

fun main() {
    // 1) ExportConfig 默认值与 ExportMetrics 换算
    val def = ExportConfig()
    expect(def.content == ExportContent.ORIGINAL)
    expect(def.quality == ExportQuality.HD)
    expect(!def.showLogo)
    expect(ExportQuality.STANDARD.scale == 2f && ExportQuality.HD.scale == 3f)
    val std = ExportConfig(quality = ExportQuality.STANDARD)
    val hd = ExportConfig(quality = ExportQuality.HD)
    expect(ExportMetrics.outputWidth(std) == 800)
    expect(ExportMetrics.outputWidth(hd) == 1200)
    expect(ExportMetrics.outputWidth(ExportConfig(quality = ExportQuality.STANDARD)) == 800)
    expect(ExportMetrics.paddingPx(800) == 7)
    expect(ExportMetrics.paddingPx(1200) == 11)
    expect(ExportMetrics.paddingPx(10) == 2)
    expect(ExportMetrics.radiusPx(800) == 15)
    expect(ExportMetrics.radiusPx(1200) == 22)
    expect(ExportMetrics.logoHeightPx(800) == 13)
    expect(ExportMetrics.logoHeightPx(1200) == 20)
    expect(ExportMetrics.logoHeightPx(10) == 6)
    expect(ExportMetrics.contentWidthPx(800) == 800 - 14)
    expect(ExportMetrics.contentWidthPx(1200) == 1200 - 22)
    expect(ExportMetrics.maxImageHeightPx(800) == 10_000)
    expect(ExportMetrics.maxImageHeightPx(1200) == 6_666)
    expect(ExportMetrics.maxImageHeightPx(0) == 0)
    expect(ExportMetrics.maxImageHeightPx(-5) == 0)
    expect(ExportMetrics.borderWidthPx(800) == 1f)
    expect(ExportMetrics.borderWidthPx(1200) == 1f)
    expect(ExportMetrics.borderWidthPx(2000) == 2f)
    expect(ExportMetrics.BORDER_COLOR == 0xFFDCE3EB.toInt())
    expect(ExportMetrics.MAX_IMAGES == 12)

    // 2) planExport 分片规则
    val padStd = ExportMetrics.paddingPx(800)
    val maxContentStd = ExportMetrics.maxImageHeightPx(800) - 2 * padStd
    val one = planExport(1000, std)!!
    expect(one.slices.size == 1)
    expect(one.totalContentHeightPx == 1000)
    expect(one.logoBandPx == 0)
    expect(one.contentWidthPx == ExportMetrics.contentWidthPx(800))
    expect(one.paddingPx == padStd && one.radiusPx == ExportMetrics.radiusPx(800))
    expect(one.borderWidthPx == 1f)
    val s0 = one.slices[0]
    expect(s0.index == 0 && s0.contentYPx == 0 && s0.contentHeightPx == 1000)
    expect(s0.imageHeightPx == 2 * padStd + 1000 && !s0.hasLogo)

    // 恰好等于单片上限 -> 1 张
    val exact = planExport(maxContentStd, std)!!
    expect(exact.slices.size == 1)
    expect(exact.slices[0].contentHeightPx == maxContentStd)
    expect(exact.slices[0].imageHeightPx == ExportMetrics.maxImageHeightPx(800))
    // 超 1px -> 2 张，contentYPx 连续
    val over1 = planExport(maxContentStd + 1, std)!!
    expect(over1.slices.size == 2)
    expect(over1.slices[0].contentYPx == 0)
    expect(over1.slices[1].contentYPx == maxContentStd)
    expect(over1.slices[1].contentHeightPx == 1)
    expect(over1.slices.all { it.imageHeightPx == 2 * padStd + it.contentHeightPx })

    // 空内容 / 负数 -> 1 片最小高度
    for (empty in listOf(0, -1, -500)) {
        val p = planExport(empty, std)!!
        expect(p.slices.size == 1)
        expect(p.totalContentHeightPx == 0)
        expect(p.slices[0].contentHeightPx == 0 && p.slices[0].contentYPx == 0)
        expect(p.slices[0].imageHeightPx == 2 * padStd)
    }

    // showLogo 预留 logoBand
    val logoCfg = ExportConfig(quality = ExportQuality.STANDARD, showLogo = true)
    val logoBand = ExportMetrics.logoHeightPx(800) + padStd
    val maxWithLogo = ExportMetrics.maxImageHeightPx(800) - 2 * padStd - logoBand
    expect(maxWithLogo > 0)
    val logoPlan = planExport(maxWithLogo + 1, logoCfg)!!
    expect(logoPlan.logoBandPx == logoBand)
    expect(logoPlan.slices.size == 2)
    expect(logoPlan.slices.all { it.hasLogo && it.imageHeightPx == 2 * padStd + logoBand + it.contentHeightPx })

    // 超 MAX_IMAGES 返回 null（无 logo 与有 logo 两种配置）
    val maxTotalNoLogo = maxContentStd.toLong() * ExportMetrics.MAX_IMAGES
    expect(planExport(maxTotalNoLogo.toInt(), std) != null)
    expect(planExport((maxTotalNoLogo + 1).toInt(), std) == null)
    val maxTotalLogo = maxWithLogo.toLong() * ExportMetrics.MAX_IMAGES
    expect(planExport(maxTotalLogo.toInt(), logoCfg) != null)
    expect(planExport((maxTotalLogo + 1).toInt(), logoCfg) == null)
    expect(planExport(Int.MAX_VALUE, hd) == null)

    // 多片连续性与高度约束
    val multi = planExport(maxContentStd * 3 + 77, std)!!
    expect(multi.slices.size == 4)
    var expectedY = 0
    multi.slices.forEachIndexed { i, sl ->
        expect(sl.index == i)
        expect(sl.contentYPx == expectedY)
        expect(sl.contentHeightPx <= maxContentStd)
        expect(sl.imageHeightPx == 2 * padStd + sl.contentHeightPx)
        expect(sl.imageHeightPx <= ExportMetrics.maxImageHeightPx(800))
        expectedY += sl.contentHeightPx
    }
    expect(expectedY == multi.totalContentHeightPx)

    // HD 模式 bitmap 像素上限生效
    val hdMaxImg = ExportMetrics.maxImageHeightPx(1200)
    expect(hdMaxImg == 6_666)
    val hdPlan = planExport(hdMaxImg * ExportMetrics.MAX_IMAGES + 1, hd)
    expect(hdPlan == null)

    // 3) exportFileNames
    expect(exportFileNames("2025-12-25", 1) == listOf("shixin-mail-2025-12-25.png"))
    expect(exportFileNames("abc_DEF-123", 3) ==
        listOf("shixin-mail-abc_DEF-123-1.png", "shixin-mail-abc_DEF-123-2.png", "shixin-mail-abc_DEF-123-3.png"))
    expect(exportFileNames("a b/c:d\\e中", 1) == listOf("shixin-mail-a-b-c-d-e-.png"))
    expect(exportFileNames("", 2) == listOf("shixin-mail-export-1.png", "shixin-mail-export-2.png"))
    expect(exportFileNames("", 0).isEmpty())

    // 4) buildExportHtml
    val header = ExportHeader("主题 <b>加粗</b> & \"引号\" '单引'", "张三 <boss@example.com>", "12-25 15:30")
    val plainDocStr = buildExportHtml(
        ExportConfig(content = ExportContent.ORIGINAL), header,
        bodyHtml = null, plainText = "第一段 <script>alert('x')</script> & \"测试\"\n第二行\n\n第二段", translation = null
    )
    expect(plainDocStr.startsWith("<!doctype html><html><head>"))
    expect("<meta charset=\"utf-8\">" in plainDocStr)
    expect("width=400" in plainDocStr && "viewport" in plainDocStr)
    expect("Content-Security-Policy" in plainDocStr)
    expect("default-src 'none'; img-src data:; style-src 'unsafe-inline'; font-src data:" in plainDocStr)
    expect("#fff" in plainDocStr && "font-size:16px" in plainDocStr)
    expect("<script>" !in plainDocStr)
    expect("&lt;script&gt;" in plainDocStr && "&lt;/script&gt;" in plainDocStr)
    expect("&amp;" in plainDocStr && "&quot;" in plainDocStr && "&#39;" in plainDocStr)
    expect("主题 &lt;b&gt;加粗&lt;/b&gt;" in plainDocStr)
    expect("张三 &lt;boss@example.com&gt;" in plainDocStr)
    val plainParsed = Jsoup.parse(plainDocStr)
    expect(plainParsed.select(".sx-export-header").size == 1)
    expect(plainParsed.select(".sx-export-body").size == 1)
    expect(plainParsed.select(".sx-export-body p").size == 2)
    expect(plainParsed.select(".sx-export-body p br").size == 1)
    expect(plainParsed.select(".sx-export-body script").isEmpty())
    expect(plainParsed.select("html body div.sx-export-header").isNotEmpty())
    expect("!important" in plainDocStr)

    // 复杂 HTML 原样保留
    val complexHtml = """<style>.card{background:#fafafa}div{color:#111}</style><table class="card"><tr><td>Cell</td></tr></table><p>Link <a href="https://example.com/x?a=1&amp;b=2">here</a></p><img src="data:image/png;base64,AAAA">"""
    val complexOut = buildExportHtml(ExportConfig(), header, complexHtml, "fallback", null)
    expect(complexHtml in complexOut) { "Complex body HTML must be embedded verbatim" }
    expect(".card{background:#fafafa}" in complexOut && "sx-export-header" in complexOut)

    // 空主题兜底
    val blankSubject = buildExportHtml(ExportConfig(), ExportHeader("  ", "", ""), null, "hi", null)
    expect("（无主题）" in Jsoup.parse(blankSubject).select(".sx-export-subject").text())
    expect(Jsoup.parse(blankSubject).select(".sx-export-sender").text() == "")
    expect(Jsoup.parse(blankSubject).select(".sx-export-time").text() == "")

    // BILINGUAL：原文在前、译文在后、页头只出现一次
    val tr = ExportTranslationContent(
        subject = "译题", translatedBodyHtml = "<p>译文正文</p>",
        bilingualBodyHtml = "<p>原文</p><p>译文</p>"
    )
    val biCfg = ExportConfig(content = ExportContent.BILINGUAL)
    // 明确传 bilingualBodyHtml（与 buildExportTranslation 产物一致）
    val biHtml = buildExportHtml(biCfg, header, "<p>ORIGINAL_BODY</p>", null, tr)
    val biParsed = Jsoup.parse(biHtml)
    expect(biParsed.select(".sx-export-header").size == 1)
    expect(biParsed.select(".sx-export-body").size == 2)
    expect(biParsed.select(".sx-export-divider").size == 1)
    expect(biParsed.select(".sx-export-divider").text() == "译文")
    expect(biHtml.indexOf("ORIGINAL_BODY") < biHtml.indexOf("<div class=\"sx-export-divider\">译文</div>"))
    expect(biHtml.indexOf("<div class=\"sx-export-divider\">译文</div>") < biHtml.indexOf("<p>译文正文</p>"))
    expect("译题" !in biParsed.select(".sx-export-subject").text())
    expect(biParsed.select(".sx-export-subject").text() == header.subject)

    // TRANSLATED：只有译文与译文主题，无 divider、无原文
    val trCfg = ExportConfig(content = ExportContent.TRANSLATED)
    val trHtml = buildExportHtml(trCfg, header, "<p>ORIGINAL_BODY</p>", null, tr)
    val trParsed = Jsoup.parse(trHtml)
    expect(trParsed.select(".sx-export-header").size == 1)
    expect(trParsed.select(".sx-export-subject").text() == "译题")
    expect(trParsed.select(".sx-export-body").size == 1)
    expect(trParsed.select(".sx-export-divider").isEmpty())
    expect("ORIGINAL_BODY" !in trHtml)
    expect("译文正文" in trHtml)
    // 译文标题为空时回退原标题
    val trNoSubj = buildExportHtml(trCfg, header, null, "原文", tr.copy(subject = null))
    expect(Jsoup.parse(trNoSubj).select(".sx-export-subject").text() == header.subject)

    // 翻译缺失降级 ORIGINAL
    for (cfg in listOf(biCfg, trCfg)) {
        val fallback = buildExportHtml(cfg, header, "<p>ORIG</p>", null, null)
        expect(fallback == buildExportHtml(ExportConfig(), header, "<p>ORIG</p>", null, null))
        val emptyTr = buildExportHtml(cfg, header, "<p>ORIG</p>", null, ExportTranslationContent(null, null, null))
        expect(Jsoup.parse(emptyTr).select(".sx-export-divider").isEmpty())
        expect(Jsoup.parse(emptyTr).select(".sx-export-body").size == 1)
        expect("ORIG" in emptyTr)
    }

    // 5) googleBilingualHtml
    val gHtml = "<p>Hello world</p><p>Second line</p>"
    val gPlan = googleTextPlan("Hello", gHtml.let { "Hello world\n\nSecond line" }, gHtml)
    val gResult = exportGoogleResult(gPlan, googleAllExportChunks(gPlan) { src ->
        when (src) { "Hello" -> "你好"; "Hello world" -> "你好世界"; "Second line" -> "第二行"; else -> "译:$src" }
    })
    val gBi = googleBilingualHtml(gHtml, gPlan, gResult)
    val gBiDoc = Jsoup.parseBodyFragment(gBi)
    expect(gBiDoc.select("p").size == 2)
    val p0Text = gBiDoc.select("p")[0].text()
    expect("Hello world" in p0Text && "你好世界" in p0Text) { p0Text }
    expect(gBiDoc.select("p")[0].select("br").size >= 1)
    expect(gBi.indexOf("Hello world") < gBi.indexOf("你好世界"))
    expect(gBi.indexOf("Second line") < gBi.indexOf("第二行"))
    // 签名不匹配返回原 html
    expect(googleBilingualHtml(gHtml, gPlan, gResult.copy(signature = "wrong")) == gHtml)
    // 节点数不匹配返回原 html
    expect(googleBilingualHtml("<p>Hello world</p><p>Second line</p><span>x</span>", gPlan, gResult) ==
        "<p>Hello world</p><p>Second line</p><span>x</span>")
    // 源文本被改动返回原 html
    expect(googleBilingualHtml("<p>Changed world</p><p>Second line</p>", gPlan, gResult) ==
        "<p>Changed world</p><p>Second line</p>")
    // plan/result 为 null、chunks 为空时返回原 html
    expect(googleBilingualHtml(gHtml, null, gResult) == gHtml)
    expect(googleBilingualHtml(gHtml, gPlan, null) == gHtml)
    expect(googleBilingualHtml(gHtml, gPlan, gResult.copy(chunks = emptyMap())) == gHtml)
    // 纯文本 plan 无 HTML 映射返回原 html
    val gPlainPlan = googleTextPlan("Hi", "Hello plain", null)
    expect(googleBilingualHtml("<p>Hello plain</p>", gPlainPlan, exportGoogleResult(gPlainPlan, mapOf(0 to "嗨", 1 to "你好纯文本"))) == "<p>Hello plain</p>")
    // 仅译文行为互不影响
    val gOnly = googleTranslatedHtml(gHtml, gPlan, gResult)
    expect("Hello world" !in Jsoup.parseBodyFragment(gOnly).select("p")[0].text())
    expect("你好世界" in Jsoup.parseBodyFragment(gOnly).select("p")[0].text())
    // 含 URL 字面量切片的段落：原文不被截断，译文追加在块尾
    val litHtml = "<p>Visit https://example.org and say hello</p>"
    val litPlan = googleTextPlan("", "Visit https://example.org and say hello", litHtml)
    val litRes = exportGoogleResult(litPlan, googleAllExportChunks(litPlan) { src ->
        if ("Visit" in src) "请访问" else if ("say" in src) "打个招呼" else src
    })
    val litBi = googleBilingualHtml(litHtml, litPlan, litRes)
    val litDoc = Jsoup.parseBodyFragment(litBi)
    expect(litDoc.select("br").isNotEmpty())
    expect(litDoc.body().wholeText().startsWith("Visit https://example.org and say hello")) { litDoc.body().wholeText() }
    expect("请访问" in litDoc.body().wholeText() && "打个招呼" in litDoc.body().wholeText())

    // 6) aiBilingualHtml
    val aiPlain = "Hello world\nVisit site"
    val aiHtml = "<div><p>Hello world</p><p>Visit site</p></div>"
    val aiPlan = TextPlan.make(aiPlain, aiHtml)
    expect(aiPlan.rich && aiPlan.originals.isNotEmpty())
    val aiValues = aiPlan.originals.mapIndexed { i, _ -> "AI译文${i + 1}" }
    val aiBi = aiBilingualHtml(aiHtml, aiPlan, aiValues)
    val aiBiDoc = Jsoup.parseBodyFragment(aiBi)
    expect(aiBiDoc.select("p").size == 2)
    aiPlan.originals.forEachIndexed { i, orig ->
        expect(orig in aiBiDoc.select("p")[i].text())
        expect(aiValues[i] in aiBiDoc.select("p")[i].text())
    }
    expect(aiBiDoc.select("p br").size >= aiPlan.originals.size)
    expect("[$aiHtml]" !in aiBi)
    // 无变化节点不动
    val sameValues = aiPlan.originals.toList()
    expect(aiBilingualHtml(aiHtml, aiPlan, sameValues) == aiHtml)
    val partialValues = aiPlan.originals.mapIndexed { i, s -> if (i == 0) "首句译文" else s }
    val partialBi = aiBilingualHtml(aiHtml, aiPlan, partialValues)
    expect(Jsoup.parseBodyFragment(partialBi).select("p")[0].text().contains("首句译文"))
    expect(Jsoup.parseBodyFragment(partialBi).select("p")[1].select("br").isEmpty())
    // 结构不匹配返回原文
    expect(aiBilingualHtml("<div><p>Changed</p><p>Visit site</p></div>", aiPlan, aiValues) ==
        "<div><p>Changed</p><p>Visit site</p></div>")
    expect(aiBilingualHtml("<p>Hello world</p>", aiPlan, aiValues) == "<p>Hello world</p>")
    expect(aiBilingualHtml(aiHtml, aiPlan, listOf("only-one")) == aiHtml)
    expect(aiBilingualHtml(aiHtml, null, aiValues) == aiHtml)
    expect(aiBilingualHtml(aiHtml, aiPlan, null) == aiHtml)
    // AI 模型输出按文本节点转义，不能注入 HTML
    val evilAi = aiBilingualHtml(aiHtml, aiPlan, aiPlan.originals.map { "<script>x()</script>" })
    expect(Jsoup.parseBodyFragment(evilAi).select("script").isEmpty())
    expect("&lt;script&gt;" in evilAi)
    // 非 HTML 映射的 plain plan 返回原文
    val plainOnlyPlan = TextPlan.make("Hello\nWorld", null)
    expect(!plainOnlyPlan.rich)
    expect(aiBilingualHtml("<p>Hello</p><p>World</p>", plainOnlyPlan, listOf("你", "好")) == "<p>Hello</p><p>World</p>")

    // 7) buildExportTranslation
    // Google HTML 正文 + 标题翻译
    val gTitlePlan = googleTextPlan("Hello", "Hello world\n\nSecond line", gHtml, "zh-CN")
    val gTitleRes = exportGoogleResult(gTitlePlan, googleAllExportChunks(gTitlePlan) { src ->
        when (src) { "Hello" -> "你好"; "Hello world" -> "你好世界"; "Second line" -> "第二行"; else -> src }
    })
    val gBuilt = buildExportTranslation(
        ExportTranslationData.Google(gTitlePlan, gTitleRes), gHtml, "Hello world\n\nSecond line", "Hello", "zh-CN"
    )
    expect(gBuilt.subject == "你好")
    expect(gBuilt.translatedBodyHtml != null && "你好世界" in gBuilt.translatedBodyHtml!!)
    expect("Hello world" !in Jsoup.parseBodyFragment(gBuilt.translatedBodyHtml!!).body().text())
    expect(gBuilt.bilingualBodyHtml != null)
    expect("Hello world" in Jsoup.parseBodyFragment(gBuilt.bilingualBodyHtml!!).body().text())
    expect("你好世界" in Jsoup.parseBodyFragment(gBuilt.bilingualBodyHtml!!).body().text())
    // 译文与原标题相同 -> subject null
    val gSameChunks = gTitleRes.chunks.toMutableMap()
    gSameChunks[0] = "Hello"
    val gSameRes = gTitleRes.copy(chunks = gSameChunks, subject = "Hello")
    expect(buildExportTranslation(ExportTranslationData.Google(gTitlePlan, gSameRes), gHtml, "x", "Hello", "zh-CN").subject == null)
    expect(gBuilt.bilingualBodyHtml != null)
    // Google 纯文本 -> 用 plainText 生成段落
    val gPlainSrc = "Hello world\n\nSecond line"
    val gPPlan = googleTextPlan("Hello", gPlainSrc, null, "zh-CN")
    val gPRes = exportGoogleResult(gPPlan, googleAllExportChunks(gPPlan) { src ->
        when (src) { "Hello" -> "你好"; "Hello world" -> "你好世界"; "Second line" -> "第二行"; else -> src }
    })
    val gPBuilt = buildExportTranslation(
        ExportTranslationData.Google(gPPlan, gPRes), null, gPlainSrc, "Hello", "zh-CN"
    )
    expect(gPBuilt.subject == "你好")
    expect(gPBuilt.translatedBodyHtml != null && "<p>" in gPBuilt.translatedBodyHtml!! && "你好世界" in gPBuilt.translatedBodyHtml!!)
    expect(gPBuilt.bilingualBodyHtml != null)
    val gPBiText = Jsoup.parseBodyFragment(gPBuilt.bilingualBodyHtml!!).text()
    expect("Hello world" in gPBiText && "你好世界" in gPBiText)
    // Google plan 是 HTML 但 baseContent 为空 -> 仍用 plainText 输出译文段落
    val gFallbackPlain = buildExportTranslation(
        ExportTranslationData.Google(gTitlePlan, gTitleRes), null, "Hello world", "Hello", "zh-CN"
    )
    expect(gFallbackPlain.translatedBodyHtml != null)
    expect(gFallbackPlain.bilingualBodyHtml != null || gFallbackPlain.translatedBodyHtml!!.isNotEmpty())

    // AI HTML 正文
    val aiBuilt = buildExportTranslation(
        ExportTranslationData.Ai(aiPlan, aiValues), aiHtml, aiPlain, "原标题", "简体中文"
    )
    expect(aiBuilt.subject == null) // AI 不翻译标题
    expect(aiBuilt.translatedBodyHtml != null && "Hello world" !in Jsoup.parseBodyFragment(aiBuilt.translatedBodyHtml!!).text())
    expect(aiValues[0] in Jsoup.parseBodyFragment(aiBuilt.translatedBodyHtml!!).text())
    expect(aiBuilt.bilingualBodyHtml != null)
    expect("Hello world" in Jsoup.parseBodyFragment(aiBuilt.bilingualBodyHtml!!).text())
    expect(aiValues[0] in Jsoup.parseBodyFragment(aiBuilt.bilingualBodyHtml!!).text())
    // AI 纯文本
    val aiPPlan = TextPlan.make(aiPlain, null)
    val aiPBuilt = buildExportTranslation(
        ExportTranslationData.Ai(aiPPlan, aiValues), null, aiPlain, "原标题", "简体中文"
    )
    expect(aiPBuilt.translatedBodyHtml != null && aiValues[0] in aiPBuilt.translatedBodyHtml!!)
    expect(aiPBuilt.bilingualBodyHtml != null && aiPlain.substringBefore('\n') in aiPBuilt.bilingualBodyHtml!!)
    // values 数量不符安全降级
    val badAi = buildExportTranslation(ExportTranslationData.Ai(aiPlan, listOf("one")), aiHtml, aiPlain, "T", "zh-CN")
    expect(badAi.translatedBodyHtml == null && badAi.bilingualBodyHtml == null)

    // loadExportTranslation 的纯逻辑拆分部分测试
    val mem = ExportTranslationMemory(engine = "ai", aiPlan = aiPlan, aiValues = aiValues, aiComplete = true)
    expect(exportMemoryAiData(mem, aiPlain, aiHtml) != null)
    expect(exportMemoryAiData(mem.copy(aiComplete = false), aiPlain, aiHtml) == null)
    expect(exportMemoryAiData(mem.copy(aiValues = listOf("short")), aiPlain, aiHtml) == null)
    expect(exportMemoryAiData(mem, "different source text", "<p>Only one node</p>") == null)
    // 规范只要求 plan.originals 与当前 TextPlan.make(source, html).originals 数量一致
    expect(exportMemoryAiData(mem, aiPlain, null) != null)
    val memData = exportMemoryAiData(mem, aiPlain, aiHtml)!!
    val memBuilt = buildExportTranslation(memData, aiHtml, aiPlain, "T", "简体中文")
    expect(memBuilt.translatedBodyHtml != null && aiValues[0] in memBuilt.translatedBodyHtml!!)
    expect(exportGoogleData(gPlan, gResult).data != null && exportGoogleData(gPlan, gResult).reason.isEmpty())
    val incompleteG = gResult.copy(completed = 0)
    expect(!incompleteG.complete)
    expect(exportGoogleData(gPlan, incompleteG).data == null && exportGoogleData(gPlan, incompleteG).reason.isNotBlank())
    expect(exportGoogleData(gPlan, null).reason == EXPORT_NO_TRANSLATION_REASON)
    val arrJson = aiValues.joinToString(",", "[", "]") { "\"$it\"" }
    expect(decodeAiExportValues(aiPlan, arrJson) == aiValues)
    expect(decodeAiExportValues(aiPlan, "[\"only\"]") == null)
    expect(decodeAiExportValues(aiPlan, "not json") == null)
    expect(decodeAiExportValues(aiPlan, null) == null)
    expect(ExportTranslationMemory().engine == "google")
    expect(ExportTranslationAvailability(null, "r").reason == "r")

    println("ExportCheck OK: $exportAssertionCount assertions passed")
}
