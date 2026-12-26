package app.shixin.mail

import org.jsoup.Jsoup

private var exportAssertionCount = 0
private fun expect(cond: Boolean, lazyMessage: () -> Any = { "ExportCheck assertion failed" }) {
    exportAssertionCount++
    if (!cond) {
        val line = Throwable().stackTrace.firstOrNull {
            it.className == "app.shixin.mail.ExportCheckKt" && !it.methodName.startsWith("expect")
        }?.lineNumber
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

private fun exportExpectThrowsRender(label: String, block: () -> Unit) {
    exportAssertionCount++
    try {
        block()
    } catch (e: ExportRenderException) {
        return
    } catch (t: Throwable) {
        throw AssertionError("$label: expected ExportRenderException, got ${t.javaClass.simpleName}: ${t.message}", t)
    }
    throw AssertionError("$label: expected ExportRenderException, but nothing was thrown")
}

private data class MatrixPairSpec(val id: Int, val top: Double, val bottom: Double)

/** 构造与冻结预览文档一致的合成测量 layout（仅坐标模型，不代表 WebView 渲染验收）。 */
private fun matrixLayout(
    fingerprint: String,
    content: ExportContent,
    language: String,
    height: Double,
    pairSpecs: List<MatrixPairSpec>,
    occupied: List<ExportOccupiedRange>,
    cssWidth: Double = 400.0,
    windowTop: Double? = null,
    windowHeight: Double? = null,
): ExportRangeLayout = ExportRangeLayout(
    height = height,
    width = cssWidth,
    fingerprint = fingerprint,
    anchors = buildList {
        add(0.0)
        for (p in pairSpecs.sortedBy { it.top }) {
            add(p.top)
            add(p.bottom)
        }
        add(height)
    }.distinct().sorted(),
    pairs = pairSpecs.map { ExportPairBounds(it.id, it.top, it.bottom) },
    occupied = occupied,
    bodyTop = 60.0,
    bodyBottom = height - 20.0,
    cssWidth = cssWidth,
    scale = cssWidth / ExportMetrics.CSS_WIDTH.toDouble(),
    content = content,
    language = language,
    windowTop = windowTop,
    windowHeight = windowHeight,
)

private fun trRealOrGoogle(content: ExportContent, googleTr: ExportTranslationContent): ExportTranslationContent? =
    if (content == ExportContent.ORIGINAL) null else googleTr

private fun scaleStdFor(cfg: ExportConfig): Double =
    ExportMetrics.contentWidthPx(ExportMetrics.outputWidth(cfg)).toDouble() / ExportMetrics.CSS_WIDTH.toDouble()

private fun exportModeMatrixAndCounterexampleChecks() {
    val subjectToken = "QuarterlyReportHeaderTokenQ7"
    val senderToken = "SenderNameTokenS7 <sender7@token.example>"
    val timeToken = "TimeTokenT7"
    val header = ExportHeader(subjectToken, senderToken, timeToken)
    val plainText = "AlphaOriginalBodyLineM1\n\nBetaOriginalBodyLineM2\n\nGammaOriginalBodyLineM3"
    val bodyHtml = "<p>AlphaOriginalBodyLineM1</p><p>BetaOriginalBodyLineM2</p><p>GammaOriginalBodyLineM3</p>"
    val lang = "zh-CN"

    // 用真实生产翻译函数生成译文与逐段双语（Google HTML 路径 + AI HTML 路径 + Google 纯文本路径）
    val gPlan = googleTextPlan(subjectToken, plainText, bodyHtml, lang)
    val gRes = exportGoogleResult(gPlan, googleAllExportChunks(gPlan) { src ->
        when {
            subjectToken in src -> "QuarterlyReportTranslatedSubjectZH"
            "AlphaOriginalBodyLineM1" in src -> "AlphaTranslatedLineZ1"
            "BetaOriginalBodyLineM2" in src -> "BetaTranslatedLineZ2"
            "GammaOriginalBodyLineM3" in src -> "GammaTranslatedLineZ3"
            else -> "ZH_$src"
        }
    })
    val googleTr = buildExportTranslation(
        ExportTranslationData.Google(gPlan, gRes), bodyHtml, plainText, subjectToken, lang
    )
    expect(googleTr.subject == "QuarterlyReportTranslatedSubjectZH")
    expect(googleTr.translatedBodyHtml != null && isReliableBilingualHtml(googleTr.bilingualBodyHtml))

    val aiBodyHtml = "<div><p>AlphaOriginalBodyLineM1</p><p>BetaOriginalBodyLineM2</p><p>GammaOriginalBodyLineM3</p></div>"
    val aiPlan = TextPlan.make(plainText, aiBodyHtml)
    val aiVals = listOf("AlphaTranslatedLineZ1", "BetaTranslatedLineZ2", "GammaTranslatedLineZ3")
    val aiTr = buildExportTranslation(
        ExportTranslationData.Ai(aiPlan, aiVals), aiBodyHtml, plainText, subjectToken, "简体中文"
    )
    expect(aiTr.translatedBodyHtml != null && isReliableBilingualHtml(aiTr.bilingualBodyHtml))

    val gPlainPlan = googleTextPlan(subjectToken, plainText, null, lang)
    val gPlainRes = exportGoogleResult(gPlainPlan, googleAllExportChunks(gPlainPlan) { src ->
        when {
            "AlphaOriginalBodyLineM1" in src -> "AlphaTranslatedLineZ1"
            "BetaOriginalBodyLineM2" in src -> "BetaTranslatedLineZ2"
            "GammaOriginalBodyLineM3" in src -> "GammaTranslatedLineZ3"
            else -> src
        }
    })
    val googlePlainTr = buildExportTranslation(
        ExportTranslationData.Google(gPlainPlan, gPlainRes), null, plainText, subjectToken, lang
    )
    expect(googlePlainTr.bilingualBodyHtml != null && isReliableBilingualHtml(googlePlainTr.bilingualBodyHtml))

    // 18 组合矩阵：两种真实翻译产物（Google rich、AI rich、Google plain）都各跑一遍全部 18 组合
    val trCases = listOf(
        Triple("google-rich", bodyHtml, googleTr),
        Triple("ai-rich", aiBodyHtml, aiTr),
        Triple("google-plain", bodyHtml, googlePlainTr),
    )
    var comboCount = 0
    for ((engineLabel, srcHtml, tr) in trCases) {
        for (content in listOf(ExportContent.ORIGINAL, ExportContent.TRANSLATED, ExportContent.BILINGUAL)) {
            for (scope in listOf(ExportScope.FULL, ExportScope.BODY, ExportScope.CUSTOM)) {
                for (quality in listOf(ExportQuality.STANDARD, ExportQuality.HD)) {
                    comboCount++
                    val label = "$engineLabel $content/$scope/$quality"
                    val cfg = ExportConfig(content = content, quality = quality, scope = scope)
                    val outWidth = if (quality == ExportQuality.STANDARD) 800 else 1200
                    val scale = ExportMetrics.contentWidthPx(outWidth).toDouble() / ExportMetrics.CSS_WIDTH.toDouble()

                    // 先按生产 prepareRange 契约冻结 FULL 含头文档并 stamp
                    val fullCfg = cfg.copy(scope = ExportScope.FULL, selection = null)
                    val fullBuilt = buildExportHtmlWithWarning(fullCfg, header, srcHtml, plainText, tr)
                    expect(fullBuilt.warning == null) { "$label full warning=${fullBuilt.warning}" }
                    expect(fullBuilt.content == content)
                    val fullFp = exportComputeDocumentFingerprint(fullBuilt.html, content, lang)
                    val stampedFullHtml = exportStampHtml(fullBuilt.html, fullFp, content, lang)
                    expect(stampedFullHtml.contains("data-sx-content=\"${exportContentModeToken(content)}\""))
                    expect(stampedFullHtml.contains("data-sx-lang=\"$lang\""))
                    expect(stampedFullHtml.contains("data-sx-fp=\"$fullFp\""))
                    expect(exportStampHtml(stampedFullHtml, fullFp, content, lang) == stampedFullHtml)

                    val fullDoc = Jsoup.parse(fullBuilt.html)
                    expect(fullDoc.select(".sx-export-divider").isEmpty()) { "$label 不得含旧拼接 divider" }
                    expect(fullDoc.select(".sx-export-notice").isEmpty()) { "$label 可用译文不得出现 notice" }
                    val fullBody = fullDoc.select(".sx-export-body")
                    expect(fullBody.size == 1)
                    when (content) {
                        ExportContent.ORIGINAL -> {
                            expect(fullBuilt.html.contains("<p>AlphaOriginalBodyLineM1</p><p>BetaOriginalBodyLineM2</p><p>GammaOriginalBodyLineM3</p>"))
                            expect("AlphaOriginalBodyLineM1" in fullBody.text() && "BetaOriginalBodyLineM2" in fullBody.text())
                            expect("TranslatedLineZ" !in fullBody.text() && fullDoc.select("[data-sx-pair]").isEmpty())
                            expect(fullDoc.select(".sx-export-subject").text() == subjectToken)
                        }
                        ExportContent.TRANSLATED -> {
                            expect("AlphaTranslatedLineZ1" in fullBody.text() && "BetaTranslatedLineZ2" in fullBody.text() && "GammaTranslatedLineZ3" in fullBody.text())
                            expect("OriginalBodyLineM" !in fullBody.text() && fullDoc.select("[data-sx-pair]").isEmpty())
                            expect(fullDoc.select(".sx-export-subject").text() == (tr.subject ?: subjectToken))
                        }
                        ExportContent.BILINGUAL -> {
                            expect(fullDoc.select(".sx-export-bilingual").size == 1)
                            val pairEls = fullDoc.select("[data-sx-pair]")
                            expect(pairEls.size == 3) { "$label pair count=${pairEls.size}" }
                            for (idx in 1..3) {
                                val el = pairEls[idx - 1]
                                expect(el.attr("data-sx-pair") == idx.toString())
                                expect(el.parents().none { it.hasAttr("data-sx-pair") })
                                expect(el.select("[data-sx-pair]").all { it === el }) { "pair 不得嵌套子 pair" }
                                val trNode = el.select("[data-sx-bi=t]")
                                expect(trNode.size == 1)
                                expect("TranslatedLineZ$idx" in trNode.text())
                                val origClone = el.clone()
                                origClone.select("[data-sx-bi=t]").remove()
                                val origToken = listOf("AlphaOriginalBodyLineM1", "BetaOriginalBodyLineM2", "GammaOriginalBodyLineM3")[idx - 1]
                                expect(origToken in origClone.text()) { "$label pair $idx missing original" }
                                // 不得串到邻段译文
                                for (other in 1..3) {
                                    if (other != idx) expect("TranslatedLineZ$other" !in trNode.text())
                                }
                            }
                            expect(fullDoc.select(".sx-export-subject").text() == subjectToken)
                        }
                    }
                    // 字节恒等/非恒等：同参数两次构建逐字节相同；ORIGINAL 内嵌正文原样字节保留
                    expect(buildExportHtml(fullCfg, header, srcHtml, plainText, tr) == fullBuilt.html) { "$label 同参构建字节必须恒定" }

                    if (scope == ExportScope.FULL || scope == ExportScope.BODY) {
                        val built = buildExportHtmlWithWarning(cfg, header, srcHtml, plainText, tr)
                        val doc = Jsoup.parse(built.html)
                        expect(built.html == buildExportHtml(cfg, header, srcHtml, plainText, tr))
                        if (scope == ExportScope.FULL) {
                            expect(doc.select(".sx-export-header").size == 1)
                            expect(doc.select(".sx-export-sender").text() == senderToken && doc.select(".sx-export-time").text() == timeToken)
                        } else {
                            expect(doc.select(".sx-export-header").isEmpty()) { "$label BODY 不得输出页头" }
                            expect("sx-export-no-header" in built.html)
                            expect(subjectToken !in built.html && "QuarterlyReportTranslatedSubjectZH" !in built.html) {
                                "$label BODY 泄露了主题: subjIdx=${built.html.indexOf(subjectToken)} trSubjIdx=${built.html.indexOf("QuarterlyReportTranslatedSubjectZH")}"
                            }
                            expect("SenderNameTokenS7" !in built.html && "sender7@token.example" !in built.html && timeToken !in built.html)
                        }
                        expect(built.html.contains("<p>AlphaOriginalBodyLineM1</p><p>BetaOriginalBodyLineM2</p><p>GammaOriginalBodyLineM3</p>") == (content == ExportContent.ORIGINAL))
                        if (content == ExportContent.ORIGINAL) {
                            expect(built.html.contains(srcHtml)) { "$label ORIGINAL bodyHtml 必须逐字节原样嵌入" }
                        }
                        // 长内容分段规划：验证物理像素上下片交界连续无缝、不超 8MP/10,000px、片数 ≤12
                        val tallCss = 10_000.0
                        val occupied = (0 until 285).map { i ->
                            val top = i * 35.0
                            ExportOccupiedRange(top, top + 28.0)
                        }
                        val plan = planSnappedSlices((tallCss * scale).toInt(), cfg, occupied, scale)!!
                        expect(isSlicePlanSeamless(plan, cfg)) { "$label planSnappedSlices 必须无缝" }
                        expect(plan.outputWidthPx == outWidth && plan.slices.size in 1..12)
                        var cssCursor = 0.0
                        var pxCursor = 0
                        for ((i, sl) in plan.slices.withIndex()) {
                            expect(sl.index == i && sl.contentYPx == pxCursor)
                            val span = exportSliceCssSpan(sl, scale)
                            expect(kotlin.math.abs(span.startCss - cssCursor) < 1e-6) { "$label CSS 片缝不连续" }
                            cssCursor = span.endCss
                            pxCursor += sl.contentHeightPx
                            expect(sl.imageHeightPx.toLong() * outWidth <= ExportMetrics.MAX_BITMAP_PIXELS)
                            expect(sl.imageHeightPx <= ExportMetrics.maxImageHeightPx(outWidth))
                            expect(sl.imageHeightPx == sl.contentHeightPx + 2 * plan.paddingPx + plan.logoBandPx)
                        }
                        expect(pxCursor == plan.totalContentHeightPx)
                    } else {
                        // CUSTOM：严格走 prepareRange(FULL) -> selection -> buildCustomRangeDocument -> verify -> planSnappedSlices
                        val frozenDoc = ExportRangeDocument(
                            html = stampedFullHtml,
                            warning = fullBuilt.warning,
                            content = content,
                            scope = ExportScope.FULL,
                            language = lang,
                            fingerprint = fullFp,
                        )
                        val headerBottomCss = 55.0
                        val pairSpecs = if (content == ExportContent.BILINGUAL) listOf(
                            MatrixPairSpec(1, 80.0, 140.0),
                            MatrixPairSpec(2, 180.0, 240.0),
                            MatrixPairSpec(3, 280.0, 340.0),
                        ) else emptyList()
                        val occ = if (content == ExportContent.BILINGUAL) {
                            pairSpecs.map { ExportOccupiedRange(it.top, it.bottom) }
                        } else {
                            listOf(ExportOccupiedRange(70.0, 145.0), ExportOccupiedRange(175.0, 245.0), ExportOccupiedRange(275.0, 345.0))
                        }
                        val previewLayout = matrixLayout(fullFp, content, lang, 420.0, pairSpecs, occ)
                        val rawSel = if (content == ExportContent.BILINGUAL) {
                            previewLayout.selection(80.0, 240.0, bilingual = true)
                        } else {
                            previewLayout.selection(70.0, 245.0, bilingual = false)
                        }
                        expect(rawSel != null) { "$label CUSTOM 合法选区不应为 null" }
                        val sel = rawSel!!
                        // 若选择正文选区（起点在页头底部之后），页头必须完全落在窗口 [0, h) 之外
                        expect(headerBottomCss - sel.start <= 0.0) { "$label CUSTOM 正文选区不得包含页头" }
                        val custDoc = buildCustomRangeDocument(frozenDoc, sel, cfg, lang)
                        expect(custDoc.scope == ExportScope.CUSTOM && custDoc.content == content && custDoc.warning == null)
                        expect(custDoc.fingerprint == fullFp && custDoc.selection == sel)
                        expect(custDoc.expectedWindowTop == sel.start)
                        expect(custDoc.expectedWindowHeight == sel.end - sel.start)
                        expect("data-sx-content=\"${exportContentModeToken(content)}\"" in custDoc.html)
                        expect("data-sx-window-height=\"${exportCssNumber(sel.end - sel.start)}\"" in custDoc.html)
                        expect("top:-${exportCssNumber(sel.start)}px!important" in custDoc.html)
                        expect("window.scrollTo" !in custDoc.html && "transform:scale" !in custDoc.html)
                        val hWin = sel.end - sel.start
                        expect(custDoc.expectedHeight == hWin)
                        // 字节恒等：冻结 FULL 文档 body 内部字节原封不动保留在 CUSTOM 文档中
                        val rawInner = fullBuilt.html.substring(
                            Regex("<body\\b[^>]*>").find(fullBuilt.html)!!.range.last + 1,
                            fullBuilt.html.lastIndexOf("</body>"),
                        )
                        expect(rawInner in custDoc.html) { "$label CUSTOM 正文 DOM/样式/文本字节不得被改写" }
                        expect(buildCustomRangeDocument(frozenDoc, sel, cfg, lang).html == custDoc.html)
                        // 二次测量复核通过
                        val customPairs = pairSpecs.filter { it.id in (sel.firstPair ?: Int.MAX_VALUE)..(sel.lastPair ?: Int.MIN_VALUE) }
                            .map { MatrixPairSpec(it.id, it.top - sel.start, it.bottom - sel.start) }
                        val customOcc = sel.expectedOccupied.map { ExportOccupiedRange(it.top - sel.start, it.bottom - sel.start) }
                        val afterLayout = matrixLayout(
                            fullFp, content, lang, hWin + 200.0, customPairs, customOcc,
                            windowTop = sel.start, windowHeight = hWin,
                        )
                        verifyCustomRangeLayout(afterLayout, sel, cfg, lang)
                        // 分段规划（含上下片交界 CSS span 连续）
                        val spanPx = kotlin.math.round((sel.end - sel.start) * scale).toInt()
                        val cPlan = planSnappedSlices(spanPx, cfg, afterLayout.occupied, scale)!!
                        expect(isSlicePlanSeamless(cPlan, cfg) && cPlan.slices.isNotEmpty())
                        for (i in 0 until cPlan.slices.size - 1) {
                            val a = exportSliceCssSpan(cPlan.slices[i], scale)
                            val b = exportSliceCssSpan(cPlan.slices[i + 1], scale)
                            expect(kotlin.math.abs(a.endCss - b.startCss) < 1e-9)
                        }
                        // 跨模式/跨语言/旧选区错配一律抛 ExportRenderException（不静默退化也不放宽选区）
                        val otherContent = ExportContent.values().first { it != content }
                        exportExpectThrowsRender("$label cross-content") {
                            buildCustomRangeDocument(frozenDoc, sel, cfg.copy(content = otherContent, selection = sel), lang)
                        }
                        exportExpectThrowsRender("$label sel.content mismatch") {
                            buildCustomRangeDocument(frozenDoc, sel.copy(content = otherContent), cfg, lang)
                        }
                        exportExpectThrowsRender("$label stale fingerprint") {
                            buildCustomRangeDocument(frozenDoc, sel.copy(fingerprint = fullFp + "x"), cfg, lang)
                        }
                        exportExpectThrowsRender("$label language mismatch") {
                            buildCustomRangeDocument(frozenDoc, sel, cfg, "en")
                        }
                        exportExpectThrowsRender("$label language sel mismatch") {
                            buildCustomRangeDocument(frozenDoc, sel.copy(language = "ja"), cfg, lang)
                        }
                        exportExpectThrowsRender("$label body-only frozen not FULL") {
                            buildCustomRangeDocument(frozenDoc.copy(scope = ExportScope.BODY), sel, cfg, lang)
                        }
                        exportExpectThrowsRender("$label layout fingerprint drift") {
                            verifyCustomRangeLayout(afterLayout.copy(fingerprint = "bad"), sel, cfg, lang)
                        }
                        exportExpectThrowsRender("$label layout windowTop drift") {
                            verifyCustomRangeLayout(afterLayout.copy(windowTop = sel.start + 12.0), sel, cfg, lang)
                        }
                        exportExpectThrowsRender("$label layout occupied drift") {
                            verifyCustomRangeLayout(
                                afterLayout.copy(occupied = afterLayout.occupied.map { ExportOccupiedRange(it.top + 20.0, it.bottom + 20.0) }),
                                sel, cfg, lang,
                            )
                        }
                    }
                }
            }
        }
    }
    expect(comboCount == 54) { "18 组合 × 3 真实翻译来源 = 54 组，实际 $comboCount" }

    // ---- 8.1 字节恒等与字节保留 ----
    val complexOrig = "<style>.m1{color:#123456}</style><table class='m1'><tr><td>ByteExactCell</td></tr></table><img src='data:image/png;base64,AAAA'>"
    val customBiHtml = "<div data-sx-pair=\"1\" class=\"custom-pair\"><p>ByteExactOrig</p><p>ByteExactTr</p></div>"
    val customTr = ExportTranslationContent(
        subject = "ByteExactSubjZH", translatedBodyHtml = "<p class=\"keep-attr\">ByteExactTranslatedBody</p>",
        bilingualBodyHtml = customBiHtml,
    )
    val origDocA = buildExportHtml(ExportConfig(), header, complexOrig, plainText, customTr)
    val origDocB = buildExportHtml(ExportConfig(), header, complexOrig, plainText, customTr)
    expect(origDocA == origDocB && origDocA.toByteArray().contentEquals(origDocB.toByteArray())) { "同参 ORIGINAL 字节必须恒等" }
    expect(origDocA.contains(complexOrig)) { "ORIGINAL 复杂 HTML 必须原字节嵌入" }
    val trDocA = buildExportHtml(ExportConfig(content = ExportContent.TRANSLATED), header, complexOrig, plainText, customTr)
    expect(trDocA.contains("<p class=\"keep-attr\">ByteExactTranslatedBody</p>")) { "TRANSLATED translatedBodyHtml 必须原字节嵌入" }
    val biDocA = buildExportHtml(ExportConfig(content = ExportContent.BILINGUAL), header, complexOrig, plainText, customTr)
    expect(biDocA.contains(customBiHtml)) { "BILINGUAL bilingualBodyHtml 必须原字节嵌入" }
    expect(biDocA != origDocA && trDocA != origDocA && biDocA != trDocA) { "不同 content 模式输出字节必须不同" }
    expect(buildExportTranslation(ExportTranslationData.Google(gPlan, gRes), bodyHtml, plainText, subjectToken, lang) == googleTr)
    expect(googleBilingualDocumentHtml(bodyHtml, gPlan, gRes) == googleBilingualDocumentHtml(bodyHtml, gPlan, gRes))

    // ---- 8.2 反例：只正文泄露头 / 空正文头信息残留 ----
    for (content in ExportContent.values()) {
        val bodyOnly = buildExportHtml(ExportConfig(content = content, scope = ExportScope.BODY), header, bodyHtml, plainText, trRealOrGoogle(content, googleTr))
        val doc = Jsoup.parse(bodyOnly)
        expect(doc.select(".sx-export-header,.sx-export-subject,.sx-export-sender,.sx-export-time").isEmpty()) {
            "BODY 模式 $content 不得有任何页头节点"
        }
        expect(subjectToken !in bodyOnly && senderToken !in bodyOnly && "sender7@token.example" !in bodyOnly && timeToken !in bodyOnly) {
            "BODY 模式 $content 泄露了页头字节"
        }
        expect("QuarterlyReportTranslatedSubjectZH" !in bodyOnly)
        expect("Alpha" in bodyOnly)
        // 空发件人/空时间但主题敏感时，BODY 同样不得出现主题
        val emptyHdrBody = buildExportHtml(ExportConfig(content = content, scope = ExportScope.BODY), ExportHeader(subjectToken, "", ""), bodyHtml, plainText, googleTr)
        expect(subjectToken !in emptyHdrBody && "QuarterlyReportTranslatedSubjectZH" !in emptyHdrBody)
    }

    // ---- 8.3 反例：译文/双语错配，绝不串数据、绝不回退原文 ----
    val wrongMailPlan = googleTextPlan(subjectToken, "CompletelyOtherMessageBody", "<p>CompletelyOtherMessageBody</p>", lang)
    val wrongMailRes = exportGoogleResult(wrongMailPlan, googleAllExportChunks(wrongMailPlan) { "WrongMailTranslationX" })
    val mismatchedTr = buildExportTranslation(
        ExportTranslationData.Google(wrongMailPlan, wrongMailRes), bodyHtml, plainText, subjectToken, lang
    )
    expect(mismatchedTr.translatedBodyHtml == null && mismatchedTr.bilingualBodyHtml == null)
    for (cfg in listOf(ExportConfig(content = ExportContent.BILINGUAL), ExportConfig(content = ExportContent.TRANSLATED))) {
        val out = buildExportHtmlWithWarning(cfg, header, bodyHtml, plainText, mismatchedTr)
        expect(out.warning != null && Jsoup.parse(out.html).select(".sx-export-body").isEmpty())
        expect("OriginalBodyLineM" !in out.html && "WrongMailTranslationX" !in out.html)
    }
    // 仅译文缺失但 bilingual 有效：TRANSLATED 不得偷用 bilingualBodyHtml 或原文
    val onlyBiAvailable = ExportTranslationContent(null, null, customBiHtml)
    val trOnlyBuilt = buildExportHtmlWithWarning(ExportConfig(content = ExportContent.TRANSLATED), header, complexOrig, plainText, onlyBiAvailable)
    expect(trOnlyBuilt.warning == EXPORT_TRANSLATED_UNAVAILABLE_REASON)
    expect("ByteExactOrig" !in trOnlyBuilt.html && "ByteExactTr" !in trOnlyBuilt.html && "ByteExactTranslatedBody" !in trOnlyBuilt.html)
    // 仅 bilingual 缺失但 translated 有效：BILINGUAL 不得偷用 translatedBodyHtml 或原文
    val onlyTrAvailable = ExportTranslationContent("ByteExactSubjZH", "<p>OnlyTrSecretField</p>", null)
    val biOnlyBuilt = buildExportHtmlWithWarning(ExportConfig(content = ExportContent.BILINGUAL), header, complexOrig, plainText, onlyTrAvailable)
    expect(biOnlyBuilt.warning == EXPORT_BILINGUAL_UNAVAILABLE_REASON)
    expect("OnlyTrSecretField" !in biOnlyBuilt.html && "ByteExactCell" !in biOnlyBuilt.html)
    // exportContentWarning 基础非空判断与可靠产物一致
    expect(exportContentWarning(ExportConfig(content = ExportContent.BILINGUAL), googleTr) == null)
    expect(exportContentWarning(ExportConfig(content = ExportContent.BILINGUAL), null) != null)
    expect(exportContentWarning(ExportConfig(content = ExportContent.TRANSLATED), googleTr) == null)
    expect(exportContentWarning(ExportConfig(content = ExportContent.TRANSLATED), onlyTrAvailable) == null)

    // ---- 8.4 反例：空白区间、空 occupied、无有效可见内容 ----
    val blankBase = matrixLayout(
        "fp-blank", ExportContent.ORIGINAL, "", 600.0, emptyList(),
        listOf(ExportOccupiedRange(100.0, 120.0), ExportOccupiedRange(300.0, 320.0)),
    )
    expect(blankBase.selection(130.0, 290.0, false) == null) { "纯空白区间必须返回 null" }
    expect(blankBase.selection(119.2, 121.5, false) == null) { "宽度过 2px 但有效内容覆盖不足 1px（仅0.8px）的选区必须拒绝" }
    val validSelBlank = blankBase.selection(110.0, 310.0, false)
    expect(validSelBlank != null) { "跨空白但覆盖足够有效内容的区间允许选择" }
    val frozenBlankHtml = buildExportHtml(ExportConfig(), header, bodyHtml, null, null)
    val frozenBlankFp = exportComputeDocumentFingerprint(frozenBlankHtml, ExportContent.ORIGINAL, "")
    val frozenBlank = ExportRangeDocument(
        html = exportStampHtml(frozenBlankHtml, frozenBlankFp, ExportContent.ORIGINAL, ""),
        content = ExportContent.ORIGINAL, scope = ExportScope.FULL, language = "", fingerprint = frozenBlankFp,
    )
    val selBlankDoc = buildCustomRangeDocument(
        frozenBlank, blankBase.selection(100.0, 140.0, false)!!.copy(fingerprint = frozenBlankFp),
        ExportConfig(content = ExportContent.ORIGINAL, scope = ExportScope.CUSTOM), "",
    )
    val emptyAfterLayout = matrixLayout(
        frozenBlankFp, ExportContent.ORIGINAL, "", 40.0, emptyList(), emptyList(),
        windowTop = 100.0, windowHeight = 40.0,
    )
    exportExpectThrowsRender("CUSTOM 导出后 occupied 为空") {
        verifyCustomRangeLayout(emptyAfterLayout, blankBase.selection(100.0, 140.0, false)!!.copy(fingerprint = frozenBlankFp), ExportConfig(), "")
    }
    val outOfWindowOcc = matrixLayout(
        frozenBlankFp, ExportContent.ORIGINAL, "", 40.0, emptyList(),
        listOf(ExportOccupiedRange(-50.0, -10.0), ExportOccupiedRange(100.0, 140.0)),
        windowTop = 100.0, windowHeight = 40.0,
    )
    exportExpectThrowsRender("CUSTOM 可见占用为零") {
        verifyCustomRangeLayout(outOfWindowOcc, blankBase.selection(100.0, 140.0, false)!!.copy(fingerprint = frozenBlankFp), ExportConfig(), "")
    }
    expect(selBlankDoc.expectedWindowTop == 100.0)

    // ---- 8.5 反例：旧选区跨模式（即使抹掉 sel.content 字段，跨模式指纹不同也阻断） ----
    val origFullHtml = buildExportHtml(ExportConfig(content = ExportContent.ORIGINAL, scope = ExportScope.FULL), header, bodyHtml, plainText, googleTr)
    val biFullHtml = buildExportHtml(ExportConfig(content = ExportContent.BILINGUAL, scope = ExportScope.FULL), header, bodyHtml, plainText, googleTr)
    expect(origFullHtml != biFullHtml)
    val origFp = exportComputeDocumentFingerprint(origFullHtml, ExportContent.ORIGINAL, lang)
    val biFp = exportComputeDocumentFingerprint(biFullHtml, ExportContent.BILINGUAL, lang)
    expect(origFp != biFp) { "不同内容模式 FULL 文档指纹必须不同" }
    val legacySelOrig = ExportSelection(start = 60.0, end = 140.0, fingerprint = origFp, content = null)
    val frozenBiDoc = ExportRangeDocument(
        html = exportStampHtml(biFullHtml, biFp, ExportContent.BILINGUAL, lang),
        content = ExportContent.BILINGUAL, scope = ExportScope.FULL, language = lang, fingerprint = biFp,
    )
    exportExpectThrowsRender("legacy selection(content=null) 跨到双语") {
        buildCustomRangeDocument(
            frozenBiDoc, legacySelOrig,
            ExportConfig(content = ExportContent.BILINGUAL, scope = ExportScope.CUSTOM, selection = legacySelOrig), lang,
        )
    }
    exportExpectThrowsRender("legacy selection 跨到仅译文") {
        buildCustomRangeDocument(
            frozenBiDoc, legacySelOrig,
            ExportConfig(content = ExportContent.TRANSLATED, scope = ExportScope.CUSTOM, selection = legacySelOrig), lang,
        )
    }
    // 同指纹但 selection.content 明确为另一模式同样阻断
    val biLegacySel = ExportSelection(
        start = 80.0, end = 140.0, fingerprint = biFp, firstPair = 1, lastPair = 1,
        content = ExportContent.TRANSLATED, expectedPairs = listOf(ExportPairBounds(1, 80.0, 140.0)),
    )
    exportExpectThrowsRender("selection.content 与 config.content 不符") {
        buildCustomRangeDocument(frozenBiDoc, biLegacySel, ExportConfig(content = ExportContent.BILINGUAL), lang)
    }

    // ---- 8.6 反例：上下片交界连续性 & 双语切对拒绝 ----
    val cfgStdLogo = ExportConfig(quality = ExportQuality.STANDARD, showLogo = true)
    val padLogo = 2 * ExportMetrics.paddingPx(800) + ExportMetrics.logoHeightPx(800) + ExportMetrics.paddingPx(800)
    val maxContentStdLogo = ExportMetrics.maxImageHeightPx(800) - padLogo
    val exactOne = planExport(maxContentStdLogo, cfgStdLogo)!!
    expect(exactOne.slices.size == 1 && isSlicePlanSeamless(exactOne, cfgStdLogo))
    val overTwo = planExport(maxContentStdLogo + 1, cfgStdLogo)!!
    expect(overTwo.slices.size == 2 && isSlicePlanSeamless(overTwo, cfgStdLogo))
    expect(overTwo.slices[0].contentYPx + overTwo.slices[0].contentHeightPx == overTwo.slices[1].contentYPx)
    expect(overTwo.slices[0].contentYPx == 0 && overTwo.slices[1].contentHeightPx == 1)
    val s1 = overTwo.slices[0]
    val s2 = overTwo.slices[1]
    val sp1 = exportSliceCssSpan(s1, scaleStdFor(cfgStdLogo))
    val sp2 = exportSliceCssSpan(s2, scaleStdFor(cfgStdLogo))
    expect(kotlin.math.abs(sp1.endCss - sp2.startCss) < 1e-12)
    // 接缝重叠 1px / 缺口 1px 必须被 isSlicePlanSeamless 拒绝
    val overlapPlan = overTwo.copy(slices = listOf(s1, s2.copy(contentYPx = s2.contentYPx - 1, contentHeightPx = s2.contentHeightPx + 1)))
    expect(!isSlicePlanSeamless(overlapPlan, cfgStdLogo)) { "上下片重叠 1px 不得判为 seamless" }
    val gapPlan = overTwo.copy(slices = listOf(s1, s2.copy(contentYPx = s2.contentYPx + 1, contentHeightPx = s2.contentHeightPx - 1)))
    expect(!isSlicePlanSeamless(gapPlan, cfgStdLogo)) { "上下片缺口 1px 不得判为 seamless" }
    val overHeightPlan = overTwo.copy(
        slices = listOf(
            s1.copy(
                contentHeightPx = maxContentStdLogo + 1,
                imageHeightPx = s1.imageHeightPx + 1, // imageHeightPx == maxImageHeightPx + 1 超限
            ),
            s2.copy(contentYPx = maxContentStdLogo + 1, contentHeightPx = 0, imageHeightPx = padLogo),
        )
    )
    expect(s1.imageHeightPx + 1 > ExportMetrics.maxImageHeightPx(800))
    expect(!isSlicePlanSeamless(overHeightPlan, cfgStdLogo)) { "单片 imageHeightPx 超像素上限必须拒绝" }
    // 吸附分片落在行间隙且接缝无重叠：构造超过 4 片容量的内容
    val gapOcc = (0 until 1200).map { ExportOccupiedRange(it * 28.0, it * 28.0 + 22.0) }
    val scaleStd = ExportMetrics.contentWidthPx(800).toDouble() / 400.0
    val snappedLong = planSnappedSlices((gapOcc.last().bottom * scaleStd).toInt(), ExportConfig(quality = ExportQuality.STANDARD), gapOcc, scaleStd)!!
    expect(isSlicePlanSeamless(snappedLong, ExportConfig(quality = ExportQuality.STANDARD)) && snappedLong.slices.size > 1)
    for (i in 0 until snappedLong.slices.size - 1) {
        val cutPx = snappedLong.slices[i].contentYPx + snappedLong.slices[i].contentHeightPx
        val nextTopPx = snappedLong.slices[i + 1].contentYPx
        expect(cutPx == nextTopPx) { "上下片交界必须像素精确相邻" }
        val cutCss = exportSliceCssSpan(snappedLong.slices[i], scaleStd).endCss
        expect(gapOcc.none { cutCss > it.top + 1.5 && cutCss < it.bottom - 1.5 }) { "吸附接缝不得落在占用块内部(1.5px容差外): $cutCss" }
    }

    // 双语选区切进 pair 或跨到缺 pair 的空白外区域拒绝
    val pairSpecs = listOf(MatrixPairSpec(1, 100.0, 140.0), MatrixPairSpec(2, 180.0, 220.0))
    val biRange = matrixLayout("fp-bi-r", ExportContent.BILINGUAL, lang, 300.0, pairSpecs, pairSpecs.map { ExportOccupiedRange(it.top, it.bottom) })
    expect(biRange.selection(105.0, 215.0, bilingual = true) == null) { "起点切入 pair1 内部必须拒绝" }
    expect(biRange.selection(95.0, 215.0, bilingual = true) == null) { "终点切入 pair2 内部必须拒绝" }
    expect(biRange.selection(30.0, 85.0, bilingual = true) == null) { "完全不含 pair 的区域必须拒绝" }
    expect(biRange.selection(95.0, 225.0, bilingual = true) != null) { "完整包含 pair1+pair2 的区间必须允许" }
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

    // BILINGUAL：只用逐段 data-sx-pair 的 bilingualBodyHtml，原文+译文逐段配对、页头只出现一次、不再拼两整篇
    val biSrcHtml = "<p>Hello world</p><p>Second line</p>"
    val biSrcPlain = "Hello world\n\nSecond line"
    val biSrcPlan = googleTextPlan("Hello", biSrcPlain, biSrcHtml, "zh-CN")
    val biSrcRes = exportGoogleResult(biSrcPlan, googleAllExportChunks(biSrcPlan) { src ->
        when (src) { "Hello" -> "你好"; "Hello world" -> "你好世界"; "Second line" -> "第二行"; else -> "译:$src" }
    })
    val trReal = buildExportTranslation(
        ExportTranslationData.Google(biSrcPlan, biSrcRes), biSrcHtml, biSrcPlain, "Hello", "zh-CN"
    )
    expect(trReal.bilingualBodyHtml != null && trReal.translatedBodyHtml != null)
    expect(isReliableBilingualHtml(trReal.bilingualBodyHtml))
    // 用字段哨兵验证 BILINGUAL 只读 bilingualBodyHtml，不拼 bodyHtml/plainText，也不读 translatedBodyHtml
    val tr = ExportTranslationContent(
        subject = "译题",
        translatedBodyHtml = "<p>译文正文 TR_FIELD_SENTINEL</p>",
        bilingualBodyHtml = trReal.bilingualBodyHtml,
    )
    val biCfg = ExportConfig(content = ExportContent.BILINGUAL)
    val rawBodySentinel = "<p>ORIGINAL_BODY RAW_BODY_SENTINEL</p>"
    val rawPlainSentinel = "RAW_PLAIN_SENTINEL"
    val biHtml = buildExportHtml(biCfg, header, rawBodySentinel, rawPlainSentinel, tr)
    val biParsed = Jsoup.parse(biHtml)
    expect(biParsed.select(".sx-export-header").size == 1)
    expect(biParsed.select(".sx-export-body").size == 1)
    expect(biParsed.select(".sx-export-body.sx-export-bilingual").size == 1)
    expect(biParsed.select(".sx-export-divider").isEmpty()) { "BILINGUAL 不得再用旧版分隔条拼接两整篇" }
    expect(biParsed.select("[data-sx-pair]").size == 2)
    expect(biParsed.select("[data-sx-pair]").map { it.attr("data-sx-pair") } == listOf("1", "2"))
    expect(biParsed.select("[data-sx-pair]").all { it.parents().none { p -> p.hasAttr("data-sx-pair") } })
    expect("Hello world" in biParsed.select("[data-sx-pair=\"1\"]").text())
    expect("你好世界" in biParsed.select("[data-sx-pair=\"1\"] [data-sx-bi=t]").text())
    expect("Second line" in biParsed.select("[data-sx-pair=\"2\"]").text())
    expect("第二行" in biParsed.select("[data-sx-pair=\"2\"] [data-sx-bi=t]").text())
    expect("ORIGINAL_BODY" !in biHtml && "RAW_BODY_SENTINEL" !in biHtml && rawPlainSentinel !in biHtml)
    expect("TR_FIELD_SENTINEL" !in biHtml && "译文正文" !in biHtml)
    expect("译题" !in biParsed.select(".sx-export-subject").text())
    expect(biParsed.select(".sx-export-subject").text() == header.subject)

    // TRANSLATED：只有译文与译文主题，无 divider、无原文、不拼 bilingualBodyHtml
    val trCfg = ExportConfig(content = ExportContent.TRANSLATED)
    val trHtml = buildExportHtml(trCfg, header, rawBodySentinel, rawPlainSentinel, tr)
    val trParsed = Jsoup.parse(trHtml)
    expect(trParsed.select(".sx-export-header").size == 1)
    expect(trParsed.select(".sx-export-subject").text() == "译题")
    expect(trParsed.select(".sx-export-body").size == 1)
    expect(trParsed.select(".sx-export-divider").isEmpty())
    expect("ORIGINAL_BODY" !in trHtml && rawPlainSentinel !in trHtml)
    expect("TR_FIELD_SENTINEL" in trHtml)
    expect("Hello world" !in trParsed.select(".sx-export-body").text())
    expect("你好世界" !in trHtml && "Second line" !in trHtml)
    expect("译文正文" in trHtml)
    // 译文标题为空时回退原标题
    val trNoSubj = buildExportHtml(trCfg, header, null, "原文", tr.copy(subject = null))
    expect(Jsoup.parse(trNoSubj).select(".sx-export-subject").text() == header.subject)

    // 翻译缺失/为空：绝不静默降级 ORIGINAL，也不泄露任何原文/纯文本；只输出带 warning 的明确 notice
    val secretOrigHtml = "<p>SECRET_ORIGINAL_HTML_9911</p>"
    val secretPlain = "SECRET_PLAIN_TEXT_8822"
    for (cfg in listOf(biCfg, trCfg)) {
        val expectedReason = if (cfg.content == ExportContent.BILINGUAL) EXPORT_BILINGUAL_UNAVAILABLE_REASON
                             else EXPORT_TRANSLATED_UNAVAILABLE_REASON
        for (missingTr in listOf<ExportTranslationContent?>(null, ExportTranslationContent(null, null, null))) {
            val fbBuilt = buildExportHtmlWithWarning(cfg, header, secretOrigHtml, secretPlain, missingTr)
            expect(fbBuilt.warning == expectedReason)
            expect(fbBuilt.content == cfg.content)
            expect(fbBuilt.html == buildExportHtml(cfg, header, secretOrigHtml, secretPlain, missingTr))
            expect(fbBuilt.html != buildExportHtml(ExportConfig(), header, secretOrigHtml, secretPlain, null))
            expect("SECRET_ORIGINAL_HTML_9911" !in fbBuilt.html && "SECRET_PLAIN_TEXT_8822" !in fbBuilt.html)
            val fbDoc = Jsoup.parse(fbBuilt.html)
            expect(fbDoc.select(".sx-export-notice").size == 1)
            expect(fbDoc.select(".sx-export-notice").text() == expectedReason)
            expect(fbDoc.select(".sx-export-body").isEmpty())
            expect(fbDoc.select(".sx-export-divider").isEmpty())
            expect(fbDoc.select(".sx-export-header").size == 1)
            // BODY scope 下缺失译文连页头也不输出，杜绝页头泄露
            val fbBody = buildExportHtmlWithWarning(cfg.copy(scope = ExportScope.BODY), header, secretOrigHtml, secretPlain, missingTr)
            expect(fbBody.warning == expectedReason && Jsoup.parse(fbBody.html).select(".sx-export-header").isEmpty())
            expect(header.subject !in fbBody.html && "张三" !in fbBody.html && "boss@example.com" !in fbBody.html)
        }
    }
    // BILINGUAL 配对不可靠（旧式拼接/0/负数/非数字/乱序/重复/嵌套）时拒绝并给出 UNPAIRED warning，不拿仅译文或原文顶替
    val unpairedList = listOf(
        "<p>Hello world</p><p>你好世界</p>",
        "<div data-sx-pair=\"0\">x</div>",
        "<div data-sx-pair=\"-1\">x</div>",
        "<div data-sx-pair=\"abc\">x</div>",
        "<div data-sx-pair=\"2\">x</div><div data-sx-pair=\"1\">y</div>",
        "<div data-sx-pair=\"1\">x</div><div data-sx-pair=\"1\">y</div>",
        "<div data-sx-pair=\"1\"><span data-sx-pair=\"2\">y</span></div>",
    )
    for (badBi in unpairedList) {
        expect(!isReliableBilingualHtml(badBi)) { "应判为不可靠配对: $badBi" }
        val trBad = ExportTranslationContent(subject = "译题", translatedBodyHtml = "<p>ONLY_TRANSLATED_OK</p>", bilingualBodyHtml = badBi)
        val bBuilt = buildExportHtmlWithWarning(biCfg, header, secretOrigHtml, secretPlain, trBad)
        expect(bBuilt.warning == EXPORT_BILINGUAL_UNPAIRED_REASON)
        expect("ONLY_TRANSLATED_OK" !in bBuilt.html && "SECRET_ORIGINAL_HTML_9911" !in bBuilt.html)
        expect(Jsoup.parse(bBuilt.html).select(".sx-export-notice").size == 1)
        expect(Jsoup.parse(bBuilt.html).select(".sx-export-body").isEmpty())
        val tOk = buildExportHtmlWithWarning(trCfg, header, secretOrigHtml, secretPlain, trBad)
        expect(tOk.warning == null && "ONLY_TRANSLATED_OK" in tOk.html && "SECRET_ORIGINAL_HTML_9911" !in tOk.html)
    }

    // 5) googleBilingualHtml
    val gHtml = "<p>Hello world</p><p>Second line</p>"
    val gPlan = googleTextPlan("Hello", gHtml.let { "Hello world\n\nSecond line" }, gHtml)
    val gResult = exportGoogleResult(gPlan, googleAllExportChunks(gPlan) { src ->
        when (src) { "Hello" -> "你好"; "Hello world" -> "你好世界"; "Second line" -> "第二行"; else -> "译:$src" }
    })
    val gBi = googleBilingualHtml(gHtml, gPlan, gResult)
    expect(gBi == googleBilingualDocumentHtml(gHtml, gPlan, gResult))
    val gBiDoc = Jsoup.parseBodyFragment(gBi)
    expect(gBiDoc.select("p").size == 2)
    expect(gBiDoc.select("[data-sx-pair]").size == 2)
    val p0Text = gBiDoc.select("p")[0].text()
    expect("Hello world" in p0Text && "你好世界" in p0Text) { p0Text }
    expect(gBiDoc.select("[data-sx-pair=\"1\"] [data-sx-bi=t]").size == 1)
    expect(gBiDoc.select("[data-sx-pair=\"1\"] [data-sx-bi=t]").text() == "你好世界")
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
    expect(isReliableBilingualHtml(litBi))
    val litDoc = Jsoup.parseBodyFragment(litBi)
    expect(litDoc.select("[data-sx-pair]").size == 1)
    expect(litDoc.select("[data-sx-bi=t]").isNotEmpty())
    expect(litDoc.body().wholeText().startsWith("Visit https://example.org and say hello")) { litDoc.body().wholeText() }
    expect("请访问" in litDoc.body().wholeText() && "打个招呼" in litDoc.body().wholeText())

    // 6) aiBilingualHtml（包装层：严格配对成功给 data-sx-pair HTML，否则原样返回 baseContent；导出字段走 aiBilingualDocumentHtml 判 null）
    val aiPlain = "Hello world\nVisit site"
    val aiHtml = "<div><p>Hello world</p><p>Visit site</p></div>"
    val aiPlan = TextPlan.make(aiPlain, aiHtml)
    expect(aiPlan.rich && aiPlan.originals.isNotEmpty())
    val aiValues = aiPlan.originals.mapIndexed { i, _ -> "AI译文${i + 1}" }
    val aiBi = aiBilingualHtml(aiHtml, aiPlan, aiValues)
    expect(aiBi == aiBilingualDocumentHtml(aiHtml, aiPlan, aiValues))
    val aiBiDoc = Jsoup.parseBodyFragment(aiBi)
    expect(aiBiDoc.select("p").size == 2)
    aiPlan.originals.forEachIndexed { i, orig ->
        expect(orig in aiBiDoc.select("p")[i].text())
        expect(aiValues[i] in aiBiDoc.select("p")[i].text())
        expect(aiBiDoc.select("p")[i].attr("data-sx-pair") == (i + 1).toString())
        expect(aiBiDoc.select("p")[i].select("[data-sx-bi=t]").text() == aiValues[i])
    }
    expect("[$aiHtml]" !in aiBi)
    // 全部未变化节点（untranslated echo）不伪造配对：包装层返回原 html，严格文档函数返回 null
    val sameValues = aiPlan.originals.toList()
    expect(aiBilingualHtml(aiHtml, aiPlan, sameValues) == aiHtml)
    expect(aiBilingualDocumentHtml(aiHtml, aiPlan, sameValues) == null)
    // 部分节点有真实译文：只给已译节点打配对，未译节点保留原文但不伪造译文
    val partialValues = aiPlan.originals.mapIndexed { i, s -> if (i == 0) "首句译文" else s }
    val partialBi = aiBilingualHtml(aiHtml, aiPlan, partialValues)
    val partialBiDoc = Jsoup.parseBodyFragment(partialBi)
    expect(partialBiDoc.select("[data-sx-pair]").size == 1)
    expect(partialBiDoc.select("p")[0].attr("data-sx-pair") == "1")
    expect(Jsoup.parseBodyFragment(partialBi).select("p")[0].text().contains("首句译文"))
    expect(partialBiDoc.select("p")[1].attr("data-sx-pair").isEmpty() && partialBiDoc.select("p")[1].select("[data-sx-bi=t]").isEmpty())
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
    val gBuiltBiDoc = Jsoup.parseBodyFragment(gBuilt.bilingualBodyHtml!!)
    expect("Hello world" in gBuiltBiDoc.body().text())
    expect("你好世界" in gBuiltBiDoc.body().text())
    expect(gBuiltBiDoc.select("[data-sx-pair]").size == 2)
    expect(isReliableBilingualHtml(gBuilt.bilingualBodyHtml))
    // 译文与原标题相同 -> subject null
    val gSameChunks = gTitleRes.chunks.toMutableMap()
    gSameChunks[0] = "Hello"
    val gSameRes = gTitleRes.copy(chunks = gSameChunks, subject = "Hello")
    expect(buildExportTranslation(ExportTranslationData.Google(gTitlePlan, gSameRes), gHtml, "x", "Hello", "zh-CN").subject == null)
    expect(gBuilt.bilingualBodyHtml != null)
    // Google 纯文本 -> 用 plainText 生成逐段配对的纯文本双语，绝不拼接两整篇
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
    expect(gPBuilt.bilingualBodyHtml != null && isReliableBilingualHtml(gPBuilt.bilingualBodyHtml))
    val gPBiDoc = Jsoup.parseBodyFragment(gPBuilt.bilingualBodyHtml!!)
    val gPBiText = gPBiDoc.text()
    expect("Hello world" in gPBiText && "你好世界" in gPBiText)
    expect(gPBiDoc.select("[data-sx-pair]").size == 2)
    expect(gPBiDoc.select("[data-sx-pair]").eachText().none { it == gPlainSrc }) { "双语每段只含本段原文+本段译文，不是两整篇拼接" }
    // Google HTML plan 在 baseContent 为 null 时：仅当 plainText 的 body 切片与 plan.body 完全一致才可重建纯文本段落/逐段双语；
    // plainText 不同或 HTML 结构已变化时返回 null，绝不拿不匹配的 plainText 拼出伪译文或伪双语冒充成功。
    val gRebuiltPlain = buildExportTranslation(
        ExportTranslationData.Google(gTitlePlan, gTitleRes), null, gPlainSrc, "Hello", "zh-CN"
    )
    expect(gRebuiltPlain.translatedBodyHtml != null && "你好世界" in gRebuiltPlain.translatedBodyHtml!!)
    expect(gRebuiltPlain.bilingualBodyHtml != null && isReliableBilingualHtml(gRebuiltPlain.bilingualBodyHtml))
    expect(Jsoup.parseBodyFragment(gRebuiltPlain.bilingualBodyHtml!!).select("[data-sx-pair]").size == 2)
    val gFallbackPlain = buildExportTranslation(
        ExportTranslationData.Google(gTitlePlan, gTitleRes), null, "Hello world changed source", "Hello", "zh-CN"
    )
    expect(gFallbackPlain.bilingualBodyHtml == null && gFallbackPlain.translatedBodyHtml == null) {
        "HTML plan 无 baseContent 且 plainText 不匹配时必须返回 null"
    }
    val gShiftedBase = buildExportTranslation(
        ExportTranslationData.Google(gTitlePlan, gTitleRes), "<p>Other content changed</p>", gPlainSrc, "Hello", "zh-CN"
    )
    expect(gShiftedBase.translatedBodyHtml == null && gShiftedBase.bilingualBodyHtml == null)
    // 无可用双语（gFallbackPlain）时请求双语，buildExportHtml 必须报错提示而不是回退原文
    val missingBiBuilt = buildExportHtmlWithWarning(
        biCfg, header, gHtml, gPlainSrc, gFallbackPlain
    )
    expect(missingBiBuilt.warning == EXPORT_BILINGUAL_UNAVAILABLE_REASON)
    expect("Hello world" !in Jsoup.parse(missingBiBuilt.html).select(".sx-export-body").text())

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

    // loadExportTranslation 的纯逻辑拆分部分测试：内存快照必须引擎=ai、完成、数量有效且原文逐字/rich 模式一致、语言一致
    val mem = ExportTranslationMemory(
        engine = "ai", aiPlan = aiPlan, aiValues = aiValues, aiComplete = true, language = "zh-CN"
    )
    expect(exportMemoryAiData(mem, aiPlain, aiHtml) != null)
    expect(exportMemoryAiData(mem, aiPlain, aiHtml, language = "简体中文") != null) // 标签与代码归一等价
    expect(exportMemoryAiData(mem, aiPlain, aiHtml, language = "ja") == null) // 目标语言不符拒绝
    expect(exportMemoryAiData(mem.copy(language = ""), aiPlain, aiHtml, language = "zh-CN") == null) // 未记录语言不可凭空放行
    expect(exportMemoryAiData(mem.copy(aiComplete = false), aiPlain, aiHtml) == null)
    expect(exportMemoryAiData(mem.copy(aiValues = listOf("short")), aiPlain, aiHtml) == null)
    expect(exportMemoryAiData(mem.copy(engine = "google"), aiPlain, aiHtml) == null)
    expect(exportMemoryAiData(mem, "different source text", "<p>Only one node</p>") == null)
    // 同数量但来源不同（交换两节点原文 / 改动字符 / rich 变 plain）一律拒绝
    val swappedSameCountPlan = TextPlan.make("Visit site\nHello world", "<div><p>Visit site</p><p>Hello world</p></div>")
    expect(swappedSameCountPlan.originals.size == aiPlan.originals.size)
    expect(swappedSameCountPlan.originals != aiPlan.originals)
    expect(exportMemoryAiData(mem.copy(aiPlan = swappedSameCountPlan), aiPlain, aiHtml) == null)
    val sameCountOtherSource = "Hello earth\nVisit site"
    val sameCountOtherHtml = "<div><p>Hello earth</p><p>Visit site</p></div>"
    expect(TextPlan.make(sameCountOtherSource, sameCountOtherHtml).originals.size == aiPlan.originals.size)
    expect(exportMemoryAiData(mem, sameCountOtherSource, sameCountOtherHtml) == null) { "数量相同但来源文本不同必须拒绝" }
    expect(exportMemoryAiData(mem, aiPlain, null) == null) { "rich plan 不能套到 plain 来源上" }
    val plainMem = ExportTranslationMemory(engine = "ai", aiPlan = aiPPlan, aiValues = aiValues, aiComplete = true, language = "zh-CN")
    expect(exportMemoryAiData(plainMem, aiPlain, null, "zh-CN") != null)
    expect(exportMemoryAiData(plainMem, aiPlain, aiHtml, "zh-CN") == null) { "plain plan 不能套到 rich HTML 上" }
    // 非译文字面量（URL）允许保留原文，但已译非字面量节点为空时整体无效
    val litAiHtml = "<p>Hello world</p><p>https://example.org</p>"
    val litAiPlan = TextPlan.make("Hello world https://example.org", litAiHtml)
    expect(bilingualAiValuesValid(litAiPlan, listOf("你好世界", "https://example.org")))
    expect(!bilingualAiValuesValid(litAiPlan, listOf("  ", "https://example.org")))
    val memData = exportMemoryAiData(mem, aiPlain, aiHtml)!!
    val memBuilt = buildExportTranslation(memData, aiHtml, aiPlain, "T", "简体中文")
    expect(memBuilt.translatedBodyHtml != null && aiValues[0] in memBuilt.translatedBodyHtml!!)
    expect(memBuilt.bilingualBodyHtml != null && isReliableBilingualHtml(memBuilt.bilingualBodyHtml))

    // Google 缓存：必须完整、签名匹配、chunk 数与非空内容齐全，伪造 completed/total 或额外索引也拒绝
    expect(exportGoogleData(gPlan, gResult).data != null && exportGoogleData(gPlan, gResult).reason.isEmpty())
    val incompleteG = gResult.copy(completed = 0)
    expect(!incompleteG.complete)
    expect(exportGoogleData(gPlan, incompleteG).data == null && exportGoogleData(gPlan, incompleteG).reason.isNotBlank())
    val wrongTotalG = gResult.copy(total = gResult.total + 1)
    expect(exportGoogleData(gPlan, wrongTotalG).data == null) { "total 与 plan 可译数不符必须拒绝" }
    val missingChunkG = gResult.copy(chunks = gResult.chunks - (gResult.chunks.keys.maxOrNull() ?: 0), completed = gResult.total)
    expect(exportGoogleData(gPlan, missingChunkG).data == null) { "completed 数字凑够但 chunks 缺项必须拒绝" }
    val blankChunkG = gResult.copy(chunks = gResult.chunks + (0 to "   "))
    expect(exportGoogleData(gPlan, blankChunkG).data == null) { "空白 chunk 必须拒绝" }
    expect(exportGoogleData(gPlan, null).reason == EXPORT_NO_TRANSLATION_REASON)
    val arrJson = aiValues.joinToString(",", "[", "]") { "\"$it\"" }
    expect(decodeAiExportValues(aiPlan, arrJson) == aiValues)
    expect(decodeAiExportValues(aiPlan, "[\"only\"]") == null)
    expect(decodeAiExportValues(aiPlan, "not json") == null)
    expect(decodeAiExportValues(aiPlan, null) == null)
    expect(ExportTranslationMemory().engine == "google")
    expect(ExportTranslationAvailability(null, "r").reason == "r")

    // 8) 原/译/双语 × FULL/BODY/CUSTOM × 标准/高清 共 18 组合 + 反例（仅证明纯 JVM HTML/分段规划/错误逻辑）
    exportModeMatrixAndCounterexampleChecks()

    // 9) EML selection isolation from long-image config: changing method never mutates image config/selection,
    // and untranslated image block reason stays intact while EML remains selectable without translation.
    val baseImgState = ExportSheetUiState()
    val afterEmlSelect = baseImgState.copy(method = ExportMethod.EML)
    expect(afterEmlSelect.config == baseImgState.config && afterEmlSelect.config.selection == baseImgState.config.selection)
    expect(exportImageStartBlockReason(
        baseImgState.copy(config = baseImgState.config.copy(content = ExportContent.TRANSLATED)),
        ExportSelectionContext(1L, "简体中文", "google", ExportContent.TRANSLATED, "none"),
        mailBodyLoaded = true,
        checkingTranslation = false,
        contentWarning = EXPORT_NO_TRANSLATION_REASON,
    ) == EXPORT_NO_TRANSLATION_REASON)
    expect(EML_MAX_SIZE_INFO_NOTICE.contains("16 MiB") && EML_MANUAL_SAVE_INFO_NOTICE.contains("点击「保存」"))

    println("ExportCheck OK: $exportAssertionCount assertions passed")
}
