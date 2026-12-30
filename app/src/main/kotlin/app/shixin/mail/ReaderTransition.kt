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

/** A deadline stops polling; it is not evidence that a layer is readable. */
internal fun readerHeightWaitExpired(elapsedMs: Long, maxWaitMs: Long): Boolean =
    elapsedMs >= maxWaitMs

/** Zero-height reveal wait is a fallback, not the normal first-screen path. */
internal const val READER_REVEAL_ZERO_WAIT_MS = 480L
internal const val READER_REVEAL_ZERO_POLL_MS = 32L
internal const val READER_HEIGHT_MONITOR_MS = 2_000L
internal const val READER_HEIGHT_MONITOR_POLL_MS = 120L
internal const val READER_LAYER_READY_TIMEOUT_MS = 12_000L

/** A measured WebView height is usable as soon as it is positive; no stability streak is needed. */
internal fun readerValidHeightPx(heightPx: Int): Boolean = heightPx > 0

/**
 * One-off fallback height only for a zero-height WRAP_CONTENT WebView. A positive measured
 * height wins immediately so normal mails reveal without waiting for height sampling.
 */
internal fun readerRevealFallbackDp(
    measuredHeightPx: Int,
    contentHeightPx: Int,
    density: Float,
    minDp: Int,
    maxDp: Int,
): Int = if (measuredHeightPx > 0) 0 else readerFallbackHeightDp(contentHeightPx, density, minDp, maxDp)

internal enum class ReaderHeightAction { WAIT, REVEAL, DISCARD }

internal fun readerHeightAction(heightPx: Int, fallbackDp: Int, elapsedMs: Long): ReaderHeightAction = when {
    readerValidHeightPx(heightPx) || fallbackDp > 0 -> ReaderHeightAction.REVEAL
    readerHeightWaitExpired(elapsedMs, READER_REVEAL_ZERO_WAIT_MS) -> ReaderHeightAction.DISCARD
    else -> ReaderHeightAction.WAIT
}

/** Keep the DOM's edit state and monotonic script revision with its identity, not the latest load. */
internal class ReaderBaseVariant(val render: RenderedMail, val size: Int, val viewport: String, val dark: Boolean) {
    var applied = false
    var touched = false
    private var revision = 0
    fun nextRevision(): Int = ++revision

    fun matches(size: Int, viewport: String, dark: Boolean, reloadTick: Int): Boolean =
        this.size == size && this.viewport == viewport && this.dark == dark && reloadTick == 0
}

/** Only roll back a render upgrade. A failed reload of the same render must not trigger another. */
internal fun readerUpgradeRollback(failed: ReaderBaseVariant, visible: ReaderBaseVariant?): ReaderBaseVariant? =
    visible?.takeIf { it.render != failed.render }

/** Bounded post-reveal height recheck for late layout growth (long tables, images, fonts). */
internal fun readerHeightMonitorExpired(
    elapsedMs: Long,
    maxMs: Long = READER_HEIGHT_MONITOR_MS,
): Boolean = elapsedMs >= maxMs

/**
 * Selects the rendered content shown by the reader. A complete remote-image render always wins
 * when available; while it is pending or unavailable, the local render (or the safe local
 * preview) stays readable instead of being replaced by an empty loading state.
 */
internal fun readerDisplayedRender(
    remote: Boolean,
    remoteLoaded: RenderedMail?,
    localLoaded: RenderedMail?,
    preview: RenderedMail?,
): RenderedMail? = when {
    remote && remoteLoaded != null -> remoteLoaded
    localLoaded != null -> localLoaded
    else -> preview
}

/** Called only after loading has settled and no visible content remains. */
internal enum class ReaderMissingPage { BLOCKED, MANUAL, IMAGE_FAILED, FAILED, EMPTY }

internal fun readerMissingPage(
    policy: Int, remote: Boolean, hasRemoteImages: Boolean, localFailed: Boolean,
): ReaderMissingPage = when {
    readerBlockedImagesNoteVisible(policy, remote, hasRemoteImages, renderedHasContent = false) -> ReaderMissingPage.BLOCKED
    readerManualImageActionAllowed(policy, remote, hasRemoteImages) -> ReaderMissingPage.MANUAL
    readerNeedsRemoteRender(remote, hasRemoteImages) -> ReaderMissingPage.IMAGE_FAILED
    localFailed -> ReaderMissingPage.FAILED
    else -> ReaderMissingPage.EMPTY
}

/** A single slow-load hint is allowed only when no readable content is displayed yet. */
internal fun readerSlowLoadHintActive(
    hasVisibleContent: Boolean,
    pending: Boolean,
    fromCache: Boolean,
): Boolean = pending && !hasVisibleContent && !fromCache

/** Delay before showing the slow-load hint so fast/cached loads never flash it. */
internal const val READER_LOADING_HINT_DELAY_MS = 300L

/** Cache hits must not flash a pending hint. */
internal fun readerPendingHintActive(pending: Boolean, fromCache: Boolean): Boolean =
    pending && !fromCache

/** The loading hint is visible only after a pending load has lasted at least [delayMs]. */
internal fun readerLoadingVisible(
    elapsedMs: Long,
    delayMs: Long = READER_LOADING_HINT_DELAY_MS
): Boolean = elapsedMs >= delayMs
