package app.shixin.mail

internal enum class ReaderTranslationMode { ORIGINAL, TRANSLATED, BILINGUAL }

/** Original is a temporary override, not a new preference for the next translation. */
internal val ReaderTranslationMode.bilingualPreference: Boolean?
    get() = when (this) {
        ReaderTranslationMode.ORIGINAL -> null
        ReaderTranslationMode.TRANSLATED -> false
        ReaderTranslationMode.BILINGUAL -> true
    }

internal fun readerTranslationVisible(role: ReaderPageRole, requested: Boolean, engine: String?): Boolean =
    role == ReaderPageRole.FULL && requested && (engine == "google" || engine == "ai")

/** Each opening is unique, even when reopening a picker on the same mail and language. */
internal class ReaderLanguageOpening(private val language: String) {
    fun changedLanguage(current: ReaderLanguageOpening?, index: Int): String? =
        TRANSLATION_LANGUAGES.getOrNull(index)?.takeIf { this === current && it != language }
}

/** A complete translation can support the bottom shortcut even when it cannot be paired. */
internal enum class ReaderTranslationReadiness {
    PENDING, COMPLETE, PAIRED;

    val complete get() = this != PENDING
    val expanded get() = this == PAIRED

    fun mode(original: Boolean, preferBilingual: Boolean): ReaderTranslationMode = when {
        complete && original -> ReaderTranslationMode.ORIGINAL
        expanded && preferBilingual -> ReaderTranslationMode.BILINGUAL
        else -> ReaderTranslationMode.TRANSLATED
    }
}

/** The live status already excludes running, failed, paused, skipped and unconsented results. */
internal fun readerTranslationReadiness(
    phase: GoogleStatusPhase?,
    canPair: () -> Boolean,
): ReaderTranslationReadiness = when {
    phase != GoogleStatusPhase.COMPLETE -> ReaderTranslationReadiness.PENDING
    canPair() -> ReaderTranslationReadiness.PAIRED
    else -> ReaderTranslationReadiness.COMPLETE
}
