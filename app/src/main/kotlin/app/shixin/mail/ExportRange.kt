package app.shixin.mail

import java.security.MessageDigest
import java.util.Locale
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

internal class ExportRenderException(message: String) : Exception(message)

internal enum class ExportScope { FULL, BODY, CUSTOM }

/**
 * 自定义导出选区：[start, end) 为对应 content 模式「完整含头导出文档」的 CSS y 坐标（左闭右开）。
 * [fingerprint] 绑定生成该选区的冻结预览内容；[firstPair]/[lastPair] 为覆盖到的 data-sx-pair 段号。
 * 尾字段（均有默认值）用于输出前复核预览与导出的模式、语言与排版尺寸未漂移。
 */
internal data class ExportSelection(
    val start: Double,
    val end: Double,
    val fingerprint: String,
    val firstPair: Int? = null,
    val lastPair: Int? = null,
    val documentHeight: Double? = null,
    val documentWidth: Double? = null,
    val language: String? = null,
    val content: ExportContent? = null,
    val expectedBodyTop: Double? = null,
    val expectedPairs: List<ExportPairBounds> = emptyList(),
    val expectedOccupied: List<ExportOccupiedRange> = emptyList(),
)

internal data class ExportPairBounds(val id: Int, val top: Double, val bottom: Double)

internal data class ExportOccupiedRange(val top: Double, val bottom: Double)

internal const val EXPORT_RANGE_MIN_SPAN_CSS = 2.0
internal const val EXPORT_MIN_COVERAGE_CSS = 1.0
internal const val EXPORT_BILINGUAL_UNAVAILABLE_REASON = "双语译文缺失或配对不可靠，未回退原文；请先在阅读页完成翻译"
internal const val EXPORT_BILINGUAL_UNPAIRED_REASON = "双语段落配对信息缺失或不可靠，请先在阅读页重新生成完整双语译文"
internal const val EXPORT_TRANSLATED_UNAVAILABLE_REASON = "译文缺失或内容已变化，请先在阅读页重新翻译"

internal data class ExportRangeLayout(
    val height: Double,
    val width: Double,
    val fingerprint: String,
    val anchors: List<Double>,
    val pairs: List<ExportPairBounds>,
    val occupied: List<ExportOccupiedRange> = emptyList(),
    val bodyTop: Double = 0.0,
    val bodyBottom: Double = height,
    val cssWidth: Double = width,
    val scale: Double = 1.0,
    val content: ExportContent? = null,
    val language: String = "",
    val missingImages: Int = 0,
    val pendingImages: Int = 0,
    val fixedCount: Int = 0,
    val absoluteCount: Int = 0,
    val pairInvalid: Boolean = false,
    val unsafePositioning: Boolean = false,
    val warning: String? = null,
    val windowTop: Double? = null,
    val windowHeight: Double? = null,
    val visualViewportWidth: Double? = null,
    val innerWidthCss: Double = cssWidth,
    val scrollWidthCss: Double = cssWidth,
    val maxRightCss: Double = cssWidth,
    val horizontalOverflow: Boolean = false,
    val contentOverflowX: Boolean = false,
    val viewportMismatch: Boolean = false,
) {
    private val anchorsValid: Boolean
        get() {
            var prev = -1.0
            for (a in anchors) {
                if (!a.isFinite() || a < 0.0 || a > height) return false
                if (prev >= 0.0 && a <= prev) return false
                prev = a
            }
            return true
        }

    private val pairsValid: Boolean
        get() {
            val sorted = pairs.sortedBy { it.top }
            var lastId = 0
            var lastBottom = -1.0
            for (p in sorted) {
                if (p.id <= 0) return false
                if (!p.top.isFinite() || !p.bottom.isFinite()) return false
                if (p.top < 0.0 || p.bottom > height + 0.01 || p.bottom <= p.top) return false
                if (lastBottom >= 0.0 && p.top < lastBottom - 0.5) return false
                lastId = max(lastId, p.id)
                lastBottom = max(lastBottom, p.bottom)
            }
            val ids = pairs.map { it.id }
            return ids.size == ids.toSet().size
        }

    fun isRangeValid(start: Double, end: Double): Boolean {
        if (!height.isFinite() || height <= 0.0 || !width.isFinite() || width <= 0.0) return false
        if (!start.isFinite() || !end.isFinite()) return false
        if (start < 0.0 || end > height || start >= end) return false
        if (!anchorsValid) return false
        if (end - start < EXPORT_RANGE_MIN_SPAN_CSS) return false
        val spans = occupied
        if (spans.isEmpty()) return false
        var covered = 0.0
        for (o in spans) {
            if (!o.top.isFinite() || !o.bottom.isFinite() || o.bottom <= o.top) return false
            if (o.bottom <= start || o.top >= end) continue
            covered += min(end, o.bottom) - max(start, o.top)
            if (covered >= EXPORT_MIN_COVERAGE_CSS) return true
        }
        return false
    }

    fun touchingPairs(start: Double, end: Double): List<ExportPairBounds> {
        if (!start.isFinite() || !end.isFinite()) return emptyList()
        return pairs.filter { it.top.isFinite() && it.bottom.isFinite() && min(end, it.bottom) - max(start, it.top) > 1e-4 }
    }

    fun accepts(start: Double, end: Double, bilingual: Boolean): Boolean {
        if (!isRangeValid(start, end)) return false
        if (unsafePositioning || fixedCount > 0 || absoluteCount > 0) return false
        if (!pairsValid) return false
        if (bilingual) {
            if (pairInvalid || pairs.isEmpty()) return false
            val touching = touchingPairs(start, end)
            if (touching.isEmpty()) return false
            return touching.all { it.top >= start && it.bottom <= end }
        }
        return true
    }

    fun selection(start: Double, end: Double, bilingual: Boolean): ExportSelection? {
        if (!accepts(start, end, bilingual)) return null
        val touching = touchingPairs(start, end).map { it.id }
        val qs = quantizeCssYInward(start, isEnd = false)
        val qe = quantizeCssYInward(end, isEnd = true)
        val useQ = qe > qs && qe - qs >= EXPORT_RANGE_MIN_SPAN_CSS
        return ExportSelection(
            start = if (useQ) qs else start,
            end = if (useQ) qe else end,
            fingerprint = fingerprint,
            firstPair = touching.minOrNull(),
            lastPair = touching.maxOrNull(),
            documentHeight = height,
            documentWidth = width,
            language = language.takeIf { it.isNotBlank() },
            content = content,
            expectedBodyTop = bodyTop,
            expectedPairs = touchingPairs(start, end),
            expectedOccupied = occupied.filter { it.bottom > start && it.top < end },
        )
    }
}

internal data class ExportRangeDocument(
    val html: String,
    val warning: String? = null,
    val content: ExportContent = ExportContent.ORIGINAL,
    val scope: ExportScope = ExportScope.FULL,
    val language: String = "",
    val fingerprint: String = "",
    val selection: ExportSelection? = null,
    val expectedHeight: Double? = null,
    val expectedWidth: Double? = null,
    val expectedWindowTop: Double? = null,
    val expectedWindowHeight: Double? = null,
)

/** 自定义窗口内某分片的精确 CSS 区间（相对选区起点，未向外取整，接缝严格相邻）。 */
internal data class ExportSliceCssSpan(val startCss: Double, val endCss: Double)

internal fun exportSliceCssSpan(slice: ExportSlice, scale: Double): ExportSliceCssSpan {
    require(scale.isFinite() && scale > 0.0) { "导出缩放无效" }
    return ExportSliceCssSpan(
        startCss = slice.contentYPx.toDouble() / scale,
        endCss = (slice.contentYPx.toLong() + slice.contentHeightPx.toLong()).toDouble() / scale,
    )
}

/** 单片像素上限与最多 12 片折算成的 CSS 最大可选高度（用于预览提前提示，不改换行）。 */
internal fun maxExportRangeCssHeight(config: ExportConfig): Double {
    val outputWidth = ExportMetrics.outputWidth(config)
    val contentWidth = ExportMetrics.contentWidthPx(outputWidth)
    if (contentWidth <= 0) return 0.0
    val maxImg = ExportMetrics.maxImageHeightPx(outputWidth).toLong()
    val logoBand = if (config.showLogo) ExportMetrics.logoHeightPx(outputWidth) + ExportMetrics.paddingPx(outputWidth) else 0
    val maxSliceContent = maxImg - (2L * ExportMetrics.paddingPx(outputWidth) + logoBand)
    if (maxSliceContent <= 0L) return 0.0
    val totalPx = maxSliceContent * ExportMetrics.MAX_IMAGES
    val scale = contentWidth.toDouble() / ExportMetrics.CSS_WIDTH.toDouble()
    return (totalPx - 1L).toDouble() / scale
}

internal fun exportFingerprint(vararg parts: String): String {
    val digest = MessageDigest.getInstance("SHA-256")
    for (part in parts) {
        digest.update(part.toByteArray(Charsets.UTF_8))
        digest.update(0)
    }
    return digest.digest().joinToString("") { "%02x".format(Locale.US, it.toInt() and 0xff) }
}

internal fun exportContentWarning(config: ExportConfig, translation: ExportTranslationContent?): String? =
    when (config.content) {
        ExportContent.ORIGINAL -> null
        ExportContent.BILINGUAL -> {
            val bi = translation?.bilingualBodyHtml
            when {
                bi.isNullOrBlank() -> EXPORT_BILINGUAL_UNAVAILABLE_REASON
                !bi.contains("data-sx-pair=") -> EXPORT_BILINGUAL_UNPAIRED_REASON
                else -> null
            }
        }
        ExportContent.TRANSLATED ->
            if (translation?.translatedBodyHtml.isNullOrBlank()) EXPORT_TRANSLATED_UNAVAILABLE_REASON else null
    }

internal fun exportContentModeToken(content: ExportContent): String = when (content) {
    ExportContent.ORIGINAL -> "original"
    ExportContent.BILINGUAL -> "bilingual"
    ExportContent.TRANSLATED -> "translated"
}

internal fun exportParseContentMode(token: String?): ExportContent? = when (token) {
    "original" -> ExportContent.ORIGINAL
    "bilingual" -> ExportContent.BILINGUAL
    "translated" -> ExportContent.TRANSLATED
    else -> null
}

/** 将 CSS y 向内归一到 1/64 CSS px（Blink LayoutUnit 分辨率）：起点向上取整、终点向下取整，绝不超出原选区。 */
internal fun quantizeCssYInward(cssY: Double, isEnd: Boolean): Double {
    if (!cssY.isFinite()) return 0.0
    val units = cssY * 64.0
    val q = if (isEnd) kotlin.math.floor(units + 1e-6) else kotlin.math.ceil(units - 1e-6)
    return q / 64.0
}

/**
 * 把 occupied 区间按容差 [toleranceCss] 聚类后逐项比对两个列表是否一致。
 * 用于二次测量：抗 Blink 1/64px 浮点量化误差与边框合并微差，但大于容差的排版/换行漂移仍阻断。
 */
internal fun occupiedListsMatch(
    expected: List<ExportOccupiedRange>,
    actual: List<ExportOccupiedRange>,
    toleranceCss: Double,
): Boolean {
    val eps = toleranceCss.coerceAtLeast(0.02)
    fun clean(list: List<ExportOccupiedRange>): List<ExportOccupiedRange> =
        list.filter { it.top.isFinite() && it.bottom.isFinite() && it.bottom > it.top }
            .sortedWith(compareBy({ it.top }, { it.bottom }))
    val a = clean(expected)
    val b = clean(actual)
    if (a.size != b.size) return false
    for (i in a.indices) {
        if (kotlin.math.abs(a[i].top - b[i].top) > eps) return false
        if (kotlin.math.abs(a[i].bottom - b[i].bottom) > eps) return false
    }
    return true
}

internal fun exportOccupiedSignature(occupied: List<ExportOccupiedRange>): String {
    val sorted = occupied
        .filter { it.bottom.isFinite() && it.top.isFinite() && it.bottom > it.top }
        .sortedWith(compareBy({ it.top }, { it.bottom }))
    val sb = StringBuilder(sorted.size * 24)
    for (o in sorted) {
        sb.append(String.format(Locale.US, "%.4f,%.4f;", o.top, o.bottom))
    }
    return exportFingerprint("sx-occ-v1", sb.toString())
}

/** CUSTOM 选区物理像素高度：向内 floor，绝不多导出选区之外的像素。 */
internal fun exportCustomHeightPx(spanCss: Double, scale: Double): Int {
    if (!spanCss.isFinite() || spanCss <= 0.0 || !scale.isFinite() || scale <= 0.0) return 1
    return floor(spanCss * scale + 1e-6).coerceIn(1.0, Int.MAX_VALUE.toDouble()).toInt()
}

/** FULL/BODY 完整内容物理像素高度：向外 ceil，避免最后一行小数像素被截断丢失。 */
internal fun exportFullHeightPx(heightCss: Double, scale: Double): Int {
    if (!heightCss.isFinite() || heightCss <= 0.0 || !scale.isFinite() || scale <= 0.0) return 1
    return ceil(heightCss * scale - 1e-6).coerceIn(1.0, Int.MAX_VALUE.toDouble()).toInt()
}

internal fun exportCssNumber(value: Double): String {
    val v = if (value.isFinite()) value else 0.0
    return String.format(Locale.US, "%.6f", v).trimEnd('0').trimEnd('.').ifEmpty { "0" }
}
