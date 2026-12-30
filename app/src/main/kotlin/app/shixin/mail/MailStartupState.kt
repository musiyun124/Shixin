package app.shixin.mail

/**
 * Activity-recreation retention only. The caller may publish here only after the reload gate
 * accepts a disk snapshot; speculative UI edits must never enter this baseline. No SavedState
 * serialization is involved, so a new process always starts with an unknown mailbox.
 *
 * Accessed on the main thread. Kept separate from the ViewModel so the actual retention and
 * entry/version policy can be exercised by ordinary JVM tests without an Android Application.
 */
internal class MailStartupState {
    var baseline: MailBaseline = MailBaseline(InboxSnapshot(emptyList()), -1L)
        private set

    fun presentation(busVersion: Long): MailStartupPresentation = MailStartupPresentation(
        baseline = baseline,
        ready = baseline.version >= 0L && baseline.version == busVersion
    )

    /** Called only for an already accepted disk result, never for a cancelled/failed load. */
    fun acceptDiskSnapshot(snapshot: InboxSnapshot, version: Long): Boolean {
        if (version < 0L || version < baseline.version) return false
        baseline = MailBaseline(snapshot, version)
        return true
    }
}

internal data class MailStartupPresentation(val baseline: MailBaseline, val ready: Boolean) {
    val busy: Boolean get() = !ready
}

/**
 * The retained disk version remains a useful incremental-read baseline even when not ready.
 * But a retry must still request work if readiness was never established for the current bus
 * version; seeding the gate with that version would silently swallow its first emission.
 */
internal fun initialMailReloadVersion(baselineVersion: Long, busVersion: Long, ready: Boolean): Long =
    if (ready) baselineVersion else minOf(baselineVersion, busVersion - 1L)
