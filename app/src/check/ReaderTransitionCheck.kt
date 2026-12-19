package app.shixin.mail

private fun result(completed: Int, total: Int, failure: GoogleFailure? = null) = GoogleResult(
    signature = "sig", subject = "主题", body = "正文",
    completed = completed, total = total, chunks = emptyMap(), failure = failure
)

fun main() {
    check(googleResultTerminal(null))
    check(!googleResultTerminal(result(1, 5)))
    check(googleResultTerminal(result(5, 5)))
    check(googleResultTerminal(result(2, 5, failure = GoogleFailure.RATE)))
    check(googleResultTerminal(result(0, 0)))

    check(readerRefreshDelay(0, 10_000, terminal = true) == 0L)
    check(readerRefreshDelay(0, 10_000, terminal = false) == 0L)
    check(readerRefreshDelay(10_000, 10_100, terminal = false) == 250L)
    check(readerRefreshDelay(10_000, 10_500, terminal = false) == 0L)
    check(READER_CROSSFADE_MS in 150..300)

    println("Reader transition: terminal detection and refresh throttle OK")
}
