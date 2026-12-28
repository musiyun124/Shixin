package app.shixin.mail

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CacheStorageTest {
    @Test fun onlyRenderAndFilesAreReclaimable() {
        assertEquals(setOf("render", "files"), CacheStorageRules.RECLAIMABLE_KINDS.toSet())
        assertTrue(CacheStorageRules.isReclaimable("render"))
        assertTrue(CacheStorageRules.isReclaimable("files"))
    }

    @Test fun protectedKindsAreNeverReclaimable() {
        val protected = CacheStorageRules.PROTECTED_KINDS + setOf(
            "draft-files-draft-id-123",
            "draft-files-abc.0",
            "",
            "Render",
            "FILES",
            "render ",
            " files",
            "render\u0000",
            "files/../draft",
            "unknown_future_kind"
        )
        assertTrue(CacheStorageRules.PROTECTED_KINDS.containsAll(
            setOf("config", "settings", "draft", "translation", "folder", "contact_book", "notice_overrides")
        ))
        for (kind in protected) {
            assertFalse("must not reclaim $kind", CacheStorageRules.isReclaimable(kind))
        }
    }

    @Test fun sqlSelectsOnlyWhitelistedKinds() {
        assertEquals("kind IN (?,?)", CacheStorageRules.selectionSql())
        assertArrayEquals(arrayOf("render", "files"), CacheStorageRules.selectionArgs())
        assertEquals(
            "SELECT COUNT(*), COALESCE(SUM(length(data)), 0) FROM local_data WHERE kind IN (?,?)",
            CacheStorageRules.statsSql()
        )
    }

    @Test fun estimateFormatting() {
        assertEquals("0 B", CacheStorageRules.formatEstimate(-1))
        assertEquals("0 B", CacheStorageRules.formatEstimate(0))
        assertEquals("1023 B", CacheStorageRules.formatEstimate(1023))
        assertEquals("1.0 KiB", CacheStorageRules.formatEstimate(1024))
        assertEquals("1.00 MiB", CacheStorageRules.formatEstimate(1024L * 1024))
        assertEquals("1.00 GiB", CacheStorageRules.formatEstimate(1024L * 1024 * 1024))
    }
}
