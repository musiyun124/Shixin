package app.shixin.mail

import kotlin.math.abs

internal fun exportDocAttributes(
    fingerprint: String,
    content: ExportContent,
    language: String,
): String =
    " data-sx-fp=\"${exportEscapeHtml(fingerprint)}\"" +
        " data-sx-content=\"${exportContentModeToken(content)}\"" +
        " data-sx-lang=\"${exportEscapeHtml(language)}\""

internal fun exportStampHtml(
    html: String,
    fingerprint: String,
    content: ExportContent,
    language: String,
): String {
    val attrs = exportDocAttributes(fingerprint, content, language)
    val tagRegex = Regex("<html\\b[^>]*>")
    val m = tagRegex.find(html) ?: return html
    val clean = m.value
        .replace(Regex("\\s+data-sx-(fp|content|lang|start|window-height)=\"[^\"]*\""), "")
        .removeSuffix(">")
    return html.substring(0, m.range.first) + "$clean$attrs>" + html.substring(m.range.last + 1)
}

internal fun exportComputeDocumentFingerprint(
    fullHtml: String,
    content: ExportContent,
    language: String,
): String = exportFingerprint("sx-range-doc-v1", exportContentModeToken(content), language, fullHtml)

/**
 * 从冻结的「完整含头」HTML 生成自定义范围的独立导出 HTML。
 * 不滚动、不缩放排版、不包裹正文 DOM（保留全部原始结构、选择器关系、CSS 与图片）：
 * 仅在 body 上设置 position:relative; top:-startCss px（纯绘制平移，不改变流内布局/换行/边距折叠，
 * 对除 position:fixed 外的所有子元素产生统一 -startCss 位移），[selection.end, +inf) 由各分片精确像素裁界。
 */
internal fun buildCustomRangeDocument(
    frozenFull: ExportRangeDocument,
    selection: ExportSelection,
    config: ExportConfig,
    expectedLanguage: String,
): ExportRangeDocument {
    if (frozenFull.scope != ExportScope.FULL || frozenFull.content != config.content) {
        throw ExportRenderException("导出内容与预览模式不一致，请重新选择范围")
    }
    if (frozenFull.fingerprint.isBlank() || frozenFull.fingerprint != selection.fingerprint) {
        throw ExportRenderException("邮件内容已变化，请重新选择导出范围")
    }
    if (selection.content != null && selection.content != config.content) {
        throw ExportRenderException("导出内容模式已变化，请重新选择导出范围")
    }
    if (selection.language != null && selection.language != expectedLanguage && !selection.language.equals(expectedLanguage, ignoreCase = true)) {
        throw ExportRenderException("翻译语言已变化，请重新选择导出范围")
    }
    val s = selection.start
    val e = selection.end
    if (!s.isFinite() || !e.isFinite() || s < 0.0 || e <= s) {
        throw ExportRenderException("所选范围无效，请重新选择")
    }
    if (config.content == ExportContent.BILINGUAL &&
        (selection.firstPair == null || selection.lastPair == null || selection.expectedPairs.isEmpty())
    ) {
        throw ExportRenderException("双语选区缺少有效段落配对，请重新选择")
    }
    val h = e - s
    val html = frozenFull.html
    val openBody = Regex("<body\\b[^>]*>").find(html)
        ?: throw ExportRenderException("邮件排版失败，请重试")
    val closeBodyIdx = html.lastIndexOf("</body>")
    if (closeBodyIdx <= openBody.range.last) throw ExportRenderException("邮件排版失败，请重试")

    val shift = if (s == 0.0) "0" else "-${exportCssNumber(s)}"
    val rangeCss = buildString {
        append("<style id=\"sx-custom-range-style\">")
        append("html{margin-top:0!important;padding-top:0!important}")
        append("html body{position:relative!important;top:${shift}px!important;left:0!important;right:auto!important;")
        append("width:auto!important;margin-left:0!important;margin-right:0!important;transform:none!important}")
        append("</style>")
    }

    val rebuilt = buildString(html.length + rangeCss.length + 64) {
        append(html, 0, openBody.range.last + 1)
        append(html, openBody.range.last + 1, closeBodyIdx)
        append(rangeCss)
        append("</body></html>")
    }
    val stamped = exportStampHtml(rebuilt, frozenFull.fingerprint, config.content, expectedLanguage)
    val m = Regex("<html\\b[^>]*>").find(stamped) ?: throw ExportRenderException("邮件排版失败，请重试")
    val finalHtml = stamped.substring(0, m.range.last) +
        " data-sx-start=\"${exportCssNumber(s)}\" data-sx-window-height=\"${exportCssNumber(h)}\">" +
        stamped.substring(m.range.last + 1)
    return ExportRangeDocument(
        html = finalHtml,
        warning = frozenFull.warning,
        content = config.content,
        scope = ExportScope.CUSTOM,
        language = expectedLanguage,
        fingerprint = frozenFull.fingerprint,
        selection = selection,
        expectedHeight = h,
        expectedWidth = ExportMetrics.CSS_WIDTH.toDouble(),
        expectedWindowTop = s,
        expectedWindowHeight = h,
    )
}

/**
 * 自定义窗口文档测量后的坐标/内容一致性复核；任何漂移、模式/语言不符或配对缺失均阻断重选，绝不静默拓宽。
 */
internal fun verifyCustomRangeLayout(
    layout: ExportRangeLayout,
    selection: ExportSelection,
    config: ExportConfig,
    language: String,
    referenceCssWidth: Double = ExportMetrics.CSS_WIDTH.toDouble(),
) {
    val s = selection.start
    val h = selection.end - selection.start
    val tol = 2.0
    if (layout.fingerprint != selection.fingerprint || selection.fingerprint.isBlank()) {
        throw ExportRenderException("导出内容指纹不一致，请重新选择范围")
    }
    if (layout.content != null && layout.content != config.content) {
        throw ExportRenderException("导出内容模式不一致，请重新选择范围")
    }
    if (language.isNotBlank() && layout.language.isNotBlank() &&
        !layout.language.equals(language, ignoreCase = true)
    ) {
        throw ExportRenderException("导出翻译语言不一致，请重新选择范围")
    }
    if (!layout.cssWidth.isFinite() || abs(layout.cssWidth - referenceCssWidth) > 1.0 || layout.cssWidth < referenceCssWidth - 1.0) {
        throw ExportRenderException("导出宽度与预览不一致，请重新选择范围")
    }
    if (layout.pendingImages > 0) {
        throw ExportRenderException("部分图片仍在加载，无法精确导出所选范围，请稍后重试")
    }
    if (layout.horizontalOverflow || layout.contentOverflowX || layout.viewportMismatch) {
        throw ExportRenderException("邮件内容横向溢出或视觉视口缩放与布局不一致，无法精确导出所选范围")
    }
    if (layout.fixedCount > 0 || layout.absoluteCount > 0 || layout.unsafePositioning) {
        throw ExportRenderException("邮件包含固定或不兼容定位元素，无法精确导出所选范围")
    }
    if (layout.pairInvalid) {
        throw ExportRenderException("双语段落配对信息已变化，请重新选择范围")
    }
    if (selection.expectedOccupied.isNotEmpty()) {
        // 预览占用坐标减去选区起点 start 即为独立窗口坐标；逐项 1.5 CSS px 容差容忍 Blink 1/64 像素网格与文字光栅差异。
        val expectedLocal = selection.expectedOccupied.map { ExportOccupiedRange(it.top - s, it.bottom - s) }
        val actualLocal = layout.occupied.filter { it.bottom > 0.0 && it.top < h }
        if (!occupiedListsMatch(expectedLocal, actualLocal, toleranceCss = 1.5)) {
            throw ExportRenderException("导出排版换行或元素位置与预览不一致，请重新选择范围")
        }
    }
    if (layout.windowTop != null && abs(layout.windowTop - selection.start) > tol) {
        throw ExportRenderException("导出窗口坐标不一致，请重新选择范围")
    }
    if (layout.windowHeight != null && abs(layout.windowHeight - h) > tol) {
        throw ExportRenderException("导出窗口高度不一致，请重新选择范围")
    }
    if (config.content == ExportContent.BILINGUAL) {
        if (selection.firstPair == null || selection.lastPair == null || selection.expectedPairs.isEmpty()) {
            throw ExportRenderException("双语选区缺少段落配对信息，请重新选择范围")
        }
        val firstId = selection.firstPair
        val lastId = selection.lastPair
        if (lastId < firstId) throw ExportRenderException("双语选区段号无效，请重新选择范围")
        val expectedById = selection.expectedPairs.associateBy { it.id }
        if (expectedById.keys.minOrNull() != firstId || expectedById.keys.maxOrNull() != lastId ||
            expectedById.size != (lastId - firstId + 1)
        ) {
            throw ExportRenderException("双语选区段号不连续，请重新选择范围")
        }
        val customPairs = layout.pairs.filter { it.id in firstId..lastId }
        if (customPairs.size != expectedById.size) {
            throw ExportRenderException("双语段落配对数量与预览不一致，请重新选择范围")
        }
        for (id in firstId..lastId) {
            val expectedPair = expectedById[id] ?: throw ExportRenderException("双语选区段号缺失，请重新选择范围")
            val found = layout.pairs.firstOrNull { it.id == id }
                ?: throw ExportRenderException("双语段落配对在导出排版中丢失，请重新选择范围")
            val expTop = expectedPair.top - s
            val expBottom = expectedPair.bottom - s
            if (abs(found.top - expTop) > tol || abs(found.bottom - expBottom) > tol) {
                throw ExportRenderException("双语段落边界与预览不一致，请重新选择范围")
            }
            if (found.top < -tol || found.bottom > h + tol) {
                throw ExportRenderException("双语段落超出所选范围，请重新选择")
            }
        }
    }
    if (layout.occupied.isEmpty()) {
        throw ExportRenderException("所选范围在导出文档中无有效内容，请重新选择")
    }
    var visible = 0.0
    for (o in layout.occupied) {
        if (o.bottom <= 0.0 || o.top >= h) continue
        visible += minOf(h, o.bottom) - maxOf(0.0, o.top)
    }
    if (visible < 1.0) {
        throw ExportRenderException("所选范围在导出文档中无有效内容，请重新选择")
    }
}
