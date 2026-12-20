package app.shixin.mail

import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject

private fun sseLines(event: String?, data: String): List<String> = buildList {
    if (event != null) add("event: $event")
    add("data: $data")
    add("")
}

private fun sseJson(event: String?, obj: JSONObject): List<String> = sseLines(event, obj.toString())

private fun chatDelta(content: String): List<String> = sseJson(
    null,
    JSONObject().put(
        "choices", JSONArray().put(
            JSONObject().put("delta", JSONObject().put("content", content))
        )
    )
)

private fun decodeAll(protocol: String, expected: Int, lines: List<String>): Pair<List<Pair<Int, String>>, AiStreamFinish> {
    val decoder = AiStreamDecoder(protocol, expected)
    val emitted = mutableListOf<Pair<Int, String>>()
    for (line in lines) emitted += decoder.feedLine(line)
    val finish = decoder.finish()
    emitted += finish.newItems
    return emitted to finish
}

fun main() {
    // SSE line parser: comments, event names, blank separators, CRLF and missing blank lines.
    val sse = AiSseParser()
    check(sse.feedLine(": keep-alive").isEmpty())
    check(sse.feedLine("event: content_block_delta").isEmpty())
    check(sse.feedLine("data: {\"type\":\"content_block_delta\"}").isEmpty())
    val parsed = sse.feedLine("")
    check(parsed.size == 1 && parsed[0].event == "content_block_delta")
    check(parsed[0].data == "{\"type\":\"content_block_delta\"}")
    check(sse.finish().isEmpty())
    val sse2 = AiSseParser()
    check(sse2.feedLine("data: one\r").isEmpty())
    val second = sse2.feedLine("data: two")
    check(second.size == 1 && second[0].data == "one")
    val tail = sse2.finish()
    check(tail.size == 1 && tail[0].data == "two")

    // Protocol delta extraction: only visible text, reasoning/thinking ignored.
    check(aiStreamDelta(AI_CHAT, null, """{"choices":[{"delta":{"content":"你好"}}]}""").delta == "你好")
    val chatReasoning = aiStreamDelta(
        AI_CHAT, null, """{"choices":[{"delta":{"reasoning_content":"think","content":null}}]}"""
    )
    check(chatReasoning.delta.isEmpty() && chatReasoning.error == null)
    check(aiStreamDelta(AI_CHAT, null, "[DONE]").done)
    check(aiStreamDelta(AI_RESPONSES, null, """{"type":"response.output_text.delta","delta":"A"}""").delta == "A")
    val responseReasoning = aiStreamDelta(
        AI_RESPONSES, "response.reasoning_summary_text.delta",
        """{"type":"response.reasoning_summary_text.delta","delta":"why"}"""
    )
    check(responseReasoning.delta.isEmpty() && !responseReasoning.done)
    val responseDone = aiStreamDelta(AI_RESPONSES, null, """{"type":"response.output_text.done","text":"Final"}""")
    check(responseDone.delta.isEmpty() && responseDone.finalText == "Final")
    val responseCompleted = aiStreamDelta(
        AI_RESPONSES, null,
        """{"type":"response.completed","response":{"output":[{"type":"message","content":[{"type":"output_text","text":"Done"}]}]}}"""
    )
    check(responseCompleted.done && responseCompleted.finalText == "Done")
    val anthropicText = aiStreamDelta(
        AI_ANTHROPIC, "content_block_delta",
        """{"type":"content_block_delta","delta":{"type":"text_delta","text":"译"}}"""
    )
    check(anthropicText.delta == "译")
    val anthropicThinking = aiStreamDelta(
        AI_ANTHROPIC, "content_block_delta",
        """{"type":"content_block_delta","delta":{"type":"thinking_delta","thinking":"hidden"}}"""
    )
    check(anthropicThinking.delta.isEmpty())
    check(aiStreamDelta(AI_ANTHROPIC, "message_stop", """{"type":"message_stop"}""").done)
    val anthropicError = aiStreamDelta(
        AI_ANTHROPIC, "error", """{"type":"error","error":{"type":"overloaded","message":"busy"}}"""
    )
    check(anthropicError.error == "busy")

    // Chat Completions stream split across arbitrary delta boundaries, escapes and code fence.
    val chatJson = """["a\"b","\uD83D\uDE00"]"""
    val chatPieces = listOf("```json\n") + chatJson.chunked(3)
    val chatLines = mutableListOf<String>()
    chatPieces.forEachIndexed { index, piece ->
        chatLines += chatDelta(piece)
        if (index == 2) {
            chatLines += sseJson(
                null,
                JSONObject().put("choices", JSONArray().put(
                    JSONObject().put("delta", JSONObject().put("reasoning_content", "hidden"))
                ))
            )
        }
    }
    chatLines += sseLines(null, "[DONE]")
    val (chatEmitted, chatFinish) = decodeAll(AI_CHAT, 2, chatLines)
    check(chatEmitted == listOf(0 to "a\"b", 1 to "😀"))
    check(chatFinish.complete && chatFinish.error == null)
    check(chatFinish.items == listOf("a\"b", "😀"))

    // Responses stream: output_text.delta plus done/completed compatibility.
    val responsesLines = buildList {
        addAll(sseJson("response.created", JSONObject().put("type", "response.created")))
        addAll(sseJson(
            "response.reasoning_summary_text.delta",
            JSONObject().put("type", "response.reasoning_summary_text.delta").put("delta", "hidden")
        ))
        addAll(sseJson(
            "response.output_text.delta",
            JSONObject().put("type", "response.output_text.delta").put("delta", "[\"你好\",")
        ))
        addAll(sseJson(
            "response.output_text.delta",
            JSONObject().put("type", "response.output_text.delta").put("delta", "\"世界\"]")
        ))
        addAll(sseJson(
            "response.output_text.done",
            JSONObject().put("type", "response.output_text.done").put("text", "[\"你好\",\"世界\"]")
        ))
        addAll(sseJson("response.completed", JSONObject().put("type", "response.completed")))
    }
    val (responsesEmitted, responsesFinish) = decodeAll(AI_RESPONSES, 2, responsesLines)
    check(responsesEmitted.map { it.second } == listOf("你好", "世界"))
    check(responsesFinish.complete && responsesFinish.items == listOf("你好", "世界"))

    // Responses done text is used when no deltas arrived (compatibility fallback).
    val doneOnlyLines = buildList {
        addAll(sseJson(
            "response.output_text.done",
            JSONObject().put("type", "response.output_text.done").put("text", "[\"备用\"]")
        ))
        addAll(sseJson("response.completed", JSONObject().put("type", "response.completed")))
    }
    val (_, doneOnlyFinish) = decodeAll(AI_RESPONSES, 1, doneOnlyLines)
    check(doneOnlyFinish.complete && doneOnlyFinish.items == listOf("备用"))

    // Anthropic Messages stream: text_delta only, message_stop ends.
    val anthropicLines = buildList {
        addAll(sseJson("message_start", JSONObject().put("type", "message_start")))
        addAll(sseJson(
            "content_block_delta",
            JSONObject().put("type", "content_block_delta")
                .put("delta", JSONObject().put("type", "thinking_delta").put("thinking", "hidden"))
        ))
        addAll(sseJson(
            "content_block_delta",
            JSONObject().put("type", "content_block_delta")
                .put("delta", JSONObject().put("type", "text_delta").put("text", "[\"甲\","))
        ))
        addAll(sseJson(
            "content_block_delta",
            JSONObject().put("type", "content_block_delta")
                .put("delta", JSONObject().put("type", "text_delta").put("text", "\"乙\"]"))
        ))
        addAll(sseJson("message_stop", JSONObject().put("type", "message_stop")))
    }
    val (anthropicEmitted, anthropicFinish) = decodeAll(AI_ANTHROPIC, 2, anthropicLines)
    check(anthropicEmitted.map { it.second } == listOf("甲", "乙"))
    check(anthropicFinish.complete && anthropicFinish.items == listOf("甲", "乙"))

    // Incremental scanner: escapes, \uXXXX, surrogate pairs split at every character.
    val trickyJson = """["line\nbreak","tab\tx","quote\"q","slash\\s","\u4f60\u597d","\uD83D\uDE00"]"""
    val scanner = AiJsonArrayScanner()
    val scanned = mutableListOf<String>()
    for (ch in trickyJson) scanned += scanner.feed(ch.toString()).map { it.second }
    check(scanned == listOf("line\nbreak", "tab\tx", "quote\"q", "slash\\s", "你好", "😀"))
    check(scanner.complete && !scanner.invalid)

    // Truncated stream keeps completed elements but is not complete.
    val truncated = AiJsonArrayScanner()
    val first = truncated.feed("""["one","tw""")
    check(first == listOf(0 to "one"))
    check(!truncated.complete && !truncated.invalid)
    check(truncated.items == listOf("one"))
    truncated.feed("o\"]")
    check(truncated.complete && truncated.items == listOf("one", "two"))
    val trailingComma = AiJsonArrayScanner()
    trailingComma.feed("""["a",]""")
    check(trailingComma.invalid && trailingComma.items == listOf("a"))

    // Stream interruption: decoder retains completed items and reports incomplete.
    val interruptedLines = chatDelta("[\"first\",\"second")
    val (interruptedEmitted, interruptedFinish) = decodeAll(AI_CHAT, 2, interruptedLines)
    check(interruptedEmitted == listOf(0 to "first"))
    check(!interruptedFinish.complete && interruptedFinish.items == listOf("first"))

    // Non-SSE fallback: whole JSON body parsing (with fences) and count/type validation.
    check(parseAiOutputArray("```json\n[\"a\",\"b\"]\n```", 2) == listOf("a", "b"))
    check(runCatching { parseAiOutputArray("[\"a\"]", 2) }.isFailure)
    check(runCatching { parseAiOutputArray("[1]") }.isFailure)
    check(runCatching { parseAiOutputArray("not json") }.isFailure)

    // Request payload adds stream:true for all three protocols and keeps thinking options.
    for (protocol in listOf(AI_CHAT, AI_RESPONSES, AI_ANTHROPIC)) {
        val body = JSONObject(aiRequestPayload(protocol, "model", "sys", "[\"x\"]", "default", true))
        check(body.getBoolean("stream")) { "Missing stream flag for $protocol" }
    }
    check(!JSONObject(aiRequestPayload(AI_CHAT, "m", "s", "[]", "default", false)).getBoolean("stream"))
    val anthropicBody = JSONObject(aiRequestPayload(AI_ANTHROPIC, "m", "s", "[]", "high", true))
    check(anthropicBody.getJSONObject("thinking").getInt("budget_tokens") == 4096)
    check(anthropicBody.getInt("max_tokens") == 8192)

    // Translation progress: batches, per-item updates, original values for pending nodes.
    val text = (1..31).joinToString("\n") { "Line $it" }
    val plan = TextPlan.make(text, null)
    check(plan.batches().size == 2 && plan.originals.size == 31)
    val calls = mutableListOf<List<String>>()
    val progressEvents = mutableListOf<TranslationProgress>()
    val writes = mutableListOf<List<String>>()
    val fakeBatch: suspend (List<String>, suspend (Int, String) -> Unit) -> List<String> =
        { masked, onItem ->
            calls += masked
            val out = MutableList(masked.size) { "" }
            for (n in masked.indices.reversed()) {
                val reply = "译:" + masked[n]
                out[n] = reply
                onItem(n, reply)
            }
            out
        }
    val result = runBlocking {
        runAiTranslation(
            plan = plan,
            signature = "sig",
            cached = null,
            cacheOnly = false,
            onProgress = { progressEvents += it },
            requestBatch = fakeBatch,
            writeCache = { writes += it }
        )
    }
    check(result != null && result.size == 31)
    check(result[0] == "译:Line 1" && result[30] == "译:Line 31")
    check(calls.size == 2 && calls[0].size == 30 && calls[1].size == 1)
    check(writes.size == 1 && writes[0] == result)
    check(progressEvents.size == 1 + 31 + 2 + 1)
    val initial = progressEvents.first()
    check(initial.completed == 0 && initial.total == 31)
    check(initial.completedBatches == 0 && initial.totalBatches == 2)
    check(initial.values == plan.originals && !initial.done && initial.signature == "sig")
    for (event in progressEvents) {
        check(event.values.size == plan.originals.size)
        val changed = event.values.indices.count { event.values[it] != plan.originals[it] }
        check(changed == event.completed) { "Pending nodes must stay original" }
        check(event.total == 31 && event.totalBatches == 2)
    }
    val finalEvent = progressEvents.last()
    check(finalEvent.done && finalEvent.completed == 31 && finalEvent.completedBatches == 2)
    check(finalEvent.values == result && finalEvent.failure == null)

    // Cache hit emits one complete progress callback and never requests or writes.
    val cachedValues = plan.originals.map { "缓存:" + it }
    val cacheEvents = mutableListOf<TranslationProgress>()
    var cacheRequested = false
    val cachedResult = runBlocking {
        runAiTranslation(
            plan = plan,
            signature = "sig",
            cached = cachedValues,
            cacheOnly = false,
            onProgress = { cacheEvents += it },
            requestBatch = { _, _ -> cacheRequested = true; emptyList() },
            writeCache = { error("cache hit must not write") }
        )
    }
    check(cachedResult == cachedValues && !cacheRequested)
    val cacheEvent = cacheEvents.single()
    check(cacheEvent.done && cacheEvent.completed == 31 && cacheEvent.total == 31)
    check(cacheEvent.completedBatches == 2 && cacheEvent.values == cachedValues)

    // cacheOnly miss returns null without progress callbacks.
    var cacheOnlyProgress = false
    val cacheMiss = runBlocking {
        runAiTranslation(
            plan = plan,
            signature = "sig",
            cached = null,
            cacheOnly = true,
            onProgress = { cacheOnlyProgress = true },
            requestBatch = { _, _ -> emptyList() }
        )
    }
    check(cacheMiss == null && !cacheOnlyProgress)

    // Failure after partial items keeps completed translations in the failure progress.
    val failEvents = mutableListOf<TranslationProgress>()
    val failure = runCatching {
        runBlocking {
            runAiTranslation(
                plan = plan,
                signature = "sig",
                cached = null,
                cacheOnly = false,
                onProgress = { failEvents += it },
                requestBatch = { masked, onItem ->
                    onItem(0, "译:" + masked[0])
                    onItem(1, "译:" + masked[1])
                    throw TranslationHttp(500)
                }
            )
        }
    }.exceptionOrNull()
    check(failure is AiTranslationFailure)
    val partial = (failure as AiTranslationFailure).progress
    check(partial.completed == 2 && partial.completedBatches == 0)
    check(partial.values[0] == "译:Line 1" && partial.values[1] == "译:Line 2")
    check(partial.values[2] == "Line 3" && partial.failure != null)
    check(failEvents.last().failure != null && failEvents.last().completed == 2)

    // Failure before any completed node rethrows the original exception.
    val noPartial = runCatching {
        runBlocking {
            runAiTranslation(
                plan = plan,
                signature = "sig",
                cached = null,
                cacheOnly = false,
                onProgress = {},
                requestBatch = { _, _ -> throw TranslationHttp(503) }
            )
        }
    }.exceptionOrNull()
    check(noPartial is TranslationHttp && noPartial.status == 503)

    // Placeholder restore still applies to streamed items.
    val placeholderPlan = TextPlan.make("Contact user@example.com now", null)
    val placeholderResult = runBlocking {
        runAiTranslation(
            plan = placeholderPlan,
            signature = "sig",
            cached = null,
            cacheOnly = false,
            onProgress = {},
            requestBatch = { masked, onItem ->
                onItem(0, masked[0])
                masked
            }
        )
    }
    check(placeholderResult == placeholderPlan.originals)

    println("AI stream: SSE protocols, incremental JSON scan, fallback, progress and partial failure OK")
}
