package app.shixin.mail

import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class BodyPrefetchTest {
    private class Work(
        override val key: String,
        val stop: () -> Unit = {},
        val restart: () -> BodyWork = { error("unexpected renewal") },
        val action: (() -> Boolean) -> Unit
    ) : BodyWork {
        override fun run(active: () -> Boolean) = action(active)
        override fun cancel() = stop()
        override fun renewed() = restart()
    }

    private fun submit(slot: Int, work: BodyWork) = BodyPrefetch.submit(slot, "prefetch-$slot", work)

    private fun CountDownLatch.expect() = assertTrue("worker timed out", await(5, TimeUnit.SECONDS))

    @Test
    fun busyOwnersDoNotConsumeTheTwoWorkers() {
        val busy = CountDownLatch(2)
        val free = CountDownLatch(1)
        val result = MailSyncCoordinator.run("prefetch-101", SyncPolicy.WAIT) {
            MailSyncCoordinator.run("prefetch-102", SyncPolicy.WAIT) {
                submit(101, Work("a") { busy.countDown() })
                submit(102, Work("b") { busy.countDown() })
                submit(103, Work("c") { free.countDown() })
                free.expect()
                assertEquals(2L, busy.count)
            }
        }
        assertTrue(result is SyncRun.Completed && result.value is SyncRun.Completed)
        busy.expect()
    }

    @Test
    fun twoSlotsRunConcurrentlyButThirdWaits() {
        val firstTwo = CountDownLatch(2)
        val all = CountDownLatch(3)
        val release = CountDownLatch(1)
        try {
            for (slot in 111..113) submit(slot, Work("page") {
                firstTwo.countDown()
                all.countDown()
                release.expect()
            })
            firstTwo.expect()
            assertFalse(all.await(350, TimeUnit.MILLISECONDS))
        } finally {
            release.countDown()
        }
        all.expect()
    }

    @Test
    fun boundedPagesMergePendingAndRunningKeysWithoutCancellingAnotherGeneration() {
        val events = CopyOnWriteArrayList<String>()
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        val done = CountDownLatch(1)
        try {
            submit(121, Work("new", stop = { events.add("cancel") }) {
                started.countDown()
                release.expect()
                events.add("new")
            })
            started.expect()
            repeat(10) { submit(121, Work("new") { events.add("duplicate") }) }
            for (key in listOf("evicted", "old", "b", "b", "c")) {
                submit(121, Work(key) { events.add(key) })
            }
            submit(121, Work("last") { done.countDown() })
            // If a running-key duplicate enters the full queue here it evicts "old".
            submit(121, Work("new") { events.add("duplicate") })
            assertFalse(done.await(350, TimeUnit.MILLISECONDS))
        } finally {
            release.countDown()
        }
        done.expect()
        assertEquals(listOf("new", "old", "b", "c"), events.toList())
    }

    @Test
    fun foregroundDoesNotJoinAndResumesIndependentPageAfterFailure() {
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        val resumed = CountDownLatch(1)
        val stops = AtomicInteger()
        val inactive = AtomicBoolean()
        val failure = IllegalStateException("foreground")
        submit(131, Work("older", stop = {
            val _ = stops.incrementAndGet()
            error("optional cancellation failed")
        }, restart = { Work("older") { resumed.countDown() } }) { active ->
            started.countDown()
            release.expect()
            inactive.set(!active())
            error("closed socket")
        })
        try {
            started.expect()
            val result = runCatching {
                BodyPrefetch.foreground(131) {
                    val owner = MailSyncCoordinator.run("prefetch-131", SyncPolicy.SKIP_IF_BUSY) { 42 }
                    assertEquals(SyncRun.Completed(42), owner)
                    assertEquals(1, stops.get())
                    assertEquals(1L, release.count)
                    throw failure
                }
            }
            assertSame(failure, result.exceptionOrNull())
        } finally {
            release.countDown()
        }
        resumed.expect()
        assertTrue(inactive.get())
    }

    @Test
    fun interruptedOldGenerationCannotEvictNewPages() {
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val done = CountDownLatch(4)
        val events = CopyOnWriteArrayList<String>()
        submit(141, Work("old", restart = { Work("old") { events.add("retry") } }) {
            entered.countDown()
            release.expect()
        })
        try {
            entered.expect()
            BodyPrefetch.foreground(141) {
                for (key in listOf("a", "b", "c", "d")) submit(141, Work(key) {
                    events.add(key)
                    done.countDown()
                })
            }
        } finally {
            release.countDown()
        }
        done.expect()
        assertEquals(listOf("a", "b", "c", "d"), events.toList())
    }

    @Test
    fun nestedForegroundAndSameKeyReplacementWinOverInterruptedWork() {
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val renewed = CountDownLatch(1)
        val fresh = CountDownLatch(1)
        val stale = CountDownLatch(1)
        val stops = AtomicInteger()
        submit(151, Work("p", stop = {
            val _ = stops.incrementAndGet()
            release.countDown()
        }, restart = {
            renewed.countDown()
            Work("p") { stale.countDown() }
        }) {
            entered.countDown()
            release.expect()
        })
        try {
            entered.expect()
            val value = BodyPrefetch.foreground(151) {
                BodyPrefetch.foreground(151) {
                    submit(151, Work("p") { fresh.countDown() })
                    renewed.expect()
                }
                assertFalse(fresh.await(350, TimeUnit.MILLISECONDS))
                42
            }
            assertEquals(42, value)
        } finally {
            release.countDown()
        }
        fresh.expect()
        assertEquals(1, stops.get())
        assertFalse(stale.await(350, TimeUnit.MILLISECONDS))
    }

    @Test
    fun optionalFailuresDoNotPreventTheNextPage() {
        val done = CountDownLatch(1)
        val events = CopyOnWriteArrayList<String>()
        val bad = object : BodyWork {
            override val key: String get() = error("bad key")
            override fun run(active: () -> Boolean): Unit = error("not queued")
            override fun cancel() = Unit
            override fun renewed(): BodyWork = error("not queued")
        }
        submit(161, bad)
        submit(161, Work("failure") {
            events.add("first")
            error("network")
        })
        submit(161, Work("ok") {
            events.add("second")
            done.countDown()
        })
        done.expect()
        assertEquals(listOf("first", "second"), events.toList())
    }
}
