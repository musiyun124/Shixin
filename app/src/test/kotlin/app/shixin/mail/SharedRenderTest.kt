package app.shixin.mail

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class SharedRenderTest {
    private data class StoredWrite(
        val owner: String,
        val cacheKey: String,
        val value: String,
        val max: Int,
    )

    private data class StoredTrim(
        val owner: String,
        val cacheKey: String,
        val maxEntries: Int,
        val maxBytes: Long,
    )

    private class FakeStore : SharedRenderStore {
        val rows = HashMap<String, String>()
        var reads = 0
        val writes = mutableListOf<StoredWrite>()
        val trims = mutableListOf<StoredTrim>()
        var readError: Throwable? = null
        var writeError: Throwable? = null

        private fun mapKey(owner: String, cacheKey: String) = "$owner|$cacheKey"

        override fun read(owner: String, cacheKey: String): String? {
            reads++
            readError?.let { throw it }
            return rows[mapKey(owner, cacheKey)]
        }

        override fun write(owner: String, cacheKey: String, value: String, max: Int) {
            writeError?.let { throw it }
            writes += StoredWrite(owner, cacheKey, value, max)
            rows[mapKey(owner, cacheKey)] = value
        }

        override fun trimKind(owner: String, cacheKey: String, maxEntries: Int, maxBytes: Long) {
            trims += StoredTrim(owner, cacheKey, maxEntries, maxBytes)
        }
    }

    private fun testEncode(r: RenderedMail): String =
        "${r.missing}|${r.designWidth ?: ""}|${r.content}"

    private fun testDecode(raw: String): RenderedMail {
        val parts = raw.split('|', limit = 3)
        return RenderedMail(parts[2], parts[0].toInt(), parts[1].toIntOrNull())
    }

    private suspend fun load(
        owner: String,
        html: String,
        remote: Boolean,
        store: FakeStore,
        render: suspend (String, Boolean) -> RenderedMail,
    ): Pair<RenderedMail, Boolean> =
        loadSharedRender(owner, html, remote, store, render, ::testEncode, ::testDecode)

    private suspend fun awaitGateUsers(expected: Int) {
        withTimeout(5_000) {
            while (sharedRenderGateUsers() != expected) yield()
        }
    }

    @Before
    fun setUp() {
        RenderMemoryCache.shared.clear()
    }

    @After
    fun tearDown() {
        RenderMemoryCache.shared.clear()
    }

    @Test
    fun sameKeyConcurrentRequestsRenderOnceAndShareResult() = runBlocking {
        val store = FakeStore()
        val gate = CompletableDeferred<Unit>()
        val started = CompletableDeferred<Unit>()
        var renders = 0
        val render: suspend (String, Boolean) -> RenderedMail = { html, _ ->
            renders++
            started.complete(Unit)
            gate.await()
            RenderedMail("rendered:$html", 0, null)
        }
        val html = "<p>same-key</p>"

        val first = async { load("ownerA", html, false, store, render) }
        withTimeout(5_000) { started.await() }
        val second = async { load("ownerA", html, false, store, render) }
        awaitGateUsers(2)
        assertEquals(1, renders)
        gate.complete(Unit)

        val r1 = withTimeout(5_000) { first.await() }
        val r2 = withTimeout(5_000) { second.await() }
        assertEquals("rendered:$html", r1.first.content)
        assertFalse(r1.second)
        assertEquals("rendered:$html", r2.first.content)
        assertTrue(r2.second)
        assertEquals(1, renders)
        val write = store.writes.single()
        assertEquals(4_000_000, write.max)
        val trim = store.trims.single()
        assertEquals(32, trim.maxEntries)
        assertEquals(32_000_000L, trim.maxBytes)
        assertEquals(0, sharedRenderGateCount())
    }

    @Test
    fun oversizedRenderSharedOnlyWithinBatchAndNotRetained() = runBlocking {
        val store = FakeStore()
        val big = "x".repeat(RenderMemoryCache.DEFAULT_MAX_CHARS.toInt() + 1)
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        var renders = 0
        val render: suspend (String, Boolean) -> RenderedMail = { _, _ ->
            renders++
            started.complete(Unit)
            release.await()
            RenderedMail(big, 0, null)
        }
        val html = "<p>big</p>"

        val first = async { load("ownerA", html, false, store, render) }
        withTimeout(5_000) { started.await() }
        val second = async { load("ownerA", html, false, store, render) }
        awaitGateUsers(2)
        release.complete(Unit)

        val r1 = withTimeout(5_000) { first.await() }
        val r2 = withTimeout(5_000) { second.await() }
        assertEquals(1, renders)
        assertFalse(r1.second)
        assertTrue(r2.second)
        assertSame(r1.first, r2.first)
        assertNull(RenderMemoryCache.shared.get("ownerA", renderCacheKey(html, false)))
        assertTrue(store.writes.isEmpty())
        assertTrue(store.trims.isEmpty())
        assertEquals(0, sharedRenderGateCount())

        val later = load("ownerA", html, false, store) { _, _ ->
            renders++
            RenderedMail("small", 0, null)
        }
        assertEquals("small", later.first.content)
        assertFalse(later.second)
        assertEquals(2, renders)
        assertEquals(0, sharedRenderGateCount())
    }

    @Test
    fun cancellationFromStoreReadIsNotSwallowed() = runBlocking {
        val store = FakeStore().apply { readError = CancellationException("read cancelled") }
        var renders = 0
        val html = "<p>cancel-read</p>"
        val error = runCatching {
            load("ownerA", html, false, store) { _, _ ->
                renders++
                RenderedMail("never", 0, null)
            }
        }.exceptionOrNull()
        assertTrue(error is CancellationException && error !is TimeoutCancellationException)
        assertEquals(0, renders)
        assertTrue(store.writes.isEmpty())
        assertTrue(store.trims.isEmpty())
        assertNull(RenderMemoryCache.shared.get("ownerA", renderCacheKey(html, false)))
        assertEquals(0, sharedRenderGateCount())
    }

    @Test
    fun writeFailureSkipsTrim() = runBlocking {
        val store = FakeStore().apply { writeError = IllegalStateException("disk full") }
        val html = "<p>write-fail</p>"
        val result = load("ownerA", html, false, store) { h, _ ->
            RenderedMail("ok:$h", 0, null)
        }
        assertFalse(result.second)
        assertEquals("ok:$html", result.first.content)
        assertTrue(store.writes.isEmpty())
        assertTrue(store.trims.isEmpty())
        assertEquals(0, sharedRenderGateCount())
    }

    @Test
    fun differentKeysDoNotBlockEachOther() = runBlocking {
        val store = FakeStore()
        val gateA = CompletableDeferred<Unit>()
        val startedA = CompletableDeferred<Unit>()
        val render: suspend (String, Boolean) -> RenderedMail = { html, _ ->
            if (html == "A") {
                startedA.complete(Unit)
                gateA.await()
            }
            RenderedMail("rendered:$html", 0, null)
        }

        val first = async { load("ownerA", "A", false, store, render) }
        withTimeout(5_000) { startedA.await() }
        val second = withTimeout(5_000) { load("ownerA", "B", false, store, render) }
        assertEquals("rendered:B", second.first.content)
        assertFalse(second.second)
        assertEquals(1, sharedRenderGateCount())

        gateA.complete(Unit)
        val r1 = withTimeout(5_000) { first.await() }
        assertEquals("rendered:A", r1.first.content)
        assertFalse(r1.second)
        assertEquals(0, sharedRenderGateCount())
    }

    @Test
    fun cancelledInFlightRequestReleasesKeyAndRetrySucceeds() = runBlocking {
        val store = FakeStore()
        val started = CompletableDeferred<Unit>()
        val never = CompletableDeferred<Unit>()
        var renders = 0
        val cancelledRender: suspend (String, Boolean) -> RenderedMail = { _, _ ->
            renders++
            started.complete(Unit)
            never.await()
            RenderedMail("never", 0, null)
        }
        val html = "<p>cancel</p>"

        val first = async { load("ownerA", html, false, store, cancelledRender) }
        withTimeout(5_000) { started.await() }
        first.cancel()
        val error = runCatching { withTimeout(5_000) { first.await() } }.exceptionOrNull()
        assertTrue(error is CancellationException && error !is TimeoutCancellationException)
        assertEquals(0, sharedRenderGateCount())
        assertTrue(store.writes.isEmpty())
        assertNull(RenderMemoryCache.shared.get("ownerA", renderCacheKey(html, false)))

        val retry = load("ownerA", html, false, store) { h, _ ->
            renders++
            RenderedMail("recovered:$h", 0, 200)
        }
        assertEquals("recovered:$html", retry.first.content)
        assertEquals(200, retry.first.designWidth)
        assertFalse(retry.second)
        assertEquals(2, renders)
        assertEquals(1, store.writes.size)
        assertEquals(0, sharedRenderGateCount())

        val cached = load("ownerA", html, false, store) { _, _ ->
            error("memory hit must not render")
        }
        assertEquals("recovered:$html", cached.first.content)
        assertTrue(cached.second)
        assertEquals(0, sharedRenderGateCount())
    }

    @Test
    fun cancellingWaiterLeavesHolderRunningWithoutLeak() = runBlocking {
        val store = FakeStore()
        val gate = CompletableDeferred<Unit>()
        val started = CompletableDeferred<Unit>()
        var renders = 0
        val render: suspend (String, Boolean) -> RenderedMail = { html, _ ->
            renders++
            started.complete(Unit)
            gate.await()
            RenderedMail("rendered:$html", 0, null)
        }
        val html = "<p>waiter</p>"

        val holder = async { load("ownerA", html, false, store, render) }
        withTimeout(5_000) { started.await() }
        val waiter = async { load("ownerA", html, false, store, render) }
        awaitGateUsers(2)
        waiter.cancel()
        val error = runCatching { withTimeout(5_000) { waiter.await() } }.exceptionOrNull()
        assertTrue(error is CancellationException && error !is TimeoutCancellationException)
        awaitGateUsers(1)
        assertEquals(1, sharedRenderGateCount())
        assertEquals(1, renders)

        gate.complete(Unit)
        val r1 = withTimeout(5_000) { holder.await() }
        assertEquals("rendered:$html", r1.first.content)
        assertFalse(r1.second)
        assertEquals(1, renders)
        assertEquals(0, sharedRenderGateCount())
    }

    @Test
    fun renderFailureIsNotCachedAndRetrySucceeds() = runBlocking {
        val store = FakeStore()
        var renders = 0
        val html = "<p>failure</p>"
        val failing: suspend (String, Boolean) -> RenderedMail = { _, _ ->
            renders++
            throw IllegalStateException("boom")
        }

        val error = runCatching { load("ownerA", html, false, store, failing) }.exceptionOrNull()
        assertTrue(error is IllegalStateException)
        assertEquals("boom", error?.message)
        assertEquals(0, sharedRenderGateCount())
        assertTrue(store.writes.isEmpty())
        assertNull(RenderMemoryCache.shared.get("ownerA", renderCacheKey(html, false)))

        val ok = load("ownerA", html, false, store) { h, _ ->
            renders++
            RenderedMail("ok:$h", 1, 320)
        }
        assertFalse(ok.second)
        assertEquals("ok:$html", ok.first.content)
        assertEquals(1, ok.first.missing)
        assertEquals(320, ok.first.designWidth)
        assertEquals(2, renders)
        assertEquals(1, store.writes.size)
        assertEquals(0, sharedRenderGateCount())
    }

    @Test
    fun memoryAndDiskCachesPreserveOwnerAndRemoteIsolation() = runBlocking {
        val store = FakeStore()
        val html = "<p>cache</p>"
        var renders = 0
        val render: suspend (String, Boolean) -> RenderedMail = { h, remote ->
            renders++
            RenderedMail("$h:${if (remote) "r" else "l"}:$renders", 0, null)
        }

        val first = load("ownerA", html, false, store, render)
        assertFalse(first.second)
        val memoryHit = load("ownerA", html, false, store) { _, _ ->
            error("memory hit must not render")
        }
        assertTrue(memoryHit.second)
        assertEquals(first.first.content, memoryHit.first.content)

        RenderMemoryCache.shared.clear()
        val diskHit = load("ownerA", html, false, store) { _, _ ->
            error("disk hit must not render")
        }
        assertTrue(diskHit.second)
        assertEquals(first.first.content, diskHit.first.content)

        RenderMemoryCache.shared.clear()
        val otherOwner = load("ownerB", html, false, store, render)
        assertFalse(otherOwner.second)
        assertNotEquals(first.first.content, otherOwner.first.content)
        assertEquals(2, renders)

        val remoteMode = load("ownerA", html, true, store, render)
        assertFalse(remoteMode.second)
        assertEquals(3, renders)
        assertEquals(0, sharedRenderGateCount())
    }

    @Test
    fun picturesLocalPathStillResolvesInlineImages() = runBlocking {
        val result = pictures("<p>hello</p><img data-sx=\"data:image/png;base64,AAAA\">", false)
        assertTrue(result.content.contains("hello"))
        assertTrue(result.content.contains("data:image/png;base64,AAAA"))
        assertFalse(result.content.contains("data-sx"))
        assertEquals(0, result.missing)
    }
}
