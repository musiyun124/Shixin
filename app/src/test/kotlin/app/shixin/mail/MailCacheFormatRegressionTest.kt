package app.shixin.mail

import org.json.JSONException
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MailCacheFormatRegressionTest {
    @Test
    fun legacyEntrySplitsIndexAndBodyAndRoundTrips() {
        val legacy = JSONObject()
            .put("f", "Alice <alice@example.org>").put("t", "项目 进度").put("d", 123456L)
            .put("u", true).put("s", false).put("b", "第一行\nneedle 正文").put("html", "<p>第一行 needle 正文</p>")
            .put("reply", "reply@example.org").put("mid", "<id@example>").put("rs", 4096L).put("rsa", false)
        val split = splitLegacyEntry(7L, 2, legacy)
        assertNotNull(split.body)
        assertFalse(split.index.has("b"))
        assertFalse(split.index.has("html"))
        val index = decodeIndexLetter(7L, 2, split.index)
        assertNull(index.body)
        assertNull(index.html)
        assertTrue(index.preview?.contains("needle") == true)
        assertEquals("Alice <alice@example.org>", index.from)
        assertEquals("项目 进度", index.title)
        assertEquals(123456L, index.time)
        assertTrue(index.unread)
        assertFalse(index.star)
        assertEquals("reply@example.org", index.replyTo)
        assertEquals("<id@example>", index.messageId)
        assertEquals(4096L, index.rawSize)
        assertFalse(index.rawSizeApprox)
        val raw = checkNotNull(split.body)
        val body = decodeBodyJson(raw)
        assertEquals("第一行\nneedle 正文", body.plain)
        assertEquals("<p>第一行 needle 正文</p>", body.html)
        assertEquals(index.sourceKey(), body.key)
        val merged = mergeLegacyEntry(split.index, body)
        assertEquals(legacy.getString("b"), merged.getString("b"))
        assertEquals(legacy.getString("html"), merged.getString("html"))
        assertEquals(legacy.getString("f"), merged.getString("f"))
        assertEquals(123456L, merged.getLong("d"))
        assertTrue(merged.getBoolean("u"))
        assertFalse(merged.getBoolean("s"))
        assertEquals("<id@example>", merged.optString("mid"))
    }

    @Test
    fun bodylessLegacyRowSplitsIntoIndexOnlyAndRoundTripsWithoutBody() {
        val bare = JSONObject().put("f", "bob@example.org").put("t", "").put("d", 0L)
            .put("u", false).put("s", true).put("reply", "").put("mid", "")
        val bareSplit = splitLegacyEntry(8L, 0, bare)
        assertNull(bareSplit.body)
        assertNull(decodeIndexLetter(8L, 0, bareSplit.index).preview)
        val bareMerged = mergeLegacyEntry(bareSplit.index, null)
        assertFalse(bareMerged.has("b"))
        assertFalse(bareMerged.has("html"))
        assertTrue(bareMerged.getBoolean("s"))
    }

    @Test
    fun htmlOnlyBodyKeepsSearchablePreviewAndFullMarkup() {
        val htmlOnly = JSONObject().put("f", "c@example.org").put("t", "验证码").put("d", 5L)
            .put("u", true).put("s", false).put("html", "<p>您的验证码 <b>123456</b></p>")
        val htmlSplit = splitLegacyEntry(9L, 0, htmlOnly)
        assertTrue(decodeIndexLetter(9L, 0, htmlSplit.index).preview?.contains("123456") == true)
        val raw = checkNotNull(htmlSplit.body)
        val htmlBody = decodeBodyJson(raw)
        assertNull(htmlBody.plain)
        assertTrue(htmlBody.html?.contains("123456") == true)
    }

    @Test
    fun sourceKeyIgnoresFlagOnlyCopiesButChangesWithEnvelopeIdentity() {
        val legacy = JSONObject()
            .put("f", "Alice <alice@example.org>").put("t", "项目 进度").put("d", 123456L)
            .put("u", true).put("s", false).put("b", "正文").put("html", "<p>正文</p>")
            .put("reply", "reply@example.org").put("mid", "<id@example>")
        val split = splitLegacyEntry(7L, 2, legacy)
        val base = decodeIndexLetter(7L, 2, split.index)
        assertEquals(base.sourceKey(), base.copy(unread = false, star = true).sourceKey())
        assertNotEquals(base.sourceKey(), base.copy(messageId = "<other>").sourceKey())
        assertNotEquals(base.sourceKey(), base.copy(slot = 3).sourceKey())
    }

    @Test
    fun sameUidWithChangedSourceFieldsCannotReuseSourceKey() {
        val legacy = JSONObject()
            .put("f", "Alice <alice@example.org>").put("t", "主题").put("d", 10L)
            .put("u", false).put("s", false).put("b", "正文").put("html", "<p>正文</p>")
            .put("reply", "reply@example.org").put("mid", "<id@example>")
        val base = decodeIndexLetter(7L, 2, splitLegacyEntry(7L, 2, legacy).index)
        val changedFrom = base.copy(from = "Mallory <m@example.org>")
        val changedMessageId = base.copy(messageId = "<changed@example>")
        val changedSlot = base.copy(slot = 5)
        val changedTitle = base.copy(title = "新主题")
        val changedTime = base.copy(time = 11L)
        val changedUid = base.copy(uid = 8L)
        assertNotEquals(base.sourceKey(), changedFrom.sourceKey())
        assertNotEquals(base.sourceKey(), changedMessageId.sourceKey())
        assertNotEquals(base.sourceKey(), changedSlot.sourceKey())
        assertNotEquals(base.sourceKey(), changedTitle.sourceKey())
        assertNotEquals(base.sourceKey(), changedTime.sourceKey())
        assertNotEquals(base.sourceKey(), changedUid.sourceKey())
        assertNotEquals(changedFrom.sourceKey(), changedMessageId.sourceKey())
    }

    @Test
    fun nullAndEmptyBodyDoesNotInventText() {
        val noBody = JSONObject().put("f", "d@example.org").put("t", "").put("d", 1L)
            .put("u", false).put("s", false)
        val noBodySplit = splitLegacyEntry(10L, 0, noBody)
        assertNull(noBodySplit.body)
        val noBodyIndex = decodeIndexLetter(10L, 0, noBodySplit.index)
        assertNull(noBodyIndex.preview)
        val noBodyMerged = mergeLegacyEntry(noBodySplit.index, null)
        assertFalse(noBodyMerged.has("b"))
        assertFalse(noBodyMerged.has("html"))

        val emptyBody = JSONObject().put("f", "e@example.org").put("t", "").put("d", 2L)
            .put("u", true).put("s", false).put("b", "").put("html", "")
        val emptySplit = splitLegacyEntry(11L, 0, emptyBody)
        val raw = checkNotNull(emptySplit.body)
        val decoded = decodeBodyJson(raw)
        assertEquals("", decoded.plain)
        assertEquals("", decoded.html)
        val emptyIndex = decodeIndexLetter(11L, 0, emptySplit.index)
        assertNull(emptyIndex.preview)
        val emptyMerged = mergeLegacyEntry(emptySplit.index, decoded)
        assertTrue(emptyMerged.has("b"))
        assertTrue(emptyMerged.has("html"))
        assertEquals("", emptyMerged.getString("b"))
        assertEquals("", emptyMerged.getString("html"))
    }

    @Test
    fun unicodeAndLongBodyRoundTripsWithoutTruncation() {
        val unicodePlain = "第一行 😀 émoji needle\n" + "汉字😀".repeat(4000)
        val unicodeHtml = "<p>第一行 😀 needle</p><p>" + "汉字😀".repeat(4000) + "</p>"
        val legacy = JSONObject().put("f", "用户 <u@example.org>").put("t", "😀 主题").put("d", 99L)
            .put("u", true).put("s", false).put("b", unicodePlain).put("html", unicodeHtml)
            .put("reply", "r@example.org").put("mid", "<unicode@example>")
        val split = splitLegacyEntry(12L, 1, legacy)
        val index = decodeIndexLetter(12L, 1, split.index)
        assertEquals("用户 <u@example.org>", index.from)
        assertEquals("😀 主题", index.title)
        assertTrue(index.preview?.isNotEmpty() == true)
        assertTrue(index.preview?.contains("needle") == true)
        val raw = checkNotNull(split.body)
        val body = decodeBodyJson(raw)
        assertEquals(unicodePlain, body.plain)
        assertEquals(unicodeHtml, body.html)
        assertEquals(index.sourceKey(), body.key)
        val merged = mergeLegacyEntry(split.index, body)
        assertEquals(unicodePlain, merged.getString("b"))
        assertEquals(unicodeHtml, merged.getString("html"))
        assertEquals("😀 主题", merged.getString("t"))
    }

    @Test
    fun decodeLegacyMatchesSplitIndexAndBodyFields() {
        val legacy = JSONObject()
            .put("f", "Alice <alice@example.org>").put("t", "项目 进度 needle").put("d", 123456L)
            .put("u", true).put("s", false).put("b", "第一行\nneedle 正文")
            .put("html", "<p>第一行 needle 正文</p>").put("reply", "reply@example.org")
            .put("mid", "<id@example>").put("rs", 4096L).put("rsa", true)
        val fallback = decodeLegacyLetter(7L, 2, legacy)
        val split = splitLegacyEntry(7L, 2, legacy)
        val index = decodeIndexLetter(7L, 2, split.index)
        val body = decodeBodyJson(checkNotNull(split.body))
        assertEquals(fallback.uid, index.uid)
        assertEquals(fallback.slot, index.slot)
        assertEquals(fallback.from, index.from)
        assertEquals(fallback.title, index.title)
        assertEquals(fallback.time, index.time)
        assertEquals(fallback.unread, index.unread)
        assertEquals(fallback.star, index.star)
        assertEquals(fallback.body, body.plain)
        assertEquals(fallback.html, body.html)
        assertEquals(fallback.preview, index.preview)
        assertEquals(fallback.replyTo, index.replyTo)
        assertEquals(fallback.messageId, index.messageId)
        assertEquals(fallback.rawSize, index.rawSize)
        assertEquals(fallback.rawSizeApprox, index.rawSizeApprox)
        assertEquals(4096L, fallback.rawSize)
        assertTrue(fallback.rawSizeApprox)
        assertEquals("reply@example.org", fallback.replyTo)
        assertEquals("<id@example>", fallback.messageId)
        assertNotNull(fallback.preview)
        assertEquals(mailPreview(body.plain, body.html, fallback.title), fallback.preview)
        assertEquals(index.sourceKey(), body.key)
    }

    @Test
    fun decodeLegacyKeepsBodylessAndExplicitEmptyStringsDistinct() {
        val bodyless = JSONObject().put("f", "d@example.org").put("t", "").put("d", 1L)
            .put("u", false).put("s", false)
        val bodylessLetter = decodeLegacyLetter(10L, 0, bodyless)
        assertNull(bodylessLetter.body)
        assertNull(bodylessLetter.html)
        assertNull(bodylessLetter.preview)
        assertNull(splitLegacyEntry(10L, 0, bodyless).body)

        val explicitEmpty = JSONObject().put("f", "e@example.org").put("t", "").put("d", 2L)
            .put("u", true).put("s", false).put("b", "").put("html", "")
        val emptyLetter = decodeLegacyLetter(11L, 0, explicitEmpty)
        assertEquals("", emptyLetter.body)
        assertEquals("", emptyLetter.html)
        assertNull(emptyLetter.preview)
        val emptySplit = splitLegacyEntry(11L, 0, explicitEmpty)
        val raw = checkNotNull(emptySplit.body)
        assertTrue(raw.has("b"))
        assertTrue(raw.has("html"))
        val decodedBody = decodeBodyJson(raw)
        assertEquals("", decodedBody.plain)
        assertEquals("", decodedBody.html)
        assertNull(decodeIndexLetter(11L, 0, emptySplit.index).preview)

        val plainOnlyEmpty = JSONObject().put("f", "p@example.org").put("t", "").put("d", 3L)
            .put("u", false).put("s", true).put("b", "")
        val plainOnlyLetter = decodeLegacyLetter(12L, 0, plainOnlyEmpty)
        assertEquals("", plainOnlyLetter.body)
        assertNull(plainOnlyLetter.html)
        assertNull(plainOnlyLetter.preview)
        val plainOnlyBody = checkNotNull(splitLegacyEntry(12L, 0, plainOnlyEmpty).body)
        assertTrue(plainOnlyBody.has("b"))
        assertFalse(plainOnlyBody.has("html"))
    }

    @Test
    fun missingRequiredEnvelopeFieldsThrowJsonException() {
        fun validLegacy() = JSONObject().put("f", "a@example.org").put("t", "主题").put("d", 1L)
            .put("u", false).put("s", true).put("b", "正文").put("html", "<p>正文</p>")
        listOf("f", "t", "d", "u", "s").forEach { field ->
            val missing = validLegacy().apply { remove(field) }
            assertJsonException { decodeLegacyLetter(1L, 0, missing) }
            assertJsonException { splitLegacyEntry(1L, 0, missing) }
            assertJsonException { decodeIndexLetter(1L, 0, missing) }
        }
    }

    @Test
    fun malformedJsonAndEnvelopeTypesThrowJsonException() {
        listOf("{", "{\"f\":}", "not-json").forEach { malformed ->
            assertJsonException { JSONObject(malformed) }
        }
        fun validLegacy() = JSONObject().put("f", "a@example.org").put("t", "主题").put("d", 1L)
            .put("u", false).put("s", true)
        listOf<Pair<String, Any>>("d" to "not-a-number", "u" to "not-a-boolean", "s" to "not-a-boolean")
            .forEach { (field, value) ->
                val bad = validLegacy().put(field, value)
                assertJsonException { decodeLegacyLetter(1L, 0, bad) }
                assertJsonException { splitLegacyEntry(1L, 0, bad) }
                assertJsonException { decodeIndexLetter(1L, 0, bad) }
            }
    }

    private fun assertJsonException(block: () -> Unit) {
        try {
            block()
        } catch (expected: JSONException) {
            return
        }
        throw AssertionError("Expected JSONException")
    }
}
