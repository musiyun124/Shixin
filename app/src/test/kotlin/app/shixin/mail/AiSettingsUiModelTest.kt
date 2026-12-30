package app.shixin.mail

import org.junit.Assert.assertEquals
import org.junit.Test

class AiSettingsUiModelTest {
    @Test
    fun summaryOptionsKeepExpectedValuesAndLabels() {
        assertEquals(listOf("short", "standard", "detailed"), AI_SUMMARY_LENGTH_OPTIONS.map { it.first })
        assertEquals(listOf("简短", "标准", "详细"), AI_SUMMARY_LENGTH_OPTIONS.map { it.second })
        assertEquals(listOf("简体中文", "跟随原文"), AI_SUMMARY_LANGUAGE_OPTIONS.map { it.first })
        assertEquals(listOf("简体中文", "跟随原文"), AI_SUMMARY_LANGUAGE_OPTIONS.map { it.second })
    }

    @Test
    fun replyOptionsKeepExpectedValuesAndLabels() {
        assertEquals(listOf("natural", "formal", "concise"), AI_REPLY_TONE_OPTIONS.map { it.first })
        assertEquals(listOf("自然", "正式", "简洁"), AI_REPLY_TONE_OPTIONS.map { it.second })
        assertEquals(listOf("short", "standard", "detailed"), AI_REPLY_LENGTH_OPTIONS.map { it.first })
        assertEquals(listOf("跟随原邮件", "简体中文", "英语"), AI_REPLY_LANGUAGE_OPTIONS.map { it.first })
    }

    @Test
    fun optionLookupFallsBackSafely() {
        assertEquals("详细", aiOptionLabel(AI_SUMMARY_LENGTH_OPTIONS, "detailed"))
        assertEquals("custom", aiOptionLabel(AI_SUMMARY_LENGTH_OPTIONS, "custom"))
        assertEquals("友好", aiOptionLabel(AI_REPLY_TONE_OPTIONS, "friendly"))
        assertEquals(1, aiOptionIndex(AI_SUMMARY_LENGTH_OPTIONS, "standard"))
        assertEquals(0, aiOptionIndex(AI_SUMMARY_LENGTH_OPTIONS, "unknown"))
    }

    @Test
    fun currentLegacyOptionIsPreservedInsteadOfMisreported() {
        val withFriendly = aiOptionsWithCurrent(AI_REPLY_TONE_OPTIONS, "friendly")
        assertEquals("friendly", withFriendly.last().first)
        assertEquals("友好", withFriendly.last().second)
        assertEquals(3, aiOptionIndex(withFriendly, "friendly"))

        val withJapanese = aiOptionsWithCurrent(AI_REPLY_LANGUAGE_OPTIONS, "日语")
        assertEquals("日语", withJapanese.last().first)
        assertEquals("日语", withJapanese.last().second)
        assertEquals(3, aiOptionIndex(withJapanese, "日语"))

        assertEquals(AI_SUMMARY_LENGTH_OPTIONS, aiOptionsWithCurrent(AI_SUMMARY_LENGTH_OPTIONS, "short"))
    }

    @Test
    fun taskOptionsSummaryUsesReadableLabels() {
        assertEquals(
            "简短 · 跟随原文",
            aiTaskOptionsSummary(AiTask.SUMMARY, AiTaskOptions(length = "short", language = "跟随原文")),
        )
        assertEquals(
            "正式 · 详细 · 英语",
            aiTaskOptionsSummary(
                AiTask.REPLY,
                AiTaskOptions(length = "detailed", language = "英语", tone = "formal"),
            ),
        )
        assertEquals("", aiTaskOptionsSummary(AiTask.TRANSLATION, AiTaskOptions()))
    }

    @Test
    fun removalImpactIncludesDefaultAndFollowingTasks() {
        val target = Engine("e1", "Target", "https://api.example.com/v1", "m1", "sk-test")
        val other = Engine("e2", "Other", "https://api.example.com/v1", "m2", "sk-test")
        val impact = aiServiceRemovalImpact(
            defaultSelection = target to "m1",
            usages = listOf(
                AiTaskUsage(AiTask.TRANSLATION, true, target to "m1"),
                AiTaskUsage(AiTask.SUMMARY, false, other to "m2"),
                AiTaskUsage(AiTask.REPLY, true, target to "m1"),
            ),
            targetId = target.id,
        )
        assertEquals(listOf("默认模型", "邮件翻译", "辅助回复"), impact)
    }

    @Test
    fun removalImpactSkipsFollowingTasksWhenDefaultIsAnotherProvider() {
        val target = Engine("e1", "Target", "https://api.example.com/v1", "m1", "sk-test")
        val other = Engine("e2", "Other", "https://api.example.com/v1", "m2", "sk-test")
        val impact = aiServiceRemovalImpact(
            defaultSelection = other to "m2",
            usages = listOf(
                AiTaskUsage(AiTask.TRANSLATION, true, target to "m1"),
                AiTaskUsage(AiTask.SUMMARY, false, target to "m1"),
                AiTaskUsage(AiTask.REPLY, false, other to "m2"),
            ),
            targetId = target.id,
        )
        assertEquals(listOf("邮件摘要"), impact)
    }

    @Test
    fun removalImpactIsEmptyWhenProviderIsUnused() {
        val target = Engine("e1", "Target", "https://api.example.com/v1", "m1", "sk-test")
        val other = Engine("e2", "Other", "https://api.example.com/v1", "m2", "sk-test")
        val impact = aiServiceRemovalImpact(
            defaultSelection = other to "m2",
            usages = listOf(
                AiTaskUsage(AiTask.TRANSLATION, true, other to "m2"),
                AiTaskUsage(AiTask.SUMMARY, false, other to "m2"),
                AiTaskUsage(AiTask.REPLY, false, other to "m2"),
            ),
            targetId = target.id,
        )
        assertEquals(emptyList<String>(), impact)
    }
}
