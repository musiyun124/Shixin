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

/**
 * Consecutive height-sample gate for the reader WebView before its first reveal.
 *
 * A WRAP_CONTENT height can keep growing after onPageFinished while long tables, fonts or
 * data-URL images finish laying out. Only a positive height repeated [required] times in a
 * row is considered stable; zero/negative heights are rejected and reset the streak.
 */
internal class ReaderHeightStability(private val required: Int = 3) {
    private val needed = required.coerceAtLeast(1)
    private var lastHeightPx = 0
    private var streak = 0

    fun observe(heightPx: Int): Boolean {
        if (heightPx <= 0) {
            lastHeightPx = 0
            streak = 0
            return false
        }
        if (heightPx == lastHeightPx) {
            streak++
        } else {
            lastHeightPx = heightPx
            streak = 1
        }
        return streak >= needed
    }
}

/** True once the reveal height-stability wait reaches its cap; reveal at the current height. */
internal fun readerHeightWaitExpired(elapsedMs: Long, maxWaitMs: Long): Boolean =
    elapsedMs >= maxWaitMs

/** Delay before showing the "正在排版…" hint so fast/cached loads never flash it. */
internal const val READER_LOADING_HINT_DELAY_MS = 300L

/**
 * Cached renders (memory or disk hit) never show the "正在排版…" hint again: the layout
 * WebView still has to load its HTML, but re-opening an already rendered mail should not
 * flash a layout placeholder while that happens. Only genuinely fresh renders show it
 * once they exceed the delay threshold.
 */
internal fun readerPendingHintActive(pending: Boolean, fromCache: Boolean): Boolean =
    pending && !fromCache

/** The loading hint is visible only after a pending load has lasted at least [delayMs]. */
internal fun readerLoadingVisible(
    elapsedMs: Long,
    delayMs: Long = READER_LOADING_HINT_DELAY_MS
): Boolean = elapsedMs >= delayMs
