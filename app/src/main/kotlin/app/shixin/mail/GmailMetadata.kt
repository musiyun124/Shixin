package app.shixin.mail

import org.json.JSONObject

/** Private working copy for a single commit. Disappearing rows keep their uid. */
internal class GmailUidMap(meta: JSONObject) {
    val ids = JSONObject()
    private val reverse = mutableMapOf<String, Long>()
    var seq: Long = when (val n = meta.opt("seq")) {
        null -> 0L
        is Int -> n.toLong()
        is Long -> n
        else -> throw IllegalArgumentException("Invalid Gmail sequence")
    }
        private set

    init {
        require(seq in 0L..0xffffffffL)
        val source = meta.optJSONObject("ids")
        require(source != null || (!meta.has("ids") && seq == 0L))
        if (source != null) for (key in source.keys()) {
            val uid = requireNotNull(key.toLongOrNull())
            require(uid in 1L..0xffffffffL && uid.toString() == key)
            val id = requireGmailMessageId(source.get(key))
            require(reverse.put(id, uid) == null) { "Duplicate Gmail id" }
            val _ = ids.put(key, id)
            seq = maxOf(seq, uid)
        }
    }

    fun uid(id: String): Long? = reverse[id]

    fun allocate(id: String, occupied: (Long) -> Boolean): Long {
        val _ = requireGmailMessageId(id)
        reverse[id]?.let { return it }
        val next = seq + 1L
        check(next <= 0xffffffffL && !ids.has(next.toString()) && !occupied(next)) { "Gmail uid conflict" }
        val _ = ids.put(next.toString(), id)
        reverse[id] = next
        seq = next
        return next
    }
}

/** Null means omitted, never explicit JSON null or a malformed array. */
internal fun gmailLabelIds(message: JSONObject): Set<String>? {
    val labels = message.strictOptionalArray("labelIds") ?: return null
    return buildSet {
        for (i in 0 until labels.length()) {
            val label = labels.get(i)
            require(label is String && label.isNotEmpty() && label.none { it.isWhitespace() || it.isISOControl() })
            val _ = add(label)
        }
    }
}

internal fun gmailMessageLabels(message: JSONObject, expected: String): Set<String>? {
    require(!message.has("error") && message.strictMessageId() == expected)
    return gmailLabelIds(message)
}

// A full minimal resource may omit an empty repeated field (last label archived).
// A partial metadata projection alone is never sufficient evidence of this.
internal fun gmailMinimalLabels(message: JSONObject, expected: String): Set<String> {
    gmailMessageLabels(message, expected)?.let { return it }
    val _ = requireGmailMessageId(message.opt("threadId"))
    return emptySet()
}

/** Null only for a confirmed messages.get 404 or a verified non-INBOX message. */
internal fun gmailInboxMetadata(id: String, fetch: (minimal: Boolean) -> JSONObject): Pair<JSONObject, Set<String>>? {
    val _ = requireGmailMessageId(id)
    return try {
        val msg = fetch(false)
        val flags = gmailMessageLabels(msg, id) ?: gmailMinimalLabels(fetch(true), id)
        if ("INBOX" !in flags || "TRASH" in flags || "SPAM" in flags) return null
        val date = msg.opt("internalDate")
        require(date is String && date.toLongOrNull() != null) { "Invalid Gmail internalDate" }
        if (msg.has("payload")) {
            val headers = requireNotNull(msg.optJSONObject("payload")).strictOptionalArray("headers")
            if (headers != null) for (i in 0 until headers.length()) {
                val header = requireNotNull(headers.optJSONObject(i))
                require(header.opt("name") is String && header.opt("value") is String)
            }
        }
        msg to flags
    } catch (_: GmailNotFound) {
        null
    }
}
