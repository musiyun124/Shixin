package app.shixin.mail

import org.json.JSONObject

internal const val IMAP_COVERAGE_KEY = "imapCoverage"
private const val IMAP_UID_MAX = 0xffffffffL

/** A descending scan with a frozen destination. `before` is exclusive, not a cached-row anchor. */
internal data class ImapCoverageBridge(val upper: Long, val stop: Long, val before: Long)

/**
 * Version 1 checkpoint, stored in the same transaction as each envelope page.
 * high is the last *continuous* incremental boundary, top/headBefore describe the latest
 * committed head, and historyBefore is independent of both the head and a pending bridge.
 * A newer head never moves an existing bridge's upper, stop or cursor.
 */
internal data class ImapInboxCoverage(
    val uidValidity: Long,
    val high: Long,
    val top: Long,
    val headBefore: Long,
    val historyBefore: Long,
    val historyMore: Boolean,
    val bridge: ImapCoverageBridge? = null,
    val source: String
) {
    val pending: Boolean get() = bridge != null || top > high
    val more: Boolean get() = pending || historyMore

    fun toJson(): JSONObject = JSONObject()
        .put("version", 1).put("uidValidity", uidValidity).put("source", source)
        .put("high", high).put("top", top).put("headBefore", headBefore)
        .put("historyBefore", historyBefore).put("historyMore", historyMore)
        .put("pending", pending)
        .put("bridge", bridge?.let {
            JSONObject().put("upper", it.upper).put("stop", it.stop).put("before", it.before)
        } ?: JSONObject.NULL)

    companion object {
        /** Missing, foreign-version or malformed JSON is a legacy repair, never proof of coverage. */
        fun fromJson(json: JSONObject?, validity: Long, source: String? = null): ImapInboxCoverage? = try {
            require(json != null && json.strictLong("version") == 1L)
            val storedSource = json.get("source") as? String ?: error("source")
            require(storedSource.isNotBlank() && (source == null || source == storedSource))
            val storedValidity = json.strictLong("uidValidity")
            require(storedValidity == validity && validity in 1L..IMAP_UID_MAX)
            val high = json.strictLong("high")
            val top = json.strictLong("top")
            val head = json.strictLong("headBefore")
            val history = json.strictLong("historyBefore")
            require(high in 0L..IMAP_UID_MAX && top in high..IMAP_UID_MAX)
            require(if (top == 0L) head == 0L && history == 0L else head in 1L..top && history in 1L..head)
            val historyMore = json.get("historyMore") as? Boolean ?: error("historyMore")
            require(history != 0L || !historyMore)
            require(json.has("bridge"))
            val bridge = if (json.isNull("bridge")) null else json.getJSONObject("bridge").let {
                ImapCoverageBridge(it.strictLong("upper"), it.strictLong("stop"), it.strictLong("before"))
            }
            if (bridge != null) {
                require(bridge.upper in (high + 1)..top && bridge.stop == high)
                require(bridge.before in (bridge.stop + 1)..bridge.upper)
            }
            val state = ImapInboxCoverage(validity, high, top, head, history, historyMore, bridge, storedSource)
            require(json.get("pending") == state.pending)
            state
        } catch (_: Exception) {
            null
        }
    }
}

private fun JSONObject.strictLong(key: String): Long = when (val value = get(key)) {
    is Int -> value.toLong()
    is Long -> value
    else -> error("invalid checkpoint integer")
}

/** Source binding contains only a digest, never settings, an address or credentials in the checkpoint. */
internal fun imapCoverageSource(meta: JSONObject): String? {
    val identity = accountIdentity(meta)?.takeUnless { it.oauth } ?: return null
    val settings = AccountSettings.from(meta, identity.user, false)
    return fingerprint("imap-inbox-coverage-v1", identity.user, identity.gen,
        settings.imapHost.lowercase(), settings.imapPort.toString(), settings.imapSecurity.id, settings.imapPrefix)
}

/** Safe integration predicate: invalid/missing/source-mismatched checkpoints must not suppress repair. */
internal fun imapCoveragePending(meta: JSONObject): Boolean {
    val source = imapCoverageSource(meta) ?: return true
    return ImapInboxCoverage.fromJson(meta.optJSONObject(IMAP_COVERAGE_KEY), meta.optLong("v"), source)?.pending ?: true
}

internal data class ImapCoveragePage<T>(val rows: List<T>, val more: Boolean)

/**
 * The production orchestration path, with only transport and atomic commit injected for JVM tests.
 * refresh: one head plus at most one bridge page; older: at most one page, bridge before history.
 * First setup / UIDVALIDITY reset: only a head. Legacy migration uses the old minimum as a fixed
 * repair stop (even if old `more` was false), not an arbitrary already-cached row encountered later.
 * check is called around I/O and before commit; a failed commit cannot advance the caller's state.
 */
internal fun <T> runImapInboxCoverage(
    coverage: ImapInboxCoverage?,
    validity: Long,
    source: String,
    legacyOldest: Long?,
    legacyMore: Boolean,
    reset: Boolean,
    older: Boolean,
    limit: Int,
    uid: (T) -> Long,
    page: (beforeUid: Long?, limit: Int) -> ImapCoveragePage<T>,
    check: () -> Unit,
    commit: (state: ImapInboxCoverage, rows: List<T>, reset: Boolean, head: Boolean) -> Unit
): ImapInboxCoverage {
    require(validity in 1L..IMAP_UID_MAX && limit in 1..100)
    require(source.isNotBlank() && (coverage == null || (coverage.uidValidity == validity && coverage.source == source)))
    require(legacyOldest == null || legacyOldest in 1L..IMAP_UID_MAX)
    fun read(before: Long?): ImapCoveragePage<T> {
        check()
        val result = page(before, limit)
        check()
        require(result.rows.size <= limit && (result.rows.isNotEmpty() || !result.more))
        var previous = 0L
        for (row in result.rows) {
            val id = uid(row)
            require(id in 1L..IMAP_UID_MAX && id > previous && (before == null || id < before))
            previous = id
        }
        return result
    }
    fun save(state: ImapInboxCoverage, rows: List<T>, clear: Boolean, head: Boolean) {
        check()
        commit(state, rows, clear, head)
    }
    var state = coverage.takeUnless { reset }
    if (!older || state == null) {
        val head = read(null)
        val low = head.rows.firstOrNull()?.let(uid) ?: 0L
        val top = head.rows.lastOrNull()?.let(uid) ?: 0L
        val first = state == null && (reset || legacyOldest == null)
        state = if (state == null) {
            if (first) ImapInboxCoverage(validity, top, top, low, low, head.more, source = source)
            else {
                val stop = requireNotNull(legacyOldest)
                ImapInboxCoverage(validity, stop, maxOf(stop, top), low.takeIf { it > 0 } ?: stop,
                    stop, legacyMore, source = source).observeHead(low, top, head.more)
            }
        } else state.observeHead(low, top, head.more)
        state = state.beginBridge(head.more)
        save(state, head.rows, reset, true)
        // Do not turn first login into a full mailbox scan, including when older=true.
        if (first || older) return state
    }
    val current = requireNotNull(state)
    val prepared = current.beginBridge()
    val bridge = prepared.bridge
    if (bridge != null) {
        val next = read(bridge.before)
        val low = next.rows.firstOrNull()?.let(uid)
        val done = low == null || low <= bridge.stop || !next.more
        var advanced = if (done) prepared.copy(high = bridge.upper, bridge = null)
            else prepared.copy(bridge = bridge.copy(before = requireNotNull(low)))
        if (low != null && (advanced.historyBefore == 0L || low <= advanced.historyBefore)) {
            advanced = advanced.copy(historyBefore = low, historyMore = next.more)
        } else if (low == null) advanced = advanced.copy(historyMore = false)
        save(advanced, next.rows, false, false)
        return advanced
    }
    if (older && prepared.historyMore) {
        val next = read(prepared.historyBefore.takeIf { it > 0 })
        val low = next.rows.firstOrNull()?.let(uid)
        val advanced = prepared.copy(historyBefore = low ?: prepared.historyBefore, historyMore = next.more)
        save(advanced, next.rows, false, false)
        return advanced
    }
    if (prepared != current) save(prepared, emptyList(), false, false)
    return prepared
}

private fun ImapInboxCoverage.observeHead(low: Long, newest: Long, more: Boolean): ImapInboxCoverage {
    if (newest == 0L) return this // An empty same-validity inbox must not wipe local rows or progress.
    var next = if (newest >= top) copy(top = newest, headBefore = low) else this
    if (historyBefore == 0L || low <= historyBefore) next = next.copy(historyBefore = low, historyMore = more)
    return next
}

private fun ImapInboxCoverage.beginBridge(headMore: Boolean = true): ImapInboxCoverage {
    if (bridge != null || top <= high) return this
    // This committed head already overlaps the continuous boundary. No extra network page needed.
    // From an empty checkpoint, a head that starts at the mailbox beginning also completes directly.
    if (headBefore <= high || (high == 0L && !headMore)) return copy(high = top)
    return copy(bridge = ImapCoverageBridge(top, high, headBefore))
}

/** Message-number upper bound for a deleted/moved exclusive UID cursor; O(log mailbox size). */
internal fun imapBeforeUid(anchor: Long, count: Int, uidAt: (messageNumber: Int) -> Long): Int {
    require(anchor in 1L..IMAP_UID_MAX && count >= 0)
    var low = 0
    var high = count
    while (low < high) {
        val mid = low + ((high.toLong() - low + 1) / 2).toInt()
        val id = uidAt(mid)
        require(id in 1L..IMAP_UID_MAX)
        if (id < anchor) low = mid else high = mid - 1
    }
    return low
}
