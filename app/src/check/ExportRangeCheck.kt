package app.shixin.mail

import org.jsoup.Jsoup
import org.json.JSONObject

private var rangeAssertionCount = 0
private fun expectRange(cond: Boolean, msg: () -> String = { "ExportRangeCheck assertion failed" }) {
    rangeAssertionCount++
    if (!cond) {
        val line = Throwable().stackTrace.firstOrNull { it.methodName == "main" }?.lineNumber
        throw AssertionError("[line $line] ${msg()}")
    }
}

private fun layoutOf(
    height: Double = 1000.0,
    width: Double = 400.0,
    fingerprint: String = "fp-1",
    anchors: List<Double> = listOf(0.0, height),
    pairs: List<ExportPairBounds> = emptyList(),
    occupied: List<ExportOccupiedRange> = listOf(ExportOccupiedRange(10.0, height - 10.0)),
    pairInvalid: Boolean = false,
    fixedCount: Int = 0,
    unsafe: Boolean = false,
): ExportRangeLayout = ExportRangeLayout(
    height = height,
    width = width,
    fingerprint = fingerprint,
    anchors = anchors,
    pairs = pairs,
    occupied = occupied,
    pairInvalid = pairInvalid,
    fixedCount = fixedCount,
    unsafePositioning = unsafe,
    content = if (pairs.isNotEmpty()) ExportContent.BILINGUAL else ExportContent.ORIGINAL,
    cssWidth = 400.0,
)

fun main() {
    // 1) ExportConfig 位置参数兼容与默认 scope
    val legacyPositional = ExportConfig(ExportContent.TRANSLATED, ExportQuality.STANDARD, true)
    expectRange(legacyPositional.content == ExportContent.TRANSLATED)
    expectRange(legacyPositional.quality == ExportQuality.STANDARD)
    expectRange(legacyPositional.showLogo)
    expectRange(legacyPositional.scope == ExportScope.FULL && legacyPositional.selection == null)
    expectRange(ExportScope.entries.map { it.name } == listOf("FULL", "BODY", "CUSTOM"))

    // 2) 选区边界、空白、越界严格验证（无 1px 容差静默越界）
    val plain = layoutOf(height = 500.0, occupied = listOf(ExportOccupiedRange(100.0, 200.0), ExportOccupiedRange(300.0, 350.0)))
    expectRange(plain.accepts(100.0, 200.0, bilingual = false))
    expectRange(plain.selection(100.0, 200.0, bilingual = false)?.start == 100.0)
    expectRange(!plain.accepts(-0.01, 120.0, false))
    expectRange(!plain.accepts(100.0, 500.01, false))
    expectRange(plain.accepts(100.0, 500.0, false)) // 500 == height 且在界内、含 [300,350) 有效内容
    expectRange(!plain.accepts(100.0, 501.0, false))
    expectRange(!plain.accepts(100.0, 101.0, false)) { "选区过窄应拒绝" }
    expectRange(!plain.accepts(100.0, 100.0, false))
    expectRange(!plain.accepts(120.0, 120.0, false))
    expectRange(!plain.accepts(Double.NaN, 200.0, false))
    expectRange(!plain.accepts(100.0, Double.POSITIVE_INFINITY, false))
    // 纯空白区间：内容在 [100,200) 与 [300,350)，中间 (200,300) 全白必须拒绝
    expectRange(!plain.accepts(202.0, 298.0, false), { "纯空白区间必须拒绝" })
    expectRange(!plain.selection(202.0, 298.0, false).let { it != null }, { "纯空白区间 selection 返回 null" })
    // occupied 为空（空正文/纯空 DOM）必须全部拒绝
    val emptyLayout = layoutOf(occupied = emptyList(), pairs = emptyList(), anchors = listOf(0.0, 500.0))
    expectRange(!emptyLayout.accepts(0.0, 200.0, false))
    expectRange(!emptyLayout.selection(0.0, 200.0, false).let { it != null })
    // 选区若两端跨大段空白但只要包含有效内容则非空有效允许
    expectRange(plain.accepts(150.0, 320.0, false))
    // 零高度/负高度
    expectRange(!layoutOf(height = 0.0).accepts(0.0, 10.0, false))

    // 3) anchors 与 pair ID 严格校验
    val badAnchors = plain.copy(anchors = listOf(50.0, 40.0))
    expectRange(!badAnchors.accepts(100.0, 150.0, false), { "非递增 anchors 应拒绝" })
    val oobAnchors = plain.copy(anchors = listOf(0.0, 501.0))
    expectRange(!oobAnchors.accepts(100.0, 150.0, false), { "越界 anchors 应拒绝" })
    val overlappingPairs = listOf(
        ExportPairBounds(1, 10.0, 60.0),
        ExportPairBounds(2, 40.0, 90.0),
    )
    val ovLayout = layoutOf(pairs = overlappingPairs)
    expectRange(!ovLayout.accepts(0.0, 100.0, true), { "纵向重叠 pair 不可整对切" })
    val dupId = listOf(ExportPairBounds(1, 10.0, 30.0), ExportPairBounds(1, 40.0, 60.0))
    expectRange(!layoutOf(pairs = dupId).accepts(10.0, 30.0, true))
    val zeroId = listOf(ExportPairBounds(0, 10.0, 30.0))
    expectRange(!layoutOf(pairs = zeroId).accepts(10.0, 30.0, true))

    // 4) 双语必须不切对且至少一对，非法返回 null，带连续段号
    val pairs = listOf(
        ExportPairBounds(1, 100.0, 140.0),
        ExportPairBounds(2, 150.0, 200.0),
        ExportPairBounds(3, 210.0, 260.0),
        ExportPairBounds(4, 270.0, 320.0),
    )
    val bi = layoutOf(
        height = 400.0,
        pairs = pairs,
        occupied = pairs.map { ExportOccupiedRange(it.top, it.bottom) },
        anchors = listOf(0.0, 100.0, 140.0, 150.0, 200.0, 400.0),
    )
    expectRange(!bi.accepts(50.0, 90.0, true), { "双语不能选页头空白/无对区域" })
    expectRange(!bi.accepts(105.0, 138.0, true), { "双语不能切进 pair 内部" })
    expectRange(bi.accepts(95.0, 200.0, true), { "起点在 pair 上方空白处（未切入 pair）合法" })
    expectRange(!bi.accepts(105.0, 200.0, true), { "起点切进 pair1 内部必须拒绝" })
    expectRange(bi.accepts(100.0, 200.0, true))
    val biSel = bi.selection(100.0, 200.0, bilingual = true)
    expectRange(biSel != null && biSel.firstPair == 1 && biSel.lastPair == 2)
    expectRange(biSel!!.start == 100.0 && biSel.end == 200.0 && biSel.fingerprint == "fp-1")
    expectRange(bi.selection(100.0, 195.0, bilingual = true) == null)
    expectRange(bi.accepts(100.0, 140.0, false)) // 非双语普通模式不限制切对
    // 容差只用于二次测量漂移，不用于切进 pair：0.2px 切入 pair 内部也拒绝
    expectRange(!bi.accepts(100.2, 200.0, true))
    val unpairedBi = bi.copy(pairInvalid = true)
    expectRange(!unpairedBi.accepts(100.0, 200.0, true))
    val fixedLayout = layoutOf(pairs = pairs, occupied = pairs.map { ExportOccupiedRange(it.top, it.bottom) }, fixedCount = 1)
    expectRange(!fixedLayout.accepts(100.0, 200.0, true) && !fixedLayout.accepts(100.0, 200.0, false))

    // 5) 接缝与分片 CSS 区间精确相邻、无 floor/ceil 向外扩张
    val std = ExportConfig(quality = ExportQuality.STANDARD)
    val hd = ExportConfig(quality = ExportQuality.HD)
    val scaleStd = ExportMetrics.contentWidthPx(800).toDouble() / 400.0
    val customSpanCss = 25_321.37
    val spanPx = (customSpanCss * scaleStd).toInt()
    val multiPlan = planExport(spanPx, std)!!
    expectRange(isSlicePlanSeamless(multiPlan, std))
    var cursorCss = 0.0
    var cursorPx = 0
    for (sl in multiPlan.slices) {
        expectRange(sl.contentYPx == cursorPx)
        val sCss = exportSliceCssSpan(sl, scaleStd)
        expectRange(kotlin.math.abs(sCss.startCss - cursorCss) < 1e-9)
        cursorCss = sCss.endCss
        cursorPx += sl.contentHeightPx
        val maxImg = ExportMetrics.maxImageHeightPx(800)
        expectRange(sl.imageHeightPx <= maxImg)
        expectRange(sl.imageHeightPx * 800L <= ExportMetrics.MAX_BITMAP_PIXELS)
    }
    expectRange(cursorPx == spanPx)
    expectRange(kotlin.math.abs(cursorCss - spanPx / scaleStd) < 1e-9)
    // 上限 12 片：单片 8MP / 万高约束
    val maxRangeCssStd = maxExportRangeCssHeight(std)
    expectRange(maxRangeCssStd > 0.0)
    val maxPxStd = (maxRangeCssStd * scaleStd).toInt() - 10
    val twelve = planExport(maxPxStd, std)
    expectRange(twelve != null && twelve.slices.size <= 12)
    val tooLong = planExport(maxPxStd * 3, std)
    expectRange(tooLong == null)
    val hdLong = planExport(Int.MAX_VALUE, hd)
    expectRange(hdLong == null)

    // 6) 只正文 BODY 与 FULL 差异、双语不回退原文
    val header = ExportHeader("测试主题", "Alice", "12:00")
    val bodyHtml = "<p>正文第一句</p><p>第二句</p>"
    val fullHtml = buildExportHtml(ExportConfig(scope = ExportScope.FULL), header, bodyHtml, null, null)
    val bodyOnlyHtml = buildExportHtml(ExportConfig(scope = ExportScope.BODY), header, bodyHtml, null, null)
    expectRange(Jsoup.parse(fullHtml).select(".sx-export-header").size == 1)
    expectRange(Jsoup.parse(bodyOnlyHtml).select(".sx-export-header").isEmpty())
    expectRange("测试主题" !in bodyOnlyHtml)
    expectRange("Alice" !in bodyOnlyHtml)
    expectRange("正文第一句" in bodyOnlyHtml && "第二句" in bodyOnlyHtml)
    expectRange("sx-export-no-header" in bodyOnlyHtml)
    // BODY 下 custom config 不影响 buildExportHtml 显式 scope
    val customAsFull = buildExportHtml(ExportConfig(scope = ExportScope.CUSTOM), header, bodyHtml, null, null)
    expectRange("测试主题" in customAsFull)

    // BILINGUAL 真用 bilingualBodyHtml，不使用旧拼接，缺失/不可靠绝不回退原文
    val pairedBiBody = "<div data-sx-pair=\"1\"><p>Hi</p><p>你好</p></div><div data-sx-pair=\"2\"><p>Bye</p><p>再见</p></div>"
    val trOk = ExportTranslationContent(subject = "题", translatedBodyHtml = "<p>译文</p>", bilingualBodyHtml = pairedBiBody)
    val biDoc = buildExportHtml(ExportConfig(content = ExportContent.BILINGUAL), header, bodyHtml, null, trOk)
    expectRange("data-sx-pair=\"1\"" in biDoc && "你好" in biDoc)
    expectRange(Jsoup.parse(biDoc).select(".sx-export-divider").isEmpty(), { "不应再用旧版分隔条拼接双语" })
    expectRange(Jsoup.parse(biDoc).select(".sx-export-body").size == 1)
    // 原文完整保留在 bilingualBodyHtml 内部而不是额外再贴一遍原文
    expectRange(biDoc.split("Hi").size - 1 == 1)

    for (badBi in listOf(
        null,
        "",
        "   ",
        "<p>原文</p><p>译文</p>", // 无 data-sx-pair，属于旧版不可靠回退结构，拒绝
        "<div data-sx-pair=\"0\">x</div>",
        "<div data-sx-pair=\"-2\">x</div>",
        "<div data-sx-pair=\"abc\">x</div>",
        "<div data-sx-pair=\"2\">x</div><div data-sx-pair=\"1\">y</div>",
        "<div data-sx-pair=\"1\">x<div data-sx-pair=\"2\">y</div></div>",
        "<div data-sx-pair=\"1\">x</div><div data-sx-pair=\"1\">y</div>",
    )) {
        val trBad = ExportTranslationContent(subject = "题", translatedBodyHtml = "<p>译文</p>", bilingualBodyHtml = badBi)
        val built = buildExportHtmlWithWarning(ExportConfig(content = ExportContent.BILINGUAL), header, bodyHtml, null, trBad)
        expectRange(built.warning != null, { "不可靠双语必须产生 warning: $badBi" })
        expectRange(">Hi<" !in built.html && "正文第一句" !in built.html, { "双语失败绝不回退原文: $badBi" })
        expectRange("Hello" !in built.html)
        // TRANSLATED 缺失也不回退原文
        val trMissing = ExportTranslationContent(subject = null, translatedBodyHtml = null, bilingualBodyHtml = pairedBiBody)
        val trBuilt = buildExportHtmlWithWarning(ExportConfig(content = ExportContent.TRANSLATED), header, bodyHtml, null, trMissing)
        expectRange(trBuilt.warning != null)
        expectRange("正文第一句" !in trBuilt.html && "TRANSLATED" !in trBuilt.html)
    }

    // 7) 独立自定义窗口文档重建：结构/CSS/图片保留、仅加 top 偏移、不包裹正文、不滚动
    val complexBody = "<style>.foo{color:red}</style><div class='foo'><p>段一</p><table><tr><td>A</td></tr></table>" +
        "<img src='data:image/png;base64,AAAA'></div>"
    val frozenFullHtml = buildExportHtml(ExportConfig(scope = ExportScope.FULL), header, complexBody, null, null)
    val frozenFp = exportComputeDocumentFingerprint(frozenFullHtml, ExportContent.ORIGINAL, "zh-CN")
    val frozenDoc = ExportRangeDocument(
        html = exportStampHtml(frozenFullHtml, frozenFp, ExportContent.ORIGINAL, "zh-CN"),
        content = ExportContent.ORIGINAL,
        scope = ExportScope.FULL,
        language = "zh-CN",
        fingerprint = frozenFp,
    )
    val layoutForSig = layoutOf(
        height = 2000.0,
        fingerprint = frozenFp,
        occupied = listOf(ExportOccupiedRange(30.0, 60.0), ExportOccupiedRange(500.0, 560.0), ExportOccupiedRange(600.0, 680.0)),
    )
    val selCustom = layoutForSig.selection(490.0, 700.0, bilingual = false)!!
    val customDoc = buildCustomRangeDocument(frozenDoc, selCustom, ExportConfig(), "zh-CN")
    val customParsed = Jsoup.parse(customDoc.html)
    expectRange(customParsed.select(".sx-export-header").size == 1, { "独立文档保留原 DOM 结构（由窗口裁掉页头）" })
    expectRange(customParsed.select("table td").text() == "A")
    expectRange(customParsed.select("img[src^=data:image/png]").size == 1)
    expectRange("data-sx-pair" !in customDoc.html)
    expectRange("-490" in customDoc.html || "-490.0" !in customDoc.html)
    expectRange("top:-490px!important" in customDoc.html)
    expectRange("window.scrollTo" !in customDoc.html && "window.scroll(" !in customDoc.html)
    expectRange("transform:scale" !in customDoc.html)
    expectRange(customDoc.scope == ExportScope.CUSTOM && customDoc.expectedHeight == 210.0)
    expectRange(customDoc.fingerprint == frozenFp)

    // 双语预览文档 stamp 属性（P0 回归断言）：prepareRange 契约产物必须有 data-sx-content="bilingual" 与 data-sx-fp
    val biFullRaw = buildExportHtml(ExportConfig(content = ExportContent.BILINGUAL), header, bodyHtml, null, trOk)
    val biFullFp = exportComputeDocumentFingerprint(biFullRaw, ExportContent.BILINGUAL, "zh-CN")
    val biStampedHtml = exportStampHtml(biFullRaw, biFullFp, ExportContent.BILINGUAL, "zh-CN")
    val biPreviewDoc = ExportRangeDocument(
        html = biStampedHtml,
        content = ExportContent.BILINGUAL,
        scope = ExportScope.FULL,
        language = "zh-CN",
        fingerprint = biFullFp,
    )
    expectRange("data-sx-content=\"bilingual\"" in biPreviewDoc.html, { "双语预览文档必须含 data-sx-content=bilingual" })
    expectRange("data-sx-fp=\"$biFullFp\"" in biPreviewDoc.html)
    expectRange("data-sx-lang=\"zh-CN\"" in biPreviewDoc.html)
    val biPairsForCheck = listOf(ExportPairBounds(1, 10.0, 30.0))
    val biSelValid = layoutOf(height = 200.0, fingerprint = biFullFp, pairs = biPairsForCheck, occupied = listOf(ExportOccupiedRange(10.0, 30.0))).selection(10.0, 30.0, true)!!
    val biCustomBuilt2 = buildCustomRangeDocument(biPreviewDoc, biSelValid, ExportConfig(content = ExportContent.BILINGUAL), "zh-CN")
    expectRange("data-sx-content=\"bilingual\"" in biCustomBuilt2.html, { "独立双语自定义文档同样必须保留 data-sx-content=bilingual" })
    expectRange("data-sx-fp=\"$biFullFp\"" in biCustomBuilt2.html)
    expectRange("data-sx-pair=\"1\"" in biCustomBuilt2.html)
    // 重复调用 stamp 幂等（不重复叠加属性）
    val biStampedTwice = exportStampHtml(biStampedHtml, biFullFp, ExportContent.BILINGUAL, "zh-CN")
    expectRange(biStampedTwice == biStampedHtml, { "exportStampHtml 必须幂等" })

    // 指纹不匹配、语言不匹配、模式不匹配阻断
    val biBadSelTop = ExportSelection(start = 10.0, end = 30.0, fingerprint = biFullFp, firstPair = 1, lastPair = 1)
    fun expectThrows(block: () -> Unit): Boolean = try {
        block(); false
    } catch (e: ExportRenderException) {
        true
    }
    expectRange(expectThrows {
        buildCustomRangeDocument(frozenDoc, selCustom.copy(fingerprint = "stale"), ExportConfig(), "zh-CN")
    })
    expectRange(expectThrows {
        buildCustomRangeDocument(frozenDoc, selCustom.copy(language = "ja"), ExportConfig(), "zh-CN")
    })
    expectRange(expectThrows {
        buildCustomRangeDocument(frozenDoc, selCustom, ExportConfig(content = ExportContent.TRANSLATED), "zh-CN")
    })
    expectRange(expectThrows {
        buildCustomRangeDocument(frozenDoc, selCustom.copy(start = -1.0), ExportConfig(), "zh-CN")
    })
    expectRange(expectThrows {
        buildCustomRangeDocument(biPreviewDoc, biBadSelTop, ExportConfig(content = ExportContent.BILINGUAL), "zh-CN")
    })

    // 8) 二次测量一致性：漂移、模式/语言变化、裁切 pair、排版变化全部拒绝；负坐标不当损坏
    val basePairs = listOf(ExportPairBounds(1, 500.0, 560.0), ExportPairBounds(2, 565.0, 630.0), ExportPairBounds(3, 640.0, 700.0))
    val occ = listOf(ExportOccupiedRange(500.0, 555.0), ExportOccupiedRange(566.0, 628.0), ExportOccupiedRange(642.0, 698.0))
    val refBiLayout = layoutOf(height = 1000.0, fingerprint = frozenFp, pairs = basePairs, occupied = occ).copy(
        content = ExportContent.BILINGUAL,
        language = "zh-CN",
    )
    val refSel = refBiLayout.selection(500.0, 630.0, bilingual = true)!!
    expectRange(refSel.firstPair == 1 && refSel.lastPair == 2)
    val shiftedOcc = occ.map { ExportOccupiedRange(it.top - 500.0, it.bottom - 500.0) }
    val goodCustomLayout = refBiLayout.copy(
        height = 130.0,
        bodyTop = refBiLayout.bodyTop - 500.0, // 负 bodyTop 正常，不当损坏
        occupied = shiftedOcc,
        pairs = listOf(ExportPairBounds(1, 0.0, 60.0), ExportPairBounds(2, 65.0, 130.0), ExportPairBounds(3, 140.0, 200.0)),
        windowTop = 500.0,
        windowHeight = 130.0,
        cssWidth = 400.0,
    )
    verifyCustomRangeLayout(goodCustomLayout, refSel, ExportConfig(content = ExportContent.BILINGUAL), "zh-CN")
    rangeAssertionCount++ // 上面未抛异常即通过

    // 同指纹但行盒位置改变（漂移 10 CSS px，超出 1.5 容差）-> 逐项容差比对阻断
    val shiftedTextOcc = listOf(ExportOccupiedRange(13.0, 65.0), ExportOccupiedRange(76.0, 138.0))
    expectRange(expectThrows {
        verifyCustomRangeLayout(
            goodCustomLayout.copy(occupied = shiftedTextOcc),
            refSel.copy(expectedBodyTop = null),
            ExportConfig(content = ExportContent.BILINGUAL),
            "zh-CN",
        )
    })
    // Blink 1/64px 量化微差（0.015625 CSS px）不应误杀
    val tinyGridOcc = goodCustomLayout.occupied.mapIndexed { i, o ->
        if (i == 0) ExportOccupiedRange(o.top + 1.0 / 64.0, o.bottom + 1.0 / 64.0) else o
    }
    verifyCustomRangeLayout(goodCustomLayout.copy(occupied = tinyGridOcc), refSel, ExportConfig(content = ExportContent.BILINGUAL), "zh-CN")
    rangeAssertionCount++

    // 1/64 CSS px 向内取整不越界
    expectRange(quantizeCssYInward(100.001, isEnd = false) >= 100.001)
    expectRange(quantizeCssYInward(100.999, isEnd = true) <= 100.999)
    expectRange(occupiedListsMatch(listOf(ExportOccupiedRange(10.0, 20.0)), listOf(ExportOccupiedRange(10.5, 20.5)), 1.0))
    expectRange(!occupiedListsMatch(listOf(ExportOccupiedRange(10.0, 20.0)), listOf(ExportOccupiedRange(13.0, 23.0)), 1.0))

    // 行间隙吸附分片：跨片接缝连续且落在行间隙，不切文字行内部
    val occLines = (0 until 600).map { i -> ExportOccupiedRange(i * 25.0 + 2.0, i * 25.0 + 24.0) }
    val snapped = planSnappedSlices(25_000, std, occLines, 2.0)!!
    expectRange(isSlicePlanSeamless(snapped, std))
    expectRange(snapped.slices.size >= 3)
    for (i in 0 until snapped.slices.size - 1) {
        val cutY = snapped.slices[i].contentYPx + snapped.slices[i].contentHeightPx
        val inOccupied = occLines.any { val b = it.bottom * 2.0; val t = it.top * 2.0; cutY > t && cutY < b }
        expectRange(!inOccupied, { "接缝不应切在文字占用区间内部: $cutY" })
    }
    // 漂移超过容差（pair 高度改变 5px）阻断
    expectRange(expectThrows {
        verifyCustomRangeLayout(
            goodCustomLayout.copy(pairs = listOf(ExportPairBounds(1, 0.0, 60.0), ExportPairBounds(2, 65.0, 135.0))),
            refSel,
            ExportConfig(content = ExportContent.BILINGUAL),
            "zh-CN",
        )
    })
    // 指纹/语言/模式不一致阻断
    expectRange(expectThrows {
        verifyCustomRangeLayout(goodCustomLayout.copy(fingerprint = "other"), refSel, ExportConfig(content = ExportContent.BILINGUAL), "zh-CN")
    })
    expectRange(expectThrows {
        verifyCustomRangeLayout(goodCustomLayout.copy(language = "ja"), refSel, ExportConfig(content = ExportContent.BILINGUAL), "zh-CN")
    })
    expectRange(expectThrows {
        verifyCustomRangeLayout(goodCustomLayout.copy(content = ExportContent.ORIGINAL), refSel, ExportConfig(content = ExportContent.BILINGUAL), "zh-CN")
    })
    // 输出 CSS 宽度变窄（与预览排版宽不符）阻断
    expectRange(expectThrows {
        verifyCustomRangeLayout(goodCustomLayout.copy(cssWidth = 360.0), refSel, ExportConfig(content = ExportContent.BILINGUAL), "zh-CN")
    })

    // 9) 运行唯一文件名与触摸 CSS 坐标映射
    val n1 = exportFileNames(exportRunStamp(1700000000000L, 11L), 2)
    val n2 = exportFileNames(exportRunStamp(1700000000000L, 12L), 2)
    expectRange(n1 != n2 && n1[0].startsWith("shixin-mail-") && n1[1].endsWith("-2.png"))
    // 触摸换算：宽 1080px 屏幕显示 400 CSS px 预览，放大 2.7 倍
    val localY = 270f
    val cssY = exportCssYForTouch(localY, 1080, 400.0, 100f)
    expectRange(kotlin.math.abs(cssY - (270.0 + 100.0) / 2.7) < 1e-9)
    val roundTrip = exportCssToLocalYPx(cssY, 1080, 400.0, 100f)
    expectRange(kotlin.math.abs(roundTrip - localY) < 1e-3f)

    // 10) 测量 JSON 解析与 WebView 字符串解码（纯 JVM）
    val decoded = decodeJavascriptResult("\"{\\\"a\\\":1,\\\"b\\\":\\\"x\\\\n中文\\\"}\"")
    expectRange(decoded == "{\"a\":1,\"b\":\"x\\n中文\"}")
    expectRange(JSONObject(decoded!!).getString("b") == "x\n中文")
    expectRange(decodeJavascriptResult("null") == null)
    val jsonSample = """{"height":1234.5,"cssWidth":400,"fingerprint":"fp-1","content":"bilingual","lang":"zh-CN","anchors":[0,50,100],"pairs":[{"id":1,"top":10,"bottom":60}],"occupied":[{"top":10,"bottom":60}],"missingImages":2,"pendingImages":0,"fixedCount":0,"absoluteCount":0,"pairInvalid":false,"unsafePositioning":false}"""
    val parsed = parseExportLayoutJson(jsonSample, 800.0, ExportRangeDocument(html = "", content = ExportContent.BILINGUAL, fingerprint = "fp-1", language = "zh-CN"))
    expectRange(parsed.height == 1234.5 && parsed.cssWidth == 400.0 && parsed.width == 400.0)
    expectRange(parsed.pairs == listOf(ExportPairBounds(1, 10.0, 60.0)))
    expectRange(parsed.missingImages == 2 && parsed.content == ExportContent.BILINGUAL)
    expectRange(kotlin.math.abs(parsed.scale - 2.0) < 1e-9)
    // DOM 指纹与冻结指纹冲突 -> 阻断
    expectRange(expectThrows {
        parseExportLayoutJson(jsonSample.replace("fp-1", "other-fp"), 800.0, ExportRangeDocument(html = "", fingerprint = "fp-1"))
    })

    // 11) 复审专项：CUSTOM floor 不向外多导、FULL/BODY ceil 不漏最后一行
    // span=100.1 CSS * scale=1.96 -> 196.196 px：floor=196 不超出 196.196；round 会得 196，用 100.7 -> 197.372 round=197 多导，floor=197
    expectRange(exportCustomHeightPx(100.7, 1.96) == 197)
    val customExactSpanPx = exportCustomHeightPx(100.7, 1.96) / 1.96
    expectRange(customExactSpanPx <= 100.7 + 1e-9, { "CUSTOM 物理高度反算 CSS 不得超出选区终点" })
    // FULL/BODY：100.02 * 1.96 = 196.0392 -> ceil=197 >= 196.0392 防最后一行被截
    expectRange(exportFullHeightPx(100.02, 1.96) == 197)
    val fullExactSpanPx = exportFullHeightPx(100.02, 1.96) / 1.96
    expectRange(fullExactSpanPx >= 100.02 - 1e-9, { "FULL/BODY 物理高度必须覆盖完整 CSS 高度" })
    expectRange(exportCustomHeightPx(Double.NaN, 1.96) == 1)
    expectRange(exportFullHeightPx(100.0, Double.NaN) == 1)
    expectRange(exportCustomHeightPx(Double.POSITIVE_INFINITY, 1.96) <= Int.MAX_VALUE)
    expectRange(exportFullHeightPx(1e30, 10.0) == Int.MAX_VALUE)

    // 12) nearestGapCut 必须先 clamp ideal 到 [min,max]，绝不越出边界导致 fallback
    val gapFn: (Int) -> Boolean = { y -> y % 10 == 0 }
    expectRange(nearestGapCutPx(99_999, 100, 500, gapFn) in 100..500)
    expectRange(nearestGapCutPx(-500, 100, 500, gapFn) in 100..500)
    // ideal 超 max 时，正确 clamp 到 500 找到 500；旧实现从 99999 搜索区间外导致返回 maxAllowed 后整套 fallback
    expectRange(nearestGapCutPx(99_999, 100, 490, gapFn) == 490)
    expectRange(nearestGapCutPx(50, 100, 500) { false } == 100)
    expectRange(nearestGapCutPx(999, 100, 500) { false } == 500)
    expectRange(nearestGapCutPx(200, 300, 200) { true } == 300)
    // 构造极端占用块让理想切点落在块内且无邻近空隙：分片仍保持 base 片数或无缝容量约束，不因 maxCut 越界整体退化
    val tightOcc = listOf(ExportOccupiedRange(0.0, 10_000.0))
    val tightPlan = planSnappedSlices(20_000, std, tightOcc, 2.0)!!
    expectRange(isSlicePlanSeamless(tightPlan, std) && tightPlan.totalContentHeightPx == 20_000)
    val tight2 = planSnappedSlices(99_000, std, tightOcc, 2.0)!!
    expectRange(isSlicePlanSeamless(tight2, std) && tight2.slices.size <= 12)

    // 13) scrollX 非零阻断、visualViewport/横向溢出/pendingImages 对 CUSTOM 阻断而对 FULL/BODY 仅警告字段
    val jsonScroll = jsonSample.replace("\"height\":1234.5,", "\"height\":1234.5,\"scrollX\":12,")
    expectRange(expectThrows { parseExportLayoutJson(jsonScroll, 800.0, ExportRangeDocument(html = "")) })
    val jsonVisual = jsonSample
        .replace("\"pendingImages\":0", "\"pendingImages\":3")
        .replace("\"cssWidth\":400", "\"cssWidth\":400,\"layoutWidthCss\":400,\"innerWidthCss\":400,\"visualViewportWidth\":320,\"viewportMismatch\":true,\"horizontalOverflow\":true,\"contentOverflowX\":true,\"maxRightCss\":520")
    val parsedVisual = parseExportLayoutJson(jsonVisual, 800.0, ExportRangeDocument(html = "", fingerprint = "fp-1"))
    expectRange(parsedVisual.cssWidth == 400.0 && parsedVisual.visualViewportWidth == 320.0)
    expectRange(parsedVisual.viewportMismatch && parsedVisual.horizontalOverflow && parsedVisual.contentOverflowX)
    expectRange(parsedVisual.maxRightCss == 520.0 && parsedVisual.pendingImages == 3)
    // 同一 layout：CUSTOM verify 必须抛 ExportRenderException；FULL/BODY 的 accepts 普通选区不被 pendingImages/viewportMismatch 误伤
    val baseOccV = listOf(ExportOccupiedRange(10.0, 100.0))
    val cleanV = layoutOf(height = 200.0, occupied = baseOccV)
    val dirtyV = cleanV.copy(pendingImages = 2, horizontalOverflow = true, viewportMismatch = true)
    val vSel = cleanV.selection(10.0, 100.0, false)!!
    expectRange(dirtyV.accepts(10.0, 100.0, false), { "FULL/BODY 选区校验不因图片 pending/视口警告被误杀" })
    expectRange(expectThrows {
        verifyCustomRangeLayout(dirtyV.copy(fingerprint = vSel.fingerprint), vSel, ExportConfig(), "")
    })
    // 单独 pendingImages 阻断 CUSTOM
    expectRange(expectThrows {
        verifyCustomRangeLayout(cleanV.copy(pendingImages = 1), vSel, ExportConfig(), "")
    })

    println("ExportRangeCheck OK: $rangeAssertionCount assertions passed")
}
