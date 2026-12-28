package app.shixin.mail

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RenderCacheRegressionTest {
    @Test
    fun renderCacheKeySeparatesRemoteModeAndHtml() {
        val html = "<p>Hello</p><p>Remote image: data-sx=https://example.org/a.png</p>"
        val localKey = renderCacheKey(html, false)
        val remoteKey = renderCacheKey(html, true)
        assertNotEquals(localKey, remoteKey)
        assertEquals(localKey, renderCacheKey(html, false))
        assertEquals(remoteKey, renderCacheKey(html, true))
        assertNotEquals(localKey, renderCacheKey("<p>Other</p>", false))
        assertNotEquals(remoteKey, renderCacheKey("<p>Other</p>", true))
    }

    @Test
    fun renderMemoryKeyIsolatesOwnerAndMode() {
        val html = "<p>Hello</p>"
        val localKey = renderCacheKey(html, false)
        val remoteKey = renderCacheKey(html, true)
        assertNotEquals(renderMemoryKey("owner-a", localKey), renderMemoryKey("owner-b", localKey))
        assertNotEquals(renderMemoryKey("owner-a", localKey), renderMemoryKey("owner-a", remoteKey))
        assertEquals(renderMemoryKey("owner-a", localKey), renderMemoryKey("owner-a", localKey))
    }

    @Test
    fun defaultLimitsArePositiveAndBounded() {
        assertTrue(RenderMemoryCache.DEFAULT_MAX_CHARS in 1L..8_000_000L)
        assertTrue(RenderMemoryCache.DEFAULT_MAX_ENTRIES > 0)
    }

    @Test
    fun emptyCacheMissesWithoutAccounting() {
        val cache = RenderMemoryCache(maxChars = 10_000L, maxEntries = 8)
        val owner = fingerprint("1", "alice@example.org")
        val key = renderCacheKey("<p>local</p>", false)
        assertNull(cache.get(owner, key))
        assertEquals(0, cache.size())
        assertEquals(0L, cache.totalChars())
    }

    @Test
    fun putThenGetHitsAndTracksChars() {
        val cache = RenderMemoryCache(maxChars = 10_000L, maxEntries = 8)
        val owner = fingerprint("1", "alice@example.org")
        val key = renderCacheKey("<p>local A</p>", false)
        val mail = RenderedMail("<p>local A</p>", 0, null)
        cache.put(owner, key, mail)
        assertEquals(mail, cache.get(owner, key))
        assertEquals(1, cache.size())
        assertEquals(mail.content.length.toLong(), cache.totalChars())
    }

    @Test
    fun ownerIsolationIncludingSharedPrefix() {
        val cache = RenderMemoryCache(maxChars = 10_000L, maxEntries = 8)
        val ownerA = fingerprint("1", "alice@example.org")
        val ownerB = fingerprint("1", "bob@example.org")
        val prefixOwner = ownerA + "suffix"
        val key = renderCacheKey("<p>local A</p>", false)
        val localA = RenderedMail("<p>local A</p>", 0, null)
        val localB = RenderedMail("<p>local B</p>", 2, 320)
        assertNull(cache.get(ownerB, key))
        assertNull(cache.get(prefixOwner, key))
        cache.put(ownerB, key, localB)
        cache.put(prefixOwner, key, localA)
        assertNull(cache.get(ownerA, key))
        assertEquals(localB, cache.get(ownerB, key))
        assertEquals(localA, cache.get(prefixOwner, key))
        cache.put(ownerA, key, localA)
        assertEquals(localA, cache.get(ownerA, key))
    }

    @Test
    fun remoteModeIsSeparateEntryForSameOwnerAndHtml() {
        val cache = RenderMemoryCache(maxChars = 10_000L, maxEntries = 8)
        val owner = fingerprint("1", "alice@example.org")
        val html = "<p>Hello</p>"
        val localKey = renderCacheKey(html, false)
        val remoteKey = renderCacheKey(html, true)
        val local = RenderedMail("<p>local A</p>", 0, null)
        val remote = RenderedMail("<p>remote A with image</p>", 1, 600)
        cache.put(owner, localKey, local)
        assertNull(cache.get(owner, remoteKey))
        cache.put(owner, remoteKey, remote)
        assertEquals(local, cache.get(owner, localKey))
        assertEquals(remote, cache.get(owner, remoteKey))
    }

    @Test
    fun updatingSameKeyReplacesValueWithoutDoubleCounting() {
        val cache = RenderMemoryCache(maxChars = 10_000L, maxEntries = 8)
        val owner = fingerprint("1", "alice@example.org")
        val key = renderCacheKey("<p>local A</p>", false)
        val old = RenderedMail("<p>local A</p>", 0, null)
        val updated = RenderedMail("<p>local A v2</p>", 3, null)
        cache.put(owner, key, old)
        val beforeChars = cache.totalChars()
        val oldChars = old.content.length.toLong()
        val beforeSize = cache.size()
        cache.put(owner, key, updated)
        assertEquals(updated, cache.get(owner, key))
        assertEquals(beforeSize, cache.size())
        assertEquals(beforeChars - oldChars + updated.content.length.toLong(), cache.totalChars())
    }

    @Test
    fun removeOwnerRemovesAllModesForExactOwnerOnly() {
        val cache = RenderMemoryCache(maxChars = 10_000L, maxEntries = 8)
        val ownerA = fingerprint("1", "alice@example.org")
        val ownerB = fingerprint("1", "bob@example.org")
        val prefixOwner = ownerA + "suffix"
        val html = "<p>Hello</p>"
        val localKey = renderCacheKey(html, false)
        val remoteKey = renderCacheKey(html, true)
        val localA = RenderedMail("<p>local A</p>", 0, null)
        val remoteA = RenderedMail("<p>remote A with image</p>", 1, 600)
        val localB = RenderedMail("<p>local B</p>", 2, 320)
        cache.put(ownerA, localKey, localA)
        cache.put(ownerA, remoteKey, remoteA)
        cache.put(ownerB, localKey, localB)
        cache.put(prefixOwner, localKey, localA)
        cache.removeOwner(ownerA)
        assertNull(cache.get(ownerA, localKey))
        assertNull(cache.get(ownerA, remoteKey))
        assertEquals(localB, cache.get(ownerB, localKey))
        assertEquals(localA, cache.get(prefixOwner, localKey))
        assertEquals(2, cache.size())
        assertEquals(localB.content.length.toLong() + localA.content.length.toLong(), cache.totalChars())
        cache.removeOwner("missing-owner")
        assertEquals(localB, cache.get(ownerB, localKey))
        assertEquals(localA, cache.get(prefixOwner, localKey))
    }

    @Test
    fun clearInvalidatesAllEntriesAndResetsBudget() {
        val cache = RenderMemoryCache(maxChars = 10_000L, maxEntries = 8)
        val ownerA = fingerprint("1", "alice@example.org")
        val ownerB = fingerprint("1", "bob@example.org")
        val prefixOwner = ownerA + "suffix"
        val key = renderCacheKey("<p>Hello</p>", false)
        val mail = RenderedMail("<p>local A</p>", 0, null)
        cache.put(ownerA, key, mail)
        cache.put(ownerB, key, mail)
        cache.put(prefixOwner, key, mail)
        cache.clear()
        assertEquals(0, cache.size())
        assertEquals(0L, cache.totalChars())
        assertNull(cache.get(ownerA, key))
        assertNull(cache.get(ownerB, key))
        assertNull(cache.get(prefixOwner, key))
    }

    @Test
    fun lruEvictsByEntryCountAndGetRefreshesRecency() {
        val owner = fingerprint("1", "alice@example.org")
        val lru = RenderMemoryCache(maxChars = 1000L, maxEntries = 2)
        val k1 = renderCacheKey("one", false)
        val k2 = renderCacheKey("two", false)
        val k3 = renderCacheKey("three", false)
        lru.put(owner, k1, RenderedMail("1", 0, null))
        lru.put(owner, k2, RenderedMail("2", 0, null))
        assertNotNull(lru.get(owner, k1))
        lru.put(owner, k3, RenderedMail("3", 0, null))
        assertEquals(2, lru.size())
        assertNotNull(lru.get(owner, k1))
        assertNull(lru.get(owner, k2))
        assertNotNull(lru.get(owner, k3))
    }

    @Test
    fun totalCharBudgetTrimsLeastRecentlyUsed() {
        val owner = fingerprint("1", "alice@example.org")
        val budget = RenderMemoryCache(maxChars = 8L, maxEntries = 10)
        val k1 = renderCacheKey("one", false)
        val k2 = renderCacheKey("two", false)
        val k3 = renderCacheKey("three", false)
        val four = RenderedMail("1234", 0, null)
        budget.put(owner, k1, four)
        budget.put(owner, k2, four)
        assertEquals(8L, budget.totalChars())
        assertEquals(2, budget.size())
        assertNotNull(budget.get(owner, k1))
        budget.put(owner, k3, four)
        assertEquals(8L, budget.totalChars())
        assertEquals(2, budget.size())
        assertNull(budget.get(owner, k2))
        assertNotNull(budget.get(owner, k1))
        assertNotNull(budget.get(owner, k3))
    }

    @Test
    fun oversizedEntryIsNotRetainedAndDropsStaleValue() {
        val owner = fingerprint("1", "alice@example.org")
        val key = renderCacheKey("one", false)
        val oversized = RenderMemoryCache(maxChars = 4L, maxEntries = 4)
        val four = RenderedMail("1234", 0, null)
        oversized.put(owner, key, four)
        assertEquals(four, oversized.get(owner, key))
        oversized.put(owner, key, RenderedMail("12345", 0, null))
        assertNull(oversized.get(owner, key))
        assertEquals(0, oversized.size())
        assertEquals(0L, oversized.totalChars())
    }

    @Test
    fun updatingExistingKeyRefreshesRecencyAndAdjustsBudget() {
        val owner = fingerprint("1", "alice@example.org")
        val refresh = RenderMemoryCache(maxChars = 100L, maxEntries = 2)
        val k1 = renderCacheKey("one", false)
        val k2 = renderCacheKey("two", false)
        val k3 = renderCacheKey("three", false)
        refresh.put(owner, k1, RenderedMail("aa", 0, null))
        refresh.put(owner, k2, RenderedMail("bb", 0, null))
        refresh.put(owner, k1, RenderedMail("ccc", 0, null))
        assertEquals(5L, refresh.totalChars())
        assertEquals(2, refresh.size())
        refresh.put(owner, k3, RenderedMail("d", 0, null))
        assertEquals(2, refresh.size())
        assertEquals(4L, refresh.totalChars())
        assertNotNull(refresh.get(owner, k1))
        assertNull(refresh.get(owner, k2))
        assertNotNull(refresh.get(owner, k3))
    }
}
