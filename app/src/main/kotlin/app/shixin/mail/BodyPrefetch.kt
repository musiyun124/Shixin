package app.shixin.mail

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * A single-use page. key is cheap and includes generation, source and page identity.
 * cancel must be non-blocking, safe even before run, and affect only this instance.
 * Stop when active() becomes false. After run has exited (or was skipped), renewed
 * must quickly copy the remaining page into an independent instance with the same
 * key, even if cancel is racing it. Recheck eligibility and skip cached rows on
 * every pass. Unstarted work must not own resources; it may be coalesced/evicted.
 */
internal interface BodyWork {
    val key: String
    fun run(active: () -> Boolean)
    fun cancel()
    fun renewed(): BodyWork
}

internal object BodyPrefetch {
    private const val PARALLELISM = 2
    private const val PER_SLOT = 4
    private const val TOTAL = 32
    private const val GRACE_NS = 150_000_000L
    private const val RECHECK_MS = 50L

    private class Page(
        val slot: Int, val owner: String, val key: String, val work: BodyWork
    ) {
        @Volatile var readyAt = System.nanoTime() + GRACE_NS
        @Volatile var stopped = false
        var retry = false // under lock

        fun ready() = System.nanoTime() - readyAt >= 0
    }

    private val lock = Any()
    private val pending = mutableListOf<Page>()
    private val running = mutableMapOf<Int, Page>()
    private val readers = mutableMapOf<Int, Int>()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val changes = Channel<Unit>(Channel.CONFLATED)

    init {
        // One suspended receiver when idle. No worker or permit waits for an owner.
        val _ = scope.launch {
            while (true) {
                changes.receive()
                while (true) {
                    val candidates = synchronized(lock) {
                        if (running.size >= PARALLELISM) emptyList() else pending.filter {
                            it.slot !in running && it.slot !in readers
                        }.sortedBy { it.retry }
                    }
                    if (candidates.isEmpty()) break
                    val page = candidates.firstOrNull { it.ready() && !MailSyncCoordinator.isRunning(it.owner) }
                    if (page == null) {
                        delay(RECHECK_MS)
                        continue
                    }
                    val claimed = synchronized(lock) {
                        // A foreground request or eviction may have raced the owner check.
                        if (page.slot !in readers && page.ready() && pending.remove(page)) {
                            running[page.slot] = page
                            true
                        } else false
                    }
                    if (claimed) {
                        val _ = scope.launch { execute(page) }
                    } else delay(RECHECK_MS)
                }
            }
        }
    }

    private fun signal() {
        val _ = changes.trySend(Unit)
    }

    fun submit(slot: Int, owner: String, work: BodyWork) {
        if (owner.isBlank()) return
        val page = try { Page(slot, owner, work.key, work) } catch (_: Exception) { return }
        synchronized(lock) {
            val current = running[slot]
            if (current != null && !current.stopped && current.matches(page)) return
            enqueue(page)
        }
        signal()
    }

    private fun Page.matches(other: Page) = slot == other.slot && owner == other.owner && key == other.key

    // Under lock. Duplicates keep their place and grace period. Retries neither
    // evict other pages nor displace new submissions when the queue fills later.
    private fun enqueue(page: Page, retry: Boolean = false) {
        val duplicate = pending.indexOfFirst { it.matches(page) }
        if (duplicate >= 0) {
            val previous = pending[duplicate]
            if (previous.retry && !retry) {
                page.readyAt = previous.readyAt
                pending[duplicate] = page
            }
            return
        }
        val slotFull = pending.count { it.slot == page.slot } >= PER_SLOT
        if (slotFull || pending.size >= TOTAL) {
            if (retry) return
            val victim = pending.firstOrNull { it.retry && (!slotFull || it.slot == page.slot) }
                ?: pending.first { !slotFull || it.slot == page.slot }
            val _ = pending.remove(victim)
        }
        page.retry = retry
        pending.add(page)
    }

    fun <T> foreground(slot: Int, block: () -> T): T {
        val interrupted = synchronized(lock) {
            readers[slot] = (readers[slot] ?: 0) + 1
            running[slot]?.takeUnless { it.stopped }?.also { it.stopped = true }
        }
        try {
            // Never join the worker. Only the captured instance can be cancelled.
            if (interrupted != null) {
                try {
                    interrupted.work.cancel()
                } catch (_: Exception) {
                    // active() remains false even if transport shutdown failed.
                }
            }
            return block()
        } finally {
            synchronized(lock) {
                val count = readers.getValue(slot) - 1
                if (count > 0) readers[slot] = count else {
                    val _ = readers.remove(slot)
                    val readyAt = System.nanoTime() + GRACE_NS
                    for (page in pending) if (page.slot == slot) page.readyAt = readyAt
                }
            }
            signal()
        }
    }

    private fun execute(page: Page) {
        // The IO dispatcher may have picked this up well after the claim.
        var busy = false
        try {
            busy = MailSyncCoordinator.isRunning(page.owner)
            if (!busy && !page.stopped) page.work.run { !page.stopped }
        } catch (_: Exception) {
            // Optional cache failures must not affect another page.
        } finally {
            // The decision to finish is atomic with foreground marking stopped.
            // Keep a stopped slot reserved through renewal, so a queued replacement
            // cannot finish before we check for the same key.
            val interrupted = synchronized(lock) {
                if (!page.stopped) {
                    val _ = running.remove(page.slot)
                    if (busy) enqueue(page, retry = true)
                }
                page.stopped
            }
            try {
                if (interrupted) renew(page)
            } finally {
                signal()
            }
        }
    }

    private fun renew(page: Page) {
        var next: Page? = null
        try {
            next = Page(page.slot, page.owner, page.key, page.work.renewed())
        } catch (_: Exception) {
            // Not renewable; the next refresh can retry.
        } finally {
            synchronized(lock) {
                val _ = running.remove(page.slot)
                next?.let { enqueue(it, retry = true) }
            }
        }
    }
}
