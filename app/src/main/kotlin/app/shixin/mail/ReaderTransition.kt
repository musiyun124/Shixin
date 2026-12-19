package app.shixin.mail

/** Terminal translation states replace the reader page; non-terminal chunks only update the status bar. */
internal fun googleResultTerminal(result: GoogleResult?): Boolean =
    result == null || result.complete || result.failure != null ||
        (result.total > 0 && result.completed >= result.total)

/**
 * Whether a translation state may replace the visible reader HTML.
 * While a plan is active only terminal results may switch pages; clearing the plan always
 * restores the original body (the caller skips reloading when the HTML is unchanged).
 */
internal fun readerTranslationCommit(plan: GooglePlan?, result: GoogleResult?): Boolean =
    plan == null || googleResultTerminal(result)

/** A computed HTML may commit only if the result it was built from is still the latest result. */
internal fun readerResultCurrent(computed: GoogleResult?, latest: GoogleResult?): Boolean =
    computed == latest

/** Avoid reloading the WebView when the target HTML equals what is already displayed. */
internal fun readerContentChanged(current: String, next: String): Boolean = current != next
