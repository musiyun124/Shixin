package app.shixin.mail

import org.json.JSONObject

internal const val IMAP_RECONCILE_BATCH = 79 // plus one live UID as a positive control
internal const val IMAP_RECONCILE_END = 0x100000000L
internal const val IMAP_RECONCILE_GAP = 60_000L
internal const val IMAP_RECONCILE_REST = 30 * 60_000L

private fun JSONObject.integer(key: String): Long = when (val n = get(key)) {
    is Int -> n.toLong()
    is Long -> n
    else -> error("Invalid integer")
}

internal data class ImapReconcile(val validity: Long, val source: String, val before: Long, val at: Long) {
    fun json(): JSONObject = JSONObject().put("version", 1).put("validity", validity)
        .put("source", source).put("before", before).put("at", at)

    companion object {
        fun read(meta: JSONObject, validity: Long, source: String): ImapReconcile? = try {
            val json = meta.getJSONObject(IMAP_RECONCILE_KEY)
            require(json.integer("version") == 1L && json.integer("validity") == validity)
            require(validity in 1L until IMAP_RECONCILE_END && source.isNotBlank() && json.get("source") == source)
            val before = json.integer("before")
            val at = json.integer("at")
            require(before in 2L..IMAP_RECONCILE_END && at > 0)
            ImapReconcile(validity, source, before, at)
        } catch (_: Exception) {
            null
        }
    }
}

// Local page selection and commit are separate lock scopes. Only the wire adapter may
// turn two complete UID observations into a missing key. No inference from page gaps.
internal fun runImapReconcile(
    meta: JSONObject, validity: Long, source: String, now: Long,
    page: (Long, Int) -> List<Letter>, observe: (List<Long>) -> Map<Long, ImapFlags>,
    active: () -> Unit, begin: () -> Boolean = { true },
    commit: (ImapReconcile, List<Letter>, List<Letter>, Map<Long, Letter>) -> Unit
) {
    active()
    if (now <= 0 || validity !in 1L until IMAP_RECONCILE_END || meta.integer("v") != validity ||
        imapCoverageSource(meta) != source || imapCoveragePending(meta)) return
    val prev = ImapReconcile.read(meta, validity, source)
    val cursor = prev?.before ?: IMAP_RECONCILE_END
    val delay = if (cursor == IMAP_RECONCILE_END) IMAP_RECONCILE_REST else IMAP_RECONCILE_GAP
    if (prev != null && now - prev.at in 0L until delay) return
    if (!begin()) return
    val window = page(cursor, IMAP_RECONCILE_BATCH + 1)
    if (window.isEmpty() && cursor == IMAP_RECONCILE_END) return
    check(window.size <= IMAP_RECONCILE_BATCH + 1)
    val rows = window.take(IMAP_RECONCILE_BATCH)
    val ids = rows.map { it.uid }
    check(ids.all { it in 1L until cursor } && ids.zipWithNext().all { (a, b) -> a > b })
    active()
    val seen = if (ids.isEmpty()) emptyMap() else observe(ids)
    active()
    check(seen.keys.all { it in ids })
    val changed = rows.mapNotNull { row ->
        val flags = seen[row.uid] ?: return@mapNotNull null
        if (row.unread == flags.unread && row.star == flags.star) null
        else row.copy(unread = flags.unread, star = flags.star, body = null, html = null)
    }
    val before = if (window.size > rows.size) ids.last() else IMAP_RECONCILE_END
    commit(ImapReconcile(validity, source, before, now), changed,
        rows.filterNot { it.uid in seen }, rows.associateBy { it.uid })
}

/** Compare the caller's actual snapshots, not just message-id or the numeric key. */
internal fun requireSyncRemovals(
    slot: Int, current: JSONObject, synced: JSONObject, rows: List<Letter>,
    removals: List<Letter>, latest: Map<Long, Letter>
) {
    val identity = checkNotNull(accountIdentity(current))
    val ids = removals.map { it.uid }.toSet()
    check(ids.size == removals.size && rows.none { it.uid in ids })
    for (mail in removals) {
        check(mail.slot == slot && mail.uid in 1L until IMAP_RECONCILE_END && latest[mail.uid] == mail)
    }
    if (identity.oauth) {
        val old = current.getJSONObject("ids")
        val next = synced.getJSONObject("ids")
        val counter = synced.integer("seq")
        check(!current.has("key") && counter in 1L until IMAP_RECONCILE_END)
        if (current.has("seq")) check(current.integer("seq") in 0L..counter)
        for (uid in ids) {
            val key = uid.toString()
            val gid = old.get(key)
            check(uid <= counter && gid is String && gid.isNotBlank() && next.get(key) == gid)
        }
    } else {
        val validity = current.integer("v")
        val source = checkNotNull(imapCoverageSource(current))
        check(!imapCoveragePending(current) && synced.integer("v") == validity)
        check(ImapReconcile.read(synced, validity, source) != null)
    }
}
