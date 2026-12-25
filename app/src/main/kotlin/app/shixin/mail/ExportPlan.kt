package app.shixin.mail

internal data class ExportSlice(
    val index: Int,
    val contentYPx: Int,
    val contentHeightPx: Int,
    val imageHeightPx: Int,
    val hasLogo: Boolean,
)

internal data class ExportPlan(
    val outputWidthPx: Int,
    val contentWidthPx: Int,
    val paddingPx: Int,
    val radiusPx: Int,
    val borderWidthPx: Float,
    val logoBandPx: Int,
    val totalContentHeightPx: Int,
    val slices: List<ExportSlice>,
)

/** contentHeightPx<=0 视为空内容仍给 1 片最小高度；需要图片数超过 MAX_IMAGES 时返回 null（调用方提示邮件过长）。 */
internal fun planExport(contentHeightPx: Int, config: ExportConfig): ExportPlan? {
    val outputWidth = ExportMetrics.outputWidth(config)
    val padding = ExportMetrics.paddingPx(outputWidth)
    val logoBand = if (config.showLogo) ExportMetrics.logoHeightPx(outputWidth) + padding else 0
    val chromeHeight = 2L * padding + logoBand
    val maxImageHeight = ExportMetrics.maxImageHeightPx(outputWidth).toLong()
    val maxSliceContent = maxImageHeight - chromeHeight
    if (maxSliceContent <= 0L) return null
    val total = contentHeightPx.coerceAtLeast(0)
    val needed = if (total == 0) 1L else (total.toLong() + maxSliceContent - 1L) / maxSliceContent
    if (needed > ExportMetrics.MAX_IMAGES) return null
    val slices = ArrayList<ExportSlice>(needed.toInt())
    var y = 0
    do {
        val h = minOf(maxSliceContent.toInt(), total - y).coerceAtLeast(0)
        slices += ExportSlice(
            index = slices.size,
            contentYPx = y,
            contentHeightPx = h,
            imageHeightPx = (chromeHeight + h).toInt(),
            hasLogo = config.showLogo,
        )
        y += h
    } while (y < total)
    return ExportPlan(
        outputWidthPx = outputWidth,
        contentWidthPx = ExportMetrics.contentWidthPx(outputWidth),
        paddingPx = padding,
        radiusPx = ExportMetrics.radiusPx(outputWidth),
        borderWidthPx = ExportMetrics.borderWidthPx(outputWidth),
        logoBandPx = logoBand,
        totalContentHeightPx = total,
        slices = slices,
    )
}

private val invalidStampChars = Regex("[^A-Za-z0-9_-]")

/** 单图 ["shixin-mail-<stamp>.png"]；多图 ["shixin-mail-<stamp>-1.png", ...]，非法字符替换为 '-'。 */
internal fun exportFileNames(stamp: String, imageCount: Int): List<String> {
    if (imageCount <= 0) return emptyList()
    val clean = stamp.replace(invalidStampChars, "-").ifEmpty { "export" }
    if (imageCount == 1) return listOf("shixin-mail-$clean.png")
    return List(imageCount) { i -> "shixin-mail-$clean-${i + 1}.png" }
}

/** 按运行标识生成全局唯一文件名前缀，避免同秒重生成/取消后互相覆盖。 */
internal fun exportRunStamp(nowMs: Long, runToken: Long): String =
    "r${runToken}_${nowMs.toString(36)}"

/**
 * 校验分片计划恰好、连续、无重叠无缺口地覆盖 [0, totalContentHeightPx)，且每片满足 8MP / 10000px 上限。
 * [drawOffsetYPx] 为分片正文 y 相对 WebView 绘制原点的偏移（独立自定义窗口文档已平移到 0，因此恒为 0）。
 */
internal fun isSlicePlanSeamless(plan: ExportPlan, config: ExportConfig): Boolean {
    val maxImg = ExportMetrics.maxImageHeightPx(plan.outputWidthPx)
    var cursor = 0
    plan.slices.forEachIndexed { idx, slice ->
        if (slice.index != idx) return false
        if (slice.contentYPx != cursor) return false
        if (slice.contentHeightPx < 0) return false
        if (slice.imageHeightPx <= 0 || slice.imageHeightPx > maxImg) return false
        if (slice.imageHeightPx.toLong() * plan.outputWidthPx.toLong() > ExportMetrics.MAX_BITMAP_PIXELS) return false
        cursor += slice.contentHeightPx
    }
    return cursor == plan.totalContentHeightPx
}

/**
 * 按可见占用块（文字行/图片/表格合并后的区间）顺序装箱生成分片，使中间接缝尽量落在内容块之间的空白处。
 * 超过单片容量的大块（如超长表格/大图）允许在内部按容量切分。严格保证：
 * - 总像素覆盖 [0, contentHeightPx) 连续、无重叠无缺口；
 * - 每片像素不超 8MP / 10000px 上限，片数不超过 [ExportMetrics.MAX_IMAGES]（否则返回 null 让上层提示过长）。
 * [occupiedCss] 为相对内容坐标原点（y=0）的 CSS 占用区间；[scale] 为 CSS px 到输出物理像素的实测比例。
 */
/**
 * 在给定边界 [minAllowed, maxAllowed] 内为 [ideal] 寻找最近的空白间隙切点。
 * 必须先把 ideal 夹取（clamp）到 [minAllowed, maxAllowed]，且所有候选点均严格限制在该区间内；
 * 找不到间隙时返回夹取后的 ideal（绝不越过 maxAllowed，避免整套分片计划被容量校验推翻）。
 */
internal fun nearestGapCutPx(
    ideal: Int,
    minAllowed: Int,
    maxAllowed: Int,
    inGap: (Int) -> Boolean,
): Int {
    if (minAllowed >= maxAllowed) return minAllowed
    val clampedIdeal = ideal.coerceIn(minAllowed, maxAllowed)
    if (inGap(clampedIdeal)) return clampedIdeal
    val maxDistance = maxOf(clampedIdeal - minAllowed, maxAllowed - clampedIdeal)
    var d = 1
    while (d <= maxDistance) {
        val lo = clampedIdeal - d
        if (lo >= minAllowed && inGap(lo)) return lo
        val hi = clampedIdeal + d
        if (hi <= maxAllowed && inGap(hi)) return hi
        d++
    }
    return clampedIdeal
}

internal fun planSnappedSlices(
    contentHeightPx: Int,
    config: ExportConfig,
    occupiedCss: List<ExportOccupiedRange>,
    scale: Double,
): ExportPlan? {
    val base = planExport(contentHeightPx, config) ?: return null
    if (!scale.isFinite() || scale <= 0.0 || occupiedCss.isEmpty() || base.totalContentHeightPx <= 0) return base
    val sliceCount = base.slices.size
    if (sliceCount <= 1) return base
    val total = base.totalContentHeightPx
    val chrome = 2L * base.paddingPx + base.logoBandPx
    val maxSliceContent = (ExportMetrics.maxImageHeightPx(base.outputWidthPx).toLong() - chrome).toInt()
    if (maxSliceContent <= 0) return null

    // 合并重叠/相接的占用区间并换算为物理像素，使用二分查找判断切点是否落在占用块内（O(log N)）。
    val merged = ArrayList<LongArray>()
    for (o in occupiedCss.sortedBy { it.top }) {
        if (!o.top.isFinite() || !o.bottom.isFinite() || o.bottom <= o.top) continue
        val s = (o.top * scale).toLong().coerceIn(0L, total.toLong())
        val e = (o.bottom * scale).toLong().coerceIn(0L, total.toLong())
        if (e <= s) continue
        if (merged.isEmpty()) {
            merged += longArrayOf(s, e)
        } else {
            val last = merged[merged.size - 1]
            if (s <= last[1]) { if (e > last[1]) last[1] = e } else merged += longArrayOf(s, e)
        }
    }
    if (merged.isEmpty()) return base
    val starts = LongArray(merged.size) { merged[it][0] }
    fun inGapPx(y: Int): Boolean {
        if (y <= 0 || y >= total) return false
        val py = y.toLong()
        var lo = 0
        var hi = starts.size - 1
        var best = -1
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            if (starts[mid] <= py) { best = mid; lo = mid + 1 } else hi = mid - 1
        }
        return best < 0 || merged[best][1] <= py
    }

    // 固定 sliceCount 均分理想切点，并严格用「当前切点后剩余片数」约束 [minCut, maxCut]，保证每片非空且不超容量。
    val cuts = IntArray(sliceCount + 1)
    cuts[0] = 0
    cuts[sliceCount] = total
    var prevCut = 0
    for (i in 1 until sliceCount) {
        val remainingSlices = sliceCount - i
        val minCut = maxOf(prevCut + 1, total - remainingSlices * maxSliceContent)
        val maxCut = minOf(prevCut + maxSliceContent, total - remainingSlices)
        if (minCut > maxCut) return base
        val ideal = (total.toLong() * i / sliceCount).toInt().coerceIn(minCut, maxCut)
        val cut = nearestGapCutPx(ideal, minCut, maxCut, ::inGapPx)
        cuts[i] = cut.coerceIn(prevCut + 1, prevCut + maxSliceContent)
        prevCut = cuts[i]
    }

    val slices = ArrayList<ExportSlice>(sliceCount)
    for (i in 0 until sliceCount) {
        val start = cuts[i]
        val end = cuts[i + 1]
        val h = end - start
        if (h <= 0 || h > maxSliceContent) return base
        slices += ExportSlice(
            index = i,
            contentYPx = start,
            contentHeightPx = h,
            imageHeightPx = (chrome + h).toInt(),
            hasLogo = config.showLogo,
        )
    }
    val result = base.copy(totalContentHeightPx = total, slices = slices)
    return if (result.totalContentHeightPx == total && isSlicePlanSeamless(result, config)) result else base
}
