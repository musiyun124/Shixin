package app.shixin.mail

/** Terminal translation states are the only ones allowed to swap the full reader page. */
internal fun googleResultTerminal(result: GoogleResult?): Boolean =
    result == null || result.complete || result.failure != null ||
        (result.total > 0 && result.completed >= result.total)

/**
 * Full-page fallback commit predicate. While a plan is active only terminal results may replace
 * the whole reader HTML; incremental in-place updates use [readerIncrementalCommit] instead.
 * Clearing the plan always restores the original body (the caller skips reloading when unchanged).
 */
internal fun readerTranslationCommit(plan: GooglePlan?, result: GoogleResult?): Boolean =
    plan == null || googleResultTerminal(result)

/** Incremental DOM updates may apply every completed chunk, including non-terminal results. */
internal fun readerIncrementalCommit(plan: GooglePlan?, result: GoogleResult?): Boolean =
    plan != null

/** A computed HTML/edits may commit only if the result it was built from is still latest. */
internal fun readerResultCurrent(computed: GoogleResult?, latest: GoogleResult?): Boolean =
    computed == latest

/** Avoid reloading the WebView when the target HTML equals what is already displayed. */
internal fun readerContentChanged(current: String, next: String): Boolean = current != next

internal const val READER_MIN_HEIGHT_DP = 80

/**
 * Converts a CSS-pixel content height measured inside the WebView into dp.
 * [scale] is WebView.scale (CSS px -> view px); when unavailable it falls back to [density].
 * The result is always clamped to [minDp]..[maxDp] so short mails stay visible and tall mails
 * cannot exceed the reader's height cap.
 */
internal fun readerHeightDp(
    cssScrollHeight: Double,
    scale: Float,
    density: Float,
    minDp: Int,
    maxDp: Int
): Int {
    val safeMin = minDp.coerceAtLeast(1)
    val safeMax = maxDp.coerceAtLeast(safeMin)
    if (!cssScrollHeight.isFinite() || cssScrollHeight <= 0.0) return safeMin
    val safeDensity = if (density.isFinite() && density > 0f) density.toDouble() else 1.0
    val safeScale = if (scale.isFinite() && scale > 0f) scale.toDouble() else safeDensity
    val raw = cssScrollHeight * safeScale / safeDensity
    if (!raw.isFinite() || raw <= 0.0) return safeMin
    val clamped = raw.coerceIn(safeMin.toDouble(), safeMax.toDouble())
    return kotlin.math.ceil(clamped).toInt().coerceIn(safeMin, safeMax)
}

/** Parses the numeric CSS height returned by WebView.evaluateJavascript; null on malformed values. */
internal fun parseReaderCssHeight(raw: String?): Double? {
    val text = raw?.trim()?.trim('"') ?: return null
    if (text.isEmpty() || text == "null" || text == "undefined") return null
    val value = text.toDoubleOrNull() ?: return null
    if (!value.isFinite() || value < 0.0) return null
    return value
}
