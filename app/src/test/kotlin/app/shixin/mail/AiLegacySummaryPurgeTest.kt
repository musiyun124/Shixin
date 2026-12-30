package app.shixin.mail

import org.junit.Assert.*
import org.junit.Test

/** Executes the production transaction policy with an isolated transactional backing store. */
class AiLegacySummaryPurgeTest {
    private class Store {
        var marker: String? = null
        var rows = linkedMapOf(
            "a/ai-summary/one" to "old summary",
            "b/ai-summary/two" to "other old summary",
            "a/translation/one" to "translation",
            "a/draft/one" to "draft",
            "app/settings/ai-default-model" to "provider/model",
            "a/account/one" to "account",
        )
        var transactions = 0
        var deletes = 0
        var failMark = false
        var concurrentMarker = false

        fun migrate() = migrateLegacyAiSummaryCache(
            readMarker = { marker },
            transaction = { action ->
                transactions++
                if (concurrentMarker) marker = AI_SUMMARY_PURGE_VERSION
                val before = LinkedHashMap(rows)
                val markerBefore = marker
                try { action() } catch (e: Exception) {
                    rows = before
                    marker = markerBefore
                    throw e
                }
            },
            deleteLegacyKind = {
                deletes++
                rows.entries.removeAll { it.key.split('/')[1] == AI_SUMMARY_KIND }
                Unit
            },
            writeMarker = {
                if (failMark) throw IllegalStateException("storage unavailable")
                marker = it
            },
        )
    }

    @Test fun upgradeDeletesOnlyOldSummaryKindAcrossAllOwners() {
        val store = Store()
        val expected = store.rows.filterKeys { "/ai-summary/" !in it }
        store.migrate()
        assertEquals(expected, store.rows)
        assertEquals(AI_SUMMARY_PURGE_VERSION, store.marker)
        assertEquals(1, store.deletes)
        assertEquals(1, store.transactions)
    }

    @Test fun subsequentLoadsAreIdempotentAndDoNotOpenAnotherTransaction() {
        val store = Store()
        store.migrate()
        repeat(4) { store.migrate() }
        assertEquals(1, store.transactions)
        assertEquals(1, store.deletes)
    }

    @Test fun markerFailureRollsBackDeletionAndNextLoadSafelyRetries() {
        val store = Store()
        val before = LinkedHashMap(store.rows)
        store.failMark = true
        assertThrows(IllegalStateException::class.java) { store.migrate() }
        assertEquals(before, store.rows)
        assertNull(store.marker)
        store.failMark = false
        store.migrate()
        assertEquals(AI_SUMMARY_PURGE_VERSION, store.marker)
        assertTrue(store.rows.keys.none { "/ai-summary/" in it })
        assertEquals(before.filterKeys { "/ai-summary/" !in it }, store.rows)
    }

    @Test fun concurrentUpgradeIsRecheckedInsideTransaction() {
        val store = Store()
        store.concurrentMarker = true
        store.migrate()
        assertEquals(1, store.transactions)
        assertEquals(0, store.deletes)
    }

    @Test fun oldOrMalformedVersionIsCleanedButCurrentVersionDoesNothing() {
        listOf(null, "", "0", "invalid").forEach { old ->
            val store = Store()
            store.marker = old
            store.migrate()
            assertEquals(1, store.deletes)
            assertEquals(AI_SUMMARY_PURGE_VERSION, store.marker)
        }
        val current = Store()
        current.marker = AI_SUMMARY_PURGE_VERSION
        current.migrate()
        assertEquals(0, current.deletes)
        assertEquals(0, current.transactions)
    }
}
