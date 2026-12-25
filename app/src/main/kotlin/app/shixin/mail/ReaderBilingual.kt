package app.shixin.mail

/**
 * Pure helpers for the reader's bilingual projection.
 * Strictly local/read-only: never triggers translation requests or mutates translation state.
 */
internal data class ReaderBilingualGate(
    val html: String?,
    val usable: Boolean,
    val computing: Boolean = false,
)

/** Only complete Google or complete AI results are eligible for reader bilingual switching. */
internal fun readerBilingualResultUsable(
    googlePlan: GooglePlan?,
    googleResult: GoogleResult?,
    aiPlan: TextPlan?,
    aiValues: List<String>?,
    aiComplete: Boolean,
    bilingual: Boolean,
): Boolean {
    if (!bilingual) return false
    if (googlePlan != null || googleResult != null) {
        val p = googlePlan ?: return false
        val r = googleResult ?: return false
        return bilingualGoogleComplete(p, r)
    }
    if (aiPlan != null || aiValues != null) {
        val p = aiPlan ?: return false
        val v = aiValues ?: return false
        return aiComplete && bilingualAiValuesValid(p, v)
    }
    return false
}

/**
 * Builds an independent local bilingual HTML snapshot from baseContent (never mutating WebView
 * incremental TextNode indices). Returns html=null when bilingual is off, incomplete, or unpairable.
 */
internal fun resolveReaderBilingualHtml(
    baseContent: String,
    googlePlan: GooglePlan?,
    googleResult: GoogleResult?,
    aiPlan: TextPlan?,
    aiValues: List<String>?,
    aiComplete: Boolean,
    bilingual: Boolean,
): ReaderBilingualGate {
    if (!bilingual) return ReaderBilingualGate(null, false)
    if (googlePlan != null || googleResult != null) {
        val html = googleBilingualDocumentHtml(baseContent, googlePlan, googleResult)
        return ReaderBilingualGate(html, html != null)
    }
    if (aiPlan != null || aiValues != null) {
        val html = aiBilingualDocumentHtml(baseContent, aiPlan, aiValues, complete = aiComplete)
        return ReaderBilingualGate(html, html != null)
    }
    return ReaderBilingualGate(null, false)
}
