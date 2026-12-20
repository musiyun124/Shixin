package app.shixin.mail

/**
 * Stable key for the persisted and in-memory rendered HTML of one source mail.
 * Keep the version prefix and local/remote split unchanged: existing vault rows depend on it.
 */
internal fun renderCacheKey(html: String, remote: Boolean): String =
    fingerprint("sx-render-v1", html, if (remote) "remote" else "local")

/** Composite in-process cache key: account isolation plus the source/mode render key. */
internal fun renderMemoryKey(owner: String, cacheKey: String): String = "$owner:$cacheKey"

/**
 * Process-wide bounded LRU cache of [RenderedMail] results, including data-URL images.
 *
 * Entries are keyed by owner and [renderCacheKey], isolating accounts and remote-image modes.
 * The budget counts rendered HTML characters so image-heavy mails cannot pin unbounded memory;
 * a single mail larger than the whole budget is simply not retained in memory.
 */
internal class RenderMemoryCache(
    private val maxChars: Long = DEFAULT_MAX_CHARS,
    private val maxEntries: Int = DEFAULT_MAX_ENTRIES
) {
    private data class Entry(val owner: String, val value: RenderedMail, val chars: Long)

    private val lock = Any()
    private val entries = object : LinkedHashMap<String, Entry>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Entry>?): Boolean = false
    }
    private var cachedChars = 0L

    fun get(owner: String, cacheKey: String): RenderedMail? = synchronized(lock) {
        entries[renderMemoryKey(owner, cacheKey)]?.value
    }

    fun put(owner: String, cacheKey: String, value: RenderedMail) {
        val key = renderMemoryKey(owner, cacheKey)
        val chars = value.content.length.toLong()
        synchronized(lock) {
            if (maxEntries <= 0 || chars > maxChars) {
                removeLocked(key)
                return
            }
            removeLocked(key)
            entries[key] = Entry(owner, value, chars)
            cachedChars += chars
            trimLocked()
        }
    }

    fun removeOwner(owner: String) {
        synchronized(lock) {
            val iterator = entries.entries.iterator()
            while (iterator.hasNext()) {
                val entry = iterator.next()
                if (entry.value.owner == owner) {
                    iterator.remove()
                    cachedChars -= entry.value.chars
                }
            }
        }
    }

    fun clear() {
        synchronized(lock) {
            entries.clear()
            cachedChars = 0L
        }
    }

    internal fun size(): Int = synchronized(lock) { entries.size }
    internal fun totalChars(): Long = synchronized(lock) { cachedChars }

    private fun removeLocked(key: String) {
        entries.remove(key)?.let { cachedChars -= it.chars }
    }

    private fun trimLocked() {
        val iterator = entries.entries.iterator()
        while ((cachedChars > maxChars || entries.size > maxEntries) && iterator.hasNext()) {
            val entry = iterator.next()
            iterator.remove()
            cachedChars -= entry.value.chars
        }
    }

    companion object {
        const val DEFAULT_MAX_CHARS = 8_000_000L
        const val DEFAULT_MAX_ENTRIES = 16
        val shared = RenderMemoryCache()
    }
}
