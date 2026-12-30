package app.shixin.mail

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Pure UI policy regression tests; no Android UI/network or vault is needed. */
class AiSettings165RegressionTest {
    @Test fun thinkingLabelsDistinguishModelDefaultWithoutChangingValues() {
        val valuesBefore = THINKING_LEVELS.map { it.first }
        assertEquals("模型默认", aiThinkingStrengthLabel("default"))
        assertEquals("关闭", aiThinkingStrengthLabel("off"))
        assertEquals("最高", aiThinkingStrengthLabel("max"))
        THINKING_LEVELS.filter { it.first != "default" }.forEach { (value, label) ->
            assertEquals(label, aiThinkingStrengthLabel(value))
        }
        assertEquals(valuesBefore, THINKING_LEVELS.map { it.first })
        assertEquals("default", normalizeThinking("default"))
    }

    @Test fun initialAndCleanPromptDraftsFollowSavedPrompt() {
        assertEquals("saved", translationPromptDraftAfterReload(null, "old", "saved"))
        assertEquals("saved", translationPromptDraftAfterReload("old", "old", "saved"))
    }

    @Test fun unsavedCustomDraftSurvivesPresetRoundTripAndReload() {
        var draft = translationPromptDraftAfterReload("unsaved custom", "saved", "saved")
        draft = translationPromptDraftAfterReload(draft, "saved", "saved")
        assertEquals("unsaved custom", draft)
        assertEquals("unsaved custom", translationPromptDraftAfterReload(draft, "saved", "external update"))
    }

    @Test fun intentionallyEmptyAndWhitespaceDraftsAreNotReinitialisedWhenHidden() {
        assertEquals("", translationPromptDraftAfterReload("", "saved", "saved"))
        assertEquals("  ", translationPromptDraftAfterReload("  ", "saved", "saved"))
        assertEquals("", translationPromptDraftAfterReload("", "saved", "external update"))
    }

    @Test fun onlyVisibleIdleCustomAiDraftsAreEligibleToSave() {
        assertTrue(shouldSaveTranslationPrompt(TRANSLATION_STYLE_CUSTOM, "ai", false, "edited", "saved"))
        assertFalse(shouldSaveTranslationPrompt(TRANSLATION_STYLE_DEFAULT, "ai", false, "edited", "saved"))
        TRANSLATION_STYLE_PRESETS.forEach { (style, _) ->
            assertFalse(shouldSaveTranslationPrompt(style, "ai", false, "edited", "saved"))
        }
        assertFalse(shouldSaveTranslationPrompt(TRANSLATION_STYLE_CUSTOM, null, false, "edited", "saved"))
    }

    @Test fun initialAndCleanDraftsNeverWriteEvenWhenCustomStyleIsShown() {
        assertFalse(shouldSaveTranslationPrompt(TRANSLATION_STYLE_CUSTOM, "ai", false, null, "saved"))
        val draft = translationPromptDraftAfterReload(null, "old", "saved")
        assertFalse(shouldSaveTranslationPrompt(TRANSLATION_STYLE_CUSTOM, "ai", false, draft, "saved"))
        assertFalse(shouldSaveTranslationPrompt(TRANSLATION_STYLE_DEFAULT, "ai", false, draft, "saved"))
        assertFalse(shouldSaveTranslationPrompt(TRANSLATION_STYLE_CUSTOM, "ai", false, draft, "saved"))
    }

    @Test fun cancelledDebounceResumesAfterStyleRoundTripWithoutAnotherKeystroke() {
        listOf("pending custom", "", "  ").forEach { draft ->
            assertTrue(shouldSaveTranslationPrompt(TRANSLATION_STYLE_CUSTOM, "ai", false, draft, "saved"))
            val preset = TRANSLATION_STYLE_PRESETS.first().first
            assertFalse(shouldSaveTranslationPrompt(preset, "ai", false, draft, "saved"))
            val retained = translationPromptDraftAfterReload(draft, "saved", "saved")
            assertTrue(shouldSaveTranslationPrompt(TRANSLATION_STYLE_CUSTOM, "ai", false, retained, "saved"))
        }
    }

    @Test fun cancelledDebounceResumesAfterBusyModelReloadWithoutAnotherKeystroke() {
        listOf("pending custom", "", "  ").forEach { draft ->
            assertTrue(shouldSaveTranslationPrompt(TRANSLATION_STYLE_CUSTOM, "ai", false, draft, "saved"))
            assertFalse(shouldSaveTranslationPrompt(TRANSLATION_STYLE_CUSTOM, "ai", true, draft, "saved"))
            val retained = translationPromptDraftAfterReload(draft, "saved", "saved")
            assertTrue(shouldSaveTranslationPrompt(TRANSLATION_STYLE_CUSTOM, "ai", false, retained, "saved"))
        }
    }

    @Test fun cancelledDebounceResumesAfterEngineRoundTripWithoutAnotherKeystroke() {
        val draft = "pending custom"
        assertFalse(shouldSaveTranslationPrompt(TRANSLATION_STYLE_CUSTOM, "google", false, draft, "saved"))
        assertTrue(shouldSaveTranslationPrompt(TRANSLATION_STYLE_CUSTOM, "ai", false, draft, "saved"))
    }

    @Test fun successfulSaveNormalisesMatchingDraftAndStopsAutosaveLoop() {
        listOf("  edited  ", "", "  \n ").forEach { draft ->
            assertTrue(shouldSaveTranslationPrompt(TRANSLATION_STYLE_CUSTOM, "ai", false, draft, "old"))
            val saved = normalizeTranslationPrompt(draft)
            val settled = translationPromptDraftAfterSave(draft, draft, saved)
            assertEquals(saved, settled)
            assertFalse(shouldSaveTranslationPrompt(TRANSLATION_STYLE_CUSTOM, "ai", false, settled, saved))
        }
    }

    @Test fun saveCompletionCannotOverwriteANewerDraftIncludingBlankEdits() {
        listOf("newer", "", "  ").forEach { newer ->
            val merged = translationPromptDraftAfterSave(newer, "  older  ", "older")
            assertEquals(newer, merged)
            assertTrue(shouldSaveTranslationPrompt(TRANSLATION_STYLE_CUSTOM, "ai", false, merged, "older"))
        }
        assertEquals(null, translationPromptDraftAfterSave(null, "older", "older"))
    }

    @Test fun previewUsesNormalisedCurrentDraftBeforeDebouncedSave() {
        val saved = "old saved prompt"
        val draft: String? = "  preview this edit  "
        assertEquals("preview this edit", normalizeTranslationPrompt(draft ?: saved))
        assertEquals(saved, normalizeTranslationPrompt(translationPromptDraftAfterReload(null, saved, saved)))
        assertEquals(DEFAULT_TRANSLATION_PROMPT, normalizeTranslationPrompt(""))
        assertEquals(DEFAULT_TRANSLATION_PROMPT, normalizeTranslationPrompt("   "))
    }
}
