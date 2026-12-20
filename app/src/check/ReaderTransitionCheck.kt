package app.shixin.mail

private fun result(completed: Int, total: Int, failure: GoogleFailure? = null) = GoogleResult(
    signature = "sig", subject = "主题", body = "正文",
    completed = completed, total = total, chunks = emptyMap(), failure = failure
)

private val plan = GooglePlan(
    subject = emptyList(),
    body = listOf(GooglePiece("Hello", true, listOf(GoogleTextSlice(0, 0, 5)))),
    nodeCount = 1
)

fun main() {
    check(googleResultTerminal(null))
    check(!googleResultTerminal(result(1, 5)))
    check(googleResultTerminal(result(5, 5)))
    check(googleResultTerminal(result(2, 5, failure = GoogleFailure.RATE)))
    check(googleResultTerminal(result(0, 0)))

    // Non-terminal chunks never replace the reader HTML while a translation plan is active.
    check(!readerTranslationCommit(plan, result(1, 5)))
    check(!readerTranslationCommit(plan, result(4, 5)))
    check(readerTranslationCommit(plan, result(5, 5)))
    check(readerTranslationCommit(plan, result(2, 5, failure = GoogleFailure.RATE)))
    check(readerTranslationCommit(null, result(1, 5)))
    check(readerTranslationCommit(null, null))

    // Incremental DOM updates may apply any partial result while a plan is active.
    check(readerIncrementalCommit(plan, result(1, 5)))
    check(readerIncrementalCommit(plan, result(5, 5)))
    check(readerIncrementalCommit(plan, null))
    check(!readerIncrementalCommit(null, result(1, 5)))
    check(!readerIncrementalCommit(null, null))

    // A page computed from an older partial must never overwrite a newer terminal result.
    val partial = result(1, 5)
    val done = result(5, 5)
    check(readerResultCurrent(partial, partial))
    check(!readerResultCurrent(partial, done))
    check(readerResultCurrent(done, done))
    check(!readerResultCurrent(partial, null))

    // Viewing original before the translation finished leaves the HTML untouched (no reload).
    check(!readerContentChanged("<p>原文</p>", "<p>原文</p>"))
    check(readerContentChanged("<p>原文</p>", "<p>译文</p>"))

    // Explicit WebView content height measurement: CSS px -> dp with scale/density fallbacks.
    check(readerHeightDp(100.0, 3f, 3f, 80, 1000) == 100)
    check(readerHeightDp(600.0, 1.8f, 3f, 80, 1000) == 360)
    check(readerHeightDp(20.0, 3f, 3f, 80, 1000) == 80)
    check(readerHeightDp(5000.0, 3f, 3f, 80, 1000) == 1000)
    check(readerHeightDp(0.0, 3f, 3f, 80, 1000) == 80)
    check(readerHeightDp(-10.0, 3f, 3f, 80, 1000) == 80)
    check(readerHeightDp(Double.NaN, 3f, 3f, 80, 1000) == 80)
    check(readerHeightDp(Double.POSITIVE_INFINITY, 3f, 3f, 80, 1000) == 80)
    check(readerHeightDp(100.0, 0f, 3f, 80, 1000) == 100)
    check(readerHeightDp(100.0, Float.NaN, 3f, 80, 1000) == 100)
    check(readerHeightDp(100.0, 3f, 0f, 80, 1000) == 300)
    check(readerHeightDp(100.0, 3f, 3f, 100, 50) == 100)
    check(parseReaderCssHeight("123") == 123.0)
    check(parseReaderCssHeight("\"42.5\"") == 42.5)
    check(parseReaderCssHeight("0") == 0.0)
    check(parseReaderCssHeight("null") == null)
    check(parseReaderCssHeight("undefined") == null)
    check(parseReaderCssHeight("") == null)
    check(parseReaderCssHeight("-1") == null)
    check(parseReaderCssHeight("NaN") == null)
    check(parseReaderCssHeight(null) == null)

    // Synthetic very short HTML mail still produces non-empty sanitized body content.
    val shortHtml = "<p>Hello</p><p>Code: <strong>123456</strong></p><p>Only a synthetic test.</p>"
    val shortBody = parseBody(shortHtml, true)
    check(shortBody.html != null && shortBody.html!!.contains("Hello") && shortBody.html!!.contains("123456"))
    check(shortBody.plain.contains("Hello") && shortBody.plain.contains("123456"))
    println("Reader transition: incremental partial commits, terminal fallback, height measurement and stale-result guards OK")
}
