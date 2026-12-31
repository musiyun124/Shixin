package app.shixin.mail

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.Proxy
import java.net.URI
import java.util.concurrent.atomic.AtomicReference
import javax.net.ssl.HttpsURLConnection
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

internal suspend fun requestAiMail(
    engine: Engine,
    task: AiTask,
    subject: String,
    body: String,
    intent: String = "",
    options: AiTaskOptions = AiTaskOptions(),
): String {
    require(task != AiTask.TRANSLATION) { "翻译任务请使用翻译入口" }
    validateAiMailInput(subject, body, intent)
    validateAiEngine(engine)
    val prompt = aiMailPrompt(task, subject, body, intent, options)
    val payload = aiRequestPayload(
        engine.protocol,
        engine.model,
        prompt.system,
        prompt.user,
        engine.thinking,
        false,
    ).toByteArray(Charsets.UTF_8)
    val raw = aiMailHttp(engine) { connection -> postAiJson(engine, connection, payload) }
    val parsed = parseAiMailResponse(engine.protocol, raw)
    return cleanAiMailOutput(task, parsed)
}

internal suspend fun probeAiService(engine: Engine): String {
    validateAiEngine(engine)
    val prompt = aiProbePrompt()
    val payload = aiRequestPayload(
        engine.protocol,
        engine.model,
        prompt.system,
        prompt.user,
        engine.thinking,
        false,
    ).toByteArray(Charsets.UTF_8)
    val raw = aiMailHttp(engine) { connection -> postAiJson(engine, connection, payload) }
    val parsed = parseAiMailResponse(engine.protocol, raw)
    val text = parsed.trim()
    require(text.isNotEmpty()) { "模型未返回内容" }
    require(text.length <= AI_PROBE_MAX_OUTPUT_CHARS) { "模型返回内容过长" }
    return text
}

private fun validateAiEngine(engine: Engine) {
    require(engine.model.isNotBlank()) { "请先选择模型" }
    require(engine.key.isNotBlank() && engine.key.all { it.code in 33..126 }) {
        "API Key 不能为空，且只能包含可见 ASCII 字符"
    }
    for ((name, value) in engine.headers) {
        require(validAiHeaderName(name)) { "自定义请求头名称不合法：$name" }
        require(validAiHeaderValue(value)) { "自定义请求头内容不合法：$name" }
    }
}

private fun openAiMailConnection(uri: URI): HttpURLConnection {
    val url = uri.toURL()
    return if (uri.scheme.equals("http", true)) {
        val host = uri.host?.lowercase()
        require(host == "127.0.0.1" || host == "localhost")
        url.openConnection(Proxy.NO_PROXY) as HttpURLConnection
    } else {
        require(uri.scheme.equals("https", true))
        url.openConnection() as HttpsURLConnection
    }
}

private fun postAiJson(
    engine: Engine,
    connection: HttpURLConnection,
    payload: ByteArray,
): String {
    connection.instanceFollowRedirects = false
    connection.useCaches = false
    connection.connectTimeout = 15000
    connection.readTimeout = 60000
    connection.requestMethod = "POST"
    connection.doOutput = true
    connection.setFixedLengthStreamingMode(payload.size)
    connection.setRequestProperty("User-Agent", MOBILE_UA)
    connection.setRequestProperty("Content-Type", "application/json; charset=utf-8")
    connection.setRequestProperty("Accept", "application/json")
    if (engine.protocol == AI_ANTHROPIC) {
        connection.setRequestProperty("x-api-key", engine.key)
        connection.setRequestProperty("anthropic-version", "2023-06-01")
    } else {
        connection.setRequestProperty("Authorization", "Bearer ${engine.key}")
    }
    // Custom headers go last so they can override built-ins, including Authorization.
    for ((name, value) in engine.headers) {
        require(validAiHeaderName(name)) { "自定义请求头名称不合法：$name" }
        require(validAiHeaderValue(value)) { "自定义请求头内容不合法：$name" }
        connection.setRequestProperty(name, value)
    }
    connection.outputStream.use { it.write(payload) }
    if (connection.responseCode != 200) throw TranslationHttp(connection.responseCode)
    return readAiResponseCapped(connection, AI_MAIL_MAX_RESPONSE_BYTES)
}

private fun readAiResponseCapped(connection: HttpURLConnection, maxBytes: Int): String {
    val out = ByteArrayOutputStream()
    val buffer = ByteArray(8192)
    connection.inputStream.use { input ->
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            if (out.size() + count > maxBytes) {
                throw IllegalArgumentException("服务响应过大")
            }
            out.write(buffer, 0, count)
        }
    }
    return String(out.toByteArray(), Charsets.UTF_8)
}

/**
 * Runs one blocking HTTP exchange on a child IO worker. Cancellation actively disconnects the
 * connection from the cancellation handler so a blocked connect/read is interrupted promptly,
 * instead of waiting for an onCompletion callback after the worker finishes.
 */
internal suspend fun <T> aiMailHttp(
    engine: Engine,
    open: (URI) -> HttpURLConnection = ::openAiMailConnection,
    block: (HttpURLConnection) -> T,
): T = coroutineScope {
    val connectionRef = AtomicReference<HttpURLConnection?>(null)
    val outcome = CompletableDeferred<Unit>()
    val resultRef = AtomicReference<Result<T>?>(null)
    val worker = launch(Dispatchers.IO) {
        val result = runCatching {
            ensureActive()
            val connection = open(engine.endpoint)
            connectionRef.set(connection)
            try {
                ensureActive()
                block(connection)
            } finally {
                connectionRef.compareAndSet(connection, null)
                val _ = runCatching { connection.disconnect() }
            }
        }
        resultRef.set(result)
        outcome.complete(Unit)
    }
    try {
        suspendCancellableCoroutine<Result<T>> { continuation ->
            outcome.invokeOnCompletion { cause ->
                if (!continuation.isActive) return@invokeOnCompletion
                if (cause != null) {
                    continuation.resumeWithException(cause)
                } else {
                    val result = resultRef.get()
                    if (result == null) {
                        continuation.resumeWithException(IllegalStateException("AI 请求未返回结果"))
                    } else {
                        continuation.resume(result)
                    }
                }
            }
            continuation.invokeOnCancellation {
                worker.cancel()
                connectionRef.get()?.let { val _ = runCatching { it.disconnect() } }
            }
        }.getOrThrow()
    } catch (e: CancellationException) {
        worker.cancel()
        connectionRef.get()?.let { val _ = runCatching { it.disconnect() } }
        throw e
    }
}
