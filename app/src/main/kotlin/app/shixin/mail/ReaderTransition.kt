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

/**
 * One-off fallback height for very short HTML pages whose WRAP_CONTENT WebView measures as zero.
 *
 * `WebView.getContentHeight()` returns the document height in physical pixels, so it is divided
 * by the display density to get dp, plus a 2dp buffer for the last line, then clamped to
 * [minDp]..[maxDp]. Returns 0 when the height is unusable so the caller keeps the normal
 * wrap_content path (and the 80dp minimum container) without changing normal mails.
 */
internal fun readerFallbackHeightDp(
    contentHeightPx: Int,
    density: Float,
    minDp: Int,
    maxDp: Int
): Int {
    val safeMin = minDp.coerceAtLeast(1)
    val safeMax = maxDp.coerceAtLeast(safeMin)
    if (contentHeightPx <= 0) return 0
    if (!density.isFinite() || density <= 0f) return 0
    val dp = (contentHeightPx / density).toInt() + 2
    return dp.coerceIn(safeMin, safeMax)
}
