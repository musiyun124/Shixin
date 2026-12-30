package app.shixin.mail

/**
 * Prefer a fixed compact header only with enough room for meaningful body input.
 * The baseline reserves 160dp (header plus at least a 48dp body target and slack).
 * Scale it conservatively for larger text and narrower equal-width action slots;
 * below that threshold the entire content shares one scroll viewport instead.
 * This is a layout policy, not a claim to measure platform font metrics.
 */
internal fun pageLimitScrollHeader(availableHeightDp: Float, availableWidthDp: Float, fontScale: Float): Boolean {
    if (!availableHeightDp.isFinite() || availableHeightDp <= 0f) return true
    if (!availableWidthDp.isFinite() || availableWidthDp <= 0f) return true
    val textScale = if (fontScale.isFinite()) fontScale.coerceAtLeast(1f) else 1f
    val widthScale = (320f / availableWidthDp).coerceAtLeast(1f)
    val minimumFixedHeight = 160f * textScale * widthScale
    return availableHeightDp < minimumFixedHeight
}
