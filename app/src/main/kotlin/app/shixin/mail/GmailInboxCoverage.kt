package app.shixin.mail

import org.json.JSONArray
import org.json.JSONObject

/** Gmail history IDs are unsigned 64-bit decimal strings (never blank or free-form test labels). */
internal fun isGmailHistoryId(value: String): Boolean {
    if (value.isEmpty() || value.length > 20) return false
    for (ch in value) if (ch !in '0'..'9') return false
    if (value.length > 1 && value[0] == '0') return false
    return value.length < 20 || value <= "18446744073709551615"
}

internal fun requireGmailHistoryId(value: String?, label: String = "historyId"): String {
    require(value != null && isGmailHistoryId(value)) { "$label is not a Gmail unsigned 64-bit decimal history id" }
    return value
}

private fun invalidSchema(message: String): Nothing = throw IllegalArgumentException(message)

private fun JSONObject.strictBoolean(key: String): Boolean {
    require(has(key)) { "missing $key" }
    return get(key) as? Boolean ?: invalidSchema("$key must be boolean")
}

private fun JSONObject.strictString(key: String): String {
    require(has(key)) { "missing $key" }
    return get(key) as? String ?: invalidSchema("$key must be string")
}

private fun JSONObject.strictIntegral(key: String): Long {
    require(has(key)) { "missing $key" }
    return when (val value = get(key)) {
        is Int -> value.toLong()
        is Long -> value
        else -> invalidSchema("$key must be an integer")
    }
}

private fun JSONObject.strictLong(key: String): Long = strictIntegral(key)

private fun JSONObject.strictInt(key: String): Int {
    val value = strictIntegral(key)
    require(value >= Int.MIN_VALUE.toLong() && value <= Int.MAX_VALUE.toLong()) { "$key out of range" }
    return value.toInt()
}

private fun JSONObject.strictNullableNonBlankString(key: String): String? {
    require(has(key)) { "missing $key" }
    if (isNull(key)) return null
    val value = strictString(key)
    require(value.isNotBlank()) { "$key must not be blank" }
    return value
}

private fun JSONObject.strictNullableObject(key: String): JSONObject? {
    require(has(key)) { "missing $key" }
    if (isNull(key)) return null
    return get(key) as? JSONObject ?: invalidSchema("$key must be an object or null")
}

internal data class GmailCoverageBatch(
    val ids: List<String>,
    val offset: Int = 0,
    val next: String? = null,
    val historyId: String? = null
) {
    fun json(): JSONObject = JSONObject().put("ids", JSONArray(ids)).put("offset", offset)
        .put("next", next ?: JSONObject.NULL).put("historyId", historyId ?: JSONObject.NULL)

    companion object {
        fun read(value: JSONObject?): GmailCoverageBatch? {
            if (value == null) return null
            for (key in listOf("ids", "offset", "next", "historyId")) require(value.has(key)) { "missing $key" }
            val array = value.get("ids") as? JSONArray ?: invalidSchema("ids must be array")
            val ids = (0 until array.length()).map { index ->
                val id = array.get(index) as? String ?: invalidSchema("ids entries must be strings")
                require(id.isNotBlank()) { "ids entries must not be blank" }
                id
            }
            val offset = value.strictInt("offset")
            require(offset in 0..ids.size) { "offset out of range" }
            val next = value.strictNullableNonBlankString("next")
            val historyId = value.strictNullableNonBlankString("historyId")?.also {
                require(isGmailHistoryId(it)) { "invalid historyId" }
            }
            return GmailCoverageBatch(ids, offset, next, historyId)
        }
    }
}

/** Cache-owned receive cursor, deliberately unrelated to MailWatch's notification cursor.
 * repair covers only [afterSeconds, now] (or the full window when afterSeconds is null).
 * Mail older than the cached minimum (including backdated mail whose internalDate is
 * before that minimum) lies outside this repair window and is not fully reconciled here;
 * older browsing remains an explicit, independent operation.
 * The first page of a new account commits before history replay; cancelling before that
 * first commit leaves no checkpoint and simply restarts from the first page with a fresh H0.
 */
internal data class GmailInboxCoverage(
    val historyId: String,
    val repair: Boolean = false,
    val afterSeconds: Long? = null,
    val repairToken: String? = null,
    val historyToken: String? = null,
    val batch: GmailCoverageBatch? = null,
    val deltaPending: Boolean = true,
    val browseToken: String? = null,
    val browseMore: Boolean = true,
    val browseBatch: GmailCoverageBatch? = null
) {
    // Integration must continue bounded receives while true, irrespective of more/paged.
    val pending: Boolean get() = repair || deltaPending || historyToken != null || batch != null || browseBatch != null

    fun json(): JSONObject = JSONObject().put("version", 1).put("historyId", historyId)
        .put("repair", repair).put("afterSeconds", afterSeconds ?: JSONObject.NULL)
        .put("repairToken", repairToken ?: JSONObject.NULL).put("historyToken", historyToken ?: JSONObject.NULL)
        .put("batch", batch?.json() ?: JSONObject.NULL).put("deltaPending", deltaPending).put("pending", pending)
        .put("browseToken", browseToken ?: JSONObject.NULL).put("browseMore", browseMore)
        .put("browseBatch", browseBatch?.json() ?: JSONObject.NULL)

    companion object {
        fun read(value: JSONObject?): GmailInboxCoverage? = try {
            if (value == null) null else {
                for (key in listOf("version", "historyId", "repair", "afterSeconds", "repairToken", "historyToken",
                    "batch", "deltaPending", "pending", "browseToken", "browseMore", "browseBatch")) {
                    require(value.has(key)) { "missing $key" }
                }
                require(value.strictInt("version") == 1) { "unsupported version" }
                val history = requireGmailHistoryId(value.strictString("historyId"))
                val repair = value.strictBoolean("repair")
                val after = if (value.isNull("afterSeconds")) null else value.strictLong("afterSeconds").also { require(it >= 0L) }
                val repairToken = value.strictNullableNonBlankString("repairToken")
                val historyToken = value.strictNullableNonBlankString("historyToken")
                val batch = GmailCoverageBatch.read(value.strictNullableObject("batch"))
                val deltaPending = value.strictBoolean("deltaPending")
                val pending = value.strictBoolean("pending")
                val browseToken = value.strictNullableNonBlankString("browseToken")
                val browseMore = value.strictBoolean("browseMore")
                val browseBatch = GmailCoverageBatch.read(value.strictNullableObject("browseBatch"))
                val state = GmailInboxCoverage(history, repair, after, repairToken, historyToken, batch,
                    deltaPending, browseToken, browseMore, browseBatch)
                require(pending == state.pending) { "pending must match derived state" }
                require(!repair || deltaPending) { "repair requires pending delta replay" }
                require(!repair || historyToken == null) { "repair cannot carry a history page token" }
                require(repair || (after == null && repairToken == null)) { "repair window fields outside repair" }
                require(!(historyToken != null && !deltaPending)) { "history token requires delta pending" }
                require(batch == null || (if (repair) batch.historyId == null else batch.historyId != null)) {
                    "batch historyId does not match repair state"
                }
                require(!(batch != null && !repair && !deltaPending)) { "batch requires delta pending" }
                require(browseBatch == null || browseBatch.historyId == null) { "browse batch cannot carry historyId" }
                state
            }
        } catch (_: Exception) { null } // Unknown/corrupt schema is repaired, never treated as complete.
    }
}

internal data class GmailCoveragePage(
    val ids: List<String>, val next: String? = null, val historyId: String? = null,
    val hasChanges: Boolean = ids.isNotEmpty()
)
internal class GmailCoverageHistoryExpired : java.io.IOException("Gmail cache history expired")
internal class GmailCoveragePageExpired : java.io.IOException("Gmail cache page token expired")

private fun queryEncode(value: String): String {
    val hex = "0123456789ABCDEF"
    val out = StringBuilder()
    for (byte in value.toByteArray(Charsets.UTF_8)) {
        val code = byte.toInt() and 0xff
        val ch = code.toChar()
        if (ch in 'A'..'Z' || ch in 'a'..'z' || ch in '0'..'9' || ch == '-' || ch == '.' || ch == '_' || ch == '~') {
            val _ = out.append(ch)
        } else {
            val _ = out.append('%')
            val _ = out.append(hex[code ushr 4])
            val _ = out.append(hex[code and 0x0f])
        }
    }
    return out.toString()
}

internal fun gmailCoverageListPath(afterSeconds: Long?, token: String?, max: Int): String {
    require(max > 0)
    if (afterSeconds != null) require(afterSeconds >= 0L)
    val query = afterSeconds?.let { "&q=${queryEncode("after:$it")}" }.orEmpty()
    val tokenPart = token?.let { "&pageToken=${queryEncode(it)}" }.orEmpty()
    return "messages?labelIds=INBOX&maxResults=$max$query$tokenPart&fields=messages(id),nextPageToken"
}

internal fun JSONObject.strictOptionalArray(key: String): JSONArray? {
    if (!has(key)) return null
    return get(key) as? JSONArray ?: invalidSchema("$key must be array")
}

internal fun requireGmailMessageId(raw: Any?): String {
    require(raw is String && raw.length in 1..512 && raw != "." && raw != ".." &&
        raw.none { it.isWhitespace() || it.isISOControl() || it == '/' || it == '\\' }) { "Invalid Gmail message id" }
    return raw
}

internal fun JSONObject.strictMessageId(): String = requireGmailMessageId(opt("id"))

private fun parseCoverageNextToken(json: JSONObject): String? {
    if (!json.has("nextPageToken")) return null
    return when (val raw = json.get("nextPageToken")) {
        JSONObject.NULL -> null
        is String -> raw.also { require(it.isNotBlank()) }
        else -> invalidSchema("nextPageToken must be string")
    }
}

internal fun parseGmailCoverageListPage(json: JSONObject): GmailCoveragePage {
    val refs = json.strictOptionalArray("messages")
    val ids = ArrayList<String>()
    if (refs != null) {
        for (i in 0 until refs.length()) {
            val ref = refs.get(i) as? JSONObject ?: invalidSchema("messages entries must be objects")
            val _ = ids.add(ref.strictMessageId())
        }
    }
    return GmailCoveragePage(ids, parseCoverageNextToken(json))
}

internal fun gmailCoverageHistoryPath(start: String, token: String?, max: Int): String {
    require(max > 0)
    val _ = requireGmailHistoryId(start, "startHistoryId")
    val tokenPart = token?.let { "&pageToken=${queryEncode(it)}" }.orEmpty()
    return "history?startHistoryId=${queryEncode(start)}&historyTypes=messageAdded&historyTypes=labelAdded" +
        "&historyTypes=labelRemoved&historyTypes=messageDeleted&maxResults=$max$tokenPart"
}

// Do not use labelId=INBOX: after an archive/deletion the message no longer matches.
// Inspect all references, but spare metadata calls for unrelated edits outside the
// inbox. A known gid is always rechecked, even for a deletion or a flag-only change.
internal fun gmailCoverageHistoryIds(history: JSONObject, known: (String) -> Boolean = { true }): List<String> {
    val ids = linkedSetOf<String>()
    val entries = history.strictOptionalArray("history") ?: return emptyList()
    val keys = listOf("messagesAdded", "labelsAdded", "labelsRemoved", "messagesDeleted")
    for (i in 0 until entries.length()) {
        val entry = requireNotNull(entries.optJSONObject(i))
        if (entry.has("id")) { val _ = requireGmailHistoryId(entry.opt("id") as? String) }
        require(keys.any(entry::has)) { "Missing Gmail history change details" }
        for (key in keys) {
            val events = entry.strictOptionalArray(key) ?: continue
            for (j in 0 until events.length()) {
                val event = requireNotNull(events.optJSONObject(j))
                val message = requireNotNull(event.optJSONObject("message"))
                val id = message.strictMessageId()
                val labels = gmailLabelIds(message)
                val changes = gmailLabelIds(event)
                val candidate = when (key) {
                    "messagesAdded" -> labels == null || "INBOX" in labels
                    "labelsAdded" -> changes == null || "INBOX" in changes || labels?.contains("INBOX") == true
                    "labelsRemoved" -> labels?.contains("INBOX") == true ||
                        changes?.any { it == "TRASH" || it == "SPAM" } == true
                    else -> false
                }
                if (candidate || known(id)) { val _ = ids.add(id) }
            }
        }
    }
    return ids.toList()
}

internal fun parseGmailCoverageHistoryPage(json: JSONObject, known: (String) -> Boolean = { true }): GmailCoveragePage {
    val historyId = requireGmailHistoryId(json.opt("historyId") as? String)
    require(!json.has("error"))
    return GmailCoveragePage(gmailCoverageHistoryIds(json, known), parseCoverageNextToken(json), historyId,
        hasChanges = (json.optJSONArray("history")?.length() ?: 0) > 0)
}

// Do NOT classify arbitrary 400/401/429/network errors as expired cursors. Gmail's
// history endpoint also returns 404 for an expired startHistoryId, even mid-pagination.
internal fun gmailCoverageCursorFailure(status: Int, body: String, history: Boolean, hasToken: Boolean): Exception? {
    if (!history && hasToken && status == 400 && gmailInvalidPageToken(status, body)) return GmailCoveragePageExpired()
    return when (gmailHttpOutcome(status, body, history, !hasToken)) {
        GmailHttpOutcome.HISTORY_EXPIRED -> GmailCoverageHistoryExpired()
        GmailHttpOutcome.HISTORY_PAGE_FAILED -> GmailCoveragePageExpired()
        else -> null
    }
}

internal interface GmailCoverageRequests<T> {
    fun profileHistoryId(): String
    fun list(afterSeconds: Long?, token: String?, max: Int): GmailCoveragePage
    fun history(start: String, token: String?, max: Int): GmailCoveragePage
    // null means a confirmed 404 or explicitly no longer in INBOX, not request failure.
    fun metadata(id: String): T?
}

/** One transaction per invocation; no history/repair loop and <= limit metadata attempts.
 * Request/metadata/commit exceptions escape. The caller re-reads the last committed
 * snapshot on retry, so neither allocation nor an uncommitted ID can be skipped.
 * The profile history id is requested at sync entry; when a persisted history cursor
 * expires, fresh() reuses that same capture (still taken before the repair list request)
 * so requests during repair are replayed from H0 instead of being lost.
 * When a normal sync finds no incremental history page at all, it performs one bounded
 * first-page INBOX calibration so flags/labels are still refreshed for manual syncs;
 * repair progress always runs first and calibration never spends metadata during repair.
 */
internal fun <T> receiveGmailCoverage(
    current: GmailInboxCoverage?,
    hasCache: Boolean,
    oldestMillis: () -> Long?,
    older: Boolean,
    limit: Int,
    requests: GmailCoverageRequests<T>,
    cancelled: () -> Boolean = { false },
    commit: (GmailInboxCoverage, List<T>) -> Unit
) {
    require(limit > 0)
    val budget = minOf(limit, 100)
    fun active() { if (cancelled() || Thread.currentThread().isInterrupted) throw java.util.concurrent.CancellationException() }
    fun capture(): String { active(); return requireGmailHistoryId(requests.profileHistoryId(), "profile historyId") }
    fun window(): Long? = oldestMillis()?.takeIf { it > 0L }?.let { maxOf(0L, it / 1000L - 1L) }
    fun fresh(repair: Boolean): GmailInboxCoverage = GmailInboxCoverage(capture(), repair, if (repair) window() else null)
    var state = current ?: fresh(hasCache)
    val rows = ArrayList<T>()
    fun save() { active(); commit(state, rows) }
    fun checkedPage(page: GmailCoveragePage, token: String?): GmailCoveragePage {
        check(page.next == null || page.next != token) { "Gmail coverage page token did not advance" }
        return page
    }
    fun fetchList(after: Long?, token: String?): GmailCoveragePage {
        active()
        return checkedPage(requests.list(after, token, budget), token)
    }
    fun fetchHistory(start: String, token: String?): GmailCoveragePage {
        active()
        return checkedPage(requests.history(start, token, budget), token)
    }
    fun consume(batch: GmailCoverageBatch): GmailCoverageBatch {
        var offset = batch.offset
        var attempts = 0
        while (offset < batch.ids.size && attempts < budget) {
            active()
            val _ = requests.metadata(batch.ids[offset])?.let(rows::add)
            active()
            offset += 1
            attempts += 1
        }
        return batch.copy(offset = offset)
    }
    // New/legacy state always rebuilds the independent history-browser first page.
    // Existing cached gids are NOT a receive boundary and never stop repair.
    if (current == null || older || state.browseBatch != null) {
        if (current != null && !state.browseMore && state.browseBatch == null) { save(); return }
        val batch = state.browseBatch ?: try {
            val page = fetchList(null, if (current == null) null else state.browseToken)
            GmailCoverageBatch(page.ids.distinct(), next = page.next)
        } catch (_: GmailCoveragePageExpired) {
            state = state.copy(browseToken = null, browseMore = true, browseBatch = null)
            save(); return
        }
        val done = consume(batch)
        state = if (done.offset == done.ids.size) state.copy(browseToken = done.next, browseMore = done.next != null, browseBatch = null)
            else state.copy(browseBatch = done, browseMore = true)
        save(); return
    }
    var batch = state.batch
    var calibrate = false
    if (batch == null) {
        val page = try {
            if (state.repair) fetchList(state.afterSeconds, state.repairToken)
            else {
                val _ = requireGmailHistoryId(state.historyId)
                fetchHistory(state.historyId, state.historyToken)
            }
        } catch (_: GmailCoverageHistoryExpired) {
            // Capture H0 BEFORE rebuilding the fixed window. New mail with a backdated
            // internalDate is then recovered from history after repair, not date ordering.
            val repaired = fresh(true)
            check(compareGmailHistoryIds(repaired.historyId, state.historyId) >= 0)
            state = repaired.copy(browseToken = state.browseToken, browseMore = state.browseMore, browseBatch = state.browseBatch)
            save(); return
        } catch (_: GmailCoveragePageExpired) {
            // Retry the same fixed repair window / history start from page one. Never
            // advance to profile history or clear cache on token invalidation.
            state = state.copy(repairToken = null, historyToken = null, deltaPending = true)
            save(); return
        }
        calibrate = !page.hasChanges
        val pageHistory = if (state.repair) null else requireGmailHistoryId(page.historyId)
        batch = GmailCoverageBatch(page.ids.distinct(), next = page.next, historyId = pageHistory)
    }
    if (!state.repair) check(compareGmailHistoryIds(requireGmailHistoryId(batch.historyId), state.historyId) >= 0) {
        "Gmail coverage history went backwards"
    }
    val done = consume(batch)
    if (done.offset < done.ids.size) {
        state = state.copy(batch = done, deltaPending = true)
        save(); return
    }
    if (state.repair) {
        val more = done.next != null
        state = state.copy(repair = more, afterSeconds = if (more) state.afterSeconds else null,
            repairToken = done.next, batch = null, deltaPending = true)
        save(); return
    }
    val completed = done.next == null
    state = state.copy(
        historyId = if (completed) requireGmailHistoryId(done.historyId) else state.historyId,
        historyToken = done.next, batch = null, deltaPending = done.next != null
    )
    if (completed && calibrate && done.ids.isEmpty()) {
        // Truly no incremental history page: one first-page INBOX calibration refreshes
        // current flags and catches restored/labelled mail without an old gid stop boundary.
        val page = fetchList(null, null)
        val _ = consume(GmailCoverageBatch(page.ids.distinct()))
    }
    save()
}

internal class GmailCommitConflict : java.io.IOException("Gmail cache changed concurrently")

internal class GmailCommitSnapshot internal constructor(
    val identity: AccountIdentity,
    val seq: Any?,
    val ids: Any?,
    val coverage: Any?
)

private fun rawMetaField(meta: JSONObject, key: String): Any? {
    if (!meta.has(key) || meta.isNull(key)) return null
    return when (val value = meta.opt(key)) {
        is JSONObject -> JSONObject(value.toString())
        is JSONArray -> JSONArray(value.toString())
        else -> value
    }
}

internal fun captureGmailCommitSnapshot(meta: JSONObject, identity: AccountIdentity): GmailCommitSnapshot =
    GmailCommitSnapshot(identity, rawMetaField(meta, "seq"), rawMetaField(meta, "ids"), rawMetaField(meta, "gmailCoverage"))

private fun sameJsonValue(left: Any?, right: Any?): Boolean {
    val l = if (left == JSONObject.NULL) null else left
    val r = if (right == JSONObject.NULL) null else right
    if (l == null || r == null) return l == null && r == null
    if (l is JSONObject && r is JSONObject) {
        if (l.length() != r.length()) return false
        val keys = l.keys()
        while (keys.hasNext()) {
            val key = keys.next()
            if (!r.has(key) || !sameJsonValue(l.opt(key), r.opt(key))) return false
        }
        return true
    }
    if (l is JSONArray && r is JSONArray) {
        if (l.length() != r.length()) return false
        for (i in 0 until l.length()) if (!sameJsonValue(l.get(i), r.get(i))) return false
        return true
    }
    if (l is Number && r is Number) return l.toString() == r.toString()
    return l == r
}

private fun matchesGmailCommitFields(current: JSONObject, snapshot: GmailCommitSnapshot): Boolean =
    sameJsonValue(rawMetaField(current, "seq"), snapshot.seq) &&
        sameJsonValue(rawMetaField(current, "ids"), snapshot.ids) &&
        sameJsonValue(rawMetaField(current, "gmailCoverage"), snapshot.coverage)

/**
 * Guard called from inside Cache.commit while the cache lock is held (no network here).
 * Current metadata must match the captured base snapshot; the exact target snapshot is
 * also accepted because Cache.commit writes the merged checkpoint before its final
 * in-transaction guard call. Unrelated settings or single-row body updates leave these
 * sync fields untouched and may coexist with the commit.
 */
internal fun requireGmailCommitCurrent(
    current: JSONObject,
    base: GmailCommitSnapshot,
    target: GmailCommitSnapshot,
    expected: AccountIdentity? = null
) {
    val ident = accountIdentity(current) ?: throw AccountChanged()
    if (ident != base.identity || (expected != null && ident != expected)) throw AccountChanged()
    if (current.has("key")) throw AccountChanged()
    if (matchesGmailCommitFields(current, base) || matchesGmailCommitFields(current, target)) return
    throw GmailCommitConflict()
}
