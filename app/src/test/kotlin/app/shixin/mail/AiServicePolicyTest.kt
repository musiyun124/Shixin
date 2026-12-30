package app.shixin.mail

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class AiServicePolicyTest {
    private fun engine(
        id: String = "e1",
        model: String = "m1",
        models: List<String> = listOf(model),
        thinking: String = "default",
        headers: List<Pair<String, String>> = emptyList(),
        protocol: String = AI_CHAT,
        base: String = "https://api.example.com/v1",
    ): Engine = Engine(
        id = id,
        name = id,
        base = base,
        model = model,
        key = "test-key",
        preset = "custom",
        protocol = protocol,
        modelsUrl = "",
        models = models,
        headers = headers,
        thinking = thinking,
    )

    @Test
    fun parsesMissingFollowExplicitAndInvalidSelections() {
        assertEquals(AiSelectionState.Missing, parseAiSelectionState(null))
        assertEquals(AiSelectionState.Follow, parseAiSelectionState("follow"))
        assertEquals(
            AiSelectionState.Explicit("e1", "m1"),
            parseAiSelectionState(encodeAiSelection(" e1 ", " m1 ")),
        )
        assertEquals(
            AiSelectionState.Explicit("e1", "m1"),
            parseAiSelectionState(" e1 \u0000 m1 "),
        )
        assertTrue(parseAiSelectionState("") is AiSelectionState.Invalid)
        assertTrue(parseAiSelectionState("bad") is AiSelectionState.Invalid)
        assertTrue(parseAiSelectionState("e1\u0000") is AiSelectionState.Invalid)
        assertTrue(parseAiSelectionState("\u0000m1") is AiSelectionState.Invalid)
        assertTrue(parseAiSelectionState("e1\u0000m1\u0000x") is AiSelectionState.Invalid)
    }

    @Test
    fun encodeSelectionRejectsBlankAndControlCharacters() {
        assertThrows(IllegalArgumentException::class.java) { encodeAiSelection("", "m1") }
        assertThrows(IllegalArgumentException::class.java) { encodeAiSelection("e1", " ") }
        assertThrows(IllegalArgumentException::class.java) { encodeAiSelection("e\u00001", "m1") }
        assertThrows(IllegalArgumentException::class.java) { encodeAiSelection("e1", "m\n1") }
    }

    @Test
    fun defaultMissingUsesFirstProviderFallbackAndNormalizesThinking() {
        val e1 = engine(id = "e1", model = "m1", models = listOf("m1", "m2"))
        val e2 = engine(id = "e2", model = "x1")
        val selected = resolveAiSelection(listOf(e1, e2), null, "high")
        assertNotNull(selected)
        assertEquals("e1", selected!!.first.id)
        assertEquals("m1", selected.second)
        assertEquals("high", selected.first.thinking)

        val invalidThinking = resolveAiSelection(listOf(e1), null, "bogus")
        assertEquals("default", invalidThinking!!.first.thinking)
    }

    @Test
    fun missingFallbackPreservesLegacyModelPriority() {
        val engine = engine(model = "not-in-list", models = listOf("first", "second"))
        val selected = resolveAiSelection(listOf(engine), null, "default")
        assertEquals("first", selected!!.second)
        assertEquals("first", selected.first.model)

        val preferred = engine(model = "preferred", models = listOf("first", "preferred"))
        assertEquals("preferred", resolveAiSelection(listOf(preferred), null, "default")!!.second)
    }

    @Test
    fun explicitDefaultSelectionUsesSavedModelAndFailsClosedWhenStale() {
        val e1 = engine(id = "e1", model = "m1", models = listOf("m1", "m2"))
        val e2 = engine(id = "e2", model = "x1", models = listOf("x1", "x2"))
        val selected = resolveAiSelection(listOf(e1, e2), "e2\u0000x2", "medium")
        assertNotNull(selected)
        assertEquals("e2", selected!!.first.id)
        assertEquals("x2", selected.second)
        assertEquals("medium", selected.first.thinking)

        // Unknown provider, stale model, or another provider's model must not switch silently.
        assertNull(resolveAiSelection(listOf(e1, e2), "missing\u0000x1", "default"))
        assertNull(resolveAiSelection(listOf(e1, e2), "e2\u0000stale", "default"))
        assertNull(resolveAiSelection(listOf(e1, e2), "e2\u0000m1", "default"))
        assertNull(resolveAiSelection(listOf(e1), "bad", "default"))
        assertNull(resolveAiSelection(emptyList(), null, "default"))
        assertNull(resolveAiSelection(listOf(e1), null, "default", allowFirstFallback = false))
    }

    @Test
    fun legacyTranslationPreservesExactModelPriorityAndThinking() {
        val e1 = engine(id = "e1", model = "m1", models = listOf("m1", "m2"))
        val e2 = engine(id = "e2", model = "x1", models = listOf("x1"))
        val saved = resolveLegacyTranslationSelection(listOf(e1, e2), "e1\u0000m2", "xhigh")
        assertNotNull(saved)
        assertEquals("e1", saved!!.first.id)
        assertEquals("m2", saved.second)
        assertEquals("xhigh", saved.first.thinking)

        // Saved model is stale: legacy priority falls back to provider default, not another provider.
        val stale = resolveLegacyTranslationSelection(listOf(e1, e2), "e1\u0000old", "low")
        assertEquals("e1", stale!!.first.id)
        assertEquals("m1", stale.second)
        assertEquals("low", stale.first.thinking)

        // Deleted provider must still fail closed rather than silently switching providers.
        assertNull(resolveLegacyTranslationSelection(listOf(e1, e2), "deleted\u0000m2", "default"))

        val fallback = resolveLegacyTranslationSelection(listOf(e1, e2), null, "high")
        assertEquals("e1", fallback!!.first.id)
        assertEquals("m1", fallback.second)
        assertEquals("high", fallback.first.thinking)
        assertNull(resolveLegacyTranslationSelection(emptyList(), null, "default"))
        assertNull(resolveLegacyTranslationSelection(listOf(e1), "follow", "default"))
    }

    @Test
    fun translationTaskKeepsLegacyUntilExplicitFollowOrOverride() {
        val e1 = engine(id = "e1", model = "m1", models = listOf("m1", "m2"))
        val e2 = engine(id = "e2", model = "x1", models = listOf("x1", "x2"))
        val engines = listOf(e1, e2)
        val defaultRaw = "e2\u0000x2"

        val legacy = resolveAiTaskSelection(
            engines = engines,
            task = AiTask.TRANSLATION,
            taskRaw = null,
            legacyRaw = "e1\u0000m2",
            legacyThinking = "high",
            defaultRaw = defaultRaw,
            defaultThinking = "low",
        )
        assertEquals("e1", legacy!!.first.id)
        assertEquals("m2", legacy.second)
        assertEquals("high", legacy.first.thinking)

        val follow = resolveAiTaskSelection(
            engines = engines,
            task = AiTask.TRANSLATION,
            taskRaw = "follow",
            legacyRaw = "e1\u0000m2",
            legacyThinking = "high",
            defaultRaw = defaultRaw,
            defaultThinking = "low",
        )
        assertEquals("e2", follow!!.first.id)
        assertEquals("x2", follow.second)
        assertEquals("low", follow.first.thinking)

        val explicit = resolveAiTaskSelection(
            engines = engines,
            task = AiTask.TRANSLATION,
            taskRaw = "e1\u0000m1",
            legacyRaw = "e2\u0000x2",
            legacyThinking = "high",
            defaultRaw = defaultRaw,
            defaultThinking = "low",
        )
        assertEquals("e1", explicit!!.first.id)
        assertEquals("m1", explicit.second)
        assertEquals("low", explicit.first.thinking)

        val staleExplicit = resolveAiTaskSelection(
            engines = engines,
            task = AiTask.TRANSLATION,
            taskRaw = "e1\u0000gone",
            legacyRaw = "e2\u0000x2",
            legacyThinking = "high",
            defaultRaw = defaultRaw,
            defaultThinking = "low",
        )
        assertNull(staleExplicit)

        val followWithThinkingOverride = resolveAiTaskSelection(
            engines = engines,
            task = AiTask.TRANSLATION,
            taskRaw = "follow",
            legacyRaw = "e1\u0000m2",
            legacyThinking = "high",
            defaultRaw = defaultRaw,
            defaultThinking = "low",
            translationThinkingOverride = "medium",
        )
        assertEquals("e2", followWithThinkingOverride!!.first.id)
        assertEquals("x2", followWithThinkingOverride.second)
        assertEquals("medium", followWithThinkingOverride.first.thinking)

        val explicitWithThinkingOverride = resolveAiTaskSelection(
            engines = engines,
            task = AiTask.TRANSLATION,
            taskRaw = "e1\u0000m1",
            legacyRaw = "e2\u0000x2",
            legacyThinking = "high",
            defaultRaw = defaultRaw,
            defaultThinking = "low",
            translationThinkingOverride = "max",
        )
        assertEquals("e1", explicitWithThinkingOverride!!.first.id)
        assertEquals("m1", explicitWithThinkingOverride.second)
        assertEquals("max", explicitWithThinkingOverride.first.thinking)
    }

    @Test
    fun summaryAndReplyFollowDefaultUnlessExplicitOverride() {
        val e1 = engine(id = "e1", model = "m1", models = listOf("m1", "m2"))
        val e2 = engine(id = "e2", model = "x1", models = listOf("x1", "x2"))
        val engines = listOf(e1, e2)

        for (task in listOf(AiTask.SUMMARY, AiTask.REPLY)) {
            val missing = resolveAiTaskSelection(
                engines, task, null, null, "high", "e2\u0000x2", "low"
            )
            assertEquals("e2", missing!!.first.id)
            assertEquals("x2", missing.second)
            assertEquals("low", missing.first.thinking)

            val follow = resolveAiTaskSelection(
                engines, task, "follow", null, "high", "e2\u0000x2", "low"
            )
            assertEquals("x2", follow!!.second)

            val explicit = resolveAiTaskSelection(
                engines, task, "e1\u0000m2", null, "high", "e2\u0000x2", "low"
            )
            assertEquals("e1", explicit!!.first.id)
            assertEquals("m2", explicit.second)
            assertEquals("low", explicit.first.thinking)

            assertNull(
                resolveAiTaskSelection(
                    engines, task, "e1\u0000gone", null, "high", "e2\u0000x2", "low"
                )
            )
            // A stale configured default must fail closed, never fall back to the first provider.
            assertNull(
                resolveAiTaskSelection(
                    engines, task, null, null, "high", "deleted\u0000m1", "low"
                )
            )
        }

        val defaultFallback = resolveAiTaskSelection(
            engines, AiTask.SUMMARY, null, null, "high", null, "low"
        )
        assertEquals("e1", defaultFallback!!.first.id)
        assertEquals("m1", defaultFallback.second)
        assertEquals("low", defaultFallback.first.thinking)
    }

    @Test
    fun followsDefaultStateDistinguishesLegacyTranslationFromNewTasks() {
        assertFalse(aiTaskFollowsDefaultState(AiTask.TRANSLATION, null))
        assertTrue(aiTaskFollowsDefaultState(AiTask.TRANSLATION, "follow"))
        assertFalse(aiTaskFollowsDefaultState(AiTask.TRANSLATION, "e1\u0000m1"))
        assertFalse(aiTaskFollowsDefaultState(AiTask.TRANSLATION, "bad"))

        for (task in listOf(AiTask.SUMMARY, AiTask.REPLY)) {
            assertTrue(aiTaskFollowsDefaultState(task, null))
            assertTrue(aiTaskFollowsDefaultState(task, "follow"))
            assertFalse(aiTaskFollowsDefaultState(task, "e1\u0000m1"))
            assertFalse(aiTaskFollowsDefaultState(task, "bad"))
        }
    }

    @Test
    fun optionsNormalizeEncodeAndParseSafely() {
        assertEquals(AiTaskOptions(), normalizeAiTaskOptions(AiTaskOptions("", "", "")))
        assertEquals(
            AiTaskOptions("short", "英语", "formal"),
            normalizeAiTaskOptions(AiTaskOptions("brief", "英语", "professional")),
        )
        assertEquals(
            AiTaskOptions("detailed", "日语", "friendly"),
            normalizeAiTaskOptions(AiTaskOptions("详细", "日语", "亲切")),
        )
        assertEquals(
            AiTaskOptions("standard", "简体中文", "natural"),
            normalizeAiTaskOptions(AiTaskOptions("unknown", "Klingon", "unknown")),
        )
        assertEquals(
            AiTaskOptions("standard", "跟随原文", "natural"),
            normalizeAiTaskOptions(AiTaskOptions("standard", "跟随原文", "natural")),
        )
        assertEquals(
            AiTaskOptions("standard", "跟随原邮件", "natural"),
            normalizeAiTaskOptions(AiTaskOptions("standard", "跟随原邮件", "natural")),
        )

        val original = AiTaskOptions("detailed", "法语", "concise")
        assertEquals(original, parseAiTaskOptions(encodeAiTaskOptions(original)))
        assertEquals(AiTaskOptions(), parseAiTaskOptions(null))
        assertEquals(AiTaskOptions(), parseAiTaskOptions("{bad json"))
        assertEquals(
            AiTaskOptions("short", "简体中文", "natural"),
            parseAiTaskOptions("""{"length":"brief","language":"??","tone":"??"}""")
        )
    }

    @Test
    fun settingsKeysAreDistinctPerTaskAndFromLegacyKeys() {
        val selectionKeys = AiTask.entries.map { aiTaskSelectionKey(it) }
        val optionsKeys = AiTask.entries.map { aiTaskOptionsKey(it) }
        assertEquals(selectionKeys.size, selectionKeys.toSet().size)
        assertEquals(optionsKeys.size, optionsKeys.toSet().size)
        assertTrue((selectionKeys + optionsKeys).none {
            it == TRANSLATION_MODEL_KEY || it == TRANSLATION_THINKING_KEY ||
                it == AI_DEFAULT_MODEL_KEY || it == AI_DEFAULT_THINKING_KEY ||
                it == AI_SETTINGS_MIGRATION_KEY
        })
        assertEquals("ai-summary", AI_SUMMARY_KIND)
        assertTrue(AI_SUMMARY_PURGE_KEY !in selectionKeys + optionsKeys)
        assertTrue(AI_SUMMARY_PURGE_KEY != AI_SETTINGS_MIGRATION_KEY)
        assertEquals("1", AI_SUMMARY_PURGE_VERSION)
    }
}
