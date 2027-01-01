package app.shixin.mail

import java.net.SocketTimeoutException
import java.util.Properties
import java.util.concurrent.CancellationException
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.locks.ReentrantLock
import javax.mail.AuthenticationFailedException
import javax.mail.FolderClosedException
import javax.mail.MessagingException
import javax.mail.Session
import javax.mail.internet.MimeMessage
import javax.net.ssl.SSLException
import kotlin.concurrent.thread
import kotlin.concurrent.withLock
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NewImapSyncTest {
    private companion object {
        val nextSlot = AtomicInteger(300)
    }

    private val slot = nextSlot.incrementAndGet()
    private val expected = AccountIdentity("user@example.org", false, "gen-1")
    private val owner = fingerprint(slot.toString(), expected.user.lowercase())
    private val settings = AccountSettings.defaults(expected.user)
    private val secret = "test-secret"
    private val meta = settings.encode(false, expected.user)
        .put("user", expected.user).put("gen", expected.gen).put("v", 77L).put("key", secret)
    private val source = checkNotNull(imapCoverageSource(meta))
    private val plan = ImapBodyPlan(slot, expected, 77L, source, settings, secret)
    private val rows = (1L..10L).map { uid ->
        Letter(uid, "from@example.org", "title-$uid", 1_000L + uid, unread = true, star = false,
            slot = slot, messageId = "mid-$uid")
    }
    private val page = rows.take(3)
    private val entries = rows.associateBy { it.uid }.toMutableMap()
    private val lock = ReentrantLock()
    private val fetched = CopyOnWriteArrayList<Long>()
    private val bodies = linkedMapOf<Long, String>()
    private val opens = AtomicInteger()
    private val store = object : ImapBodyStore {
        override fun <T> withLock(action: () -> T): T = lock.withLock(action)
        override fun info(): JSONObject {
            assertTrue(lock.isHeldByCurrentThread)
            return meta
        }
        override fun find(uid: Long): Letter? {
            assertTrue(lock.isHeldByCurrentThread)
            return entries[uid]
        }
        override fun hasBody(mail: Letter): Boolean {
            assertTrue(lock.isHeldByCurrentThread)
            return bodies.containsKey(mail.uid)
        }
        override fun save(expected: AccountIdentity, current: Letter, body: MailBody) {
            assertTrue(lock.isHeldByCurrentThread)
            assertEquals(this@NewImapSyncTest.expected, expected)
            assertEquals(entries[current.uid], current)
            assertTrue(current.unread)
            assertNull(bodies.put(current.uid, body.plain))
        }
    }

    init {
        val _ = meta.put(IMAP_COVERAGE_KEY, ImapInboxCoverage(77, 10, 10, 1, 1, false, source = source).toJson())
    }

    private fun reader(fetch: (Long) -> MailBody? = { MailBody("body-$it", null) }): ImapBodyReader =
        ImapBodyReader { mail ->
            assertFalse(lock.isHeldByCurrentThread)
            fetched.add(mail.uid)
            fetch(mail.uid)
        }

    private fun capture(
        selection: List<Letter> = page, timeoutMs: Long = 10_000,
        open: (ImapVerifySession) -> ImapBodyReader = { reader() }
    ): BodyWork? {
        var work: BodyWork? = null
        plan.register(store, selection, timeoutMs, { session ->
            assertFalse(lock.isHeldByCurrentThread)
            opens.incrementAndGet()
            open(session)
        }) { id, name, task ->
            assertTrue(lock.isHeldByCurrentThread)
            assertEquals(slot, id)
            assertEquals(owner, name)
            assertNull(work)
            work = task
        }
        return work
    }

    private fun CountDownLatch.expect() = assertTrue("worker timed out", await(5, TimeUnit.SECONDS))

    @Test
    fun listingExtractsOnlyEnvelopeWithoutTouchingMessageBody() {
        val message = object : MimeMessage(Session.getInstance(Properties())) {
            override fun getContent(): Any = throw AssertionError("body read during envelope extraction")
            override fun getInputStream(): java.io.InputStream = throw AssertionError("body stream opened")
            override fun getSize(): Int = 777
        }
        message.setSubject("header")
        val envelope = message.imapEnvelope(3L, slot)
        assertEquals("header", envelope.title)
        assertEquals(777L, checkNotNull(envelope.rawSize))
        assertTrue(envelope.unread)
        assertNull(envelope.body)
        assertNull(envelope.html)
    }

    @Test
    fun committedPageOnlyNewestFirstOnOneHealthySessionWithoutScanningOrOverwriting() {
        bodies[2L] = "existing"
        val work = checkNotNull(capture())
        assertEquals(0, opens.get())
        assertFalse(work.key.contains(secret))
        assertNotEquals(work.key, checkNotNull(capture(rows.takeLast(3))).key)
        work.run { true }
        assertEquals(1, opens.get())
        assertEquals(listOf(3L, 1L), fetched.toList())
        assertEquals(mapOf(3L to "body-3", 2L to "existing", 1L to "body-1"), bodies)
        assertNull(capture())
    }

    @Test
    fun registrationIsOptionalAndLateGenerationCannotReplaceCurrentWork() {
        val attempted = AtomicBoolean()
        plan.register(store, page, submit = { _, _, _ ->
            attempted.set(true)
            error("queue unavailable")
        })
        assertTrue(attempted.get())
        val _ = meta.put("gen", "gen-2")
        val latest = checkNotNull(imapCoverageSource(meta))
        val _ = meta.getJSONObject(IMAP_COVERAGE_KEY).put("source", latest)
        val next = ImapBodyPlan(slot, expected.copy(gen = "gen-2"), 77L, latest, settings, secret)
        val submitted = mutableListOf<String>()
        for (candidate in listOf(next, plan)) {
            candidate.register(store, page, submit = { _, _, task -> submitted.add(task.key) })
        }
        assertEquals(1, submitted.size)
        assertNull(capture())
    }

    @Test
    fun messageFailuresAndBlankBodiesAreSkippedWithoutAbandoningConnection() {
        val work = checkNotNull(capture(rows.take(8)) {
            reader { uid ->
                when (uid) {
                    7L -> throw com.sun.mail.util.DecodingException("malformed encoding")
                    6L -> throw java.io.UnsupportedEncodingException()
                    5L -> null
                    4L -> MailBody(" ", null)
                    3L -> error("malformed message")
                    2L -> throw MessagingException("bad MIME")
                    else -> MailBody("body-$uid", null)
                }
            }
        })
        work.run { true }
        assertEquals(1, opens.get())
        assertEquals((8L downTo 1L).toList(), fetched.toList())
        assertEquals(listOf(8L, 1L), bodies.keys.toList())
    }

    @Test
    fun timeoutClosesTrackedResourceDiscardsLateBodyAndContinuesOnNewSession() {
        val sessions = mutableListOf<ImapVerifySession>()
        val work = checkNotNull(capture(rows.take(4), timeoutMs = 750L) { session ->
            sessions.add(session)
            val closed = CountDownLatch(1)
            check(session.attach { closed.countDown() })
            reader { uid ->
                if (uid == 3L) closed.expect()
                MailBody("body-$uid", null)
            }
        })
        work.run { true }
        assertEquals(ImapVerifyResult.TimedOut, sessions.first().terminalResult())
        assertEquals(2, sessions.size)
        assertEquals(listOf(4L, 3L, 2L, 1L), fetched.toList())
        assertEquals(listOf(4L, 2L, 1L), bodies.keys.toList())
    }

    @Test
    fun timeoutCoversOpenAndTlsShutdownDoesNotAbortLaterMail() {
        val work = checkNotNull(capture(timeoutMs = 750L) { session ->
            if (opens.get() == 1) {
                val closed = CountDownLatch(1)
                check(session.attach { closed.countDown() })
                closed.expect()
                throw SSLException("connection closed by timer")
            }
            reader()
        })
        work.run { true }
        assertEquals(2, opens.get())
        assertEquals(listOf(2L, 1L), bodies.keys.toList())
    }

    @Test
    fun timerIsPerMessageNotPerPageAndAnEarlierTimerCannotCloseNextRead() {
        val work = checkNotNull(capture(timeoutMs = 1_200L) { session ->
            val closed = CountDownLatch(1)
            check(session.attach { closed.countDown() })
            reader {
                assertFalse(closed.await(550, TimeUnit.MILLISECONDS))
                MailBody("body-$it", null)
            }
        })
        work.run { true }
        assertEquals(1, opens.get())
        assertEquals(listOf(3L, 2L, 1L), bodies.keys.toList())
    }

    @Test
    fun networkAndAuthFaultsDoNotCreateReconnectStorms() {
        val network = checkNotNull(capture(rows) { throw SocketTimeoutException() })
        network.run { true }
        assertEquals(2, opens.get())
        val auth = checkNotNull(capture(rows) { throw AuthenticationFailedException() })
        auth.run { true }
        assertEquals(3, opens.get())
        val intermittent = checkNotNull(capture(rows) {
            reader { uid ->
                if (uid % 2L == 1L) throw FolderClosedException(null)
                MailBody("body-$uid", null)
            }
        })
        intermittent.run { true }
        assertEquals(listOf(10L, 8L, 6L, 4L), bodies.keys.toList())
        assertEquals(7, opens.get())
    }

    @Test
    fun cancelledBeforeStartOrDuringFetchSkipsSaveAndKeepsEarlierBodies() {
        val cancelled = checkNotNull(capture())
        cancelled.cancel()
        cancelled.run { true }
        checkNotNull(capture()).run { false }
        assertEquals(0, opens.get())
        val active = AtomicBoolean(true)
        val work = checkNotNull(capture {
            reader {
                if (it == 2L) active.set(false)
                MailBody("body-$it", null)
            }
        })
        work.run { active.get() }
        assertEquals(listOf(3L, 2L), fetched.toList())
        assertEquals(listOf(3L), bodies.keys.toList())
        val throwing = checkNotNull(capture { reader { throw CancellationException() } })
        throwing.run { true }
        // A subsequent page resumes after the interrupted UID, even if a new
        // foreground refresh supplied it rather than renewed().
        assertEquals(listOf(3L, 2L, 1L), fetched.toList())
        assertEquals(listOf(3L), bodies.keys.toList())
    }

    @Test
    fun disabledCacheAbortsInFlightIoWithoutWaitingForTheLongDeadline() {
        val closed = CountDownLatch(1)
        val entered = CountDownLatch(1)
        val work = checkNotNull(capture { session ->
            check(session.attach { closed.countDown() })
            reader {
                entered.countDown()
                closed.expect()
                MailBody("stale", null)
            }
        })
        val task = FutureTask<Unit> { work.run { true } }
        val _ = thread(isDaemon = true) { task.run() }
        try {
            entered.expect()
            lock.withLock { val _ = meta.put("autoCache", false) }
            closed.expect()
            task.get(5, TimeUnit.SECONDS)
            assertTrue(bodies.isEmpty())
            assertEquals(listOf(3L), fetched.toList())
            assertNull(capture())
        } finally {
            work.cancel()
            closed.countDown()
        }
    }

    @Test
    fun generationSettingsPublicationSecretValidityAndCoverageMustMatchAtAllStages() {
        val changes: List<() -> Unit> = listOf(
            { val _ = meta.put("gen", "other") }, { val _ = meta.put("oauth", true) },
            { val _ = meta.put("autoCache", false) }, { val _ = meta.put("imapPrefix", "other/") },
            { val _ = meta.put("accountName", "new") }, { markSetupPending(meta, expected) },
            { val _ = meta.put("key", "new") }, { val _ = meta.put("v", 88L) },
            { val _ = meta.getJSONObject(IMAP_COVERAGE_KEY).put("source", "other") }
        )
        val original = meta.toString()
        for (change in changes) {
            val waiting = checkNotNull(capture())
            val duringFetch = checkNotNull(capture {
                reader { lock.withLock(change); MailBody("stale", null) }
            })
            duringFetch.run { true }
            waiting.run { true }
            assertNull(capture())
            assertEquals(listOf(3L), fetched.toList())
            assertTrue(bodies.isEmpty())
            lock.withLock {
                val saved = JSONObject(original)
                for (key in meta.keys().asSequence().toList()) { val _ = meta.remove(key) }
                for (key in saved.keys()) { val _ = meta.put(key, saved.get(key)) }
                fetched.clear()
            }
        }
    }

    @Test
    fun missingOrChangedRowBeforeDuringOpenAndAfterFetchDoesNotAcceptStaleBody() {
        val work = checkNotNull(capture(rows.take(6)) {
            lock.withLock { entries[4L] = rows[3].copy(messageId = "new") }
            reader { uid ->
                lock.withLock {
                    if (uid == 3L) entries[3L] = rows[2].copy(title = "new")
                    if (uid == 2L) bodies[2L] = "foreground"
                }
                MailBody("background", null)
            }
        })
        val _ = entries.remove(6L)
        entries[5L] = rows[4].copy(time = 0)
        work.run { true }
        assertEquals(listOf(3L, 2L, 1L), fetched.toList())
        assertEquals(mapOf(2L to "foreground", 1L to "background"), bodies)
    }

    @Test
    fun preemptionClosesSocketWithoutJoiningOrHoldingOwnerAndRenewalYieldsToForeground() {
        val entered = CountDownLatch(1)
        val closed = CountDownLatch(1)
        val release = CountDownLatch(1)
        val finished = CountDownLatch(1)
        val work = checkNotNull(capture { session ->
            if (opens.get() == 1) {
                check(session.attach { closed.countDown() })
                reader {
                    entered.countDown()
                    release.expect()
                    MailBody("stale", null)
                }
            } else {
                check(session.attach { finished.countDown() })
                reader()
            }
        })
        BodyPrefetch.submit(slot, owner, work)
        try {
            entered.expect()
            BodyPrefetch.foreground(slot) {
                closed.expect()
                val run = MailSyncCoordinator.run(owner, SyncPolicy.SKIP_IF_BUSY) {
                    assertTrue(lock.tryLock(500, TimeUnit.MILLISECONDS))
                    try {
                        bodies[3L] = "foreground"
                    } finally {
                        lock.unlock()
                    }
                }
                assertTrue(run is SyncRun.Completed)
                assertEquals(1L, release.count)
            }
        } finally {
            release.countDown()
        }
        finished.expect()
        assertEquals(listOf(3L, 2L, 1L), fetched.toList())
        assertEquals(listOf("foreground", "body-2", "body-1"), lock.withLock { bodies.values.toList() })
    }

    @Test
    fun repeatedRefreshOfSamePageAndRenewalDoNotStarveLaterMessages() {
        val active = AtomicBoolean(true)
        fun stalled() = checkNotNull(capture {
            reader {
                active.set(false)
                MailBody("late", null)
            }
        })
        val first = stalled()
        first.run { active.get() }
        active.set(true)
        val replacement = stalled()
        assertEquals(first.key, replacement.key)
        replacement.run { active.get() }
        active.set(true)
        replacement.renewed().run { active.get() }
        assertEquals(listOf(3L, 2L, 1L), fetched.toList())
        assertTrue(bodies.isEmpty())
        assertEquals(first.key, replacement.renewed().key)
    }

    @Test
    fun firstSyncRetryMessagesAreSanitizedAndAskForPullToRefresh() {
        for (message in listOf(NEW_IMAP_FIRST_SYNC_RETRY, NEW_IMAP_FIRST_SYNC_BUSY)) {
            assertTrue(message.startsWith("已保存邮箱，"))
            assertTrue(message.contains("下拉刷新"))
            assertFalse(message.contains("登录"))
            assertFalse(message.contains("密码"))
            assertFalse(message.contains("授权码"))
        }
    }
}
