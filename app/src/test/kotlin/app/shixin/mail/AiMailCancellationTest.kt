package app.shixin.mail

import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test

class AiMailCancellationTest {
    private class FakeConnection : HttpURLConnection(URL("https://example.invalid")) {
        val disconnected=CountDownLatch(1)
        override fun connect() = Unit
        override fun usingProxy()=false
        override fun disconnect() { disconnected.countDown() }
    }
    private val engine=Engine("e","test","https://example.invalid/v1","m","test-key")

    @Test fun cancellationDisconnectsABlockedExchange() = runBlocking {
        val connection=FakeConnection()
        val entered=CountDownLatch(1)
        val job=launch(Dispatchers.Default) {
            aiMailHttp(engine,open={connection}) {
                entered.countDown()
                check(connection.disconnected.await(5,TimeUnit.SECONDS))
                "late result"
            }
            fail("Canceled request must not return a result")
        }
        assertTrue(withContext(Dispatchers.IO){entered.await(5,TimeUnit.SECONDS)})
        job.cancel()
        withTimeout(3000) { job.join() }
        assertEquals(0L,connection.disconnected.count)
        assertTrue(job.isCancelled)
    }
    @Test fun successfulExchangeAlwaysDisconnects() = runBlocking {
        val connection=FakeConnection()
        assertEquals("ok",aiMailHttp(engine,open={connection}){"ok"})
        assertEquals(0L,connection.disconnected.count)
    }
    @Test fun failedExchangeAlwaysDisconnects() = runBlocking {
        val connection=FakeConnection()
        try {
            aiMailHttp(engine,open={connection}){throw IllegalArgumentException("synthetic")}
            fail("Expected a failure")
        } catch (expected: IllegalArgumentException) { assertEquals("synthetic",expected.message) }
        assertEquals(0L,connection.disconnected.count)
    }
}
