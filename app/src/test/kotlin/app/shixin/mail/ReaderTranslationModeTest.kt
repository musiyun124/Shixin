package app.shixin.mail

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReaderTranslationModeTest {
    @Test fun onlyRequestedSettledReaderShowsThePicker() {
        val full = readerPageRole("reader", 12L, 12L, 1, 1, 3)
        val adjacent = readerPageRole("reader", 12L, 13L, 1, 2, 3)
        val changed = readerPageRole("reader", 12L, 13L, 2, 2, 3)
        val offRoute = readerPageRole("translation", 12L, 12L, 1, 1, 3)
        for (engine in listOf("google", "ai")) {
            assertTrue(readerTranslationVisible(full, true, engine))
            assertFalse(readerTranslationVisible(full, false, engine))
            assertFalse(readerTranslationVisible(adjacent, true, engine))
            assertFalse(readerTranslationVisible(changed, true, engine))
            assertFalse(readerTranslationVisible(offRoute, true, engine))
        }
        assertFalse(readerTranslationVisible(full, true, null))
        assertFalse(readerTranslationVisible(full, true, "unsupported"))
    }

    @Test fun terminalProgressDoesNotExpandWhileRunningOrWhenPausedSkippedFailedOrDenied() {
        val result = GoogleResult("signature", "", "您好", 1, 1, mapOf(0 to "您好"))
        val phases = listOf(
            null, // waiting for consent
            googleStatusModel(false, result, "", true, false).phase,
            googleStatusModel(true, result, "", true, true).phase,
            googleStatusModel(false, result, "error", true, true).phase,
            googleStatusModel(false, null, "", false, true).phase,
            aiStatusModel(true, true, 2, 2, "", true, false, "英语").phase,
            aiStatusModel(false, true, 2, 2, "", true, true, "英语").phase,
            aiStatusModel(false, true, 2, 2, "error", true, false, "英语").phase,
        )
        for (phase in phases) {
            val state = readerTranslationReadiness(phase) { error("Premature pairing check for $phase") }
            assertFalse(state.complete)
            assertFalse(state.expanded)
            assertEquals(ReaderTranslationMode.TRANSLATED, state.mode(original = true, preferBilingual = true))
        }
    }

    @Test fun cachedGoogleTranslationStillNeedsTheRightSignatureAndEveryChunk() {
        val plan = GooglePlan(emptyList(), listOf(GooglePiece("Hello", true)))
        val encoded = GoogleResult(googlePlanSignature(plan), "", "你好", 1, 1, mapOf(0 to "你好")).encode()
        val cached = requireNotNull(decodeGoogleResult(plan, encoded))
        fun readiness(result: GoogleResult, loaded: Boolean = true) =
            readerTranslationReadiness(googleStatusModel(false, result, "", true, true).phase) {
                readerBilingualSwitchAvailable(true, loaded, true, false, plan, result, null, null, false, false, "", "")
            }
        assertTrue(readiness(cached).expanded)
        assertFalse(readiness(cached, loaded = false).expanded)
        assertFalse(readiness(cached.copy(completed = 0)).complete)
        assertFalse(readiness(cached.copy(failure = GoogleFailure.NETWORK)).complete)
        val differentLanguage = googlePlanSignature(plan.copy(targetLanguage = "ja"))
        for (invalid in listOf(cached.copy(signature = differentLanguage), cached.copy(chunks = emptyMap()),
            cached.copy(chunks = mapOf(0 to " ")))) {
            val state = readiness(invalid)
            assertFalse(state.expanded)
            // Preserve the old two-way bottom shortcut, without offering bilingual rendering.
            assertTrue(state.complete)
            assertEquals(ReaderTranslationMode.ORIGINAL, state.mode(true, true))
            assertEquals(ReaderTranslationMode.TRANSLATED, state.mode(false, true))
        }
    }

    @Test fun aiPairingRequiresACompletePlanAndAllTranslatableValues() {
        val plan = TextPlan.make("Hello\nWorld", null)
        fun readiness(values: List<String>, complete: Boolean = true) = readerTranslationReadiness(
            aiStatusModel(false, complete, values.size, 2, "", true, false, "简体中文").phase
        ) {
            readerBilingualSwitchAvailable(true, true, false, true, null, null, plan, values, complete, false, "", "")
        }
        val values = listOf("你好", "世界")
        assertTrue(readiness(values).expanded)
        assertFalse(readiness(values, complete = false).expanded)
        assertFalse(readiness(values.dropLast(1)).expanded)
        assertFalse(readiness(listOf("你好", "")).expanded)
    }

    @Test fun originalAndLanguageChangeDoNotOverwriteTheBilingualPreference() {
        val paired = readerTranslationReadiness(GoogleStatusPhase.COMPLETE) { true }
        val pending = readerTranslationReadiness(GoogleStatusPhase.TRANSLATING) { false }
        val preferred = requireNotNull(ReaderTranslationMode.BILINGUAL.bilingualPreference)
        val original = paired.mode(original = true, preferBilingual = preferred)
        assertEquals(ReaderTranslationMode.ORIGINAL, original)
        assertNull(original.bilingualPreference)
        val retained = original.bilingualPreference ?: preferred
        assertEquals(ReaderTranslationMode.TRANSLATED, pending.mode(false, retained))
        assertEquals(ReaderTranslationMode.BILINGUAL, paired.mode(false, retained))
        val translated = requireNotNull(ReaderTranslationMode.TRANSLATED.bilingualPreference)
        assertEquals(ReaderTranslationMode.TRANSLATED, paired.mode(false, translated))
    }

    @Test fun staleOrUnchangedLanguageChoiceCannotRestartOrPersist() {
        val english = TRANSLATION_LANGUAGES.indexOf("英语")
        val opening = ReaderLanguageOpening("简体中文")
        val reopened = ReaderLanguageOpening("简体中文")
        assertNull(opening.changedLanguage(null, english))
        assertNull(opening.changedLanguage(reopened, english))
        assertNull(opening.changedLanguage(opening, TRANSLATION_LANGUAGES.indexOf("简体中文")))
        assertNull(opening.changedLanguage(opening, -1))
        assertEquals("英语", reopened.changedLanguage(reopened, english))
    }
}
