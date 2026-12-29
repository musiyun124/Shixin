package app.shixin.mail

/**
 * Pure state machine for applying cache reloads driven by [MailDataBus.version].
 *
 * The bus version can advance while a reload is blocked (sync lock held, foreground
 * refresh running, optimistic operation in flight) or while an IO load is running.
 * The gate therefore tracks the applied version and the pending version separately:
 * a pending version is only cleared after a snapshot for exactly that version has
 * been accepted, after a job snapshot covering it has been marked applied, or after
 * bounded load failures. It never spins on its own.
 */
internal enum class ReloadOutcome {
    APPLIED,
    RETRY_NOW,
    RETRY_LATER,
    GIVE_UP
}

internal class MailReloadGate(initialAppliedVersion: Long) {
    data class ReloadRequest(val version: Long, val epoch: Long)

    companion object {
        const val MAX_FAILURES = 3
    }

    var appliedVersion: Long = initialAppliedVersion
        private set
    var pendingVersion: Long? = null
        private set

    private var inFlight: ReloadRequest? = null
    private var suppressedThrough: Long = Long.MIN_VALUE
    private var failures: Int = 0

    /** Record a bus version. Older/duplicate observations never lower the pending mark. */
    fun observe(version: Long) {
        if (version <= suppressedThrough) return
        if (version > appliedVersion) {
            val current = pendingVersion
            if (current == null || version > current) pendingVersion = version
        } else {
            val current = pendingVersion
            if (current != null && current <= appliedVersion) pendingVersion = null
        }
    }

    /**
     * A job snapshot captured the bus version [version] before reading the cache, and
     * that snapshot has now been applied to the UI. This avoids a duplicate reload
     * while still preserving any newer bump that arrived during the cache read.
     */
    fun markApplied(version: Long) {
        if (version > appliedVersion) appliedVersion = version
        if (appliedVersion > suppressedThrough) suppressedThrough = appliedVersion
        val current = pendingVersion
        if (current != null && current <= appliedVersion) pendingVersion = null
        failures = 0
    }

    /**
     * Try to apply a foreground snapshot whose cache load started right after
     * [capturedVersion] was read from [MailDataBus.version].
     *
     * The snapshot is rejected without advancing [appliedVersion] when:
     *  - [capturedVersion] is older than [appliedVersion];
     *  - an optimistic UI operation is still in flight or [epoch] differs from
     *    [capturedEpoch];
     *  - the bus has moved past [capturedVersion] (including bumps that arrived
     *    during or after the cache load);
     *  - an in-flight reload is already loading a version newer than
     *    [capturedVersion].
     *
     * Rejection still observes [latestBusVersion] so any newer change stays
     * pending for the collector. Acceptance marks [capturedVersion] applied,
     * clearing only pending work covered by that snapshot.
     */
    fun tryApplySnapshot(
        capturedVersion: Long,
        latestBusVersion: Long,
        capturedEpoch: Long,
        epoch: Long,
        optimisticBusy: Boolean
    ): Boolean {
        observe(latestBusVersion)
        if (capturedVersion < appliedVersion) return false
        if (optimisticBusy || capturedEpoch != epoch) return false
        if (latestBusVersion != capturedVersion) return false
        val request = inFlight
        if (request != null && request.version > capturedVersion) return false
        markApplied(capturedVersion)
        return true
    }

    /**
     * Start a reload request for the pending version, capturing the optimistic epoch.
     * While [blocked], returns null and keeps the pending version untouched.
     */
    fun begin(epoch: Long, blocked: Boolean): ReloadRequest? {
        if (blocked) return null
        if (inFlight != null) return null
        val version = pendingVersion ?: return null
        if (version <= appliedVersion) {
            pendingVersion = null
            return null
        }
        return ReloadRequest(version, epoch).also { inFlight = it }
    }

    /** The in-flight request was cancelled; discard it but keep the pending version. */
    fun abandon(request: ReloadRequest) {
        if (inFlight === request) inFlight = null
    }

    /**
     * Finish an IO load. [success] is false when the load returned no snapshot.
     * A snapshot is only applied when it still matches the pending version and the
     * optimistic epoch has not changed; otherwise the pending version is kept so the
     * caller can retry once the blocking operation finishes.
     *
     * When [blocked] is true an account setup transaction started after this IO
     * load was launched. The in-flight request is released, but the snapshot must
     * not be published (it may contain a half-created account) and no failure is
     * charged; the pending/latest version is kept for a fresh read after setup.
     */
    fun finish(
        request: ReloadRequest,
        success: Boolean,
        epoch: Long,
        latestBusVersion: Long,
        blocked: Boolean = false
    ): ReloadOutcome {
        if (inFlight !== request) return ReloadOutcome.GIVE_UP
        inFlight = null
        observe(latestBusVersion)
        val pending = pendingVersion

        // A job snapshot already advanced the applied version past this request.
        if (request.version <= appliedVersion && (pending == null || pending <= appliedVersion)) {
            if (pending != null && pending <= appliedVersion) pendingVersion = null
            return ReloadOutcome.GIVE_UP
        }

        if (blocked) return ReloadOutcome.RETRY_LATER

        val epochChanged = request.epoch != epoch
        val versionChanged = (pending != null && pending > request.version) ||
            latestBusVersion > request.version
        if (epochChanged || versionChanged) {
            return if (pending != null) ReloadOutcome.RETRY_NOW else ReloadOutcome.GIVE_UP
        }

        if (!success) {
            failures++
            if (failures >= MAX_FAILURES) {
                suppressedThrough = maxOf(suppressedThrough, request.version, latestBusVersion)
                if (pendingVersion != null && pendingVersion!! <= suppressedThrough) pendingVersion = null
                failures = 0
                return ReloadOutcome.GIVE_UP
            }
            return ReloadOutcome.RETRY_LATER
        }

        appliedVersion = maxOf(appliedVersion, request.version)
        if (pendingVersion != null && pendingVersion!! <= appliedVersion) pendingVersion = null
        failures = 0
        return ReloadOutcome.APPLIED
    }
}
