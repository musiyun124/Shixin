package app.shixin.mail

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class AiTranslationRepairTest {
    private fun lines(count: Int) = TextPlan.make(
        (1..count).joinToString("\n") { "Line $it" },
        null
    )

    private fun translated(masked: String) = "译:$masked"

    private fun chatLine(piece: String): List<String> = sseJson(
        null,
        JSONObject().put(
            "choices",
            JSONArray().put(JSONObject().put("delta", JSONObject().put("content", piece)))
        )
    )

    private fun responsesLine(event: String, piece: String): List<String> = sseJson(
        event,
        JSONObject().put("type", event).put("delta", piece)
    )

    private fun anthropicLine(piece: String): List<String> = sseJson(
        "content_block_delta",
        JSONObject().put("type", "content_block_delta")
            .put("delta", JSONObject().put("type", "text_delta").put("text", piece))
    )

    private fun sseJson(event: String?, body: JSONObject): List<String> = buildList {
        if (event != null) add("event: $event")
        add("data: ${body}")
        add("")
    }

    private fun decodeStream(
        protocol: String,
        expected: Int,
        lines: List<String>
    ): Pair<List<Pair<Int, String>>, AiStreamFinish> {
        val decoder = AiStreamDecoder(protocol, expected)
        val emitted = mutableListOf<Pair<Int, String>>()
        for (line in lines) emitted += decoder.feedLine(line)
        val finish = decoder.finish()
        emitted += finish.newItems
        return emitted to finish
    }

    @Test fun numberedTextsUseOneBasedAsciiPrefixes() {
        assertEquals(emptyList<String>(), numberAiTexts(emptyList()))
        assertEquals(
            listOf("1:Hello", "2:你好", "3:"),
            numberAiTexts(listOf("Hello", "你好", ""))
        )
        val eleven = numberAiTexts((1..11).map { "x$it" })
        assertEquals("1:x1", eleven.first())
        assertEquals("11:x11", eleven.last())
    }

    @Test fun numberedRepliesAreStrictFirstWinsAndOutOfOrder() {
        val replies = AiNumberedReplies(3)
        assertEquals(2 to "C", replies.accept("3:C"))
        assertNull(replies.accept("3:changed"))
        assertNull(replies.accept("4:out-of-range"))
        assertNull(replies.accept("0:zero"))
        assertNull(replies.accept("-1:negative"))
        assertNull(replies.accept("01:leading-zero"))
        assertNull(replies.accept("+1:plus"))
        assertNull(replies.accept("a:letter"))
        assertNull(replies.accept("1"))
        assertNull(replies.accept("1A:text"))
        assertNull(replies.accept(":missing"))
        assertNull(replies.accept(""))
        assertNull(replies.accept(" 1:leading-space"))
        assertNull(replies.accept("1 :space-before-colon"))
        assertNull(replies.accept("1：fullwidth-colon"))
        assertNull(replies.accept("１:fullwidth-digit"))
        assertEquals(0 to "A", replies.accept("1:A"))
        assertNull(replies.accept("1:second"))
        assertEquals(1 to "B:colon", replies.accept("2:B:colon"))
        val larger = AiNumberedReplies(12)
        assertEquals(10 to "K", larger.accept("11:K"))
        assertNull(larger.accept("011:K"))
    }

    @Test fun aiStatusModelDistinguishesPartialAndFullFailure(): Unit {
        val partial = aiStatusModel(false, false, 3, 5, "网络错误", false, false, "简体中文")
        assertEquals(GoogleStatusPhase.FAILED, partial.phase)
        assertEquals("部分失败，保留原文", partial.label)
        assertEquals("已完成 3/5", partial.progress)
        assertEquals("补译", partial.action)
        assertTrue(partial.actionEnabled)

        val none = aiStatusModel(false, false, 0, 5, "网络错误", true, false, "简体中文")
        assertEquals(GoogleStatusPhase.FAILED, none.phase)
        assertEquals("翻译失败", none.label)
        assertEquals("", none.progress)
        assertEquals("重试", none.action)
        assertTrue(none.actionEnabled)

        val allCompletedWithError = aiStatusModel(false, false, 5, 5, "存储失败", false, false, "简体中文")
        assertEquals(GoogleStatusPhase.FAILED, allCompletedWithError.phase)
        assertEquals("翻译失败", allCompletedWithError.label)
        assertEquals("已完成 5/5", allCompletedWithError.progress)
        assertEquals("重试", allCompletedWithError.action)
        assertTrue(allCompletedWithError.actionEnabled)
    }

    @Test fun requestBatchKeepsMaskedRelativeCallbacksWithoutUsingReturnedCount() = runBlocking {
        val plan = TextPlan.make("Contact a@example.com\nSecond", null)
        val batches = plan.batches()
        val calls = mutableListOf<List<String>>()
        val repairs = mutableListOf<List<String>>()
        val writes = mutableListOf<List<String>>()
        val events = mutableListOf<TranslationProgress>()
        val result = checkNotNull(runAiTranslation(
            plan = plan,
            signature = "sig",
            cached = null,
            cacheOnly = false,
            onProgress = { events += it },
            requestBatch = { masked, onItem ->
                calls += masked
                for (index in masked.indices.reversed()) onItem(index, translated(masked[index]))
                emptyList()
            },
            repairBatch = { masked, _ ->
                repairs += masked
                emptyList()
            },
            writeCache = { writes += it }
        ))
        val expectedCalls = batches.map { batch -> batch.map { plan.masked[it] } }
        assertEquals(expectedCalls, calls)
        assertEquals(listOf("译:Contact a@example.com", "译:Second"), result)
        assertEquals(listOf(result), writes)
        assertTrue(repairs.isEmpty())
        assertEquals(batches.flatten().toSet(), events.last().completedNodes)
        assertTrue(events.last().done)
        assertTrue(events.first().completedNodes.isEmpty())
    }

    @Test fun missingItemIsRepairedOnceAndCompletesTheBatch() = runBlocking {
        val plan = lines(31)
        val batches = plan.batches()
        val requests = mutableListOf<List<String>>()
        val repairs = mutableListOf<List<String>>()
        val writes = mutableListOf<List<String>>()
        val events = mutableListOf<TranslationProgress>()
        val result = checkNotNull(runAiTranslation(
            plan = plan,
            signature = "repair",
            cached = null,
            cacheOnly = false,
            onProgress = { events += it },
            requestBatch = { masked, onItem ->
                requests += masked
                for (index in masked.indices) {
                    if (requests.size == 1 && index == 7) continue
                    onItem(index, translated(masked[index]))
                }
                emptyList()
            },
            repairBatch = { masked, onItem ->
                repairs += masked
                for (index in masked.indices) onItem(index, "补:${masked[index]}")
                emptyList()
            },
            writeCache = { writes += it }
        ))
        assertEquals(2, requests.size)
        assertEquals(listOf(plan.masked[7]), repairs.single())
        assertEquals("补:${plan.originals[7]}", result[7])
        assertEquals(translated(plan.originals[30]), result[30])
        assertEquals(listOf(result), writes)
        assertEquals(batches.flatten().toSet(), events.last().completedNodes)
        assertTrue(events.last().done)
    }

    @Test fun invalidPlaceholderReplyIsRepairedWithTheOriginalMarker() = runBlocking {
        val plan = TextPlan.make("Contact a@example.com now\nSecond line", null)
        val repairs = mutableListOf<List<String>>()
        val writes = mutableListOf<List<String>>()
        val result = checkNotNull(runAiTranslation(
            plan = plan,
            signature = "placeholder",
            cached = null,
            cacheOnly = false,
            onProgress = {},
            requestBatch = { masked, onItem ->
                onItem(0, "联系 ⟦SX9⟧")
                onItem(1, translated(masked[1]))
                emptyList()
            },
            repairBatch = { masked, onItem ->
                repairs += masked
                onItem(0, masked[0].replace("Contact ", "联系 ").replace(" now", ""))
                emptyList()
            },
            writeCache = { writes += it }
        ))
        assertEquals(listOf(listOf(plan.masked[0])), repairs)
        assertEquals("联系 a@example.com", result[0])
        assertEquals("译:Second line", result[1])
        assertEquals(listOf(result), writes)
    }

    @Test fun unresolvedItemsKeepOriginalsContinueLaterBatchesAndDoNotWriteCache() {
        val plan = lines(31)
        val requests = mutableListOf<List<String>>()
        val repairs = mutableListOf<List<String>>()
        val writes = mutableListOf<List<String>>()
        val failure = assertThrows(AiTranslationFailure::class.java) {
            val _ = runBlocking {
                runAiTranslation(
                    plan = plan,
                    signature = "incomplete",
                    cached = null,
                    cacheOnly = false,
                    onProgress = {},
                    requestBatch = { masked, onItem ->
                        requests += masked
                        for (index in masked.indices) {
                            if (requests.size == 1 && index == 7) continue
                            onItem(index, translated(masked[index]))
                        }
                        emptyList()
                    },
                    repairBatch = { masked, _ ->
                        repairs += masked
                        emptyList()
                    },
                    writeCache = { writes += it }
                )
            }
        }
        assertEquals(2, requests.size)
        assertEquals(listOf(listOf(plan.masked[7])), repairs)
        assertTrue(writes.isEmpty())
        val progress = failure.progress
        assertEquals((0 until 31).toSet() - 7, progress.completedNodes)
        assertEquals(plan.originals[7], progress.values[7])
        assertEquals(translated(plan.originals[30]), progress.values[30])
        assertEquals(30, progress.completed)
        assertFalse(progress.done)
        assertFalse(progress.failure.isNullOrBlank())
    }

    @Test fun manualResumeOnlyRequestsUnfinishedNodes() {
        val plan = lines(31)
        val failure = assertThrows(AiTranslationFailure::class.java) {
            val _ = runBlocking {
                runAiTranslation(
                    plan = plan,
                    signature = "resume",
                    cached = null,
                    cacheOnly = false,
                    onProgress = {},
                    requestBatch = { masked, onItem ->
                        for (index in 0 until 20) {
                            val reply = if (index == 0) masked[index] else translated(masked[index])
                            onItem(index, reply)
                        }
                        throw TranslationHttp(500)
                    }
                )
            }
        }
        val partial = failure.progress
        assertEquals((0 until 20).toSet(), partial.completedNodes)
        val resumedCalls = mutableListOf<List<String>>()
        val writes = mutableListOf<List<String>>()
        val result = runBlocking {
            checkNotNull(runAiTranslation(
                plan = plan,
                signature = "resume",
                cached = null,
                cacheOnly = false,
                onProgress = {},
                requestBatch = { masked, onItem ->
                    resumedCalls += masked
                    for (index in masked.indices) onItem(index, "恢复:${masked[index]}")
                    emptyList()
                },
                writeCache = { writes += it },
                resume = partial
            ))
        }
        assertEquals(
            listOf(
                (20 until 30).map { plan.masked[it] },
                listOf(plan.masked[30])
            ),
            resumedCalls
        )
        assertEquals(plan.originals[0], result[0])
        assertEquals("恢复:${plan.originals[20]}", result[20])
        assertEquals("恢复:${plan.originals[30]}", result[30])
        assertEquals(listOf(result), writes)
    }

    @Test fun resumeWithChangedSignatureReusesNothing() = runBlocking {
        val plan = lines(31)
        val staleValues = plan.originals.mapIndexed { index, value ->
            if (index < 20) "旧:$value" else value
        }
        val stale = TranslationProgress(
            plan = plan,
            values = staleValues,
            completed = 20,
            total = 31,
            completedBatches = 0,
            totalBatches = 2,
            signature = "old-signature",
            failure = "partial",
            completedNodes = (0 until 20).toSet()
        )
        val calls = mutableListOf<List<String>>()
        val writes = mutableListOf<List<String>>()
        val result = checkNotNull(runAiTranslation(
            plan = plan,
            signature = "new-signature",
            cached = null,
            cacheOnly = false,
            onProgress = {},
            requestBatch = { masked, onItem ->
                calls += masked
                for (index in masked.indices) onItem(index, "新:${masked[index]}")
                emptyList()
            },
            writeCache = { writes += it },
            resume = stale
        ))
        assertEquals(listOf(30, 1), calls.map { it.size })
        assertEquals("新:${plan.originals[0]}", result[0])
        assertEquals("新:${plan.originals[20]}", result[20])
        assertEquals("新:${plan.originals[30]}", result[30])
        assertEquals(listOf(result), writes)
    }

    @Test fun cancellationNeverRepairsOrWritesCache() {
        val plan = lines(31)
        val repairs = mutableListOf<List<String>>()
        val writes = mutableListOf<List<String>>()
        val thrown = assertThrows(CancellationException::class.java) {
            val _ = runBlocking {
                runAiTranslation(
                    plan = plan,
                    signature = "cancel",
                    cached = null,
                    cacheOnly = false,
                    onProgress = {},
                    requestBatch = { masked, onItem ->
                        onItem(0, translated(masked[0]))
                        throw CancellationException("cancelled by test")
                    },
                    repairBatch = { masked, _ ->
                        repairs += masked
                        emptyList()
                    },
                    writeCache = { writes += it }
                )
            }
        }
        assertEquals("cancelled by test", thrown.message)
        assertTrue(repairs.isEmpty())
        assertTrue(writes.isEmpty())
    }

    @Test fun completeCacheReturnsOneDoneProgressWithoutRequestsOrWrites() = runBlocking {
        val plan = lines(31)
        val cached = plan.originals.map { "缓存:$it" }
        val events = mutableListOf<TranslationProgress>()
        val writes = mutableListOf<List<String>>()
        var requested = false
        var repaired = false
        val result = checkNotNull(runAiTranslation(
            plan = plan,
            signature = "cached",
            cached = cached,
            cacheOnly = false,
            onProgress = { events += it },
            requestBatch = { _, _ ->
                requested = true
                emptyList()
            },
            repairBatch = { _, _ ->
                repaired = true
                emptyList()
            },
            writeCache = { writes += it }
        ))
        assertEquals(cached, result)
        val event = events.single()
        assertTrue(event.done)
        assertEquals(31, event.completed)
        assertEquals(31, event.total)
        assertEquals(2, event.completedBatches)
        assertEquals(2, event.totalBatches)
        assertEquals((0 until 31).toSet(), event.completedNodes)
        assertEquals("cached", event.signature)
        assertNull(event.failure)
        assertFalse(requested)
        assertFalse(repaired)
        assertTrue(writes.isEmpty())
    }

    @Test fun sseParserHandlesCommentsCrLfAndMissingSeparators() {
        val parser = AiSseParser()
        assertTrue(parser.feedLine(": keep-alive").isEmpty())
        assertTrue(parser.feedLine("event: content").isEmpty())
        assertTrue(parser.feedLine("data: one\r").isEmpty())
        val first = parser.feedLine("data: two")
        assertEquals(listOf(AiSseEvent("content", "one")), first)
        assertEquals(listOf(AiSseEvent(null, "two")), parser.finish())
    }

    @Test fun allStreamingProtocolsDecodeFragmentedNumberedArrays() {
        val payload = """["1:甲","2:乙"]"""
        val pieces = payload.chunked(3)
        val chat = buildList {
            pieces.forEach { addAll(chatLine(it)) }
            addAll(sseJson(null, JSONObject().put("choices", JSONArray())))
            add("data: [DONE]")
            add("")
        }
        val responses = buildList {
            pieces.forEach { addAll(responsesLine("response.output_text.delta", it)) }
            addAll(
                sseJson(
                    "response.completed",
                    JSONObject().put("type", "response.completed")
                )
            )
        }
        val anthropic = buildList {
            pieces.forEach { addAll(anthropicLine(it)) }
            addAll(sseJson("message_stop", JSONObject().put("type", "message_stop")))
        }
        for ((protocol, stream) in listOf(
            AI_CHAT to chat,
            AI_RESPONSES to responses,
            AI_ANTHROPIC to anthropic
        )) {
            val (emitted, finish) = decodeStream(protocol, 2, stream)
            assertEquals(listOf(0 to "1:甲", 1 to "2:乙"), emitted)
            assertTrue(protocol, finish.complete)
            assertNull(protocol, finish.error)
            val replies = AiNumberedReplies(2)
            val accepted = emitted.mapNotNull { (_, raw) -> replies.accept(raw) }
            assertEquals(listOf(0 to "甲", 1 to "乙"), accepted)
        }
    }
}
