package app.shixin.mail

internal enum class TranslationEngineChoice { NONE, SAVE_AI, SAVE_GOOGLE, CONFIRM_GOOGLE }

/** A default Google engine is not consent. Only a successful read can resolve a Google choice. */
internal fun translationEngineChoice(
    current: String?, requested: String, googleConsent: Boolean?, busy: Boolean,
): TranslationEngineChoice = when {
    busy || current == null -> TranslationEngineChoice.NONE
    requested == "ai" && current != "ai" -> TranslationEngineChoice.SAVE_AI
    requested != "google" || googleConsent == null -> TranslationEngineChoice.NONE
    !googleConsent -> TranslationEngineChoice.CONFIRM_GOOGLE
    current == "google" -> TranslationEngineChoice.NONE
    else -> TranslationEngineChoice.SAVE_GOOGLE
}
