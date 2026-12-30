package app.shixin.mail

import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock
import kotlinx.coroutines.Job
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NewImapSyncTest {
    private val expected = AccountIdentity("user@example.org", false, "gen-1")
    private val settings = AccountSettings(autoCache = true)

    private fun mail(uid: Long) = Letter(
        uid, "from@example.org", "title-$uid", 1_000L + uid, unread = true, star = false,
        slot = 3, messageId = "mid-$uid"
    )

    private class FakeCache : NewImapBodyCache {
        val lock = ReentrantLock()
        val checks = Collections.synchronizedList(mutableListOf<Long>())
        val saveAttempts = Collections.synchronizedList(mutableListOf<Long>())
        val savedBodies = Collections.synchronizedList(mutableListOf<Pair<Long, MailBody>>())
        var checkResult: (Letter) -> NewImapBodyNeed = { NewImapBodyNeed.NEEDED }
        var saveResult: (Letter) -> NewImapBodySave = { NewImapBodySave.SAVED }

        override fun check(expected: AccountIdentity, validity: Long, settings: AccountSettings, mail: Letter): NewImapBodyNeed {
            lock.lock()
            try {
                checks.add(mail.uid)
                return checkResult(mail)
            } finally {
                lock.unlock()
            }
        }

        override fun save(expected: AccountIdentity, validity: Long, settings: AccountSettings, base: Letter, body: MailBody): NewImapBodySave {
            lock.lock()
            try {
                saveAttempts.add(base.uid)
                val result = saveResult(base)
                if (result == NewImapBodySave.SAVED) savedBodies.add(base.uid to body)
                return result
            } finally {
                lock.unlock()
            }
        }
    }

    private class FakeSession(
        private val onFetch: (Letter) -> MailBody? = { MailBody("body-${it.uid}", null) }
    ) : NewImapBodySession {
        val fetched = Collections.synchronizedList(mutableListOf<Long>())
        override fun fetch(mail: Letter): MailBody? {
            fetched.add(mail.uid)
            return onFetch(mail)
        }
    }

    private fun filler(
        cache: NewImapBodyCache,
        session: NewImapBodySession,
        active: () -> Boolean = { true }
    ) = NewImapBodyFiller(expected, 77L, settings, cache, session, active)

    @Test
    fun fillsMissingBodiesInCandidateOrderOnSingleSession() {
        val cache = FakeCache()
        val session = FakeSession()
        val result = filler(cache, session).run(listOf(mail(3), mail(2), mail(1)))
        assertEquals(NewImapBodyFiller.Result(saved = 3, skipped = 0, stopped = false, failed = false), result)
        assertEquals(listOf(3L, 2L, 1L), session.fetched)
        assertEquals(listOf(3L, 2L, 1L), cache.checks)
        assertEquals(listOf(3L, 2L, 1L), cache.savedBodies.map { it.first })
        assertEquals("body-3", cache.savedBodies.first().second.plain)
    }

    @Test
    fun cancellationStopsBeforeSavingCurrentBodyAndKeepsPriorSaves() {
        val cache = FakeCache()
        val active = AtomicBoolean(true)
        val session = FakeSession { mail ->
            if (mail.uid == 2L) active.set(false)
            MailBody("body-${mail.uid}", null)
        }
        val result = filler(cache, session) { active.get() }.run(listOf(mail(3), mail(2), mail(1)))
        assertTrue(result.stopped)
        assertFalse(result.failed)
        assertEquals(1, result.saved)
        assertEquals(listOf(3L, 2L), session.fetched)
        assertEquals(listOf(3L), cache.savedBodies.map { it.first })
        assertFalse(cache.checks.contains(1L))
    }

    @Test
    fun cancelledBeforeStartDoesNothing() {
        val cache = FakeCache()
        val session = FakeSession()
        val result = filler(cache, session) { false }.run(listOf(mail(3), mail(2)))
        assertTrue(result.stopped)
        assertEquals(0, result.saved)
        assertTrue(session.fetched.isEmpty())
        assertTrue(cache.checks.isEmpty())
    }

    @Test
    fun fetchFailurePreservesEarlierBodiesAndStopsBatch() {
        val cache = FakeCache()
        val session = FakeSession { mail ->
            if (mail.uid == 2L) throw IllegalStateException("network failed")
            MailBody("body-${mail.uid}", null)
        }
        val result = filler(cache, session).run(listOf(mail(3), mail(2), mail(1)))
        assertTrue(result.stopped)
        assertTrue(result.failed)
        assertEquals(1, result.saved)
        assertEquals(listOf(3L, 2L), session.fetched)
        assertEquals(listOf(3L), cache.savedBodies.map { it.first })
        assertFalse(cache.checks.contains(1L))
    }

    @Test
    fun fetchCancellationStopsWithoutFailureAndKeepsPriorSaves() {
        val cache = FakeCache()
        val session = FakeSession { mail ->
            if (mail.uid == 2L) throw java.util.concurrent.CancellationException("cancelled")
            MailBody("body-${mail.uid}", null)
        }
        val result = filler(cache, session).run(listOf(mail(3), mail(2), mail(1)))
        assertTrue(result.stopped)
        assertFalse(result.failed)
        assertEquals(1, result.saved)
        assertEquals(listOf(3L, 2L), session.fetched)
        assertEquals(listOf(3L), cache.savedBodies.map { it.first })
        assertFalse(cache.checks.contains(1L))
    }

    @Test
    fun nullOrBlankBodyIsSkippedAndBatchContinues() {
        val cache = FakeCache()
        val session = FakeSession { mail ->
            when (mail.uid) {
                3L -> null
                2L -> MailBody("   ", null)
                else -> MailBody("body-1", null)
            }
        }
        val result = filler(cache, session).run(listOf(mail(3), mail(2), mail(1)))
        assertFalse(result.stopped)
        assertFalse(result.failed)
        assertEquals(1, result.saved)
        assertEquals(2, result.skipped)
        assertEquals(listOf(3L, 2L, 1L), session.fetched)
        assertEquals(listOf(1L), cache.savedBodies.map { it.first })
    }

    @Test
    fun cacheStopOnIdentityOrConfigChangePreventsFurtherFetches() {
        val cache = FakeCache()
        cache.checkResult = { if (it.uid == 2L) NewImapBodyNeed.STOP else NewImapBodyNeed.NEEDED }
        val session = FakeSession()
        val result = filler(cache, session).run(listOf(mail(3), mail(2), mail(1)))
        assertTrue(result.stopped)
        assertFalse(result.failed)
        assertEquals(1, result.saved)
        assertEquals(listOf(3L), session.fetched)
        assertEquals(listOf(3L, 2L), cache.checks)
        assertFalse(cache.checks.contains(1L))
    }

    @Test
    fun saveStopOnSourceChangeOrNewCacheKeepsEarlierSave() {
        val cache = FakeCache()
        cache.saveResult = { if (it.uid == 2L) NewImapBodySave.STOP else NewImapBodySave.SAVED }
        val session = FakeSession()
        val result = filler(cache, session).run(listOf(mail(3), mail(2), mail(1)))
        assertTrue(result.stopped)
        assertFalse(result.failed)
        assertEquals(1, result.saved)
        assertEquals(listOf(3L, 2L), session.fetched)
        assertEquals(listOf(3L, 2L), cache.saveAttempts)
        assertEquals(listOf(3L), cache.savedBodies.map { it.first })
    }

    @Test
    fun saveSkipContinuesWhenForegroundCachedBodyMeanwhile() {
        val cache = FakeCache()
        cache.saveResult = { if (it.uid == 3L) NewImapBodySave.SKIP else NewImapBodySave.SAVED }
        val session = FakeSession()
        val result = filler(cache, session).run(listOf(mail(3), mail(2), mail(1)))
        assertFalse(result.stopped)
        assertFalse(result.failed)
        assertEquals(2, result.saved)
        assertEquals(1, result.skipped)
        assertEquals(listOf(3L, 2L, 1L), session.fetched)
        assertEquals(listOf(2L, 1L), cache.savedBodies.map { it.first })
    }

    @Test
    fun skipCheckContinuesWithoutFetchingAlreadyCachedOrNewSource() {
        val cache = FakeCache()
        cache.checkResult = { if (it.uid == 2L) NewImapBodyNeed.SKIP else NewImapBodyNeed.NEEDED }
        val session = FakeSession()
        val result = filler(cache, session).run(listOf(mail(3), mail(2), mail(1)))
        assertFalse(result.stopped)
        assertEquals(2, result.saved)
        assertEquals(1, result.skipped)
        assertEquals(listOf(3L, 1L), session.fetched)
        assertEquals(listOf(3L, 1L), cache.savedBodies.map { it.first })
    }

    private fun Job.awaitCompletion() {
        val finished = CountDownLatch(1)
        invokeOnCompletion { finished.countDown() }
        assertTrue("background job did not finish", finished.await(5, TimeUnit.SECONDS))
    }

    @Test
    fun foregroundOwnerLockAndCacheLockDoNotWaitForWholeBackgroundBatch() {
        val slot = 3
        val owner = fingerprint(slot.toString(), expected.user.lowercase())
        val scheduler = NewImapBodyScheduler()
        val cache = FakeCache()
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val session = FakeSession { mail ->
            if (mail.uid == 3L) {
                entered.countDown()
                if (!release.await(8, TimeUnit.SECONDS)) error("foreground blocked")
            }
            MailBody("body-${mail.uid}", null)
        }
        val worker = scheduler.start(
            slot, expected, 77L, settings, listOf(mail(3), mail(2), mail(1)), cache,
            withCacheLock = { block -> cache.lock.withLock(block) },
            backgroundStillEligible = { true }, open = { session }
        )
        try {
            assertTrue(entered.await(3, TimeUnit.SECONDS))
            val run = MailSyncCoordinator.run(owner, SyncPolicy.SKIP_IF_BUSY) {
                assertTrue("background held the cache lock", cache.lock.tryLock(500, TimeUnit.MILLISECONDS))
                try {
                    // Read and save the same row while the background fetch is stalled.
                    val row = mail(3)
                    assertEquals(NewImapBodyNeed.NEEDED, cache.check(expected, 77L, settings, row))
                    cache.save(expected, 77L, settings, row, MailBody("foreground", null))
                    cache.saveResult = { if (it.uid == row.uid) NewImapBodySave.SKIP else NewImapBodySave.SAVED }
                } finally {
                    cache.lock.unlock()
                }
            }
            assertTrue("background held the owner lock", run is SyncRun.Completed)
            assertTrue(worker.isActive)
        } finally {
            release.countDown()
            worker.awaitCompletion()
        }
        assertEquals(listOf(3L, 2L, 1L), session.fetched)
        assertEquals(listOf("foreground", "body-2", "body-1"), cache.savedBodies.map { it.second.plain })
    }

    @Test
    fun lateOldPlanCannotCancelTheNewGeneration() {
        val scheduler = NewImapBodyScheduler()
        val cache = FakeCache()
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val current = AccountIdentity(expected.user, false, "gen-2")
        val stale = FakeSession()
        fun start(identity: AccountIdentity, session: FakeSession) = scheduler.start(
            3, identity, 77L, settings, listOf(mail(3)), cache,
            withCacheLock = { block -> cache.lock.withLock(block) },
            backgroundStillEligible = {
                if (identity != current) assertTrue(cache.lock.isHeldByCurrentThread)
                identity == current
            },
            open = { session }
        )
        val worker = start(current, FakeSession {
            entered.countDown()
            if (!release.await(8, TimeUnit.SECONDS)) error("not released")
            MailBody("current", null)
        })
        try {
            assertTrue(entered.await(3, TimeUnit.SECONDS))
            val rejected = start(expected, stale)
            assertTrue(rejected.isCancelled)
            assertTrue(rejected.isCompleted)
            assertTrue(worker.isActive)
        } finally {
            release.countDown()
            worker.awaitCompletion()
        }
        assertTrue(stale.fetched.isEmpty())
        assertEquals("current", cache.savedBodies.single().second.plain)
    }

    @Test
    fun deadlineClosesTrackedResourceEvenWhenBlockingFetchIgnoresCancellation() {
        val scheduler = NewImapBodyScheduler(timeoutMs = 1_000L)
        val cache = FakeCache()
        val closed = CountDownLatch(1)
        val session = FakeSession {
            if (!closed.await(8, TimeUnit.SECONDS)) error("socket still open")
            MailBody("too late", null)
        }
        val worker = scheduler.start(
            3, expected, 77L, settings, listOf(mail(3)), cache,
            withCacheLock = { block -> cache.lock.withLock(block) },
            backgroundStillEligible = { true },
            open = { tracked ->
                check(tracked.attach { closed.countDown() })
                session
            }
        )
        try {
            worker.awaitCompletion()
            assertTrue(worker.isCancelled)
            assertEquals(0L, closed.count)
            assertEquals(listOf(3L), session.fetched)
            assertTrue(cache.saveAttempts.isEmpty())
        } finally {
            closed.countDown()
            worker.cancel()
        }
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
