package app.shixin.mail

private fun assertApplied(gate: MailReloadGate, expectedVersion: Long) {
    check(gate.appliedVersion == expectedVersion) { "applied=${gate.appliedVersion}, expected=$expectedVersion" }
    check(gate.pendingVersion == null) { "pending=${gate.pendingVersion}, expected=null" }
    check(gate.begin(0L, blocked = false) == null) { "must not keep reloading after apply" }
}

fun main() {
    // Cold start uses the collector itself. Version 0 must load once, with no bump.
    run {
        val gate = MailReloadGate(-1L)
        gate.observe(0L)
        val first = checkNotNull(gate.begin(0L, blocked = false))
        check(first.version == 0L)
        check(gate.finish(first, true, 0L, 0L) == ReloadOutcome.APPLIED)
        gate.observe(0L)
        assertApplied(gate, 0L)
    }
    // A bus change during the initial read must not publish a stale snapshot.
    run {
        val gate = MailReloadGate(-1L)
        gate.observe(0L)
        val first = checkNotNull(gate.begin(0L, blocked = false))
        check(gate.finish(first, true, 0L, 1L) == ReloadOutcome.RETRY_NOW)
        check(gate.appliedVersion == -1L)
        val latest = checkNotNull(gate.begin(0L, blocked = false))
        check(gate.finish(latest, true, 0L, 1L) == ReloadOutcome.APPLIED)
        assertApplied(gate, 1L)
    }
    // 1. An already loaded snapshot must not suppress a newer version.
    run {
        val gate = MailReloadGate(initialAppliedVersion = 5L)
        gate.observe(6L) // bump happened while onCreate loaded the initial snapshot
        check(gate.appliedVersion == 5L)
        check(gate.pendingVersion == 6L)
        val request = gate.begin(epoch = 0L, blocked = false)
        check(request == MailReloadGate.ReloadRequest(6L, 0L))
        check(gate.finish(request, success = true, epoch = 0L, latestBusVersion = 6L) == ReloadOutcome.APPLIED)
        assertApplied(gate, 6L)
    }

    // 2. Blocked by sync lock / foreground refresh / optimistic op: pending is kept and
    // no request starts while blocked; repeated blocked polls do not lose or spin.
    run {
        val gate = MailReloadGate(0L)
        gate.observe(1L)
        repeat(10) {
            check(gate.begin(epoch = 0L, blocked = true) == null)
            check(gate.pendingVersion == 1L)
            check(gate.appliedVersion == 0L)
        }
        // Lock released without any new bump.
        val request = gate.begin(epoch = 0L, blocked = false)
        check(request != null && request.version == 1L)
        check(gate.finish(request, success = true, epoch = 0L, latestBusVersion = 1L) == ReloadOutcome.APPLIED)
        assertApplied(gate, 1L)
    }

    // 3. Optimistic epoch changes while an IO load is in flight: the old snapshot is
    // discarded, the pending version is retained, and no newer bump is required.
    run {
        val gate = MailReloadGate(0L)
        gate.observe(2L)
        val stale = gate.begin(epoch = 0L, blocked = false)!!
        check(gate.finish(stale, success = true, epoch = 1L, latestBusVersion = 2L) == ReloadOutcome.RETRY_NOW)
        check(gate.appliedVersion == 0L)
        check(gate.pendingVersion == 2L)

        // Operation still running: blocked request must wait.
        check(gate.begin(epoch = 1L, blocked = true) == null)
        check(gate.pendingVersion == 2L)

        // Operation finished: same pending version can now be applied with the new epoch.
        val fresh = gate.begin(epoch = 1L, blocked = false)!!
        check(fresh == MailReloadGate.ReloadRequest(2L, 1L))
        check(gate.finish(fresh, success = true, epoch = 1L, latestBusVersion = 2L) == ReloadOutcome.APPLIED)
        assertApplied(gate, 2L)
    }

    // 4. Multiple bumps during one IO load coalesce into the latest pending version.
    run {
        val gate = MailReloadGate(0L)
        gate.observe(1L)
        gate.observe(2L)
        gate.observe(3L)
        check(gate.pendingVersion == 3L)
        val first = gate.begin(epoch = 0L, blocked = false)!!
        check(first.version == 3L)
        // Another request cannot start while one is in flight.
        check(gate.begin(epoch = 0L, blocked = false) == null)
        gate.observe(4L)
        gate.observe(5L)
        check(gate.pendingVersion == 5L)
        check(gate.finish(first, success = true, epoch = 0L, latestBusVersion = 5L) == ReloadOutcome.RETRY_NOW)
        check(gate.appliedVersion == 0L)
        check(gate.pendingVersion == 5L)
        val second = gate.begin(epoch = 0L, blocked = false)!!
        check(second.version == 5L)
        check(gate.finish(second, success = true, epoch = 0L, latestBusVersion = 5L) == ReloadOutcome.APPLIED)
        assertApplied(gate, 5L)
        // Older observations never re-open a completed reload.
        gate.observe(4L)
        gate.observe(5L)
        check(gate.pendingVersion == null)
        check(gate.begin(epoch = 0L, blocked = false) == null)
    }

    // 5. Cancelled IO load (collectLatest superseded by a newer bump): abandon keeps
    // the pending version, and the newest version applies exactly once.
    run {
        val gate = MailReloadGate(0L)
        gate.observe(1L)
        val cancelled = gate.begin(epoch = 0L, blocked = false)!!
        gate.observe(2L)
        gate.abandon(cancelled)
        check(gate.pendingVersion == 2L)
        check(gate.appliedVersion == 0L)
        val next = gate.begin(epoch = 0L, blocked = false)!!
        check(next.version == 2L)
        check(gate.finish(next, success = true, epoch = 0L, latestBusVersion = 2L) == ReloadOutcome.APPLIED)
        assertApplied(gate, 2L)
    }

    // 6. Job snapshot marks its captured version applied, clearing covered pending
    // without a duplicate reload, while a bump after capture still stays pending.
    run {
        val gate = MailReloadGate(0L)
        gate.observe(3L)
        gate.markApplied(3L)
        check(gate.appliedVersion == 3L)
        check(gate.pendingVersion == null)
        check(gate.begin(epoch = 0L, blocked = false) == null)

        gate.observe(4L)
        val inFlight = gate.begin(epoch = 0L, blocked = false)!!
        gate.markApplied(5L) // a job snapshot covered a newer version
        check(gate.appliedVersion == 5L)
        check(gate.pendingVersion == null)
        check(gate.finish(inFlight, success = true, epoch = 0L, latestBusVersion = 5L) == ReloadOutcome.GIVE_UP)
        check(gate.appliedVersion == 5L && gate.pendingVersion == null)
        check(gate.begin(epoch = 0L, blocked = false) == null)
    }

    // 7. Load failures retry a bounded number of times instead of looping forever.
    run {
        val gate = MailReloadGate(0L)
        gate.observe(7L)
        var attempts = 0
        while (true) {
            val request = gate.begin(epoch = 0L, blocked = false) ?: break
            attempts++
            val outcome = gate.finish(request, success = false, epoch = 0L, latestBusVersion = 7L)
            if (outcome == ReloadOutcome.RETRY_LATER) {
                check(attempts < MailReloadGate.MAX_FAILURES)
                continue
            }
            check(outcome == ReloadOutcome.GIVE_UP)
            break
        }
        check(attempts == MailReloadGate.MAX_FAILURES) { "attempts=$attempts" }
        check(gate.pendingVersion == null)
        check(gate.begin(epoch = 0L, blocked = false) == null)
        // A later bump can still recover after giving up.
        gate.observe(8L)
        val retry = gate.begin(epoch = 0L, blocked = false)!!
        check(retry.version == 8L)
        check(gate.finish(retry, success = true, epoch = 0L, latestBusVersion = 8L) == ReloadOutcome.APPLIED)
        assertApplied(gate, 8L)
    }

    // 8. A stale failure with a newer version still pending discards and retries the newer version.
    run {
        val gate = MailReloadGate(0L)
        gate.observe(1L)
        val request = gate.begin(epoch = 0L, blocked = false)!!
        gate.observe(2L)
        check(gate.finish(request, success = false, epoch = 0L, latestBusVersion = 2L) == ReloadOutcome.RETRY_NOW)
        check(gate.pendingVersion == 2L)
        check(gate.appliedVersion == 0L)
    }

    // 9. Job snapshot captured before its IO cache load: a bus bump during that
    // load must reject the stale snapshot and stay pending for the collector.
    run {
        val gate = MailReloadGate(0L)
        gate.observe(4L)
        gate.observe(5L) // bump while job's stores.load() is running
        check(!gate.tryApplySnapshot(4L, 5L, 0L, 0L, optimisticBusy = false))
        check(gate.appliedVersion == 0L)
        check(gate.pendingVersion == 5L)
        val request = gate.begin(epoch = 0L, blocked = false)!!
        check(request.version == 5L)
        check(gate.finish(request, success = true, epoch = 0L, latestBusVersion = 5L) == ReloadOutcome.APPLIED)
        assertApplied(gate, 5L)
    }

    // 10. Reload ordering race in both directions: a newer collector snapshot
    // already applied rejects the older job snapshot; a job snapshot that wins
    // for the same version makes the in-flight reload give up without a duplicate.
    run {
        val gate = MailReloadGate(0L)
        gate.observe(5L)
        gate.observe(6L)
        val reload = gate.begin(epoch = 0L, blocked = false)!!
        check(gate.finish(reload, success = true, epoch = 0L, latestBusVersion = 6L) == ReloadOutcome.APPLIED)
        check(gate.appliedVersion == 6L)
        check(!gate.tryApplySnapshot(5L, 6L, 0L, 0L, optimisticBusy = false))
        check(gate.appliedVersion == 6L && gate.pendingVersion == null)
        check(gate.begin(epoch = 0L, blocked = false) == null)

        val other = MailReloadGate(0L)
        other.observe(6L)
        val inFlight = other.begin(epoch = 0L, blocked = false)!!
        check(other.tryApplySnapshot(6L, 6L, 0L, 0L, optimisticBusy = false))
        check(other.appliedVersion == 6L && other.pendingVersion == null)
        check(other.finish(inFlight, success = true, epoch = 0L, latestBusVersion = 6L) == ReloadOutcome.GIVE_UP)
        assertApplied(other, 6L)
    }

    // 11. Account settings update: its own save bump can be marked applied by the
    // returned snapshot, but a later bump during stores.load() rejects the old
    // snapshot and leaves the newer version pending.
    run {
        val gate = MailReloadGate(0L)
        gate.observe(1L) // saveAccountSettings bump
        gate.observe(2L) // background bump while stores.load() is running
        check(!gate.tryApplySnapshot(1L, 2L, 0L, 0L, optimisticBusy = false))
        check(gate.appliedVersion == 0L)
        check(gate.pendingVersion == 2L)
        val reload = gate.begin(epoch = 0L, blocked = false)!!
        check(reload.version == 2L)
        check(gate.finish(reload, success = true, epoch = 0L, latestBusVersion = 2L) == ReloadOutcome.APPLIED)
        assertApplied(gate, 2L)

        val normal = MailReloadGate(0L)
        normal.observe(1L)
        check(normal.tryApplySnapshot(1L, 1L, 0L, 0L, optimisticBusy = false))
        assertApplied(normal, 1L)
    }

    // 12. Optimistic epoch changes and in-flight optimistic operations reject a
    // job snapshot without losing pending work; the collector consumes it later.
    run {
        val gate = MailReloadGate(0L)
        gate.observe(3L)
        check(!gate.tryApplySnapshot(3L, 3L, capturedEpoch = 0L, epoch = 1L, optimisticBusy = false))
        check(gate.appliedVersion == 0L && gate.pendingVersion == 3L)
        check(!gate.tryApplySnapshot(3L, 3L, capturedEpoch = 1L, epoch = 1L, optimisticBusy = true))
        check(gate.appliedVersion == 0L && gate.pendingVersion == 3L)
        check(gate.begin(epoch = 1L, blocked = true) == null)
        val request = gate.begin(epoch = 1L, blocked = false)!!
        check(request == MailReloadGate.ReloadRequest(3L, 1L))
        check(gate.finish(request, success = true, epoch = 1L, latestBusVersion = 3L) == ReloadOutcome.APPLIED)
        assertApplied(gate, 3L)
    }

    // 13. Normal job snapshot covering its own action bump clears pending with no
    // redundant reload, while a newer pending bump is never cleared by it.
    run {
        val gate = MailReloadGate(0L)
        gate.observe(7L)
        check(gate.tryApplySnapshot(7L, 7L, 2L, 2L, optimisticBusy = false))
        assertApplied(gate, 7L)

        val pending = MailReloadGate(0L)
        pending.observe(4L)
        check(pending.tryApplySnapshot(4L, 4L, 0L, 0L, optimisticBusy = false))
        assertApplied(pending, 4L)
        pending.observe(5L)
        val newer = pending.begin(epoch = 0L, blocked = false)!!
        check(newer.version == 5L)
        check(!pending.tryApplySnapshot(4L, 5L, 0L, 0L, optimisticBusy = false))
        check(pending.pendingVersion == 5L)
        check(pending.finish(newer, success = true, epoch = 0L, latestBusVersion = 5L) == ReloadOutcome.APPLIED)
        assertApplied(pending, 5L)
    }

    // 14. Account reorder snapshot load: a higher bus bump during stores.reorder()
    // rejects the old order snapshot and leaves the newer version pending.
    run {
        val gate = MailReloadGate(5L)
        gate.observe(5L)
        check(gate.pendingVersion == null)
        gate.observe(6L) // bump while the reorder snapshot load is running
        check(!gate.tryApplySnapshot(5L, 6L, 0L, 0L, optimisticBusy = false))
        check(gate.appliedVersion == 5L)
        check(gate.pendingVersion == 6L)
        val reload = gate.begin(epoch = 0L, blocked = false)!!
        check(reload.version == 6L)
        check(gate.finish(reload, success = true, epoch = 0L, latestBusVersion = 6L) == ReloadOutcome.APPLIED)
        assertApplied(gate, 6L)
    }

    // 15. Initial load failure: the gate starts with applied=-1, so a same-version
    // fallback snapshot is accepted, while an epoch/optimistic-busy rejection keeps
    // the initial version pending so the collector can reload it.
    run {
        val fallback = MailReloadGate(-1L)
        fallback.observe(5L)
        check(fallback.appliedVersion == -1L && fallback.pendingVersion == 5L)
        check(fallback.tryApplySnapshot(5L, 5L, 0L, 0L, optimisticBusy = false))
        assertApplied(fallback, 5L)

        val epochRejected = MailReloadGate(-1L)
        epochRejected.observe(5L)
        check(!epochRejected.tryApplySnapshot(5L, 5L, capturedEpoch = 0L, epoch = 1L, optimisticBusy = false))
        check(epochRejected.appliedVersion == -1L && epochRejected.pendingVersion == 5L)
        val epochReload = epochRejected.begin(epoch = 1L, blocked = false)!!
        check(epochReload == MailReloadGate.ReloadRequest(5L, 1L))
        check(epochRejected.finish(epochReload, success = true, epoch = 1L, latestBusVersion = 5L) == ReloadOutcome.APPLIED)
        assertApplied(epochRejected, 5L)

        val busyRejected = MailReloadGate(-1L)
        busyRejected.observe(5L)
        check(!busyRejected.tryApplySnapshot(5L, 5L, 0L, 0L, optimisticBusy = true))
        check(busyRejected.appliedVersion == -1L && busyRejected.pendingVersion == 5L)
        check(busyRejected.begin(epoch = 0L, blocked = true) == null)
        val busyReload = busyRejected.begin(epoch = 0L, blocked = false)!!
        check(busyReload == MailReloadGate.ReloadRequest(5L, 0L))
        check(busyRejected.finish(busyReload, success = true, epoch = 0L, latestBusVersion = 5L) == ReloadOutcome.APPLIED)
        assertApplied(busyRejected, 5L)
    }

    // 16. A snapshot captured before an already-applied version is rejected even when
    // its latest argument is stale, and a same-version snapshot cannot overwrite an
    // optimistic update (epoch changed or operation still in flight).
    run {
        val gate = MailReloadGate(0L)
        gate.observe(5L)
        gate.observe(6L)
        val reload = gate.begin(epoch = 0L, blocked = false)!!
        check(gate.finish(reload, success = true, epoch = 0L, latestBusVersion = 6L) == ReloadOutcome.APPLIED)
        check(gate.appliedVersion == 6L && gate.pendingVersion == null)
        check(!gate.tryApplySnapshot(5L, 5L, 0L, 0L, optimisticBusy = false))
        check(gate.appliedVersion == 6L && gate.pendingVersion == null)

        val same = MailReloadGate(6L)
        check(!same.tryApplySnapshot(6L, 6L, capturedEpoch = 0L, epoch = 1L, optimisticBusy = false))
        check(!same.tryApplySnapshot(6L, 6L, capturedEpoch = 1L, epoch = 1L, optimisticBusy = true))
        check(same.appliedVersion == 6L && same.pendingVersion == null)
        check(same.tryApplySnapshot(6L, 6L, 1L, 1L, optimisticBusy = false))
        assertApplied(same, 6L)
    }

    // 17. Account reorder bump rejected by optimisticBusy or a changed epoch still
    // leaves the reorder version pending for the collector to consume.
    run {
        val gate = MailReloadGate(5L)
        gate.observe(6L) // reorder persisted and bumped before its snapshot load
        check(!gate.tryApplySnapshot(6L, 6L, 0L, 0L, optimisticBusy = true))
        check(gate.appliedVersion == 5L && gate.pendingVersion == 6L)
        check(gate.begin(epoch = 0L, blocked = true) == null)
        val reload = gate.begin(epoch = 0L, blocked = false)!!
        check(reload == MailReloadGate.ReloadRequest(6L, 0L))
        check(gate.finish(reload, success = true, epoch = 0L, latestBusVersion = 6L) == ReloadOutcome.APPLIED)
        assertApplied(gate, 6L)

        val epochGate = MailReloadGate(5L)
        epochGate.observe(6L)
        check(!epochGate.tryApplySnapshot(6L, 6L, capturedEpoch = 0L, epoch = 1L, optimisticBusy = false))
        check(epochGate.appliedVersion == 5L && epochGate.pendingVersion == 6L)
        val retry = epochGate.begin(epoch = 1L, blocked = false)!!
        check(retry == MailReloadGate.ReloadRequest(6L, 1L))
        check(epochGate.finish(retry, success = true, epoch = 1L, latestBusVersion = 6L) == ReloadOutcome.APPLIED)
        assertApplied(epochGate, 6L)
    }

    println("MailReloadGate: initial bump, blocked pending, epoch discard, coalescing, abandon, job mark, bounded failure, snapshot race guards, sorting bump, initial fallback recovery, stale/same-version guard OK")
}
