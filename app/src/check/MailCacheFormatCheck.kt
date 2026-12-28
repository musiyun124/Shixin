package app.shixin.mail

import org.json.JSONObject

fun main() {
    val legacy = JSONObject()
        .put("f", "Alice <alice@example.org>").put("t", "项目 进度").put("d", 123456L)
        .put("u", true).put("s", false).put("b", "第一行\nneedle 正文").put("html", "<p>第一行 needle 正文</p>")
        .put("reply", "reply@example.org").put("mid", "<id@example>").put("rs", 4096L).put("rsa", false)
    val split = splitLegacyEntry(7L, 2, legacy)
    check(split.body != null)
    check(!split.index.has("b") && !split.index.has("html"))
    val index = decodeIndexLetter(7L, 2, split.index)
    check(index.body == null && index.html == null && index.preview?.contains("needle") == true)
    check(index.from == "Alice <alice@example.org>" && index.title == "项目 进度" && index.time == 123456L)
    check(index.unread && !index.star && index.replyTo == "reply@example.org" && index.messageId == "<id@example>")
    check(index.rawSize == 4096L && !index.rawSizeApprox)
    val body = decodeBodyJson(split.body!!)
    check(body.plain == "第一行\nneedle 正文" && body.html == "<p>第一行 needle 正文</p>")
    check(body.key == index.sourceKey())
    val merged = mergeLegacyEntry(split.index, body)
    check(merged.getString("b") == legacy.getString("b") && merged.getString("html") == legacy.getString("html"))
    check(merged.getString("f") == legacy.getString("f") && merged.getLong("d") == 123456L)
    check(merged.getBoolean("u") && !merged.getBoolean("s") && merged.optString("mid") == "<id@example>")

    // Bodyless legacy row splits into an index only and round-trips without inventing a body.
    val bare = JSONObject().put("f", "bob@example.org").put("t", "").put("d", 0L)
        .put("u", false).put("s", true).put("reply", "").put("mid", "")
    val bareSplit = splitLegacyEntry(8L, 0, bare)
    check(bareSplit.body == null)
    check(decodeIndexLetter(8L, 0, bareSplit.index).preview == null)
    val bareMerged = mergeLegacyEntry(bareSplit.index, null)
    check(!bareMerged.has("b") && !bareMerged.has("html") && bareMerged.getBoolean("s"))

    // HTML-only body keeps searchable preview text in the index and full markup in the body row.
    val htmlOnly = JSONObject().put("f", "c@example.org").put("t", "验证码").put("d", 5L)
        .put("u", true).put("s", false).put("html", "<p>您的验证码 <b>123456</b></p>")
    val htmlSplit = splitLegacyEntry(9L, 0, htmlOnly)
    check(decodeIndexLetter(9L, 0, htmlSplit.index).preview?.contains("123456") == true)
    val htmlBody = decodeBodyJson(htmlSplit.body!!)
    check(htmlBody.plain == null && htmlBody.html?.contains("123456") == true)

    // Source key changes whenever envelope identity fields change, but not for flag-only copies.
    val base = decodeIndexLetter(7L, 2, split.index)
    check(base.sourceKey() == base.copy(unread = false, star = true).sourceKey())
    check(base.sourceKey() != base.copy(messageId = "<other>").sourceKey())
    check(base.sourceKey() != base.copy(slot = 3).sourceKey())
    println("MailCacheFormat: split index/body, preview, source key and legacy round-trip OK")
}
