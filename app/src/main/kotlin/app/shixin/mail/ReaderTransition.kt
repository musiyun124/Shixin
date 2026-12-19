package app.shixin.mail

/** Duration of the reader WebView cross-fade between original and translated HTML. */
internal const val READER_CROSSFADE_MS = 220

/** Minimum interval between non-terminal translation HTML refreshes while chunks stream in. */
internal const val READER_TRANSLATION_REFRESH_MS = 350L

/** Terminal translation states refresh the reader immediately; progress updates are coalesced. */
internal fun googleResultTerminal(result: GoogleResult?): Boolean =
    result == null || result.complete || result.failure != null ||
        (result.total > 0 && result.completed >= result.total)

/** Remaining throttle delay before the next non-terminal translation HTML refresh. */
internal fun readerRefreshDelay(lastUpdateMs: Long, nowMs: Long, terminal: Boolean): Long =
    if (terminal) 0L else (READER_TRANSLATION_REFRESH_MS - (nowMs - lastUpdateMs)).coerceAtLeast(0L)
