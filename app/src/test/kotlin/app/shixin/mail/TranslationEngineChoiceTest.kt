package app.shixin.mail

import org.junit.Assert.assertEquals
import org.junit.Test

class TranslationEngineChoiceTest {
    @Test fun firstSelectionAndDefaultGoogleBothRequireExplicitConsent() {
        for (current in listOf("ai", "google")) {
            assertEquals(TranslationEngineChoice.CONFIRM_GOOGLE,
                translationEngineChoice(current, "google", false, busy = false))
            assertEquals(TranslationEngineChoice.NONE,
                translationEngineChoice(current, "google", null, busy = false))
        }
    }

    @Test fun existingConsentAllowsDirectSwitchButNotDuplicateWrites() {
        assertEquals(TranslationEngineChoice.SAVE_GOOGLE,
            translationEngineChoice("ai", "google", true, busy = false))
        assertEquals(TranslationEngineChoice.NONE,
            translationEngineChoice("google", "google", true, busy = false))
    }

    @Test fun aiSelectionIsIndependentOfGoogleConsent() {
        for (consent in listOf(null, false, true)) {
            assertEquals(TranslationEngineChoice.SAVE_AI,
                translationEngineChoice("google", "ai", consent, busy = false))
            assertEquals(TranslationEngineChoice.NONE,
                translationEngineChoice("ai", "ai", consent, busy = false))
        }
    }

    @Test fun busyOrUnloadedPageCannotPromptOrWrite() {
        for (target in listOf("google", "ai")) {
            for (consent in listOf(false, true)) {
                assertEquals(TranslationEngineChoice.NONE,
                    translationEngineChoice(null, target, consent, busy = false))
                for (current in listOf("google", "ai")) {
                    assertEquals(TranslationEngineChoice.NONE,
                        translationEngineChoice(current, target, consent, busy = true))
                }
            }
        }
    }
}
