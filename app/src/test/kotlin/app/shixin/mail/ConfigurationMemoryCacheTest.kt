package app.shixin.mail

import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.*
import org.junit.Test

/** Exercises the production monitor/revision/publication core without Android, DB or KeyStore. */
class ConfigurationMemoryCacheTest {
    @Test fun repeatedEntryPointsReuseOneReadIncludingKnownAbsence() {
        val cache = ConfigurationMemoryCache()
        var reads = 0
        repeat(20) {
            assertEquals("provider", cache.read("providers") { reads++; "provider" })
            assertNull(cache.read<String?>("missing") { reads++; null })
        }
        assertEquals(2, reads)
        assertEquals("provider", cache.peek<String>("providers"))
    }

    @Test fun databaseOrCredentialDecodeFailureIsNotPublishedAsEmptyOrDefault() {
        val cache = ConfigurationMemoryCache()
        var attempts = 0
        repeat(2) {
            assertThrows(IllegalStateException::class.java) {
                cache.read("snapshot") { attempts++; error("unreadable configuration") }
            }
            assertNull(cache.peek<Any>("snapshot"))
        }
        assertEquals(2, attempts)
        assertEquals("valid", cache.read("snapshot") { "valid" })
    }

    @Test fun providerEditDeleteDefaultAndEveryTaskOptionInvalidateTheWholeSnapshot() {
        val cache = ConfigurationMemoryCache()
        val stored = mutableMapOf("provider" to "old", "default" to "provider")
        var loads = 0
        fun snapshot(): Map<String, String> = cache.read("snapshot") { loads++; stored.toMap() }
        val changes = listOf(
            "provider" to "edited",
            "default" to "provider/model-2",
            "ai-default-thinking" to "high",
            "ai-task-translation-selection" to "follow",
            "ai-task-summary-selection" to "provider/model-2",
            "ai-task-reply-selection" to "follow",
            "ai-task-summary-options" to "detailed",
            "ai-task-reply-options" to "formal",
            "translation-style" to "custom",
            "translation-prompt" to "prompt",
            "translation-thinking" to "low",
            "reader_translation_engine" to "ai",
        )
        assertEquals("old", snapshot()["provider"])
        for ((key, value) in changes) {
            val priorRevision = cache.revision
            cache.mutate { stored[key] = value }
            assertTrue(cache.revision > priorRevision)
            assertNull(cache.peek<Any>("snapshot"))
            assertEquals(value, snapshot()[key])
            repeat(4) { assertEquals(value, snapshot()[key]) }
        }
        cache.mutate { stored.remove("provider") }
        assertNull(snapshot()["provider"])
        assertEquals(changes.size + 2, loads)
    }

    @Test fun transactionCannotUseCachedAbsenceOrPublishUncommittedReads() {
        val cache = ConfigurationMemoryCache()
        var stored: String? = null
        assertNull(cache.read<String?>("row") { stored })
        cache.transaction {
            cache.mutate { stored = "tentative" }
            assertEquals("tentative", cache.read("row") { stored })
            assertNull(cache.peek<String>("row"))
            cache.mutate { stored = null }
            assertNull(cache.read<String?>("row") { stored })
        }
        assertNull(cache.peek<String>("row"))
        assertNull(cache.read<String?>("row") { stored })
    }

    @Test fun rollbackNeverLeaksTentativeValueOrResurrectsOldCachedSnapshot() {
        val cache = ConfigurationMemoryCache()
        var stored = "committed"
        assertEquals("committed", cache.read("row") { stored })
        assertThrows(IllegalStateException::class.java) {
            cache.transaction {
                val before = stored
                try {
                    cache.mutate { stored = "uncommitted" }
                    assertEquals("uncommitted", cache.read("row") { stored })
                    error("rollback")
                } finally { stored = before } // SQLite endTransaction performs this restoration.
            }
        }
        assertNull(cache.peek<String>("row"))
        assertEquals("committed", cache.read("row") { stored })
    }

    @Test fun failedWriteEvictsEvenIfStorageThrowsAfterPartialWork() {
        val cache = ConfigurationMemoryCache()
        var stored = "before"
        cache.read("row") { stored }
        assertThrows(IllegalStateException::class.java) {
            cache.mutate { stored = "after"; error("storage failed") }
        }
        assertNull(cache.peek<String>("row"))
        assertEquals("after", cache.read("row") { stored })
    }

    @Test fun reentrantMigrationOrPinCannotPublishSnapshotFromOlderRevision() {
        val cache = ConfigurationMemoryCache()
        var stored = "old"
        val loaded = cache.read("snapshot") {
            val captured = stored
            cache.mutate { stored = "new" }
            captured
        }
        assertEquals("old", loaded)
        assertNull(cache.peek<String>("snapshot"))
        assertEquals("new", cache.read("snapshot") { stored })
    }

    @Test fun concurrentOldLoadCannotOverwriteCompletedNewWrite() {
        val cache = ConfigurationMemoryCache()
        val loadStarted = CountDownLatch(1)
        val releaseLoad = CountDownLatch(1)
        val writerStarted = CountDownLatch(1)
        val pool = Executors.newFixedThreadPool(2)
        var stored = "old"
        try {
            val read = pool.submit<String> {
                cache.read("snapshot") {
                    loadStarted.countDown()
                    check(releaseLoad.await(5, TimeUnit.SECONDS))
                    stored
                }
            }
            assertTrue(loadStarted.await(5, TimeUnit.SECONDS))
            val write = pool.submit {
                writerStarted.countDown()
                cache.mutate { stored = "new" }
            }
            assertTrue(writerStarted.await(5, TimeUnit.SECONDS))
            releaseLoad.countDown()
            assertEquals("old", read.get(5, TimeUnit.SECONDS))
            write.get(5, TimeUnit.SECONDS)
            assertNull(cache.peek<String>("snapshot"))
            assertEquals("new", cache.read("snapshot") { stored })
            assertEquals("new", cache.peek<String>("snapshot"))
        } finally {
            releaseLoad.countDown()
            pool.shutdownNow()
        }
    }

    @Test fun concurrentReadersShareOneLoad() {
        val cache = ConfigurationMemoryCache()
        val calls = AtomicInteger()
        val pool = Executors.newFixedThreadPool(8)
        try {
            val tasks = (1..32).map {
                pool.submit<String> { cache.read("snapshot") { calls.incrementAndGet(); "accepted" } }
            }
            tasks.forEach { assertEquals("accepted", it.get(5, TimeUnit.SECONDS)) }
            assertEquals(1, calls.get())
        } finally { pool.shutdownNow() }
    }

    @Test fun peekDoesNotBlockBehindDatabaseOrKeystoreRead() {
        val cache = ConfigurationMemoryCache()
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        val pool = Executors.newFixedThreadPool(2)
        try {
            val load = pool.submit<String> {
                cache.read("snapshot") {
                    started.countDown()
                    check(release.await(5, TimeUnit.SECONDS))
                    "ready"
                }
            }
            assertTrue(started.await(5, TimeUnit.SECONDS))
            assertNull(pool.submit<String?> { cache.peek("snapshot") }.get(1, TimeUnit.SECONDS))
            release.countDown()
            assertEquals("ready", load.get(5, TimeUnit.SECONDS))
        } finally {
            release.countDown()
            pool.shutdownNow()
        }
    }

    @Test fun unrelatedTransactionDoesNotEvictAndIndependentVaultsNeverShareSecrets() {
        val first = ConfigurationMemoryCache()
        val second = ConfigurationMemoryCache()
        first.read("snapshot") { "vault-one" }
        second.read("snapshot") { "vault-two" }
        val revision = first.revision
        first.transaction { assertNull(first.peek<String>("snapshot")) }
        assertEquals(revision, first.revision)
        assertEquals("vault-one", first.peek<String>("snapshot"))
        assertEquals("vault-two", second.peek<String>("snapshot"))
        first.mutate { Unit }
        assertNull(first.peek<String>("snapshot"))
        assertEquals("vault-two", second.peek<String>("snapshot"))
    }
}
