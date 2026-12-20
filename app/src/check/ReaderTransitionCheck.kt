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

    // Explicit WebView content height measurement: CSS px -> dp by viewport width ratio.
    // Density is intentionally not a parameter: 1 CSS px at device-width is ~1dp on every device.
    check(readerHeightDp(1800.0, 360.0, 360.0, 80, 2000) == 1800)
    check(readerHeightDp(200.0, 360.0, 360.0, 80, 2000) == 200)
    check(readerHeightDp(30.0, 360.0, 360.0, 80, 1000) == 80)
    check(readerHeightDp(1000.0, 600.0, 360.0, 80, 2000) == 600)
    check(readerHeightDp(5000.0, 360.0, 360.0, 80, 1000) == 1000)
    check(readerHeightDp(0.0, 360.0, 360.0, 80, 1000) == 80)
    check(readerHeightDp(-10.0, 360.0, 360.0, 80, 1000) == 80)
    check(readerHeightDp(100.0, 0.0, 360.0, 80, 1000) == 80)
    check(readerHeightDp(100.0, -1.0, 360.0, 80, 1000) == 80)
    check(readerHeightDp(100.0, 360.0, 0.0, 80, 1000) == 80)
    check(readerHeightDp(100.0, 360.0, -5.0, 80, 1000) == 80)
    check(readerHeightDp(Double.NaN, 360.0, 360.0, 80, 1000) == 80)
    check(readerHeightDp(Double.POSITIVE_INFINITY, 360.0, 360.0, 80, 1000) == 80)
    check(readerHeightDp(100.0, Double.NaN, 360.0, 80, 1000) == 80)
    check(readerHeightDp(100.0, 360.0, Double.POSITIVE_INFINITY, 80, 1000) == 80)
    check(readerHeightDp(1e308, 1.0, 360.0, 80, 1000) == 1000)
    check(readerHeightDp(100.0, 360.0, 360.0, 100, 50) == 100)
    check(readerHeightDp(200.0, 360.0, 360.0, 80, 1000, READER_HEIGHT_BUFFER_DP) == 202)
    check(readerHeightDp(1000.0, 360.0, 360.0, 80, 1000, READER_HEIGHT_BUFFER_DP) == 1000)
    check(parseReaderCssSize("{\"h\":200,\"w\":360}") == ReaderCssSize(200.0, 360.0))
    check(parseReaderCssSize("\"{\\\"h\\\":200,\\\"w\\\":360}\"") == ReaderCssSize(200.0, 360.0))
    check(parseReaderCssSize("{\"h\": 200.5, \"w\": 360.0}") == ReaderCssSize(200.5, 360.0))
    check(parseReaderCssSize("{\"h\":0,\"w\":360}") == ReaderCssSize(0.0, 360.0))
    check(parseReaderCssSize("{\"h\":200}") == null)
    check(parseReaderCssSize("{\"w\":360}") == null)
    check(parseReaderCssSize("{\"h\":-1,\"w\":360}") == null)
    check(parseReaderCssSize("{\"h\":200,\"w\":0}") == null)
    check(parseReaderCssSize("{\"h\":200,\"w\":-360}") == null)
    check(parseReaderCssSize("{\"h\":null,\"w\":360}") == null)
    check(parseReaderCssSize("{\"h\":\"NaN\",\"w\":360}") == null)
    check(parseReaderCssSize("{\"h\":200,\"w\":360") == null)
    check(parseReaderCssSize("null") == null)
    check(parseReaderCssSize("undefined") == null)
    check(parseReaderCssSize("") == null)
    check(parseReaderCssSize(null) == null)

    // Synthetic very short HTML mail still produces non-empty sanitized body content.
    val shortHtml = "<p>Hello</p><p>Code: <strong>123456</strong></p><p>Only a synthetic test.</p>"
    val shortBody = parseBody(shortHtml, true)
    check(shortBody.html != null && shortBody.html!!.contains("Hello") && shortBody.html!!.contains("123456"))
    check(shortBody.plain.contains("Hello") && shortBody.plain.contains("123456"))
    println("Reader transition: incremental partial commits, terminal fallback, height measurement and stale-result guards OK")
}
