package app.shixin.mail

import java.util.concurrent.CancellationException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.ReentrantLock

internal enum class SyncPolicy { WAIT, SKIP_IF_BUSY }

internal sealed class SyncRun<out T> {
    data class Completed<T>(val value: T) : SyncRun<T>()
    data object Skipped : SyncRun<Nothing>()
}

internal object MailSyncCoordinator {
    private val locks = ConcurrentHashMap<String, ReentrantLock>()
    private val running = ConcurrentHashMap.newKeySet<String>()

    private fun normalize(ownerKey: String): String {
        val key = ownerKey.trim().lowercase()
        require(key.isNotEmpty()) { "ownerKey must not be blank" }
        return key
    }

    private fun lockFor(key: String): ReentrantLock =
        locks.computeIfAbsent(key) { ReentrantLock() }

    fun <T> run(ownerKey: String, policy: SyncPolicy, waitMs: Long = 30_000L, block: () -> T): SyncRun<T> {
        val key = normalize(ownerKey)
        val lock = lockFor(key)
        val acquired = when (policy) {
            SyncPolicy.SKIP_IF_BUSY -> lock.tryLock()
            SyncPolicy.WAIT -> if (waitMs <= 0L) lock.tryLock() else try {
                lock.tryLock(waitMs, TimeUnit.MILLISECONDS)
            } catch (e: InterruptedException) {
                Thread.currentThread().interrupt()
                throw CancellationException("Interrupted while waiting for sync lock")
            }
        }
        if (!acquired) return SyncRun.Skipped
        running.add(key)
        try {
            return SyncRun.Completed(block())
        } finally {
            if (lock.holdCount == 1) running.remove(key)
            lock.unlock()
        }
    }

    fun isRunning(ownerKey: String): Boolean = running.contains(normalize(ownerKey))
}
