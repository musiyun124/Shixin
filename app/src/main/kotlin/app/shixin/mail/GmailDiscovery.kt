package app.shixin.mail

import org.json.JSONObject

// Canonical decimal strings; never parse a history cursor as a signed Long or Double.
internal fun compareGmailHistoryIds(left: String, right: String): Int {
    val a = requireGmailHistoryId(left)
    val b = requireGmailHistoryId(right)
    return if (a.length == b.length) a.compareTo(b) else a.length.compareTo(b.length)
}

/** messageAdded-only discovery. A page token belongs to a fixed startHistoryId.
 * A restart discards that token, not completed entries or the request budget. */
internal fun discoverGmailHistory(
    previous: String?, current: String, request: (start: String, token: String?) -> JSONObject
): GmailDiscovery {
    val _ = requireGmailHistoryId(current, "profile historyId")
    if (previous.isNullOrBlank()) return GmailDiscovery(emptyList(), current, baseline = true)
    val change = compareGmailHistoryIds(current, previous)
    if (change <= 0) return GmailDiscovery(emptyList(), previous)

    val ids = linkedSetOf<String>()
    var last: String = previous
    var start: String = previous
    var token: String? = null
    val seen = mutableSetOf<String>()
    fun partial() = GmailDiscovery(ids.toList(), last)
    fun restart() {
        start = last
        token = null
        seen.clear()
    }
    repeat(10) {
        if (Thread.currentThread().isInterrupted) throw java.util.concurrent.CancellationException()
        val page = try {
            request(start, token)
        } catch (_: GmailCoverageHistoryExpired) {
            return if (last == previous) GmailDiscovery(emptyList(), current, expired = true) else partial()
        } catch (e: GmailCoveragePageExpired) {
            if (token == null) throw e
            restart()
            return@repeat
        }
        require(!page.has("error"))
        val high = requireGmailHistoryId(page.opt("historyId") as? String)
        val entries = page.strictOptionalArray("history")
        if (entries != null) for (i in 0 until entries.length()) {
            val entry = requireNotNull(entries.optJSONObject(i))
            val id = requireGmailHistoryId(entry.opt("id") as? String)
            require(compareGmailHistoryIds(id, last) > 0 && compareGmailHistoryIds(id, high) <= 0) {
                "Out-of-order Gmail history entry"
            }
            // This request asks only for messageAdded. Do not silently swallow
            // an entry with missing, empty or malformed addition details.
            val added = requireNotNull(entry.strictOptionalArray("messagesAdded"))
            require(added.length() > 0)
            for (j in 0 until added.length()) {
                val message = requireNotNull(added.optJSONObject(j)?.optJSONObject("message"))
                val _ = ids.add(message.strictMessageId())
            }
            last = id
        }
        require(compareGmailHistoryIds(high, last) >= 0)
        if (!page.has("nextPageToken")) {
            // A completed, filtered query can contain only unrelated label changes.
            check(compareGmailHistoryIds(high, previous) > 0) { "Gmail history did not advance" }
            return GmailDiscovery(ids.toList(), high)
        }
        val next = page.opt("nextPageToken")
        require(next is String && next.isNotBlank())
        if (!seen.add(next)) restart() else token = next
    }
    return partial()
}
