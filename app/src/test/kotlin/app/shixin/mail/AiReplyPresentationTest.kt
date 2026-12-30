package app.shixin.mail

import org.junit.Assert.*
import org.junit.Test

class AiReplyPresentationTest {
    @Test fun emptyOrShortIntentOnlyShowsCounterWhileFocused() {
        assertFalse(shouldShowAiReplyIntentCount(false, 0))
        assertFalse(shouldShowAiReplyIntentCount(false, 1199))
        assertTrue(shouldShowAiReplyIntentCount(true, 0))
        assertTrue(shouldShowAiReplyIntentCount(true, 1199))
    }

    @Test fun nearLimitCounterRemainsVisibleAfterFocusLeaves() {
        assertTrue(shouldShowAiReplyIntentCount(false, 1200))
        assertTrue(shouldShowAiReplyIntentCount(false, AI_REPLY_INTENT_LIMIT))
        assertEquals(1400, AI_REPLY_INTENT_LIMIT)
    }

    @Test fun compactLabelsPreserveTheExistingFilledPhrases() {
        assertEquals(listOf("确认收到", "同意安排", "补充信息", "稍后答复"),
            AI_REPLY_QUICK_INTENTS.map { it.label })
        assertEquals(listOf("确认收到，谢谢。", "同意这个安排。", "需要更多信息。", "稍后答复。"),
            AI_REPLY_QUICK_INTENTS.map { it.text })
        AI_REPLY_QUICK_INTENTS.forEach { quick ->
            assertEquals(quick.text, appendAiReplyQuickIntent("", quick))
            assertEquals(quick.text, appendAiReplyQuickIntent(" \n ", quick))
        }
    }

    @Test fun quickTapAppendsOnlyOnceAndDoesNotReplaceTheUsersIntent() {
        val quick = AI_REPLY_QUICK_INTENTS.first()
        val filled = appendAiReplyQuickIntent("保留我的要求  ", quick)
        assertEquals("保留我的要求\n${quick.text}", filled)
        assertEquals(filled, appendAiReplyQuickIntent(filled, quick))
        assertEquals("前文${quick.text}后文", appendAiReplyQuickIntent("前文${quick.text}后文", quick))
    }

    @Test fun quickFillPreservesTheExistingLengthBoundary() {
        val quick = AI_REPLY_QUICK_INTENTS.last()
        val full = "x".repeat(AI_REPLY_INTENT_LIMIT)
        assertEquals(full, appendAiReplyQuickIntent(full, quick))
        val almostFull = "x".repeat(AI_REPLY_INTENT_LIMIT - 3)
        assertEquals(almostFull + "\n稍后", appendAiReplyQuickIntent(almostFull, quick))
        assertEquals(AI_REPLY_INTENT_LIMIT,
            appendAiReplyQuickIntent("x".repeat(AI_REPLY_INTENT_LIMIT - 1), quick).length)
    }

    @Test fun defaultReplyOptionsHaveOneCompactSummary() {
        val options = AiTaskOptions(length = "standard", tone = "natural", language = "跟随原邮件")
        assertEquals("标准 · 自然 · 跟随原邮件", aiReplyOptionsSummary(options))
        assertEquals("标准 · 自然 · 跟随原邮件",
            aiReplyOptionsSummary(options.copy(language = "跟随原文")))
    }

    @Test fun summaryReflectsEveryKnownLengthAndToneWithoutMutatingOptions() {
        val lengthLabels = mapOf("short" to "简短", "standard" to "标准", "detailed" to "详细")
        val toneLabels = mapOf("natural" to "自然", "formal" to "正式", "friendly" to "友好", "concise" to "简洁")
        lengthLabels.forEach { (length, lengthLabel) ->
            toneLabels.forEach { (tone, toneLabel) ->
                val options = AiTaskOptions(length = length, tone = tone, language = "英语")
                val before = options.copy()
                assertEquals("$lengthLabel · $toneLabel · 英语", aiReplyOptionsSummary(options))
                assertEquals(before, options)
            }
        }
    }

    @Test fun customAndUnknownSummaryValuesAreVisibleRatherThanSilentlyDefaulted() {
        val customLanguage = "自定义语言，保留完整说明".repeat(5)
        assertEquals("custom length · custom tone · $customLanguage",
            aiReplyOptionsSummary(AiTaskOptions(length = "custom length", tone = "custom tone", language = customLanguage)))
        assertEquals("默认 · 默认 · 默认",
            aiReplyOptionsSummary(AiTaskOptions(length = "", tone = " ", language = "")))
    }

    @Test fun defaultReplyDisclosureNamesOriginalSubjectAndDraftBodyNotDraftSubject() {
        val compact = compactAiReplyDisclosure("用户所选服务", AI_REPLY_SOURCE_SCOPE)
        assertEquals("生成时将原邮件主题与正文、当前草稿正文、回复要求和选项发送至用户所选服务。\n不含附件，不会自动发送邮件。", compact)
        assertFalse(compact.contains("草稿主题"))
        val expanded = aiReplyDisclosure("用户所选服务", AI_REPLY_SOURCE_SCOPE)
        assertTrue(expanded.startsWith(AI_REPLY_SOURCE_SCOPE))
        assertTrue(expanded.contains("原邮件的主题与正文、当前草稿正文"))
        assertFalse(expanded.contains("草稿主题"))
        assertTrue(expanded.contains("回复意图和选项"))
        for (text in listOf(compact, expanded)) {
            assertTrue(text.contains("用户所选服务"))
            assertTrue(text.contains("不会自动发送"))
            assertEquals(1, Regex("附件").findAll(text).count())
            assertFalse(text.contains("http"))
            assertFalse(text.contains("apiKey"))
            assertFalse(text.contains("Bearer"))
        }
    }

    @Test fun defaultStandaloneDisclosureIncludesDraftSubjectWithoutInventingOriginalMail() {
        val compact = compactAiReplyDisclosure(null, AI_REPLY_DRAFT_SCOPE)
        assertEquals("生成时将当前草稿主题与正文、回复要求和选项发送至所选 AI 服务。\n不含附件，不会自动发送邮件。", compact)
        assertFalse(compact.contains("原邮件"))
        val expanded = aiReplyDisclosure(null, AI_REPLY_DRAFT_SCOPE)
        assertTrue(expanded.startsWith(AI_REPLY_DRAFT_SCOPE))
        assertFalse(expanded.contains("本封原邮件"))
        for (text in listOf(compact, expanded)) {
            assertTrue(text.contains("当前草稿主题与正文"))
            assertTrue(text.contains("所选 AI 服务"))
            assertTrue(text.contains("不会自动发送"))
            assertEquals(1, Regex("附件").findAll(text).count())
            assertFalse(text.contains("http"))
            assertFalse(text.contains("apiKey"))
            assertFalse(text.contains("Bearer"))
        }
    }

    @Test fun unknownParentScopeIsPreservedInsteadOfGuessingItsPayload() {
        val scope = "仅提供当前邮件的正文，不含主题或附件。"
        assertEquals(aiReplyDisclosure("服务", scope), compactAiReplyDisclosure("服务", scope))
        assertTrue(compactAiReplyDisclosure("服务", scope).startsWith(scope))
    }

    @Test fun rejectedInsertKeepsDraftAndGeneratedSnapshotReusableForAnotherAttempt() {
        val draft = Draft(id = "d", body = "existing draft")
        val snapshot = AiReplySnapshot("owner/mail/d", "original subject", draft.body,
            "保留我的回复要求", AiTaskOptions())
        val before = snapshot.copy()
        // Rejection must not mutate the draft or the preview's input snapshot.
        assertNull(insertAiReply(draft, draft, "x".repeat(AI_MAIL_MAX_OUTPUT_CHARS + 1)))
        assertEquals(before, snapshot)
        assertTrue(aiReplySnapshotMatches(snapshot, before))
        val applied = requireNotNull(insertAiReply(draft, draft, "valid retained suggestion"))
        assertEquals("valid retained suggestion\n\nexisting draft", applied.body)
        assertEquals(draft, applied.copy(body = draft.body))
        assertEquals(before, snapshot)
    }
}
