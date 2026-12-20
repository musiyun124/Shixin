package app.shixin.mail

fun main() {
    val html = "<p>Hello</p><p>Remote image: data-sx=https://example.org/a.png</p>"
    val localKey = renderCacheKey(html, false)
    val remoteKey = renderCacheKey(html, true)
    check(localKey != remoteKey)
    check(localKey == renderCacheKey(html, false))
    check(remoteKey == renderCacheKey(html, true))
    check(localKey != renderCacheKey("<p>Other</p>", false))
    check(remoteKey != renderCacheKey("<p>Other</p>", true))
    check(renderMemoryKey("owner-a", localKey) != renderMemoryKey("owner-b", localKey))
    check(renderMemoryKey("owner-a", localKey) != renderMemoryKey("owner-a", remoteKey))
    check(RenderMemoryCache.DEFAULT_MAX_CHARS in 1L..8_000_000L)
    check(RenderMemoryCache.DEFAULT_MAX_ENTRIES > 0)

    val ownerA = fingerprint("1", "alice@example.org")
    val ownerB = fingerprint("1", "bob@example.org")
    val prefixOwner = ownerA + "suffix"
    val localA = RenderedMail("<p>local A</p>", 0, null)
    val remoteA = RenderedMail("<p>remote A with image</p>", 1, 600)
    val localB = RenderedMail("<p>local B</p>", 2, 320)

    val cache = RenderMemoryCache(maxChars = 10_000L, maxEntries = 8)
    // Miss on an empty cache.
    check(cache.get(ownerA, localKey) == null)
    check(cache.size() == 0 && cache.totalChars() == 0L)

    // Put then get hit.
    cache.put(ownerA, localKey, localA)
    check(cache.get(ownerA, localKey) == localA)
    check(cache.size() == 1 && cache.totalChars() == localA.content.length.toLong())

    // Owner isolation, including owners sharing a prefix.
    check(cache.get(ownerB, localKey) == null)
    check(cache.get(prefixOwner, localKey) == null)
    cache.put(ownerB, localKey, localB)
    cache.put(prefixOwner, localKey, localA)
    check(cache.get(ownerA, localKey) == localA)
    check(cache.get(ownerB, localKey) == localB)
    check(cache.get(prefixOwner, localKey) == localA)

    // Same owner and HTML but remote-image mode is a separate entry.
    check(cache.get(ownerA, remoteKey) == null)
    cache.put(ownerA, remoteKey, remoteA)
    check(cache.get(ownerA, localKey) == localA)
    check(cache.get(ownerA, remoteKey) == remoteA)

    // Updating the same key replaces the value without double-counting its size.
    val updated = RenderedMail("<p>local A v2</p>", 3, null)
    val beforeChars = cache.totalChars()
    val oldChars = localA.content.length.toLong()
    val beforeSize = cache.size()
    cache.put(ownerA, localKey, updated)
    check(cache.get(ownerA, localKey) == updated)
    check(cache.size() == beforeSize)
    check(cache.totalChars() == beforeChars - oldChars + updated.content.length.toLong())

    // removeOwner removes all modes for exactly that owner and keeps other owners intact.
    cache.removeOwner(ownerA)
    check(cache.get(ownerA, localKey) == null)
    check(cache.get(ownerA, remoteKey) == null)
    check(cache.get(ownerB, localKey) == localB)
    check(cache.get(prefixOwner, localKey) == localA)
    check(cache.size() == 2)
    check(cache.totalChars() == localB.content.length.toLong() + localA.content.length.toLong())
    cache.removeOwner("missing-owner")
    check(cache.get(ownerB, localKey) == localB && cache.get(prefixOwner, localKey) == localA)

    // Clear invalidates every entry and resets the budget counter.
    cache.clear()
    check(cache.size() == 0 && cache.totalChars() == 0L)
    check(cache.get(ownerB, localKey) == null)
    check(cache.get(prefixOwner, localKey) == null)

    // LRU eviction by entry count: get() refreshes recency.
    val lru = RenderMemoryCache(maxChars = 1000L, maxEntries = 2)
    val k1 = renderCacheKey("one", false)
    val k2 = renderCacheKey("two", false)
    val k3 = renderCacheKey("three", false)
    lru.put(ownerA, k1, RenderedMail("1", 0, null))
    lru.put(ownerA, k2, RenderedMail("2", 0, null))
    check(lru.get(ownerA, k1) != null) // k1 becomes MRU, k2 becomes LRU
    lru.put(ownerA, k3, RenderedMail("3", 0, null))
    check(lru.size() == 2)
    check(lru.get(ownerA, k1) != null)
    check(lru.get(ownerA, k2) == null)
    check(lru.get(ownerA, k3) != null)

    // Total character budget trims the least recently used entries.
    val budget = RenderMemoryCache(maxChars = 8L, maxEntries = 10)
    val four = RenderedMail("1234", 0, null)
    budget.put(ownerA, k1, four)
    budget.put(ownerA, k2, four)
    check(budget.totalChars() == 8L && budget.size() == 2)
    check(budget.get(ownerA, k1) != null) // refresh k1; k2 becomes LRU
    budget.put(ownerA, k3, four)
    check(budget.totalChars() == 8L && budget.size() == 2)
    check(budget.get(ownerA, k2) == null)
    check(budget.get(ownerA, k1) != null && budget.get(ownerA, k3) != null)

    // A single mail larger than the whole budget is not retained, and any stale value is dropped.
    val oversized = RenderMemoryCache(maxChars = 4L, maxEntries = 4)
    oversized.put(ownerA, k1, four)
    check(oversized.get(ownerA, k1) == four)
    oversized.put(ownerA, k1, RenderedMail("12345", 0, null))
    check(oversized.get(ownerA, k1) == null)
    check(oversized.size() == 0 && oversized.totalChars() == 0L)

    // Updating an existing key refreshes its recency and adjusts the total character budget.
    val refresh = RenderMemoryCache(maxChars = 100L, maxEntries = 2)
    refresh.put(ownerA, k1, RenderedMail("aa", 0, null))
    refresh.put(ownerA, k2, RenderedMail("bb", 0, null))
    refresh.put(ownerA, k1, RenderedMail("ccc", 0, null))
    check(refresh.totalChars() == 5L && refresh.size() == 2)
    refresh.put(ownerA, k3, RenderedMail("d", 0, null))
    check(refresh.size() == 2 && refresh.totalChars() == 4L)
    check(refresh.get(ownerA, k1) != null)
    check(refresh.get(ownerA, k2) == null)
    check(refresh.get(ownerA, k3) != null)

    println("Render cache: memory LRU budget, owner/remote isolation, update/clear/removeOwner OK")
}
