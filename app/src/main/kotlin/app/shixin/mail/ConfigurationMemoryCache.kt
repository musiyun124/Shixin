package app.shixin.mail

/** Per-vault, process-only cache. Never put mail, drafts or generated results in this cache.
 * All database access for cached rows and all transactions take this one reentrant monitor.
 * A failed loader is never published; writes invalidate before touching storage and again on
 * exit, including failure/rollback. No transaction-local value can escape through peek().
 */
internal class ConfigurationMemoryCache {
    private val monitor = Any()
    @Volatile private var values: Map<Any, Any?> = emptyMap()
    @Volatile var revision: Long = 0L
        private set
    @Volatile private var transactionDepth = 0

    fun <T> locked(action: () -> T): T = synchronized(monitor) { action() }

    @Suppress("UNCHECKED_CAST")
    fun <T> read(key: Any, loader: () -> T): T = locked {
        if (transactionDepth == 0 && values.containsKey(key)) return@locked values[key] as T
        val started = revision
        val result = loader()
        // The loader can run migration/pinning writes reentrantly. Never republish that revision.
        if (transactionDepth == 0 && revision == started) values = values + (key to result)
        result
    }

    /** Lock-free and IO-free: safe during composition; accepted display state only, not permission
     * to generate. Request-time resolution must always use read() and existing fingerprint checks.
     */
    @Suppress("UNCHECKED_CAST")
    fun <T> peek(key: Any): T? = if (transactionDepth == 0) values[key] as T? else null

    private fun invalidate() {
        values = emptyMap()
        revision++
    }

    fun <T> mutate(action: () -> T): T = locked {
        invalidate()
        try { action() } finally { invalidate() }
    }

    fun <T> transaction(action: () -> T): T = locked {
        // Reads within a transaction bypass the cache, including previously cached absence.
        transactionDepth++
        try { action() } finally {
            // Configuration mutate() already evicts both before and after a write. An unrelated
            // mailbox/contact transaction must not repeatedly evict otherwise valid AI settings.
            transactionDepth--
        }
    }
}
