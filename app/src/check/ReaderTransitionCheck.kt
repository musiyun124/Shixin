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
    println("Reader transition: incremental partial commits, terminal fallback and stale-result guards OK")
}
