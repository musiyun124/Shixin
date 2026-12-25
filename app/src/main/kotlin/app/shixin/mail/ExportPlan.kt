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
