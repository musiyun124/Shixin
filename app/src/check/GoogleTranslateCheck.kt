package app.shixin.mail

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import java.net.ConnectException
import java.net.SocketTimeoutException

/** Offline synthetic fixtures only. No real mail, credentials or external requests. */
fun main() = runBlocking {
    fun response(text: String) = GoogleHttpResponse(200, JSONObjectFixture(text))
    val plan = GooglePlan(listOf(GooglePiece("Hello", true)), listOf(GooglePiece("First paragraph", true), GooglePiece("\n\n", false), GooglePiece("Second paragraph", true), GooglePiece(" https://example.org a@example.org `code()`", false)))
    val requests = mutableListOf<String>()
    val progress = mutableListOf<Int>()
    val result = googleTranslate(plan, transport = { text ->
        requests += text
        response(when (text) { "Hello" -> "你好"; "First paragraph" -> "第一段"; else -> "第二段" })
    }, onProgress = { progress += it.completed })
    check(result.complete && result.completed == 3 && result.total == 3)
    check(result.subject == "你好")
    check(result.body == "第一段\n\n第二段 https://example.org a@example.org `code()`")
    check(requests == listOf("Hello", "First paragraph", "Second paragraph"))
    check(progress == listOf(0, 1, 2, 3))
    check(parseGoogleTranslation("""{"sentences":[{"trans":"你"},{"trans":""},{"trans":"好"}]}""") == "你好")
    check(parseGoogleFallback("""[["你好","en"]]""") == "你好")
    check(parseGoogleFallback("""[["我们的条款和隐私政策的更新\n我们写信是为了让您了解这些变化。","en"]]""") == "我们的条款和隐私政策的更新\n我们写信是为了让您了解这些变化。")

    val decoded = decodeGoogleResult(plan, result.encode())!!
    var cacheCalls = 0
    check(googleTranslate(plan, decoded, transport = { cacheCalls++; error("Cache must not request") }).complete)
    check(cacheCalls == 0)
    val changed = plan.copy(body = listOf(GooglePiece("Changed", true)))
    check(decodeGoogleResult(changed, result.encode()) == null)
    check(decodeGoogleResult(plan, "not json") == null)
    check(decodeGoogleResult(plan, """{"signature":"${result.signature}","chunks":[{"index":900,"text":"bad"}]}""") == null)
    check(GOOGLE_GTX_ENGINE == "google-gtx-v2")

    // Language mapping: every supported display name maps to a unique non-empty Google code.
    val languageLabels = listOf("简体中文","繁体中文","英语","日语","韩语","法语","德语","西班牙语","意大利语","葡萄牙语")
    val languageCodes = languageLabels.map(::googleLanguageCode)
    check(languageCodes == listOf("zh-CN","zh-TW","en","ja","ko","fr","de","es","it","pt"))
    check(languageCodes.all { it.isNotBlank() } && languageCodes.toSet().size == languageLabels.size)
    check(googleLanguageCode("未知语言") == "zh-CN" && googleLanguageCode("") == "zh-CN")

    // A different target language changes the signature and never reuses another language's chunks.
    val zhSignature = fingerprint(GOOGLE_GTX_ENGINE, "zh-CN",
        plan.subject.joinToString("") { "${it.translate}:${it.text.length}:${it.text}" },
        plan.body.joinToString("") { "${it.translate}:${it.text.length}:${it.text}" })
    check(googlePlanSignature(plan) == zhSignature)
    val enPlan = plan.copy(targetLanguage = "en")
    check(enPlan.targetLanguage == "en")
    check(googlePlanSignature(enPlan) != result.signature)
    check(decodeGoogleResult(enPlan, result.encode()) == null)
    val enRequests = mutableListOf<String>()
    val enResult = googleTranslate(enPlan, decoded, transport = { text ->
        enRequests += text
        response(when (text) { "Hello" -> "Hello"; "First paragraph" -> "First"; else -> "Second" })
    })
    check(enResult.complete && enRequests == listOf("Hello", "First paragraph", "Second paragraph"))
    check(enResult.signature != result.signature)

    val legacySignature = fingerprint("google-gtx-v1", "zh-CN",
        plan.subject.joinToString("") { "${it.translate}:${it.text.length}:${it.text}" },
        plan.body.joinToString("") { "${it.translate}:${it.text.length}:${it.text}" })
    val legacyPayload = """{"signature":"$legacySignature","chunks":[{"index":0,"text":"旧译文"}]}"""
    check(legacySignature != result.signature)
    check(decodeGoogleResult(plan, legacyPayload) == null)

    var calls = 0
    val waits = mutableListOf<Long>()
    val partial = googleTranslate(plan, transport = {
        calls++
        if (calls == 1) response("你好") else GoogleHttpResponse(503)
    }, sleeper = { waits += it })
    check(!partial.complete && partial.completed == 1 && partial.failure == GoogleFailure.HTTP)
    check(partial.subject == "你好" && partial.body == "\n\n https://example.org a@example.org `code()`")
    check(!partial.body.contains("【尚未翻译】"))
    check(calls == 4 && waits == listOf(500L, 1000L))
    val retryRequests = mutableListOf<String>()
    val retried = googleTranslate(plan, partial, transport = { retryRequests += it; response("恢复") })
    check(retried.complete && retried.subject == "你好")
    check(retryRequests == listOf("First paragraph", "Second paragraph"))

    val single = GooglePlan(listOf(GooglePiece("Only test text", true)), emptyList())
    suspend fun fails(expected: GoogleFailure, transport: suspend (String) -> GoogleHttpResponse) {
        val failed = googleTranslate(single, transport = transport, sleeper = {})
        check(failed.failure == expected && failed.completed == 0 && !failed.complete)
    }
    fails(GoogleFailure.NETWORK) { throw ConnectException("must not leak private URL") }
    fails(GoogleFailure.TIMEOUT) { throw SocketTimeoutException("must not leak body") }
    fails(GoogleFailure.MALFORMED) { GoogleHttpResponse(200, "not-json") }
    fails(GoogleFailure.MALFORMED) { GoogleHttpResponse(200, "{}") }
    fails(GoogleFailure.EMPTY) { GoogleHttpResponse(200, """{"sentences":[]}""") }
    fails(GoogleFailure.EMPTY) { GoogleHttpResponse(200, """{"sentences":[{"trans":""}]}""") }
    fails(GoogleFailure.MALFORMED) { GoogleHttpResponse(200, "x".repeat(262145)) }
    fails(GoogleFailure.HTTP) { GoogleHttpResponse(403) }
    fails(GoogleFailure.HTTP) { GoogleHttpResponse(302) }
    fails(GoogleFailure.RATE) { GoogleHttpResponse(302, blocked = true) }
    fails(GoogleFailure.RATE) { GoogleHttpResponse(403, blocked = true) }

    // Android's default Dalvik UA is rejected by Google; both endpoints must send MOBILE_UA.
    val connection = FixtureHttpsConnection()
    configureGoogleConnection(connection)
    check(connection.requestMethod == "GET")
    check(!connection.instanceFollowRedirects)
    check(connection.connectTimeout == 15000 && connection.readTimeout == 20000)
    check(!connection.useCaches)
    check(connection.getRequestProperty("Accept") == "application/json")
    check(connection.getRequestProperty("User-Agent") == MOBILE_UA)
    check(!connection.getRequestProperty("User-Agent").startsWith("Dalvik"))
    fails(GoogleFailure.MALFORMED) { GoogleHttpResponse(200, "not-json", fallback = true) }
    fails(GoogleFailure.EMPTY) { GoogleHttpResponse(200, "[]", fallback = true) }
    val fallbackOk = googleTranslate(single, transport = { GoogleHttpResponse(200, """[["备用译文","en"]]""", fallback = true) }, sleeper = {})
    check(fallbackOk.complete && fallbackOk.subject == "备用译文")

    calls = 0
    waits.clear()
    val limited = googleTranslate(single, transport = { calls++; GoogleHttpResponse(429, retryAfter = "120") }, sleeper = { waits += it })
    check(limited.failure == GoogleFailure.RATE && calls == 1 && waits.isEmpty())
    calls = 0
    val shortLimit = googleTranslate(single, transport = { calls++; GoogleHttpResponse(429, retryAfter = "2") }, sleeper = { waits += it })
    check(shortLimit.failure == GoogleFailure.RATE && calls == 3 && waits == listOf(2000L, 2000L))
    check(googleRetryAfterMillis("Thu, 01 Jan 1970 00:00:05 GMT", 1000) == 4000L)
    check(googleRetryAfterMillis("-1") == null)
    check(googleRetryAfterMillis("oops") == null)

    // An active request and retry backoff both propagate cancellation, no final success.
    val started = CompletableDeferred<Unit>()
    val blocked = async {
        googleTranslate(single, transport = { started.complete(Unit); delay(60000); response("No") })
    }
    started.await()
    blocked.cancelAndJoin()
    check(blocked.isCancelled)
    var cancellationEscaped = false
    try { googleTranslate(single, transport = { throw CancellationException("Cancelled") }) }
    catch (_: CancellationException) { cancellationEscaped = true }
    check(cancellationEscaped)
    val waiting = CompletableDeferred<Unit>()
    val backoff = async {
        googleTranslate(single, transport = { GoogleHttpResponse(503) }, sleeper = { waiting.complete(Unit); delay(60000) })
    }
    waiting.await()
    backoff.cancelAndJoin()
    check(backoff.isCancelled)
    check(GoogleFailure.entries.none { it.message.contains("http") || it.message.contains("Only test") })
    println("Google GTX: ordered title/body, partial resume/cache signature, failures/retries/Retry-After and cancellation passed")
}

private fun JSONObjectFixture(text: String): String = org.json.JSONObject().put("sentences", org.json.JSONArray().put(org.json.JSONObject().put("trans", text))).toString()

private class FixtureHttpsConnection : javax.net.ssl.HttpsURLConnection(java.net.URL("https://example.invalid/")) {
    override fun connect() {}
    override fun disconnect() {}
    override fun usingProxy() = false
    override fun getCipherSuite(): String? = null
    override fun getLocalCertificates(): Array<java.security.cert.Certificate>? = null
    override fun getServerCertificates(): Array<java.security.cert.Certificate>? = null
}
