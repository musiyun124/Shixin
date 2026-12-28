package app.shixin.mail

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

private const val MAX_DISK_CONTENT_CHARS = 3_500_000
private const val MAX_DISK_ENCODED_BYTES = 3_800_000
private const val DISK_ROW_MAX_BYTES = 4_000_000
private const val DISK_MAX_ENTRIES = 32
private const val DISK_MAX_TOTAL_BYTES = 32_000_000L

internal interface SharedRenderStore {
    fun read(owner: String, cacheKey: String): String?
    fun write(owner: String, cacheKey: String, value: String, max: Int)
    fun trimKind(owner: String, cacheKey: String, maxEntries: Int, maxBytes: Long)
}

private class VaultSharedRenderStore(private val vault: LocalVault) : SharedRenderStore {
    override fun read(owner: String, cacheKey: String): String? =
        vault.read(owner, LocalVault.RENDER, cacheKey)

    override fun write(owner: String, cacheKey: String, value: String, max: Int) {
        vault.write(owner, LocalVault.RENDER, cacheKey, value, max)
    }

    override fun trimKind(owner: String, cacheKey: String, maxEntries: Int, maxBytes: Long) {
        vault.trimKind(owner, LocalVault.RENDER, maxEntries, maxBytes)
    }
}

private class RenderKeyGate {
    val mutex = Mutex()
    var users = 0
    var shared: RenderedMail? = null
}

private val gateGuard = Any()
private val gates = HashMap<String, RenderKeyGate>()

private fun acquireGate(key: String): RenderKeyGate = synchronized(gateGuard) {
    gates.getOrPut(key) { RenderKeyGate() }.also { it.users++ }
}

private fun releaseGate(key: String, gate: RenderKeyGate) {
    synchronized(gateGuard) {
        gate.users--
        if (gate.users <= 0 && gates[key] === gate) gates.remove(key)
    }
}

internal fun sharedRenderGateCount(): Int = synchronized(gateGuard) { gates.size }

internal fun sharedRenderGateUsers(): Int = synchronized(gateGuard) { gates.values.sumOf { it.users } }

private inline fun <T> attempt(block: () -> T): T? = try {
    block()
} catch (e: CancellationException) {
    throw e
} catch (e: Exception) {
    null
}

internal suspend fun loadSharedRender(
    owner: String,
    html: String,
    remote: Boolean,
    vault: LocalVault,
): Pair<RenderedMail, Boolean> = loadSharedRender(
    owner, html, remote, VaultSharedRenderStore(vault), ::pictures, ::encodeRender, ::decodeRender
)

/**
 * Loads one rendered mail with memory/disk reuse. Requests for the same owner and render key
 * are serialized by a cancellable per-key mutex; the waiter re-checks memory and disk inside
 * the lock so concurrent opens of one mail render once and render different keys in parallel.
 * A successful render is briefly shared on the gate with waiters registered in the same batch,
 * even when it is too large for the memory cache, and is dropped when the last user leaves.
 * Cancellation is checked around every suspend/IO boundary so a closed reader stops promptly
 * and does not populate caches after leaving.
 */
internal suspend fun loadSharedRender(
    owner: String,
    html: String,
    remote: Boolean,
    store: SharedRenderStore,
    render: suspend (String, Boolean) -> RenderedMail = ::pictures,
    encode: (RenderedMail) -> String = ::encodeRender,
    decode: (String) -> RenderedMail = ::decodeRender,
): Pair<RenderedMail, Boolean> = withContext(Dispatchers.IO) {
    val cacheKey = renderCacheKey(html, remote)
    val memHit = RenderMemoryCache.shared.get(owner, cacheKey)
    if (memHit != null) return@withContext memHit to true
    currentCoroutineContext().ensureActive()
    val gateKey = renderMemoryKey(owner, cacheKey)
    val gate = acquireGate(gateKey)
    try {
        currentCoroutineContext().ensureActive()
        val loaded: Pair<RenderedMail, Boolean> = gate.mutex.withLock {
            currentCoroutineContext().ensureActive()
            val lockedMemHit = RenderMemoryCache.shared.get(owner, cacheKey)
            if (lockedMemHit != null) return@withLock lockedMemHit to true
            val sharedHit = gate.shared
            if (sharedHit != null) return@withLock sharedHit to true
            val diskHit = attempt { store.read(owner, cacheKey) }
                ?.let { raw -> attempt { decode(raw) } }
            if (diskHit != null) {
                currentCoroutineContext().ensureActive()
                RenderMemoryCache.shared.put(owner, cacheKey, diskHit)
                return@withLock diskHit to true
            }
            currentCoroutineContext().ensureActive()
            val fresh = render(html, remote)
            currentCoroutineContext().ensureActive()
            RenderMemoryCache.shared.put(owner, cacheKey, fresh)
            currentCoroutineContext().ensureActive()
            if (fresh.content.length <= MAX_DISK_CONTENT_CHARS) {
                val encoded = attempt { encode(fresh) }
                if (encoded != null) {
                    currentCoroutineContext().ensureActive()
                    if (encoded.toByteArray(Charsets.UTF_8).size < MAX_DISK_ENCODED_BYTES) {
                        val wrote = attempt {
                            store.write(owner, cacheKey, encoded, DISK_ROW_MAX_BYTES)
                        } != null
                        currentCoroutineContext().ensureActive()
                        if (wrote) {
                            attempt {
                                store.trimKind(owner, cacheKey, DISK_MAX_ENTRIES, DISK_MAX_TOTAL_BYTES)
                            }
                            currentCoroutineContext().ensureActive()
                        }
                    }
                }
            }
            gate.shared = fresh
            fresh to false
        }
        loaded
    } finally {
        releaseGate(gateKey, gate)
    }
}
