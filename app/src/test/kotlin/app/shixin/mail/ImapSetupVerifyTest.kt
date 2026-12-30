package app.shixin.mail

import java.net.ConnectException
import java.net.InetAddress
import java.net.Socket
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import javax.mail.AuthenticationFailedException
import javax.mail.MessagingException
import javax.net.ssl.SSLHandshakeException
import javax.net.ssl.SSLSocketFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ImapSetupVerifyTest {
    private fun config(host: String = "imap.qq.com", port: Int = 993) = AccountSettings(
        imapHost = host,
        imapPort = port,
        imapSecurity = MailSecurity.SSL
    )

    private class FakeSslSocketFactory(
        private val wrap: (Socket) -> Socket
    ) : SSLSocketFactory() {
        override fun getDefaultCipherSuites(): Array<String> = emptyArray()
        override fun getSupportedCipherSuites(): Array<String> = emptyArray()
        override fun createSocket(): Socket = Socket()
        override fun createSocket(s: Socket, host: String, port: Int, autoClose: Boolean): Socket = wrap(s)
        override fun createSocket(host: String, port: Int): Socket =
            throw UnsupportedOperationException()
        override fun createSocket(host: String, port: Int, localHost: InetAddress, localPort: Int): Socket =
            throw UnsupportedOperationException()
        override fun createSocket(host: InetAddress, port: Int): Socket =
            throw UnsupportedOperationException()
        override fun createSocket(address: InetAddress, port: Int, localAddress: InetAddress, localPort: Int): Socket =
            throw UnsupportedOperationException()
    }

    @Test
    fun errorsAreClassifiedIntoSanitizedUserMessages() {
        val raw = "raw-server-detail secret-token-12345"
        assertEquals(ImapVerifyError.AUTH, classifyImapVerifyError(AuthenticationFailedException(raw)))
        assertEquals(ImapVerifyError.TIMEOUT, classifyImapVerifyError(SocketTimeoutException(raw)))
        assertEquals(ImapVerifyError.TLS, classifyImapVerifyError(SSLHandshakeException(raw)))
        assertEquals(ImapVerifyError.NETWORK, classifyImapVerifyError(UnknownHostException(raw)))
        assertEquals(ImapVerifyError.NETWORK, classifyImapVerifyError(ConnectException(raw)))
        assertEquals(ImapVerifyError.SERVER, classifyImapVerifyError(MessagingException(raw)))
        assertEquals(ImapVerifyError.INBOX, classifyImapVerifyError(ImapVerifyInboxException()))
        assertEquals(
            ImapVerifyError.INBOX,
            classifyImapVerifyError(ImapVerifyInboxException(MessagingException("open")))
        )
        assertEquals(
            ImapVerifyError.AUTH,
            classifyImapVerifyError(ImapVerifyInboxException(AuthenticationFailedException("auth")))
        )
        assertEquals(
            ImapVerifyError.NETWORK,
            classifyImapVerifyError(ImapVerifyInboxException(SocketException("net")))
        )
        assertEquals(ImapVerifyError.UNKNOWN, classifyImapVerifyError(IllegalStateException(raw)))
        assertEquals(
            ImapVerifyError.AUTH,
            classifyImapVerifyError(MessagingException(raw, AuthenticationFailedException(raw)))
        )
        for (error in ImapVerifyError.entries) {
            assertFalse(error.userMessage.contains("secret-token-12345"))
            assertFalse(error.userMessage.contains("raw-server-detail"))
            assertTrue(error.userMessage.isNotBlank())
        }
    }

    @Test
    fun invalidExplicitConfigFailsBeforeTransportAndNeverUsesRouting() = runBlocking {
        MailRouting.put("new@unknown.invalid", config(host = "imap.other.invalid", port = 143))
        var called = false
        val transport = object : ImapVerifyTransport {
            override fun verify(cfg: AccountSettings, user: String, secret: String, session: ImapVerifySession) {
                called = true
            }
        }
        val result = verifyNewImapAccount(
            AccountSettings(imapHost = "", imapPort = 993),
            "new@unknown.invalid",
            "pw",
            transport = transport
        )
        assertEquals(ImapVerifyResult.Failed(ImapVerifyError.CONFIG), result)
        assertFalse(called)
        assertEquals("imap.other.invalid", MailRouting.of("new@unknown.invalid").imapHost)
        val badPort = verifyNewImapAccount(config(port = 0), "new@qq.com", "pw", transport = transport)
        assertEquals(ImapVerifyResult.Failed(ImapVerifyError.CONFIG), badPort)
        assertFalse(called)
    }

    @Test
    fun successUsesExplicitConfigClosesResourcesAndLeavesRoutingUntouched() = runBlocking {
        val runtime = ImapVerifyRuntime(verifyThreads = 1, cleanupThreads = 1)
        try {
            MailRouting.put("new@qq.com", config(host = "imap.routing.invalid", port = 143))
            val closed = CountDownLatch(1)
            var captured: AccountSettings? = null
            var capturedUser = ""
            var capturedSecret = ""
            val transport = object : ImapVerifyTransport {
                override fun verify(cfg: AccountSettings, user: String, secret: String, session: ImapVerifySession) {
                    captured = cfg
                    capturedUser = user
                    capturedSecret = secret
                    assertTrue(session.attach { closed.countDown() })
                }
            }
            val explicit = config(host = "imap.qq.com", port = 993)
            val result = verifyNewImapAccount(
                explicit, "new@qq.com", "secret", timeoutMs = 2_000,
                transport = transport, runtime = runtime
            )
            assertEquals(ImapVerifyResult.Verified, result)
            assertEquals(explicit.imapHost, captured?.imapHost)
            assertEquals(explicit.imapPort, captured?.imapPort)
            assertEquals("new@qq.com", capturedUser)
            assertEquals("secret", capturedSecret)
            assertTrue(closed.await(2, TimeUnit.SECONDS))
            assertEquals("imap.routing.invalid", MailRouting.of("new@qq.com").imapHost)
        } finally {
            runtime.shutdown()
        }
    }

    @Test
    fun transportFailureReturnsClassifiedFailureAndClosesResources() = runBlocking {
        val runtime = ImapVerifyRuntime(verifyThreads = 1, cleanupThreads = 1)
        try {
            val closed = CountDownLatch(1)
            val transport = object : ImapVerifyTransport {
                override fun verify(cfg: AccountSettings, user: String, secret: String, session: ImapVerifySession) {
                    assertTrue(session.attach { closed.countDown() })
                    throw AuthenticationFailedException("raw-secret-should-not-leak")
                }
            }
            val result = verifyNewImapAccount(
                config(), "other@qq.com", "pw", timeoutMs = 2_000,
                transport = transport, runtime = runtime
            )
            assertEquals(ImapVerifyResult.Failed(ImapVerifyError.AUTH), result)
            assertEquals(ImapVerifyError.AUTH.userMessage, imapVerifyFailureMessage(result))
            assertFalse(imapVerifyFailureMessage(result).contains("raw-secret-should-not-leak"))
            assertTrue(closed.await(2, TimeUnit.SECONDS))
        } finally {
            runtime.shutdown()
        }
    }

    @Test
    fun timeoutResumesPromptlyClosesResourcesAndBlocksLateCompletion() = runBlocking {
        val runtime = ImapVerifyRuntime(verifyThreads = 1, cleanupThreads = 1)
        val entered = CountDownLatch(1)
        val closed = CountDownLatch(1)
        val release = CountDownLatch(1)
        try {
            val transport = object : ImapVerifyTransport {
                override fun verify(cfg: AccountSettings, user: String, secret: String, session: ImapVerifySession) {
                    assertTrue(session.attach { closed.countDown() })
                    entered.countDown()
                    release.await(5, TimeUnit.SECONDS)
                }
            }
            val job = async(Dispatchers.Default) {
                verifyNewImapAccount(
                    config(), "other@qq.com", "pw", timeoutMs = 1_000,
                    transport = transport, runtime = runtime
                )
            }
            assertTrue(withContext(Dispatchers.IO) { entered.await(2, TimeUnit.SECONDS) })
            val started = System.nanoTime()
            val result = withTimeout(3_000) { job.await() }
            val elapsedMs = (System.nanoTime() - started) / 1_000_000
            assertEquals(ImapVerifyResult.TimedOut, result)
            assertTrue("timeout must resume UI promptly, took ${elapsedMs}ms", elapsedMs < 2_000)
            assertTrue(closed.await(2, TimeUnit.SECONDS))
            release.countDown()
        } finally {
            release.countDown()
            runtime.shutdown()
        }
    }

    @Test
    fun cancellationClosesResourcesAndReturnsImmediatelyWhileWorkerIsBlocked() = runBlocking {
        val runtime = ImapVerifyRuntime(verifyThreads = 1, cleanupThreads = 1)
        val entered = CountDownLatch(1)
        val closed = CountDownLatch(1)
        val release = CountDownLatch(1)
        try {
            val transport = object : ImapVerifyTransport {
                override fun verify(cfg: AccountSettings, user: String, secret: String, session: ImapVerifySession) {
                    assertTrue(session.attach { closed.countDown() })
                    entered.countDown()
                    release.await(5, TimeUnit.SECONDS)
                }
            }
            val job = launch(Dispatchers.Default) {
                verifyNewImapAccount(
                    config(), "other@qq.com", "pw", timeoutMs = 5_000,
                    transport = transport, runtime = runtime
                )
            }
            assertTrue(withContext(Dispatchers.IO) { entered.await(2, TimeUnit.SECONDS) })
            job.cancel()
            withTimeout(2_000) { job.join() }
            assertTrue(job.isCancelled)
            assertTrue(closed.await(2, TimeUnit.SECONDS))
            release.countDown()
        } finally {
            release.countDown()
            runtime.shutdown()
        }
    }

    @Test
    fun sessionCancellationClosesEveryResourceOnceAndRejectsLateSuccess() {
        val closed = AtomicInteger(0)
        val session = ImapVerifySession { it() }
        assertTrue(session.attach { closed.incrementAndGet() })
        assertTrue(session.attach { closed.incrementAndGet() })
        assertTrue(session.cancel())
        assertEquals(2, closed.get())
        assertFalse(session.cancel())
        assertEquals(2, closed.get())
        assertFalse(session.completeVerified())
        assertFalse(session.completeFailed(ImapVerifyError.AUTH))
        assertEquals(ImapVerifyResult.Cancelled, session.terminalResult())
        assertFalse(session.attach { closed.incrementAndGet() })
        assertEquals(3, closed.get())
        assertEquals(ImapVerifyResult.Cancelled, session.terminalResult())
    }

    @Test
    fun sessionTimeoutAndVerifiedAreSingleWinnerTerminals() {
        val timeoutClosed = AtomicInteger(0)
        val timedOut = ImapVerifySession { it() }
        assertTrue(timedOut.attach { timeoutClosed.incrementAndGet() })
        assertTrue(timedOut.timeout())
        assertEquals(1, timeoutClosed.get())
        assertFalse(timedOut.completeVerified())
        assertFalse(timedOut.cancel())
        assertEquals(ImapVerifyResult.TimedOut, timedOut.terminalResult())
        assertFalse(timedOut.attach { timeoutClosed.incrementAndGet() })
        assertEquals(2, timeoutClosed.get())

        val verifiedClosed = AtomicInteger(0)
        val verified = ImapVerifySession { it() }
        assertTrue(verified.attach { verifiedClosed.incrementAndGet() })
        assertTrue(verified.completeVerified())
        assertFalse(verified.cancel())
        assertFalse(verified.timeout())
        assertFalse(verified.completeVerified())
        assertEquals(ImapVerifyResult.Verified, verified.terminalResult())
        assertEquals(1, verifiedClosed.get())
    }

    @Test
    fun onlyVerificationStageCanCancelAndCommitStageCannotBeInterrupted() {
        assertTrue(imapSetupIsVerifying(ImapSetupStage.VERIFYING, busy = true, sameVisit = true))
        assertFalse(imapSetupIsVerifying(ImapSetupStage.VERIFYING, busy = false, sameVisit = true))
        assertFalse(imapSetupIsVerifying(ImapSetupStage.VERIFYING, busy = true, sameVisit = false))
        assertFalse(imapSetupIsVerifying(ImapSetupStage.COMMITTING, busy = true, sameVisit = true))
        assertTrue(imapSetupCanCancel(ImapSetupStage.VERIFYING, busy = true, sameVisit = true))
        assertFalse(imapSetupCanCancel(ImapSetupStage.COMMITTING, busy = true, sameVisit = true))
        assertFalse(imapSetupCanCancel(ImapSetupStage.IDLE, busy = true, sameVisit = true))
        assertEquals(ImapSetupStage.COMMITTING, imapSetupBeginCommit(ImapSetupStage.VERIFYING))
        assertNull(imapSetupBeginCommit(ImapSetupStage.COMMITTING))
        assertNull(imapSetupBeginCommit(ImapSetupStage.IDLE))
        assertTrue(imapSetupCancel(ImapSetupStage.VERIFYING))
        assertFalse(imapSetupCancel(ImapSetupStage.COMMITTING))
        assertFalse(imapSetupCancel(ImapSetupStage.IDLE))
    }

    @Test
    fun inboxCallbackFiresBeforeInboxCheckAndNeverAfterCancel() = runBlocking {
        val runtime = ImapVerifyRuntime(verifyThreads = 1, cleanupThreads = 1)
        try {
            val events = mutableListOf<String>()
            val transport = object : ImapVerifyTransport {
                override fun verify(cfg: AccountSettings, user: String, secret: String, session: ImapVerifySession) {
                    session.ensureActive()
                    session.notifyInbox()
                    events.add("inbox")
                    assertTrue(session.attach { })
                }
            }
            val result = verifyNewImapAccount(
                config(), "other@qq.com", "pw", timeoutMs = 2_000,
                transport = transport, runtime = runtime, onInbox = { events.add("connected") }
            )
            assertEquals(ImapVerifyResult.Verified, result)
            assertEquals(listOf("connected", "inbox"), events)

            val cancelled = ImapVerifySession { it() }
            var lateCalled = false
            cancelled.setInboxCallback { lateCalled = true }
            assertTrue(cancelled.cancel())
            val error = runCatching { cancelled.notifyInbox() }.exceptionOrNull()
            assertTrue(error is ImapVerifyCancelled)
            assertFalse(lateCalled)
        } finally {
            runtime.shutdown()
        }
    }

    @Test
    fun sessionClosesSocketsBeforeStore() {
        val order = mutableListOf<String>()
        val session = ImapVerifySession { it() }
        assertTrue(session.attach { order.add("store") })
        val plain = object : Socket() {
            override fun close() {
                order.add("socket")
                super.close()
            }
        }
        val factory = ImapTrackingSslSocketFactory(session, FakeSslSocketFactory {
            object : Socket() {
                override fun close() {
                    order.add("tls")
                    super.close()
                }
            }
        })
        factory.createSocket(plain, "imap.invalid", 993, true)
        assertTrue(session.cancel())
        assertEquals(listOf("socket", "tls", "store"), order)
    }

    @Test
    fun cleanupBacklogStaysOnOneWorkerAndDrainsEvenDuringShutdown() {
        val runtime = ImapVerifyRuntime(verifyThreads = 1, cleanupThreads = 1)
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val drained = CountDownLatch(64)
        val offWorker = AtomicInteger(0)
        lateinit var worker: Thread
        try {
            runtime.closeAsync {
                worker = Thread.currentThread()
                entered.countDown()
                release.await(10, TimeUnit.SECONDS)
            }
            assertTrue(entered.await(3, TimeUnit.SECONDS))
            runtime.schedule(0) {
                repeat(64) {
                    runtime.closeAsync {
                        if (Thread.currentThread() !== worker) offWorker.incrementAndGet()
                        drained.countDown()
                    }
                }
            }.get(3, TimeUnit.SECONDS)
            assertEquals(64L, drained.count)
            val rejected = runCatching { runtime.submit { } }.exceptionOrNull()
            assertTrue(rejected is RejectedExecutionException)
        } finally {
            runtime.shutdown()
            release.countDown()
        }
        assertTrue(drained.await(3, TimeUnit.SECONDS))
        assertEquals(0, offWorker.get())
        val late = CountDownLatch(1)
        val caller = Thread.currentThread()
        runtime.closeAsync { if (Thread.currentThread() !== caller) late.countDown() }
        assertTrue(late.await(3, TimeUnit.SECONDS))
    }

    @Test
    fun socketFactoryTracksAndClosesOnCancelAndRejectsAfterCancel() {
        val session = ImapVerifySession { it() }
        val socket = ImapTrackingSocketFactory(session).createSocket()
        assertFalse(socket.isClosed)
        assertTrue(session.cancel())
        assertTrue(socket.isClosed)

        val cancelled = ImapVerifySession { it() }
        assertTrue(cancelled.cancel())
        val error = runCatching { ImapTrackingSocketFactory(cancelled).createSocket() }.exceptionOrNull()
        assertTrue(error is ImapVerifyCancelled)
    }

    @Test
    fun sslFactoryClosesCreatedSocketOnCancel() {
        val session = ImapVerifySession { it() }
        val factory = ImapTrackingSslSocketFactory(
            session, FakeSslSocketFactory { Socket() }
        )
        val socket = factory.createSocket()
        assertFalse(socket.isClosed)
        assertTrue(session.cancel())
        assertTrue(socket.isClosed)
    }

    @Test
    fun sslFactoryClosesPlainSocketOnCancelDelegateFailureAndAttachFailure() {
        val cancelled = ImapVerifySession { it() }
        assertTrue(cancelled.cancel())
        val calls = AtomicInteger(0)
        val plain1 = Socket()
        val cancelFactory = ImapTrackingSslSocketFactory(
            cancelled, FakeSslSocketFactory { calls.incrementAndGet(); error("must not wrap") }
        )
        val error1 = runCatching {
            cancelFactory.createSocket(plain1, "imap.qq.com", 993, true)
        }.exceptionOrNull()
        assertTrue(error1 is ImapVerifyCancelled)
        assertEquals(0, calls.get())
        assertTrue(plain1.isClosed)

        val session2 = ImapVerifySession { it() }
        val plain2 = Socket()
        val failFactory = ImapTrackingSslSocketFactory(
            session2, FakeSslSocketFactory { throw SSLHandshakeException("boom") }
        )
        val error2 = runCatching {
            failFactory.createSocket(plain2, "imap.qq.com", 993, true)
        }.exceptionOrNull()
        assertTrue(error2 is SSLHandshakeException)
        assertTrue(plain2.isClosed)

        val session3 = ImapVerifySession { it() }
        val plain3 = Socket()
        val wrapped3 = Socket()
        val raceFactory = ImapTrackingSslSocketFactory(
            session3, FakeSslSocketFactory { session3.cancel(); wrapped3 }
        )
        val error3 = runCatching {
            raceFactory.createSocket(plain3, "imap.qq.com", 993, true)
        }.exceptionOrNull()
        assertTrue(error3 is ImapVerifyCancelled)
        assertTrue(plain3.isClosed)
        assertTrue(wrapped3.isClosed)
    }

    @Test
    fun runtimeRejectsTasksWhenQueueIsBounded() {
        val runtime = ImapVerifyRuntime(verifyThreads = 1, cleanupThreads = 1)
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        try {
            runtime.submit {
                entered.countDown()
                release.await(5, TimeUnit.SECONDS)
            }
            assertTrue(entered.await(2, TimeUnit.SECONDS))
            var rejected = false
            for (i in 0 until 100) {
                try {
                    runtime.submit { }
                } catch (e: RejectedExecutionException) {
                    rejected = true
                    break
                }
            }
            assertTrue(rejected)
        } finally {
            release.countDown()
            runtime.shutdown()
        }
    }

    @Test
    fun backgroundSyncNoticeIsScopedToExactIdentitySlotAndMailboxScope() {
        val identity = AccountIdentity("new@qq.com", false, "gen-1")
        val account = Account(0, "new@qq.com", false, 0L, emptyList(), generation = "gen-1")
        val notice = NewImapSyncNotice(0, identity, "收信失败，下拉重试")
        assertEquals("收信失败，下拉重试", notice.displayFor(listOf(account), scopeSlot = -1))
        assertEquals("收信失败，下拉重试", notice.displayFor(listOf(account), scopeSlot = 0))
        assertNull(notice.displayFor(listOf(account), scopeSlot = 1))
        assertNull(notice.displayFor(listOf(account.copy(generation = "gen-2")), scopeSlot = 0))
        assertNull(notice.displayFor(listOf(account.copy(slot = 1)), scopeSlot = 1))
        assertNull(notice.displayFor(emptyList(), scopeSlot = -1))
        assertNull(newImapSyncNotice(0, identity, "x", listOf(account.copy(generation = "gen-2"))))
        assertEquals("x", newImapSyncNotice(0, identity, "x", listOf(account))?.message)
    }
}
