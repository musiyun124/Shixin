package app.shixin.mail

import java.util.concurrent.atomic.AtomicInteger

/**
 * A reader page may keep Google translation alive only while the reader route is on top and this
 * page is the settled pager page. Using settledPage ignores drag jitter and vertical scrolling;
 * settling on another page changes settledPage and stops the old page.
 */
internal fun googleReaderPageActive(route: String?, settledPage: Int, page: Int): Boolean =
    route == "reader" && settledPage == page

/**
 * Translating ids that must be dropped after leaving the reader route or after the pager settles
 * on a different message. An unsettled drag never drops the current page's id.
 */
internal fun googleTranslatingIdsToClear(
    route: String?,
    engine: String?,
    settledIdentity: Long?,
    ids: Collection<Long>
): List<Long> {
    if (engine != "google" && engine != "ai") return emptyList()
    if (route != "reader" || settledIdentity == null) return ids.toList()
    return ids.filter { it != settledIdentity }
}

/** Monotonic request generation; late progress/finally from an older generation is ignored. */
internal class GoogleRequestGeneration {
    private val current = AtomicInteger(0)
    fun start(): Int = current.incrementAndGet()
    fun invalidate(): Int = current.incrementAndGet()
    fun isCurrent(generation: Int): Boolean = current.get() == generation
}
