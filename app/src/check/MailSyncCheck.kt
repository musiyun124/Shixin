package app.shixin.mail

import java.util.concurrent.CancellationException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

private fun launchChecked(failure: AtomicReference<Throwable?>, block: () -> Unit): Thread =
    Thread {
        try { block() } catch (t: Throwable) { failure.compareAndSet(null, t) }
    }

private fun ensureNoFailure(failure: AtomicReference<Throwable?>) {
    failure.get()?.let { throw it }
}

fun main() {
    // Blank account keys are rejected instead of sharing a global lock.
    check(runCatching { MailSyncCoordinator.run("  ", SyncPolicy.WAIT) { 1 } }
        .exceptionOrNull() is IllegalArgumentException)
    check(runCatching { MailSyncCoordinator.isRunning("") }
        .exceptionOrNull() is IllegalArgumentException)

    // 1. Same account (case-insensitive) concurrent runs are serialized.
    run {
        val owner = "Same@Example.org"
        val active = AtomicInteger(0)
        val maxActive = AtomicInteger(0)
        val start = CountDownLatch(1)
        val failure = AtomicReference<Throwable?>()
        val threads = (1..4).map {
            launchChecked(failure) {
                start.await()
                val result = MailSyncCoordinator.run(owner, SyncPolicy.WAIT, 5_000) {
                    val now = active.incrementAndGet()
                    maxActive.accumulateAndGet(now) { a, b -> maxOf(a, b) }
                    Thread.sleep(40)
                    active.decrementAndGet()
                }
                check(result is SyncRun.Completed)
            }
        }
        threads.forEach { it.start() }
        start.countDown()
        threads.forEach { it.join(5_000) }
        check(threads.none { it.isAlive })
        ensureNoFailure(failure)
        check(maxActive.get() == 1) { "max active=${maxActive.get()}" }
        check(active.get() == 0)
        check(!MailSyncCoordinator.isRunning(owner))
    }

    // 2. Different accounts can run in parallel.
    run {
        val failure = AtomicReference<Throwable?>()
        val entered = CountDownLatch(2)
        val completed = AtomicInteger(0)
        fun work(owner: String) = launchChecked(failure) {
            val result = MailSyncCoordinator.run(owner, SyncPolicy.WAIT, 5_000) {
                entered.countDown()
                check(entered.await(2, TimeUnit.SECONDS)) { "different accounts did not enter in parallel" }
                completed.incrementAndGet()
            }
            check(result is SyncRun.Completed)
        }
        val a = work("parallel-a@example.org")
        val b = work("parallel-b@example.org")
        a.start(); b.start()
        a.join(6_000); b.join(6_000)
        check(!a.isAlive && !b.isAlive)
        ensureNoFailure(failure)
        check(completed.get() == 2)
    }

    // 3. SKIP_IF_BUSY returns Skipped immediately while the account is busy.
    run {
        val failure = AtomicReference<Throwable?>()
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val holder = launchChecked(failure) {
            val result = MailSyncCoordinator.run("Busy@Example.org", SyncPolicy.WAIT, 5_000) {
                entered.countDown()
                check(release.await(5, TimeUnit.SECONDS))
            }
            check(result is SyncRun.Completed)
        }
        holder.start()
        check(entered.await(2, TimeUnit.SECONDS))
        check(MailSyncCoordinator.isRunning("busy@example.org"))
        val skipped = MailSyncCoordinator.run("busy@example.org", SyncPolicy.SKIP_IF_BUSY) {
            error("SKIP_IF_BUSY must not run while busy")
        }
        check(skipped is SyncRun.Skipped)
        release.countDown()
        holder.join(5_000)
        check(!holder.isAlive)
        ensureNoFailure(failure)
        check(!MailSyncCoordinator.isRunning("busy@example.org"))
    }

    // 4. WAIT blocks until the current owner releases the lock, then executes.
    run {
        val failure = AtomicReference<Throwable?>()
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val events = java.util.Collections.synchronizedList(mutableListOf<String>())
        val holder = launchChecked(failure) {
            val result = MailSyncCoordinator.run("wait@example.org", SyncPolicy.WAIT, 5_000) {
                events.add("holder-start")
                entered.countDown()
                check(release.await(5, TimeUnit.SECONDS))
                events.add("holder-end")
            }
            check(result is SyncRun.Completed)
        }
        holder.start()
        check(entered.await(2, TimeUnit.SECONDS))
        val waiter = launchChecked(failure) {
            val result = MailSyncCoordinator.run("wait@example.org", SyncPolicy.WAIT, 5_000) {
                events.add("waiter-start")
            }
            check(result is SyncRun.Completed)
        }
        waiter.start()
        Thread.sleep(120)
        check(!events.contains("waiter-start"))
        release.countDown()
        holder.join(5_000); waiter.join(5_000)
        check(!holder.isAlive && !waiter.isAlive)
        ensureNoFailure(failure)
        check(events == listOf("holder-start", "holder-end", "waiter-start")) { "events=$events" }
    }

    // 5. Exceptions and Errors release the lock and clear running state.
    run {
        val owner = "throw@example.org"
        val failed = runCatching {
            MailSyncCoordinator.run(owner, SyncPolicy.WAIT, 5_000) { throw IllegalStateException("boom") }
        }
        check(failed.exceptionOrNull() is IllegalStateException)
        check(!MailSyncCoordinator.isRunning(owner))
        val after = MailSyncCoordinator.run(owner, SyncPolicy.WAIT, 1_000) { 42 }
        check(after == SyncRun.Completed(42))
        check(!MailSyncCoordinator.isRunning(owner))
        val failedError = runCatching {
            MailSyncCoordinator.run(owner, SyncPolicy.WAIT, 5_000) { throw Error("fatal") }
        }
        check(failedError.exceptionOrNull() is Error)
        check(!MailSyncCoordinator.isRunning(owner))
        val afterError = MailSyncCoordinator.run(owner, SyncPolicy.SKIP_IF_BUSY) { 7 }
        check(afterError == SyncRun.Completed(7))
    }

    // 6. WAIT times out with Skipped when the lock is not released in time.
    run {
        val failure = AtomicReference<Throwable?>()
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val holder = launchChecked(failure) {
            MailSyncCoordinator.run("timeout@example.org", SyncPolicy.WAIT, 5_000) {
                entered.countDown()
                check(release.await(5, TimeUnit.SECONDS))
            }
        }
        holder.start()
        check(entered.await(2, TimeUnit.SECONDS))
        val ran = AtomicBoolean(false)
        val started = System.nanoTime()
        val result = MailSyncCoordinator.run("timeout@example.org", SyncPolicy.WAIT, 100) {
            ran.set(true); "unexpected"
        }
        val elapsedMs = (System.nanoTime() - started) / 1_000_000
        check(result is SyncRun.Skipped)
        check(!ran.get())
        check(elapsedMs >= 80) { "elapsedMs=$elapsedMs" }
        release.countDown()
        holder.join(5_000)
        check(!holder.isAlive)
        ensureNoFailure(failure)
    }

    // 7. Interrupting a lock wait throws CancellationException and keeps the interrupt flag.
    run {
        val owner = "interrupt@example.org"
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val holderFailure = AtomicReference<Throwable?>()
        val holder = launchChecked(holderFailure) {
            MailSyncCoordinator.run(owner, SyncPolicy.WAIT, 5_000) {
                entered.countDown()
                check(release.await(5, TimeUnit.SECONDS))
            }
        }
        holder.start()
        check(entered.await(2, TimeUnit.SECONDS))
        val caught = AtomicReference<Throwable?>()
        val interruptFlag = AtomicBoolean(false)
        val waiter = Thread {
            try {
                MailSyncCoordinator.run(owner, SyncPolicy.WAIT, 10_000) { error("must not run") }
            } catch (t: Throwable) {
                caught.set(t)
                interruptFlag.set(Thread.currentThread().isInterrupted)
            }
        }
        waiter.start()
        Thread.sleep(100)
        waiter.interrupt()
        waiter.join(3_000)
        check(!waiter.isAlive)
        check(caught.get() is CancellationException) { "caught=${caught.get()}" }
        check(interruptFlag.get()) { "interrupt flag was not preserved" }
        check(MailSyncCoordinator.isRunning(owner))
        release.countDown()
        holder.join(5_000)
        check(!holder.isAlive)
        ensureNoFailure(holderFailure)
        check(!MailSyncCoordinator.isRunning(owner))
    }

    // 8. MailDataBus bump is thread-safe and StateFlow matches the total count.
    run {
        val before = MailDataBus.version.value
        MailDataBus.bump()
        check(MailDataBus.version.value == before + 1)
        val threadsCount = 8
        val perThread = 1_000
        val start = CountDownLatch(1)
        val failure = AtomicReference<Throwable?>()
        val threads = (1..threadsCount).map {
            launchChecked(failure) {
                start.await()
                repeat(perThread) { MailDataBus.bump() }
            }
        }
        threads.forEach { it.start() }
        start.countDown()
        threads.forEach { it.join(10_000) }
        check(threads.none { it.isAlive })
        ensureNoFailure(failure)
        val expected = before + 1 + threadsCount.toLong() * perThread
        check(MailDataBus.version.value == expected) {
            "version=${MailDataBus.version.value}, expected=$expected"
        }
    }

    // 9. Job worker registry isolates ids; stopping/removing A never touches B.
    run {
        val registry = JobWorkerRegistry<Thread>()
        val a = Thread({}, "job-a")
        val b = Thread({}, "job-b")
        registry.register(1, a)
        registry.register(2, b)
        check(registry.current(1) === a)
        check(registry.current(2) === b)
        check(registry.isCurrent(1, a))
        check(!registry.isCurrent(1, b))
        val stopped = registry.stop(1) { it.interrupt() }
        check(stopped === a)
        check(a.isInterrupted)
        check(!b.isInterrupted)
        check(registry.current(1) == null)
        check(registry.current(2) === b)
        check(registry.stop(1) { it.interrupt() } == null)
        check(registry.stop(99) { error("unregistered stop must not run") } == null)
        check(!b.isInterrupted)
        check(registry.remove(2, b))
        check(!registry.remove(2, b))
        check(registry.current(2) == null)
    }

    // 10. Replacing same id interrupts only the old worker; old cleanup keeps the new mapping.
    run {
        val registry = JobWorkerRegistry<Thread>()
        val oldA = Thread({}, "job-a-old")
        val newA = Thread({}, "job-a-new")
        val b = Thread({}, "job-b")
        registry.register(1, oldA)
        registry.register(2, b)
        registry.register(1, newA) { it.interrupt() }
        check(oldA.isInterrupted)
        check(!newA.isInterrupted)
        check(!b.isInterrupted)
        check(registry.current(1) === newA)
        check(registry.current(2) === b)
        check(!registry.remove(1, oldA))
        check(registry.current(1) === newA)
        check(registry.isCurrent(1, newA))
        check(!registry.isCurrent(1, oldA))
        check(registry.remove(1, newA))
        check(registry.current(1) == null)
        check(registry.current(2) === b)
        check(!b.isInterrupted)
    }

    // 11. Concurrent duplicate stops remove and notify exactly once.
    run {
        val registry = JobWorkerRegistry<Thread>()
        val target = Thread({}, "job-race")
        registry.register(7, target)
        val stopCalls = AtomicInteger(0)
        val start = CountDownLatch(1)
        val failure = AtomicReference<Throwable?>()
        val threads = (1..8).map {
            launchChecked(failure) {
                start.await()
                val removed = registry.stop(7) {
                    stopCalls.incrementAndGet()
                    it.interrupt()
                }
                if (removed != null) check(removed === target)
            }
        }
        threads.forEach { it.start() }
        start.countDown()
        threads.forEach { it.join(5_000) }
        check(threads.none { it.isAlive })
        ensureNoFailure(failure)
        check(stopCalls.get() == 1) { "stopCalls=${stopCalls.get()}" }
        check(target.isInterrupted)
        check(registry.current(7) == null)
    }

    // 12. Normal finish claims the job once; a stopped/replaced worker cannot also finish it.
    run {
        val registry = JobWorkerRegistry<Thread>()
        val a = Thread({}, "job-a-finish")
        val b = Thread({}, "job-b-finish")
        val wrong = Thread({}, "job-wrong")
        var finished = 0
        registry.register(1, a)
        registry.register(2, b)
        check(!registry.finish(1, wrong) { finished++ })
        check(!registry.finish(2, a) { finished++ })
        check(finished == 0)
        check(registry.finish(1, a) { finished++ })
        check(finished == 1)
        check(registry.current(1) == null && registry.current(2) === b)
        check(!registry.finish(1, a) { finished++ })
        check(finished == 1)
        check(!registry.remove(1, a))
        check(!b.isInterrupted)
        val c = Thread({}, "job-c-stopped")
        registry.register(3, c)
        check(registry.stop(3) { it.interrupt() } === c)
        check(!registry.finish(3, c) { finished++ })
        check(finished == 1)
        check(c.isInterrupted)
    }

    // 13. Delayed cleanup from an old service generation cannot close a newer service's connection.
    run {
        val registry = MailWatchRegistry<String>()
        val genA = MailWatchGeneration.next()
        val genB = MailWatchGeneration.next()
        check(genA.id != genB.id)
        val address = "User@Example.org"
        registry.register(genA, address, "conn-A")
        registry.register(genB, "user@example.org", "conn-B")
        check(registry.isRegistered(address))
        check(!registry.unregister(address, "conn-other"))
        check(registry.isRegistered(address))

        val closed = mutableListOf<String>()
        check(registry.closeOwned(genA) { closed.add(it) } == 1)
        check(closed == listOf("conn-A")) { "closed=$closed" }
        check(registry.isRegistered(address))
        check(!registry.unregister(address, "conn-A"))
        check(registry.isRegistered(address))

        // Repeated old cleanup is a no-op and still leaves the new owner untouched.
        check(registry.closeOwned(genA) { closed.add(it) } == 0)
        check(closed == listOf("conn-A"))
        check(registry.isRegistered(address))

        // The new owner can unregister/close its own connection normally.
        check(registry.unregister(address, "conn-B"))
        check(!registry.isRegistered(address))
        registry.register(genB, address, "conn-B2")
        check(registry.closeOwned(genB) { closed.add(it) } == 1)
        check(closed == listOf("conn-A", "conn-B2"))
        check(!registry.isRegistered(address))

        // A generation still releases all of its own handles when no newer owner replaced them.
        val genC = MailWatchGeneration.next()
        registry.register(genC, "a@example.org", "conn-A2")
        registry.register(genC, "b@example.org", "conn-A3")
        check(registry.closeOwned(genC) { closed.add(it) } == 2)
        check(closed == listOf("conn-A", "conn-B2", "conn-A2", "conn-A3"))
        check(!registry.isRegistered("a@example.org"))
        check(!registry.isRegistered("b@example.org"))
    }

    // 14. Late register after close is rejected; new token registration and exact unregister stay isolated.
    run {
        val registry = MailWatchRegistry<String>()
        val genA = MailWatchGeneration.next()
        val genB = MailWatchGeneration.next()
        val address = "late@example.org"
        val closed = mutableListOf<String>()
        var writes = 0
        check(genA.ifOpen { writes++ })
        check(writes == 1)
        check(registry.register(genA, address, "conn-A"))
        check(registry.closeOwned(genA) { closed.add(it) } == 1)
        check(closed == listOf("conn-A"))
        check(!genA.ifOpen { writes++ })
        check(writes == 1)
        check(!registry.register(genA, address, "late-A"))
        check(!registry.isRegistered(address))
        check(registry.closeOwned(genA) { closed.add(it) } == 0)
        check(closed == listOf("conn-A"))

        check(registry.register(genB, "LATE@Example.org", "conn-B"))
        check(registry.isRegistered(address))
        check(!registry.unregister(address, "late-A"))
        check(!registry.unregister(address, "conn-A"))
        check(registry.isRegistered(address))
        check(!registry.register(genA, "LATE@Example.org", "late-A2"))
        check(registry.isRegistered(address))
        check(registry.unregister(address, "conn-B"))
        check(!registry.isRegistered(address))

        check(registry.register(genB, address, "conn-B2"))
        check(registry.closeOwned(genB) { closed.add(it) } == 1)
        check(closed == listOf("conn-A", "conn-B2"))
        check(registry.closeOwned(genB) { closed.add(it) } == 0)
        check(!registry.register(genB, address, "late-B"))
    }

    // 15. Old exact unregister does not delete a newer run's registration for the same address.
    run {
        val registry = MailWatchRegistry<String>()
        val genOld = MailWatchGeneration.next()
        val genNew = MailWatchGeneration.next()
        val oldHandle = "old-handle"
        val newHandle = "new-handle"
        check(registry.register(genOld, "shared@example.org", oldHandle))
        check(registry.register(genNew, "SHARED@example.org", newHandle))
        check(registry.unregister("shared@example.org", oldHandle))
        check(registry.isRegistered("shared@example.org"))
        check(!registry.unregister("shared@example.org", oldHandle))
        check(registry.isRegistered("shared@example.org"))
        val closed = mutableListOf<String>()
        check(registry.closeOwned(genNew) { closed.add(it) } == 1)
        check(closed == listOf(newHandle))
        check(!registry.isRegistered("shared@example.org"))
    }

    // 16. Blocking close of generation A does not hold the registry lock; generation B can register meanwhile.
    run {
        val registry = MailWatchRegistry<String>()
        val genA = MailWatchGeneration.next()
        val genB = MailWatchGeneration.next()
        check(registry.register(genA, "blocked-a@example.org", "conn-A"))
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val failure = AtomicReference<Throwable?>()
        val closer = launchChecked(failure) {
            registry.closeOwned(genA) {
                entered.countDown()
                check(release.await(5, TimeUnit.SECONDS))
            }
        }
        closer.start()
        check(entered.await(2, TimeUnit.SECONDS)) { "close callback did not start" }
        check(!registry.register(genA, "blocked-a@example.org", "late-A"))
        check(registry.register(genB, "blocked-b@example.org", "conn-B"))
        check(registry.isRegistered("blocked-b@example.org"))
        release.countDown()
        closer.join(5_000)
        check(!closer.isAlive)
        ensureNoFailure(failure)
        val closed = mutableListOf<String>()
        check(registry.closeOwned(genB) { closed.add(it) } == 1)
        check(closed == listOf("conn-B"))
        check(!registry.isRegistered("blocked-b@example.org"))
    }

    println("MailSyncCheck OK: account lock serialization/parallelism, skip/timeout/interrupt, reactive data bus, job worker isolation and service generation cleanup passed")
}
