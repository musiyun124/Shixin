package app.shixin.mail

import android.net.Uri
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.URL
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import javax.net.ssl.HttpsURLConnection
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

internal const val GOOGLE_GTX_ENGINE = "google-gtx-v2"
internal fun googleLanguageCode(label: String): String = when (label) {
    "简体中文" -> "zh-CN"
    "繁体中文" -> "zh-TW"
    "英语" -> "en"
    "日语" -> "ja"
    "韩语" -> "ko"
    "法语" -> "fr"
    "德语" -> "de"
    "西班牙语" -> "es"
    "意大利语" -> "it"
    "葡萄牙语" -> "pt"
    else -> "zh-CN"
}
internal enum class GoogleFailure(val message: String) {
    NETWORK("无法连接 Google，请检查网络后重试"),
    TIMEOUT("Google 翻译请求超时，请重试"),
    RATE("Google 翻译服务限流，请稍后重试"),
    HTTP("Google 翻译服务暂时不可用，请稍后重试"),
    MALFORMED("Google 翻译返回异常，请重试"),
    EMPTY("Google 翻译未返回译文，请重试")
}
internal class GoogleTranslationException(val failure: GoogleFailure) : Exception(failure.message)
internal data class GoogleHttpResponse(
    val status: Int,
    val body: String = "",
    val retryAfter: String? = null,
    val fallback: Boolean = false,
    /** Google redirected to its human-verification page; never stores the Location URL. */
    val blocked: Boolean = false
)

/** Only successful chunks are stored. The signature prevents cross-document reuse. */
internal data class GoogleResult(
    val signature: String,
    val subject: String,
    val body: String,
    val completed: Int,
    val total: Int,
    val chunks: Map<Int, String>,
    val failure: GoogleFailure? = null
) {
    val complete: Boolean get() = completed == total && failure == null
    fun encode(): String {
        val entries = JSONArray()
        chunks.toSortedMap().forEach { (index, text) -> entries.put(JSONObject().put("index", index).put("text", text)) }
        return JSONObject().put("signature", signature).put("chunks", entries).toString()
    }
}

internal fun googlePlanSignature(plan: GooglePlan): String = fingerprint(
    GOOGLE_GTX_ENGINE, plan.targetLanguage,
    plan.subject.joinToString("") { "${it.translate}:${it.text.length}:${it.text}" },
    plan.body.joinToString("") { "${it.translate}:${it.text.length}:${it.text}" }
)

private fun googleResult(plan: GooglePlan, chunks: Map<Int, String>, failure: GoogleFailure? = null): GoogleResult {
    var index = 0
    fun render(pieces: List<GooglePiece>): String = buildString {
        for (piece in pieces) {
            if (!piece.translate) append(piece.text)
            else {
                val text = chunks[index++]
                if (text != null) append(text)
            }
        }
    }
    val subject = render(plan.subject)
    val body = render(plan.body)
    return GoogleResult(googlePlanSignature(plan), subject, body, chunks.size, index, chunks.toMap(), failure)
}

/** Cache payloads contain no executable markup and are validated against this exact plan. */
internal fun decodeGoogleResult(plan: GooglePlan, raw: String?): GoogleResult? = try {
    if (raw == null) null else {
        val json = JSONObject(raw)
        if (json.getString("signature") != googlePlanSignature(plan)) null else {
            val total = (plan.subject + plan.body).count { it.translate }
            val entries = json.getJSONArray("chunks")
            val chunks = mutableMapOf<Int, String>()
            for (i in 0 until entries.length()) {
                val item = entries.getJSONObject(i)
                val index = item.getInt("index")
                val text = item.getString("text")
                require(index in 0 until total && text.isNotBlank() && text.length <= 262144)
                chunks[index] = text
            }
            googleResult(plan, chunks)
        }
    }
} catch (_: Exception) { null }

internal fun googleRequestUri(text: String): Uri = googleRequestUri(text, "zh-CN")

internal fun googleRequestUri(text: String, targetLanguage: String): Uri = Uri.Builder()
    .scheme("https").authority("translate.googleapis.com").path("/translate_a/single")
    .appendQueryParameter("client", "gtx").appendQueryParameter("sl", "auto")
    .appendQueryParameter("tl", targetLanguage).appendQueryParameter("dj", "1")
    .appendQueryParameter("dt", "t").appendQueryParameter("ie", "UTF-8")
    .appendQueryParameter("q", text).build()

/** Direct Google fallback endpoint used only when the primary endpoint is throttled. */
internal fun googleFallbackRequestUri(text: String): Uri = googleFallbackRequestUri(text, "zh-CN")

internal fun googleFallbackRequestUri(text: String, targetLanguage: String): Uri = Uri.Builder()
    .scheme("https").authority("clients5.google.com").path("/translate_a/t")
    .appendQueryParameter("client", "dict-chrome-ex").appendQueryParameter("sl", "auto")
    .appendQueryParameter("tl", targetLanguage).appendQueryParameter("q", text).build()

internal fun parseGoogleTranslation(raw: String): String {
    if (raw.length > 262144) { android.util.Log.w("GoogleGTX", "response too large"); throw GoogleTranslationException(GoogleFailure.MALFORMED) }
    try {
        val root = JSONObject(raw)
        val sentences = root.optJSONArray("sentences") ?: throw GoogleTranslationException(GoogleFailure.MALFORMED)
        val translated = buildString {
            for (i in 0 until sentences.length()) {
                val sentence = sentences.optJSONObject(i) ?: throw GoogleTranslationException(GoogleFailure.MALFORMED)
                if (sentence.has("trans")) {
                    val text = sentence.getString("trans")
                    if (text.isNotEmpty()) append(text)
                }
            }
        }
        if (translated.isBlank()) throw GoogleTranslationException(GoogleFailure.EMPTY)
        return translated
    } catch (e: GoogleTranslationException) { throw e }
    catch (e: Exception) {
        // 记录脱敏的异常类型，便于定位返回解析问题（不记录原文或译文）。
        android.util.Log.w("GoogleGTX", "parse failed: " + e.javaClass.simpleName)
        throw GoogleTranslationException(GoogleFailure.MALFORMED)
    }
}

/** Fallback endpoint returns rows like [["译文","en"]]; keep only translated text. */
internal fun parseGoogleFallback(raw: String): String {
    if (raw.length > 262144) { android.util.Log.w("GoogleGTX", "fallback response too large"); throw GoogleTranslationException(GoogleFailure.MALFORMED) }
    try {
        val root = JSONArray(raw)
        val translated = buildString {
            for (i in 0 until root.length()) {
                when (val row = root.opt(i)) {
                    is JSONArray -> {
                        val text = row.optString(0, "")
                        if (text.isNotEmpty()) append(text)
                    }
                    is JSONObject -> {
                        val text = row.optString("trans", "")
                        if (text.isNotEmpty()) append(text)
                    }
                    is String -> if (row.isNotEmpty()) append(row)
                }
            }
        }
        if (translated.isBlank()) throw GoogleTranslationException(GoogleFailure.EMPTY)
        return translated
    } catch (e: GoogleTranslationException) { throw e }
    catch (e: Exception) {
        android.util.Log.w("GoogleGTX", "fallback parse failed: " + e.javaClass.simpleName)
        throw GoogleTranslationException(GoogleFailure.MALFORMED)
    }
}

/** No logging: the URI contains private mail text. Never attach it to public errors. */
internal suspend fun googleHttpRequest(text: String): GoogleHttpResponse = googleHttpRequest(text, "zh-CN")

internal suspend fun googleHttpRequest(text: String, targetLanguage: String): GoogleHttpResponse {
    require(googleEncodedLength(text) <= 1800)
    return googleGet(googleRequestUri(text, targetLanguage), fallback = false)
}

internal suspend fun googleFallbackHttpRequest(text: String): GoogleHttpResponse = googleFallbackHttpRequest(text, "zh-CN")

internal suspend fun googleFallbackHttpRequest(text: String, targetLanguage: String): GoogleHttpResponse {
    require(googleEncodedLength(text) <= 1800)
    return googleGet(googleFallbackRequestUri(text, targetLanguage), fallback = true)
}

/** Primary endpoint first; when it is throttled/unavailable try Google's other direct endpoint. */
internal suspend fun googleTranslateRequest(text: String): GoogleHttpResponse = googleTranslateRequest(text, "zh-CN")

internal suspend fun googleTranslateRequest(text: String, targetLanguage: String): GoogleHttpResponse {
    val primary = try { googleHttpRequest(text, targetLanguage) }
    catch (e: CancellationException) { throw e }
    catch (_: GoogleTranslationException) { null }
    if (primary != null && primary.status in 200..299) return primary
    val fallback = try { googleFallbackHttpRequest(text, targetLanguage) }
    catch (e: CancellationException) { throw e }
    catch (e: GoogleTranslationException) { if (primary == null) throw e else return primary }
    if (fallback.status in 200..299) return fallback
    return when {
        primary?.status == 429 -> primary
        fallback.status == 429 -> fallback
        else -> primary ?: fallback
    }
}

/**
 * Shared request setup for both Google endpoints. Android's default Dalvik User-Agent is
 * redirected to /sorry by Google, so send the same mobile browser UA used elsewhere.
 */
internal fun configureGoogleConnection(connection: HttpsURLConnection) {
    connection.requestMethod = "GET"
    connection.instanceFollowRedirects = false
    connection.connectTimeout = 15000
    connection.readTimeout = 20000
    connection.useCaches = false
    connection.setRequestProperty("Accept", "application/json")
    connection.setRequestProperty("User-Agent", MOBILE_UA)
}

private suspend fun googleGet(uri: Uri, fallback: Boolean): GoogleHttpResponse = withContext(Dispatchers.IO) {
    currentCoroutineContext().ensureActive()
    require(uri.toString().length <= 2200) // internal conservative complete-URL budget, not an API limit
    val connection = URL(uri.toString()).openConnection() as HttpsURLConnection
    configureGoogleConnection(connection)
    suspendCancellableCoroutine { continuation ->
        continuation.invokeOnCancellation { connection.disconnect() }
        try {
            if (continuation.isActive) {
                val status = connection.responseCode
                val retry = connection.getHeaderField("Retry-After")
                // Location can echo the query text: only detect Google's /sorry redirect, never retain it.
                val blocked = status in 300..499 && connection.getHeaderField("Location")?.contains("/sorry") == true
                val body = if (status in 200..299) connection.inputStream.use { stream ->
                    val out = ByteArrayOutputStream()
                    val bytes = ByteArray(4096)
                    while (true) {
                        if (!continuation.isActive) throw CancellationException("Translation cancelled")
                        val read = stream.read(bytes)
                        if (read < 0) break
                        if (out.size() + read > 262144) throw GoogleTranslationException(GoogleFailure.MALFORMED)
                        out.write(bytes, 0, read)
                    }
                    out.toString("UTF-8")
                } else "" // Do not expose or persist service error bodies.
                if (status !in 200..299) android.util.Log.w("GoogleGTX", (if (fallback) "fallback" else "primary") + " http status " + status + (if (blocked) " blocked" else ""))
                if (continuation.isActive) continuation.resume(GoogleHttpResponse(status, body, retry, fallback, blocked))
            }
        } catch (e: Exception) {
            if (continuation.isActive) continuation.resumeWithException(when (e) {
                is CancellationException -> e
                is GoogleTranslationException -> e
                is SocketTimeoutException -> GoogleTranslationException(GoogleFailure.TIMEOUT)
                else -> GoogleTranslationException(GoogleFailure.NETWORK)
            })
        } finally { connection.disconnect() }
    }
}

/** Retry-After seconds and RFC 1123 dates. Long waits stop rather than retry early. */
internal fun googleRetryAfterMillis(value: String?, nowMillis: Long = System.currentTimeMillis()): Long? {
    val raw = value?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    raw.toLongOrNull()?.let { return if (it < 0) null else if (it > Long.MAX_VALUE / 1000) Long.MAX_VALUE else it * 1000 }
    return runCatching { (ZonedDateTime.parse(raw, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant().toEpochMilli() - nowMillis).coerceAtLeast(0) }.getOrNull()
}

/** Serial execution; at most three attempts per chunk. Tests inject transport and sleeper. */
internal suspend fun googleTranslate(
    plan: GooglePlan,
    previous: GoogleResult? = null,
    transport: suspend (String) -> GoogleHttpResponse = { text -> googleTranslateRequest(text, plan.targetLanguage) },
    sleeper: suspend (Long) -> Unit = { delay(it) },
    onProgress: suspend (GoogleResult) -> Unit = {}
): GoogleResult {
    val requests = (plan.subject + plan.body).filter { it.translate }
    val saved = if (previous?.signature == googlePlanSignature(plan)) previous.chunks.filter { (i, s) -> i in requests.indices && s.isNotBlank() }.toMutableMap() else mutableMapOf()
    onProgress(googleResult(plan, saved))
    for ((index, piece) in requests.withIndex()) {
        currentCoroutineContext().ensureActive()
        if (saved.containsKey(index)) continue
        var failure: GoogleFailure? = null
        for (attempt in 0..2) {
            currentCoroutineContext().ensureActive()
            var waitMillis = 500L shl attempt
            var retryable = false
            try {
                val response = transport(piece.text)
                when {
                    response.status in 200..299 -> {
                        saved[index] = if (response.fallback) parseGoogleFallback(response.body) else parseGoogleTranslation(response.body)
                        failure = null
                    }
                    response.status == 429 -> {
                        failure = GoogleFailure.RATE
                        waitMillis = googleRetryAfterMillis(response.retryAfter) ?: waitMillis
                        retryable = waitMillis <= 8000
                    }
                    else -> {
                        failure = if (response.blocked) GoogleFailure.RATE else GoogleFailure.HTTP
                        retryable = response.status in 500..599
                    }
                }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                failure = when (e) {
                    is GoogleTranslationException -> e.failure
                    is SocketTimeoutException -> GoogleFailure.TIMEOUT
                    is IOException -> GoogleFailure.NETWORK
                    else -> GoogleFailure.MALFORMED
                }
                retryable = failure == GoogleFailure.NETWORK || failure == GoogleFailure.TIMEOUT
            }
            if (failure == null) break
            if (!retryable || attempt == 2) break
            sleeper(waitMillis)
        }
        currentCoroutineContext().ensureActive()
        val result = googleResult(plan, saved, failure)
        onProgress(result)
        if (failure != null) return result // Keep success; stop, never hammer remaining chunks.
    }
    return googleResult(plan, saved)
}
