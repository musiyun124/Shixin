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
