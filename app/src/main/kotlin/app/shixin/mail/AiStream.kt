package app.shixin.mail

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.json.JSONArray
import org.json.JSONObject

internal class TranslationHttp(val status:Int):Exception()

internal fun anthropicThinkingBudget(thinking: String): Int? = when (thinking) {
    "low" -> 1024
    "medium" -> 2048
    "high" -> 4096
    "xhigh" -> 8192
    "max" -> 16384
    else -> null
}

/**
 * Builds the JSON body for all three AI protocols. [stream] only adds the streaming flag;
 * non-streaming chat keeps its explicit `stream: false` field for compatibility.
 */
internal fun aiRequestPayload(
    protocol: String,
    model: String,
    system: String,
    batchJson: String,
    thinking: String,
    stream: Boolean
): String = when (protocol) {
    AI_RESPONSES -> JSONObject()
        .put("model", model)
        .put("instructions", system)
        .put("input", batchJson)
        .apply {
            if (stream) put("stream", true)
            when (thinking) {
                "default" -> {}
                "off" -> put("reasoning", JSONObject().put("effort", "none"))
                else -> put("reasoning", JSONObject().put("effort", thinking))
            }
        }.toString()
    AI_ANTHROPIC -> {
        val obj = JSONObject()
            .put("model", model)
            .put("max_tokens", 8192)
            .put("system", system)
            .put("messages", JSONArray().put(JSONObject().put("role", "user").put("content", batchJson)))
        if (stream) obj.put("stream", true)
        val budget = anthropicThinkingBudget(thinking)
        if (budget != null) {
            val maxTokens = maxOf(8192, budget + 1024)
            obj.put("max_tokens", maxTokens)
                .put("thinking", JSONObject().put("type", "enabled").put("budget_tokens", budget))
            obj.remove("temperature")
        }
        obj.toString()
    }
    else -> {
        val messages = JSONArray()
            .put(JSONObject().put("role", "system").put("content", system))
            .put(JSONObject().put("role", "user").put("content", batchJson))
        JSONObject()
            .put("model", model)
            .put("messages", messages)
            .put("stream", stream)
            .apply {
                when (thinking) {
                    "default" -> {}
                    "off" -> put("reasoning_effort", "none")
                    else -> put("reasoning_effort", thinking)
                }
            }.toString()
    }
}

/** One SSE event after joining its `event:` and `data:` lines. */
internal data class AiSseEvent(val event: String?, val data: String)

/** Minimal SSE line parser: tolerates missing blank lines, comments and optional spaces. */
internal class AiSseParser {
    private var eventName: String? = null
    private val data = StringBuilder()
    private var hasData = false

    fun feedLine(rawLine: String): List<AiSseEvent> {
        val out = mutableListOf<AiSseEvent>()
        val line = rawLine.trimEnd('\r')
        if (line.isEmpty()) {
            flush(out)
            return out
        }
        if (line.startsWith(":")) return out
        val colon = line.indexOf(':')
        val field = if (colon < 0) line else line.substring(0, colon)
        var value = if (colon < 0) "" else line.substring(colon + 1)
        if (value.startsWith(" ")) value = value.substring(1)
        when (field) {
            "event" -> eventName = value.trim()
            "data" -> {
                // OpenAI/Anthropic emit one JSON object per data line. Flush a previous data
                // line when a gateway omits the blank separator.
                if (hasData) flush(out)
                data.append(value)
                hasData = true
            }
        }
        return out
    }

    fun finish(): List<AiSseEvent> {
        val out = mutableListOf<AiSseEvent>()
        flush(out)
        return out
    }

    private fun flush(out: MutableList<AiSseEvent>) {
        if (!hasData) {
            eventName = null
            return
        }
        out += AiSseEvent(eventName, data.toString())
        data.setLength(0)
        hasData = false
        eventName = null
    }
}

internal data class AiStreamChunk(
    val delta: String = "",
    val done: Boolean = false,
    val error: String? = null,
    val finalText: String? = null
)

private fun aiErrorText(obj: JSONObject?, fallback: String): String {
    if (obj == null) return fallback
    val err = obj.opt("error")
    when (err) {
        is JSONObject -> err.optString("message").takeIf { it.isNotBlank() }?.let { return it }
        is String -> err.takeIf { it.isNotBlank() }?.let { return it }
    }
    return obj.optString("message").takeIf { it.isNotBlank() } ?: fallback
}

private fun aiResponsesText(obj: JSONObject?): String? {
    if (obj == null) return null
    val direct = obj.optString("output_text")
    if (direct.isNotBlank()) return direct
    val output = obj.optJSONArray("output") ?: return null
    val sb = StringBuilder()
    for (i in 0 until output.length()) {
        val item = output.optJSONObject(i) ?: continue
        val type = item.optString("type")
        if (type == "output_text") sb.append(item.optString("text"))
        if (type != "message") continue
        val content = item.optJSONArray("content") ?: continue
        for (j in 0 until content.length()) {
            val c = content.optJSONObject(j) ?: continue
            if (c.optString("type") in setOf("output_text", "text")) sb.append(c.optString("text"))
        }
    }
    return sb.toString().takeIf { it.isNotEmpty() }
}

/**
 * Extracts a text delta (or terminal/error signal) from one SSE event for each protocol.
 * Reasoning/thinking deltas are ignored so only visible translation text reaches the scanner.
 */
internal fun aiStreamDelta(protocol: String, eventName: String?, data: String): AiStreamChunk {
    val raw = data.trim()
    if (raw.isEmpty()) return AiStreamChunk()
    if (raw == "[DONE]") return AiStreamChunk(done = true)
    val obj = runCatching { JSONObject(raw) }.getOrNull() ?: return AiStreamChunk()
    return when (protocol) {
        AI_RESPONSES -> {
            val type = obj.optString("type").ifBlank { eventName.orEmpty() }
            when (type) {
                "response.output_text.delta" -> AiStreamChunk(delta = obj.optString("delta"))
                "response.output_text.done" -> AiStreamChunk(finalText = obj.optString("text"))
                "response.completed" -> AiStreamChunk(
                    done = true,
                    finalText = aiResponsesText(obj.optJSONObject("response"))
                )
                "response.failed" -> AiStreamChunk(
                    error = aiErrorText(obj.optJSONObject("response") ?: obj, "响应失败")
                )
                "error" -> AiStreamChunk(error = aiErrorText(obj, "响应错误"))
                else -> AiStreamChunk()
            }
        }
        AI_ANTHROPIC -> {
            val type = obj.optString("type").ifBlank { eventName.orEmpty() }
            when (type) {
                "content_block_delta" -> {
                    val delta = obj.optJSONObject("delta")
                    if (delta != null && delta.optString("type") == "text_delta") {
                        AiStreamChunk(delta = delta.optString("text"))
                    } else AiStreamChunk()
                }
                "content_block_start" -> {
                    val block = obj.optJSONObject("content_block")
                    if (block != null && block.optString("type") == "text") {
                        AiStreamChunk(delta = block.optString("text"))
                    } else AiStreamChunk()
                }
                "message_stop" -> AiStreamChunk(done = true)
                "error" -> AiStreamChunk(error = aiErrorText(obj, "响应错误"))
                else -> AiStreamChunk()
            }
        }
        else -> {
            val err = obj.opt("error")
            if (err != null && err != JSONObject.NULL) {
                return AiStreamChunk(error = aiErrorText(obj, "响应错误"))
            }
            val choices = obj.optJSONArray("choices") ?: return AiStreamChunk()
            val first = choices.optJSONObject(0) ?: return AiStreamChunk()
            val delta = first.optJSONObject("delta")
            if (delta != null && delta.has("content") && !delta.isNull("content")) {
                val content = delta.optString("content")
                if (content.isNotEmpty()) return AiStreamChunk(delta = content)
            }
            val message = first.optJSONObject("message")
            if (message != null && message.has("content") && !message.isNull("content")) {
                val content = message.optString("content")
                if (content.isNotEmpty()) return AiStreamChunk(finalText = content)
            }
            AiStreamChunk()
        }
    }
}

/**
 * Incremental scanner for the JSON string array returned by the translation prompt.
 * It skips code fences/prefix text until `[`, emits each completed string immediately, and
 * preserves completed elements when the stream is truncated. Escapes, `\uXXXX` and surrogate
 * pairs may be split across arbitrary chunk boundaries.
 */
internal class AiJsonArrayScanner {
    private enum class Mode { SEEK_START, VALUE_OR_END, EXPECT_VALUE, IN_STRING, ESCAPE, UNICODE, AFTER_VALUE, DONE, INVALID }

    private var mode = Mode.SEEK_START
    private val current = StringBuilder()
    private val unicode = StringBuilder()
    private val done = mutableListOf<String>()

    val items: List<String> get() = done
    val complete: Boolean get() = mode == Mode.DONE
    val invalid: Boolean get() = mode == Mode.INVALID

    fun feed(chunk: String): List<Pair<Int, String>> {
        val out = mutableListOf<Pair<Int, String>>()
        if (chunk.isEmpty()) return out
        for (ch in chunk) {
            when (mode) {
                Mode.SEEK_START -> if (ch == '[') mode = Mode.VALUE_OR_END
                Mode.VALUE_OR_END -> when {
                    ch.isWhitespace() -> {}
                    ch == '"' -> {
                        current.setLength(0)
                        mode = Mode.IN_STRING
                    }
                    ch == ']' -> mode = Mode.DONE
                    else -> mode = Mode.INVALID
                }
                Mode.EXPECT_VALUE -> when {
                    ch.isWhitespace() -> {}
                    ch == '"' -> {
                        current.setLength(0)
                        mode = Mode.IN_STRING
                    }
                    else -> mode = Mode.INVALID
                }
                Mode.IN_STRING -> when (ch) {
                    '"' -> {
                        val item = current.toString()
                        done.add(item)
                        out += (done.size - 1) to item
                        mode = Mode.AFTER_VALUE
                    }
                    '\\' -> mode = Mode.ESCAPE
                    else -> if (ch.code < 0x20) mode = Mode.INVALID else current.append(ch)
                }
                Mode.ESCAPE -> when (ch) {
                    '"' -> { current.append('"'); mode = Mode.IN_STRING }
                    '\\' -> { current.append('\\'); mode = Mode.IN_STRING }
                    '/' -> { current.append('/'); mode = Mode.IN_STRING }
                    'b' -> { current.append('\b'); mode = Mode.IN_STRING }
                    'f' -> { current.append('\u000C'); mode = Mode.IN_STRING }
                    'n' -> { current.append('\n'); mode = Mode.IN_STRING }
                    'r' -> { current.append('\r'); mode = Mode.IN_STRING }
                    't' -> { current.append('\t'); mode = Mode.IN_STRING }
                    'u' -> {
                        unicode.setLength(0)
                        mode = Mode.UNICODE
                    }
                    else -> mode = Mode.INVALID
                }
                Mode.UNICODE -> {
                    if (ch in '0'..'9' || ch in 'a'..'f' || ch in 'A'..'F') {
                        unicode.append(ch)
                        if (unicode.length == 4) {
                            current.append(unicode.toString().toInt(16).toChar())
                            unicode.setLength(0)
                            mode = Mode.IN_STRING
                        }
                    } else mode = Mode.INVALID
                }
                Mode.AFTER_VALUE -> when {
                    ch.isWhitespace() -> {}
                    ch == ',' -> mode = Mode.EXPECT_VALUE
                    ch == ']' -> mode = Mode.DONE
                    else -> mode = Mode.INVALID
                }
                Mode.DONE, Mode.INVALID -> {}
            }
        }
        return out
    }
}

internal data class AiStreamFinish(
    val newItems: List<Pair<Int, String>>,
    val items: List<String>,
    val complete: Boolean,
    val error: String?
)

/** Combines SSE event parsing, protocol delta extraction and the incremental array scanner. */
internal class AiStreamDecoder(val protocol: String, val expectedSize: Int) {
    private val sse = AiSseParser()
    private val scanner = AiJsonArrayScanner()
    private var anyDelta = false
    private var error: String? = null
    private var serviceError = false
    private var done = false

    val items: List<String> get() = scanner.items
    val finished: Boolean get() = done
    val failed: Boolean get() = error != null || scanner.invalid
    /** True only when the service emitted an error chunk; scanner and count errors stay false. */
    val serviceFailed: Boolean get() = serviceError

    fun feedLine(line: String): List<Pair<Int, String>> = process(sse.feedLine(line))

    fun finish(): AiStreamFinish {
        val tail = process(sse.finish())
        val err = error ?: if (scanner.invalid) "响应格式无法解析" else null
        val complete = err == null && scanner.complete &&
            (expectedSize < 0 || scanner.items.size == expectedSize)
        return AiStreamFinish(tail, scanner.items, complete, err)
    }

    private fun process(events: List<AiSseEvent>): List<Pair<Int, String>> {
        if (done) return emptyList()
        val out = mutableListOf<Pair<Int, String>>()
        for (event in events) {
            if (done) break
            val chunk = aiStreamDelta(protocol, event.event, event.data)
            if (chunk.error != null) {
                error = chunk.error
                serviceError = true
                continue
            }
            val text = when {
                chunk.delta.isNotEmpty() -> chunk.delta
                !anyDelta && !chunk.finalText.isNullOrEmpty() -> chunk.finalText
                else -> ""
            }
            if (text.isNotEmpty()) {
                anyDelta = true
                out += scanner.feed(text)
            }
            if (chunk.done) done = true
        }
        if (error == null && scanner.invalid) error = "响应格式无法解析"
        if (error == null && expectedSize >= 0 && scanner.items.size > expectedSize) {
            error = "译文数量超出预期"
        }
        return out
    }
}

/** Parses a complete (non-streamed) model response into the expected string array. */
internal fun parseAiOutputArray(output: String, expected: Int? = null): List<String> {
    val cleaned = output.trim()
        .removePrefix("```json").removePrefix("```").removeSuffix("```").trim()
    val array = JSONArray(cleaned)
    val out = ArrayList<String>(array.length())
    for (i in 0 until array.length()) {
        val value = array.opt(i)
        require(value is String) { "译文数组元素不是字符串" }
        out.add(value)
    }
    if (expected != null) require(out.size == expected) { "译文数量不匹配" }
    return out
}

internal fun numberAiTexts(texts: List<String>): List<String> =
    texts.mapIndexed { index, text -> "${index + 1}:$text" }

/**
 * Decodes numbered model replies back into zero-based positions of the sent subset.
 * Prefixes must be canonical ASCII `<1-based>:`, unknown/duplicate replies are ignored,
 * the first accepted reply per index wins, and whitespace after the colon is preserved.
 */
internal class AiNumberedReplies(size: Int) {
    private val count = size.coerceAtLeast(0)
    private val seen = BooleanArray(count)

    fun accept(raw: String): Pair<Int, String>? {
        val colon = raw.indexOf(':')
        if (colon <= 0) return null
        val prefix = raw.substring(0, colon)
        if (prefix.any { it !in '0'..'9' }) return null
        if (prefix.length > 1 && prefix[0] == '0') return null
        val number = prefix.toIntOrNull() ?: return null
        if (number !in 1..count) return null
        val index = number - 1
        if (seen[index]) return null
        seen[index] = true
        return index to raw.substring(colon + 1)
    }
}

internal data class TranslationProgress(
    val plan: TextPlan,
    val values: List<String>,
    val completed: Int,
    val total: Int,
    val completedBatches: Int,
    val totalBatches: Int,
    val signature: String,
    val done: Boolean = false,
    val failure: String? = null,
    val completedNodes: Set<Int> = emptySet()
)

internal class AiMissingTranslations : Exception("模型未返回完整译文，请重试")

/** Thrown when translation fails with partial progress or incomplete replies, carrying the latest progress. */
internal class AiTranslationFailure(
    val progress: TranslationProgress,
    cause: Throwable
) : Exception(cause.message?.takeIf { it.isNotBlank() } ?: "翻译失败", cause)

/**
 * Runs the batched translation with progress callbacks. Cached results emit one complete
 * progress event; misses emit an initial original-values event, one event per completed node
 * and batch, then a final done event after [writeCache]. Valid [resume] progress skips its
 * completed nodes (even when a translation equals the original). Each batch validates
 * placeholders, blank replies and reply length, retaining the original for bad items, then
 * asks [repairBatch] once for whatever is still missing. Incomplete batches do not abort later
 * batches; when anything remains missing at the end, [AiTranslationFailure] carries the partial
 * progress with an [AiMissingTranslations] cause. Network, HTTP, cancellation, configuration
 * and callback failures keep propagating.
 */
internal suspend fun runAiTranslation(
    plan: TextPlan,
    signature: String,
    cached: List<String>?,
    cacheOnly: Boolean,
    onProgress: suspend (TranslationProgress) -> Unit,
    requestBatch: suspend (List<String>, suspend (Int, String) -> Unit) -> List<String>,
    writeCache: suspend (List<String>) -> Unit = {},
    repairBatch: (suspend (List<String>, suspend (Int, String) -> Unit) -> List<String>)? = null,
    resume: TranslationProgress? = null
): List<String>? {
    val batches = runCatching { plan.batches() }.getOrDefault(emptyList())
    val total = batches.sumOf { it.size }
    val batchNodes = batches.flatten().toSet()
    if (cached != null) {
        require(cached.size == plan.originals.size)
        val progress = TranslationProgress(
            plan, cached, total, total, batches.size, batches.size, signature,
            done = true, completedNodes = batchNodes
        )
        onProgress(progress)
        return cached
    }
    if (cacheOnly) return null
    require(batches.size in 1..48)
    val values = plan.originals.toMutableList()
    val completedNodes = HashSet<Int>()
    val resumed = resume?.takeIf { r ->
        !r.done &&
            r.signature == signature &&
            r.plan.originals == plan.originals &&
            r.plan.masked == plan.masked &&
            r.values.size == plan.originals.size &&
            r.total == total &&
            r.totalBatches == batches.size &&
            r.completedNodes.size == r.completed &&
            r.completedNodes.all { it in batchNodes && r.values[it].isNotBlank() } &&
            runCatching { r.plan.batches() }.getOrNull() == batches
    }
    if (resumed != null) {
        for (i in resumed.completedNodes) {
            values[i] = resumed.values[i]
            completedNodes.add(i)
        }
    }
    var completedBatches = batches.count { batch -> batch.all { it in completedNodes } }
    fun progress(done: Boolean = false, failure: String? = null) = TranslationProgress(
        plan, values.toList(), completedNodes.size, total, completedBatches, batches.size,
        signature, done, failure, completedNodes.toSet()
    )
    onProgress(progress())
    try {
        for (batch in batches) {
            currentCoroutineContext().ensureActive()
            val pending = batch.filter { it !in completedNodes }
            if (pending.isEmpty()) continue
            suspend fun applyReply(subset: List<Int>, n: Int, reply: String) {
                require(n in subset.indices) { "译文序号越界" }
                val i = subset[n]
                if (i in completedNodes) return
                val restored = try {
                    plan.restore(i, reply)
                } catch (_: IllegalArgumentException) {
                    return
                }
                currentCoroutineContext().ensureActive()
                values[i] = restored
                completedNodes.add(i)
                onProgress(progress())
            }
            val _ = requestBatch(pending.map { plan.masked[it] }) { n, reply ->
                applyReply(pending, n, reply)
            }
            val missing = pending.filter { it !in completedNodes }
            if (missing.isNotEmpty() && repairBatch != null) {
                currentCoroutineContext().ensureActive()
                val _ = repairBatch(missing.map { plan.masked[it] }) { n, reply ->
                    applyReply(missing, n, reply)
                }
            }
            if (batch.all { it in completedNodes }) {
                currentCoroutineContext().ensureActive()
                completedBatches++
                onProgress(progress())
            }
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        if (completedNodes.isEmpty()) throw e
        val failed = progress(failure = e.message?.takeIf { it.isNotBlank() } ?: "翻译失败")
        onProgress(failed)
        throw AiTranslationFailure(failed, e)
    }
    if (completedNodes.size != total) {
        currentCoroutineContext().ensureActive()
        val cause = AiMissingTranslations()
        val failed = progress(failure = cause.message)
        onProgress(failed)
        throw AiTranslationFailure(failed, cause)
    }
    try {
        val finalValues = values.toList()
        writeCache(finalValues)
        onProgress(progress(done = true))
        return finalValues
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        if (completedNodes.isEmpty()) throw e
        val failed = progress(failure = e.message?.takeIf { it.isNotBlank() } ?: "翻译失败")
        onProgress(failed)
        throw AiTranslationFailure(failed, e)
    }
}
