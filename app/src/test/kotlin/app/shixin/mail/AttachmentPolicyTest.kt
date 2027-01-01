package app.shixin.mail

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Test

class AttachmentPolicyTest {
    private val mib = 1024 * 1024
    private val outgoing = 8 * mib
    private val mail = Letter(7, "from", "subject", 1, false, false, slot = 2)
    private val cfg = AccountSettings(imapHost = "imap.source.example", imapPort = 993, imapSecurity = MailSecurity.SSL)
    private val account = Account(2, "a@qq.com", false, 0, emptyList(), settings = cfg, generation = "g1")
    private fun meta(oauth: Boolean = false) = JSONObject().put("user", account.address)
        .put("oauth", oauth).put("gen", "g1").put("key", "credential").put("v", 9L)
        .put("imapHost", cfg.imapHost).put("imapPort", cfg.imapPort).put("imapSecurity", cfg.imapSecurity.id)
        .put("ids", JSONObject().put("7", "gmail-message"))
    private fun snap(json: JSONObject = meta()) = attachmentSourceSnapshot(json, mail, true)

    @Test
    fun fingerprintsSeparateReaddedAccountsRoutesAndSelectedPrefixes() {
        val initial = snap()
        val source = attachmentSourceOf(account, mail, 2, initial)
        val readded = account.copy(generation = "g2")
        assertNotEquals(source, attachmentSourceOf(readded, mail, 2, initial.copy(gen = "g2")))
        for (route in listOf(cfg.copy(imapHost = "another.example"), cfg.copy(imapPort = 1993),
            cfg.copy(imapSecurity = MailSecurity.STARTTLS), cfg.copy(imapPrefix = "other/"))) {
            assertThrows(FileUnavailable::class.java) {
                attachmentSourceOf(account, mail, 2, initial.copy(settings = route))
            }
            assertNotEquals(source, attachmentSourceOf(account.copy(settings = route), mail, 2, initial.copy(settings = route)))
        }
        assertNotEquals(source, attachmentSourceOf(account, mail, 2, initial.copy(validity = 10)))
        assertNotEquals(source, attachmentSourceOf(account, mail.copy(uid = 8), 2, initial))
    }

    @Test
    fun sourceRejectsWrongSlotStaleEnvelopeAndInvalidUidValidity() {
        val initial = snap()
        for (invalid in listOf(initial.copy(user = "other@qq.com"), initial.copy(oauth = true),
            initial.copy(gen = "old"), initial.copy(mailMatches = false), initial.copy(key = ""),
            initial.copy(validity = 0), initial.copy(validity = 0x100000000L))) {
            assertThrows(FileUnavailable::class.java) { attachmentSourceOf(account, mail, 2, invalid) }
        }
        assertThrows(FileUnavailable::class.java) { attachmentSourceOf(account, mail, 3, initial) }
        assertThrows(FileUnavailable::class.java) { attachmentSourceOf(account, mail.copy(slot = 3), 2, initial) }
        assertThrows(FileUnavailable::class.java) { attachmentSourceOf(account, mail.copy(uid = 0), 2, initial) }
    }

    @Test
    fun postReadSnapshotRejectsPasswordReplacementAndSourceChanges() {
        val initial = snap()
        val source = attachmentSourceOf(account, mail, 2, initial)
        requireAttachmentSnapshot(account, mail, 2, initial, source, initial.copy(settings = cfg.copy(senderNick = "renamed")))
        for (changed in listOf(initial.copy(key = "replacement"), initial.copy(validity = 10),
            initial.copy(mailMatches = false), initial.copy(gen = "g2"))) {
            assertThrows(FileUnavailable::class.java) { requireAttachmentSnapshot(account, mail, 2, initial, source, changed) }
        }
    }

    @Test
    fun gmailSnapshotFreezesIdAndSeparatesGenerations() {
        val gmail = account.copy(oauth = true)
        val json = meta(true)
        val initial = snap(json)
        val source = attachmentSourceOf(gmail, mail, 2, initial)
        json.getJSONObject("ids").put("7", "replacement")
        assertEquals("gmail-message", initial.gid)
        assertThrows(FileUnavailable::class.java) { requireAttachmentSnapshot(gmail, mail, 2, initial, source, snap(json)) }
        assertNotEquals(source, attachmentSourceOf(gmail.copy(generation = "g2"), mail, 2, initial.copy(gen = "g2")))
        for (id in listOf("", ".", "..", "   ")) {
            assertThrows(FileUnavailable::class.java) { attachmentSourceOf(gmail, mail, 2, initial.copy(gid = id)) }
        }
        assertThrows(FileUnavailable::class.java) { snap(meta(true).put("ids", JSONObject().put("7", 123))) }
    }

    @Test
    fun metadataSnapshotRejectsPendingAndMalformedIdentityButKeepsLegacyGeneration() {
        assertThrows(FileUnavailable::class.java) { snap(meta().put("setupPending", "g1")) }
        for ((key, value) in listOf("oauth" to "false", "gen" to 3, "key" to true, "user" to JSONObject.NULL, "v" to "9")) {
            assertThrows(FileUnavailable::class.java) { snap(meta().put(key, value)) }
        }
        val legacy = meta().also { it.remove("gen"); it.remove("oauth") }
        assertTrue(attachmentSourceOf(account.copy(generation = ""), mail, 2, snap(legacy)).isNotBlank())
    }

    @Test
    fun selectedMailboxAndUidAreCheckedBeforeAndAfterRead() {
        fun select(path: String = "prefix/INBOX", validity: Long = 9, readOnly: Boolean = true,
                   sticky: Boolean = true, uid: Long = 7, expunged: Boolean = false) =
            requireAttachmentSelection("prefix/INBOX", path, 9, validity, readOnly, !sticky, 7, uid, expunged)
        select()
        assertThrows(FileUnavailable::class.java) { select(path = "INBOX") }
        assertThrows(FileUnavailable::class.java) { select(path = "prefix/Sent") }
        assertThrows(FileUnavailable::class.java) { select(validity = 10) }
        assertThrows(FileUnavailable::class.java) { select(sticky = false) }
        assertThrows(FileUnavailable::class.java) { select(readOnly = false) }
        assertThrows(FileUnavailable::class.java) { select(uid = 8) }
        assertThrows(FileUnavailable::class.java) { select(expunged = true) }
    }

    @Test
    fun gmailBodyAllowsMissingMimeButFileListRejectsIt() {
        val part = JSONObject("""{"body":{"size":0}}""")
        assertFalse(part.isFilePart())
        assertThrows(FileUnavailable::class.java) { googleFiles(part, "s") }
        part.put("filename", "a.txt")
        assertTrue(part.isFilePart())
        assertThrows(FileUnavailable::class.java) { googleFiles(part, "s") }
    }

    @Test
    fun gmailBodySkipsBadHeadersButFileListValidatesAllOfThem() {
        for (bad in listOf("null", """{"name":"X-Other","value":3}""")) {
            val part = JSONObject("""{"mimeType":"text/plain","body":{},"headers":[$bad]}""")
            assertFalse(part.isFilePart())
            assertThrows(FileUnavailable::class.java) { googleFiles(part, "s") }
            part.getJSONArray("headers").put(JSONObject("""{"name":"Content-Disposition","value":"Attachment; filename=a.txt"}"""))
            assertTrue(part.isFilePart())
            assertThrows(FileUnavailable::class.java) { googleFiles(part, "s") }
        }
    }

    @Test
    fun googleMetadataRejectsMalformedAndIncompleteStructure() {
        val bad = listOf("{}", """{"mimeType":"text/plain"}""",
            """{"error":{},"mimeType":"text/plain","body":{}}""",
            """{"mimeType":"multipart/mixed","parts":{}}""",
            """{"mimeType":"multipart/mixed","parts":[null]}""",
            """{"mimeType":"text/plain","filename":"a.txt"}""",
            """{"mimeType":"text/plain","body":null}""",
            """{"mimeType":"text/plain","body":{},"headers":[{"name":"other","value":3}]}""")
        for (json in bad) {
            assertThrows(FileUnavailable::class.java) { googleFiles(JSONObject(json), "s") }
        }
        assertTrue(googleFiles(JSONObject("""{"mimeType":"text/plain","body":{"size":0}}"""), "s").isEmpty())
        assertTrue(googleFiles(JSONObject("""{"mimeType":"text/plain","body":{}}"""), "s").isEmpty())
    }

    @Test
    fun googleSizeMetadataIsExactOrAbsentNeverCoerced() {
        assertEquals(-1L, attachmentSize(JSONObject()))
        assertEquals(0L, attachmentSize(JSONObject().put("size", 0)))
        assertEquals(Long.MAX_VALUE, attachmentSize(JSONObject().put("size", Long.MAX_VALUE)))
        for (value in listOf("4", 4.5, true, JSONObject.NULL, -1L, java.math.BigInteger("9223372036854775808"))) {
            val body = JSONObject().put("size", value)
            assertThrows(FileUnavailable::class.java) { attachmentSize(body) }
            val root = JSONObject().put("mimeType", "application/octet-stream").put("filename", "a.bin").put("body", body)
            assertThrows(FileUnavailable::class.java) { googleFiles(root, "s") }
        }
    }

    @Test
    fun gmailTreeLimitsIncludeRootAndRejectOneBeyondBoundary() {
        fun leaf() = JSONObject().put("mimeType", "text/plain").put("body", JSONObject().put("size", 0))
        fun wide(n: Int) = JSONObject().put("mimeType", "multipart/mixed").put("parts", JSONArray().also { a -> repeat(n) { a.put(leaf()) } })
        assertTrue(googleFiles(wide(255), "s").isEmpty())
        assertThrows(FileLimit::class.java) { googleFiles(wide(256), "s") }
        fun deep(n: Int): JSONObject {
            var part = leaf()
            repeat(n) { part = JSONObject().put("mimeType", "multipart/mixed").put("parts", JSONArray().put(part)) }
            return part
        }
        assertTrue(googleFiles(deep(10), "s").isEmpty())
        assertThrows(FileLimit::class.java) { googleFiles(deep(11), "s") }
    }

    @Test
    fun gmailOpaqueAttachmentValidatesChildrenWithoutListingThemTwice() {
        val inner = JSONObject().put("mimeType", "text/plain").put("filename", "inner.txt")
            .put("body", JSONObject().put("size", 3))
        val outer = JSONObject().put("mimeType", "message/rfc822").put("filename", "forward.eml")
            .put("body", JSONObject().put("size", 20).put("attachmentId", "outer-id"))
            .put("parts", JSONArray().put(inner))
        assertEquals(listOf("forward.eml"), googleFiles(outer, "s").map { it.name })
        inner.getJSONObject("body").put("size", "3")
        assertThrows(FileUnavailable::class.java) { googleFiles(outer, "s") }
    }

    @Test
    fun gmailDepthSentinelFailsAsLimitBeforeRequiringTruncatedMetadata() {
        // The fields selector supplies full metadata through depth 10, then only partId
        // at depth 11. A provider projection must not turn excess depth into an empty list.
        var node = JSONObject().put("partId", "too-deep")
        repeat(11) { node = JSONObject().put("mimeType", "multipart/mixed").put("parts", JSONArray().put(node)) }
        assertThrows(FileLimit::class.java) { googleFiles(node, "s") }
        assertEquals(11, Regex("mimeType").findAll(attachmentFields()).count())
    }

    @Test
    fun googleDecodeRejectsBadStructureAndHonoursExactDecodedCap() {
        val body = JSONObject().put("size", 3).put("data", "AQID")
        org.junit.Assert.assertArrayEquals(byteArrayOf(1, 2, 3), decodeGoogleFile(body, 3, 3))
        assertThrows(FileLimit::class.java) { decodeGoogleFile(body, 3, 2) }
        assertThrows(FileUnavailable::class.java) { decodeGoogleFile(body, 2, 3) }
        assertThrows(FileUnavailable::class.java) { decodeGoogleFile(body, -2, 3) }
        for (bad in listOf(body.toString().replace("AQID", "!!!!"), """{"size":3,"data":null}""", """{"error":{},"size":0}""")) {
            assertThrows(FileUnavailable::class.java) { decodeGoogleFile(JSONObject(bad), -1, 3) }
        }
        assertEquals(0, decodeGoogleFile(JSONObject().put("size", 0), 0, 0).size)
    }


    @Test
    fun originalRustAllowanceCases() {
        assertEquals(outgoing, AttachmentPolicy.remaining(0, 0, 10))
        assertEquals(outgoing - 700, AttachmentPolicy.remaining(700, 3, 2))
        assertEquals(0, AttachmentPolicy.remaining(outgoing.toLong(), 10, 0))
        val invalid = listOf(
            Triple(Long.MAX_VALUE, 0, 1),
            Triple(-1L, 0, 1),
            Triple(0L, -1, 1),
            Triple(0L, 0, -1),
            Triple(0L, 6, 5),
            Triple(0L, 0, Int.MAX_VALUE),
            Triple(outgoing.toLong() + 1, 1, 1),
        )
        for ((used, current, adding) in invalid) {
            assertEquals(-1, AttachmentPolicy.remaining(used, current, adding))
        }
        assertEquals(12 * mib, AttachmentPolicy.incomingLimit())
    }

    @Test
    fun usedBoundariesAndExtremes() {
        assertEquals(outgoing, AttachmentPolicy.remaining(0, 0, 0))
        assertEquals(outgoing - 1, AttachmentPolicy.remaining(1, 0, 0))
        assertEquals(1, AttachmentPolicy.remaining(outgoing.toLong() - 1, 0, 0))
        assertEquals(0, AttachmentPolicy.remaining(outgoing.toLong(), 0, 0))
        assertEquals(-1, AttachmentPolicy.remaining(outgoing.toLong() + 1, 0, 0))
        assertEquals(-1, AttachmentPolicy.remaining(-1, 0, 0))
        assertEquals(-1, AttachmentPolicy.remaining(Long.MIN_VALUE, 0, 0))
        assertEquals(-1, AttachmentPolicy.remaining(Long.MAX_VALUE, 0, 0))
    }

    @Test
    fun currentAndAddingBoundariesAndExtremes() {
        assertEquals(outgoing, AttachmentPolicy.remaining(0, 10, 0))
        assertEquals(-1, AttachmentPolicy.remaining(0, 10, 1))
        assertEquals(outgoing, AttachmentPolicy.remaining(0, 9, 1))
        assertEquals(-1, AttachmentPolicy.remaining(0, 9, 2))
        assertEquals(outgoing, AttachmentPolicy.remaining(0, 6, 4))
        assertEquals(-1, AttachmentPolicy.remaining(0, 6, 5))
        assertEquals(outgoing, AttachmentPolicy.remaining(0, 0, 10))
        assertEquals(-1, AttachmentPolicy.remaining(0, 0, 11))
        assertEquals(-1, AttachmentPolicy.remaining(0, -1, 0))
        assertEquals(-1, AttachmentPolicy.remaining(0, Int.MIN_VALUE, 0))
        assertEquals(-1, AttachmentPolicy.remaining(0, 11, 0))
        assertEquals(-1, AttachmentPolicy.remaining(0, Int.MAX_VALUE, 0))
        assertEquals(-1, AttachmentPolicy.remaining(0, 0, Int.MIN_VALUE))
        assertEquals(-1, AttachmentPolicy.remaining(0, 0, Int.MAX_VALUE))
        assertEquals(-1, AttachmentPolicy.remaining(0, 10, Int.MAX_VALUE))
    }

    @Test
    fun invalidValuesAlwaysReturnMinusOneEvenWhenOtherFieldsAreValid() {
        assertEquals(-1, AttachmentPolicy.remaining(-1, 0, 0))
        assertEquals(-1, AttachmentPolicy.remaining(0, -1, 0))
        assertEquals(-1, AttachmentPolicy.remaining(0, 0, -1))
        assertEquals(-1, AttachmentPolicy.remaining(Long.MAX_VALUE, Int.MAX_VALUE, Int.MAX_VALUE))
        assertEquals(-1, AttachmentPolicy.remaining(Long.MIN_VALUE, Int.MIN_VALUE, Int.MIN_VALUE))
    }
}
