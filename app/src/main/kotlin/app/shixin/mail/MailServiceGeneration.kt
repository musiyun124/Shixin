package app.shixin.mail

import java.util.concurrent.atomic.AtomicLong

// Identifies one watcher batch. A closed token fences late registrations and status writes,
// and delayed cleanup can only touch handles detached for this exact token.
internal class MailWatchGeneration private constructor(val id: Long) {
    private val lock = Any()
    private var closed = false

    val isClosed: Boolean get() = synchronized(lock) { closed }

    fun markClosed() {
        synchronized(lock) { closed = true }
    }

    // Runs block only while this token is open, atomically with respect to markClosed().
    fun ifOpen(block: () -> Unit): Boolean = synchronized(lock) {
        if (closed) return false
        block()
        true
    }

    companion object {
        private val nextId = AtomicLong(0L)

        fun next(): MailWatchGeneration = MailWatchGeneration(nextId.incrementAndGet())
    }

    override fun toString(): String = "MailWatchGeneration($id)"
}

// Pure registry for watcher-owned handles. Handles are matched by identity, and cleanup only
// removes entries created by the given generation.
internal class MailWatchRegistry<H : Any> {
    private data class Owned<H : Any>(
        val generation: MailWatchGeneration,
        val address: String,
        val handle: H
    )

    private val lock = Any()
    private val open = ArrayList<Owned<H>>()

    private fun normalize(address: String): String = address.trim().lowercase()

    // Returns false when the generation is already closed; the caller must close the rejected handle.
    fun register(generation: MailWatchGeneration, address: String, handle: H): Boolean {
        val key = normalize(address)
        synchronized(lock) {
            if (generation.isClosed) return false
            open.add(Owned(generation, key, handle))
            return true
        }
    }

    fun unregister(address: String, handle: H): Boolean =
        unregister(address) { it === handle }

    fun unregister(address: String, matches: (H) -> Boolean): Boolean {
        val key = normalize(address)
        synchronized(lock) {
            val index = open.indexOfFirst { it.address == key && matches(it.handle) }
            if (index < 0) return false
            open.removeAt(index)
            return true
        }
    }

    fun isRegistered(address: String): Boolean {
        val key = normalize(address)
        synchronized(lock) {
            return open.any { it.address == key }
        }
    }

    // Under the lock: seal the generation and detach all handles owned by it.
    // Callers must perform network close outside the lock.
    fun sealOwned(generation: MailWatchGeneration): List<H> {
        synchronized(lock) {
            generation.markClosed()
            val handles = ArrayList<H>()
            val iterator = open.iterator()
            while (iterator.hasNext()) {
                val owned = iterator.next()
                if (owned.generation === generation) {
                    iterator.remove()
                    handles.add(owned.handle)
                }
            }
            return handles
        }
    }

    // Seals the generation and detaches its handles under the lock, then closes them outside.
    fun closeOwned(generation: MailWatchGeneration, close: (H) -> Unit): Int {
        val handles = sealOwned(generation)
        for (handle in handles) {
            try {
                close(handle)
            } catch (_: Throwable) {
                // Keep closing the remaining handles.
            }
        }
        return handles.size
    }
}
