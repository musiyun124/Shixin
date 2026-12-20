package app.shixin.mail

fun main() {
    // Only the top reader route and the settled pager page may stay active; drag jitter or
    // vertical scrolling never changes settledPage.
    check(googleReaderPageActive("reader", 2, 2))
    check(!googleReaderPageActive("reader", 1, 2))
    check(!googleReaderPageActive("settings", 2, 2))
    check(!googleReaderPageActive(null, 2, 2))

    // Leaving the reader clears every Google translating id; settling on another message clears
    // only ids that do not belong to the newly settled message.
    check(googleTranslatingIdsToClear("reader", "google", 10L, listOf(10L, 11L)) == listOf(11L))
    check(googleTranslatingIdsToClear("reader", "google", 10L, listOf(10L)).isEmpty())
    check(googleTranslatingIdsToClear("reader", "google", 10L, emptyList()).isEmpty())
    check(googleTranslatingIdsToClear("settings", "google", 10L, listOf(10L, 11L)) == listOf(10L, 11L))
    check(googleTranslatingIdsToClear("reader", "google", null, listOf(10L)) == listOf(10L))
    check(googleTranslatingIdsToClear("reader", "ai", 10L, listOf(11L)) == listOf(11L))
    check(googleTranslatingIdsToClear("reader", "ai", 10L, listOf(10L)).isEmpty())
    check(googleTranslatingIdsToClear("settings", "ai", 10L, listOf(10L, 11L)) == listOf(10L, 11L))
    check(googleTranslatingIdsToClear("reader", "ai", null, listOf(10L)) == listOf(10L))
    check(googleTranslatingIdsToClear("settings", null, null, listOf(11L)).isEmpty())

    // A stale coroutine generation must never match after a newer attempt or explicit cancel.
    val gate = GoogleRequestGeneration()
    val first = gate.start()
    check(gate.isCurrent(first))
    val second = gate.start()
    check(!gate.isCurrent(first) && gate.isCurrent(second))
    val cancelled = gate.invalidate()
    check(!gate.isCurrent(second) && gate.isCurrent(cancelled))
    check(!gate.isCurrent(first))
    println("Google reader gate: settled-page activity, id cleanup and request generation OK")
}
