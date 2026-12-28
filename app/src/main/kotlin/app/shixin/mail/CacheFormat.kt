package app.shixin.mail

import org.json.JSONObject

// Pure helpers shared by the encrypted mail cache and the offline checks.
// The cache stores a small encrypted index row per mail and, when downloaded,
// a separate encrypted body row. Both are bound to the envelope source fields
// so a reused UID can never show an old body.

internal data class StoredBody(val plain: String?, val html: String?, val key: String)

internal fun mailSourceKey(slot: Int, uid: Long, from: String, title: String, time: Long, messageId: String): String =
    fingerprint(slot.toString(), uid.toString(), from, title, time.toString(), messageId)

internal fun Letter.sourceKey(): String = mailSourceKey(slot, uid, from, title, time, messageId)

internal fun mailPreview(body: String?, html: String?, title: String): String =
    if (body == null && html == null) "" else inboxSnippet(body.orEmpty(), title, html)

internal fun encodeIndexJson(mail: Letter, preview: String?): JSONObject {
    val o = JSONObject()
        .put("f", mail.from)
        .put("t", mail.title)
        .put("d", mail.time)
        .put("u", mail.unread)
        .put("s", mail.star)
        .put("reply", mail.replyTo)
        .put("mid", mail.messageId)
    mail.rawSize?.takeIf { it > 0L }?.let { o.put("rs", it).put("rsa", mail.rawSizeApprox) }
    preview?.takeIf { it.isNotEmpty() }?.let { o.put("p", it) }
    return o
}

internal fun decodeIndexLetter(uid: Long, slot: Int, o: JSONObject): Letter =
    Letter(
        uid, o.getString("f"), o.getString("t"), o.getLong("d"), o.getBoolean("u"), o.getBoolean("s"),
        body = null, slot = slot, html = null, replyTo = o.optString("reply"), messageId = o.optString("mid"),
        rawSize = o.optLong("rs", -1L).takeIf { it > 0L }, rawSizeApprox = o.optBoolean("rsa", false),
        preview = o.optString("p").takeIf { it.isNotEmpty() }
    )

internal fun encodeBodyJson(mail: Letter): JSONObject {
    val o = JSONObject().put("k", mail.sourceKey())
    mail.body?.let { o.put("b", it) }
    mail.html?.let { o.put("html", it) }
    return o
}

internal fun decodeBodyJson(o: JSONObject): StoredBody =
    StoredBody(
        if (o.has("b")) o.getString("b") else null,
        if (o.has("html")) o.getString("html") else null,
        o.optString("k")
    )

internal data class LegacySplit(val index: JSONObject, val body: JSONObject?)

// Converts one row of the old combined envelope+body JSON into the split format.
internal fun splitLegacyEntry(uid: Long, slot: Int, o: JSONObject): LegacySplit {
    val from = o.getString("f")
    val title = o.getString("t")
    val time = o.getLong("d")
    val unread = o.getBoolean("u")
    val star = o.getBoolean("s")
    val reply = o.optString("reply")
    val mid = o.optString("mid")
    val rawSize = o.optLong("rs", -1L).takeIf { it > 0L }
    val rawApprox = o.optBoolean("rsa", false)
    val hasPlain = o.has("b")
    val hasHtml = o.has("html")
    val plain = if (hasPlain) o.getString("b") else null
    val html = if (hasHtml) o.getString("html") else null
    val mail = Letter(
        uid, from, title, time, unread, star, body = plain, slot = slot, html = html,
        replyTo = reply, messageId = mid, rawSize = rawSize, rawSizeApprox = rawApprox
    )
    val preview = if (hasPlain || hasHtml) mailPreview(plain, html, title) else null
    val index = encodeIndexJson(mail, preview)
    val body = if (hasPlain || hasHtml) encodeBodyJson(mail) else null
    return LegacySplit(index, body)
}

// Rebuilds the old combined row so a downgrade or rollback keeps every mail.
internal fun mergeLegacyEntry(index: JSONObject, body: StoredBody?): JSONObject {
    val o = JSONObject()
        .put("f", index.getString("f"))
        .put("t", index.getString("t"))
        .put("d", index.getLong("d"))
        .put("u", index.getBoolean("u"))
        .put("s", index.getBoolean("s"))
        .put("reply", index.optString("reply"))
        .put("mid", index.optString("mid"))
    index.optLong("rs", -1L).takeIf { it > 0L }?.let { o.put("rs", it).put("rsa", index.optBoolean("rsa", false)) }
    body?.plain?.let { o.put("b", it) }
    body?.html?.let { o.put("html", it) }
    return o
}

// Fallback decoder for legacy rows that could not be migrated yet.
internal fun decodeLegacyLetter(uid: Long, slot: Int, o: JSONObject): Letter {
    val hasPlain = o.has("b")
    val hasHtml = o.has("html")
    val plain = if (hasPlain) o.getString("b") else null
    val html = if (hasHtml) o.getString("html") else null
    val title = o.getString("t")
    val preview = if (hasPlain || hasHtml) mailPreview(plain, html, title) else null
    return Letter(
        uid, o.getString("f"), title, o.getLong("d"), o.getBoolean("u"), o.getBoolean("s"),
        body = plain, slot = slot, html = html, replyTo = o.optString("reply"), messageId = o.optString("mid"),
        rawSize = o.optLong("rs", -1L).takeIf { it > 0L }, rawSizeApprox = o.optBoolean("rsa", false),
        preview = preview?.takeIf { it.isNotEmpty() }
    )
}
