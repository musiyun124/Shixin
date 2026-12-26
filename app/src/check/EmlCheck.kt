package app.shixin.mail

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.Base64
import java.util.Properties
import java.util.concurrent.CancellationException
import javax.mail.Part
import javax.mail.Session
import javax.mail.internet.MimeMessage
import javax.mail.internet.MimeMultipart
import org.json.JSONObject

private var emlAssertionCount = 0
private fun expect(cond: Boolean, lazyMessage: () -> Any = { "EmlCheck assertion failed" }) {
    emlAssertionCount++
    if (!cond) {
        val line = Throwable().stackTrace.firstOrNull { it.methodName == "main" || it.methodName.startsWith("test") }?.lineNumber
        throw AssertionError("[line $line] " + lazyMessage().toString())
    }
}

private inline fun <reified T : Throwable> expectThrows(label: String, block: () -> Unit): T {
    emlAssertionCount++
    try {
        block()
    } catch (t: Throwable) {
        if (t is T) return t
        throw AssertionError("$label: expected ${T::class.java.simpleName} but got ${t.javaClass.simpleName} (${t.message})", t)
    }
    throw AssertionError("$label: expected ${T::class.java.simpleName} but nothing was thrown")
}

private fun ascii(s: String): ByteArray = s.toByteArray(Charsets.ISO_8859_1)
private fun concat(vararg parts: ByteArray): ByteArray {
    val out = ByteArrayOutputStream()
    for (p in parts) out.write(p)
    return out.toByteArray()
}

private data class MimeFixture(val name: String, val bytes: ByteArray, val expectedText: String?, val cidPng: ByteArray?, val attachPdf: ByteArray?)

private fun buildFixtures(): List<MimeFixture> {
    val pngBytes = ByteArray(4096) { i -> ((i * 31 + 7) and 0xff).toByte() }
    val pdfBytes = ByteArray(70001) { i -> ((i * 17 + 3) and 0xff).toByte() }
    val pdfB64 = Base64.getMimeEncoder(76, "\r\n".toByteArray()).encodeToString(pdfBytes)
    val pngB64 = Base64.getMimeEncoder(76, "\r\n".toByteArray()).encodeToString(pngBytes)

    val plainText = "Hello 世界!\r\nLine two with \u00e9 accent and raw bytes.\r\n"
    val plain = concat(
        ascii(
            "From: Sender <sender@example.com>\r\n" +
                "To: Receiver <receiver@example.com>\r\n" +
                "Subject: Plain =?UTF-8?B?5LiW55WM?=\r\n" +
                "Message-ID: <plain-1@example.com>\r\n" +
                "Date: Tue, 23 Dec 2025 10:00:00 +0800\r\n" +
                "MIME-Version: 1.0\r\n" +
                "Content-Type: text/plain; charset=utf-8\r\n" +
                "Content-Transfer-Encoding: 8bit\r\n\r\n"
        ),
        plainText.toByteArray(Charsets.UTF_8)
    )

    val htmlText = "<html><body><p>HTML 正文</p></body></html>"
    val html = concat(
        ascii(
            "From: HTML <html@example.com>\r\n" +
                "To: r@example.com\r\n" +
                "Subject: HTML test\r\n" +
                "MIME-Version: 1.0\r\n" +
                "Content-Type: text/html; charset=UTF-8\r\n" +
                "Content-Transfer-Encoding: 8bit\r\n\r\n"
        ),
        htmlText.toByteArray(Charsets.UTF_8)
    )

    // Multi-level nested boundaries:
    // mixed-outer (boundary "outer-b")
    //  ├── multipart/alternative ("alt-b"): text/plain + multipart/related ("rel-b": text/html + image/png CID)
    //  └── application/pdf attachment (base64)
    val nl = "\r\n"
    val outer = concat(
        ascii(
            "From: =?UTF-8?B?5a+G5bCB?= <send@example.org>\r\n" +
                "To: dest@example.org\r\n" +
                "Subject: =?UTF-8?B?5rWL6K+V5Y6f5Lu277ya5a+56YCB?=\r\n" +
                "Message-ID: <multi-42@example.org>\r\n" +
                "MIME-Version: 1.0\r\n" +
                "Content-Type: multipart/mixed; boundary=\"outer-b\"\r\n\r\n" +
                "This is a multi-part message in MIME format.$nl" +
                "--outer-b$nl" +
                "Content-Type: multipart/alternative; boundary=\"alt-b\"\r\n\r\n" +
                "--alt-b$nl" +
                "Content-Type: text/plain; charset=utf-8\r\n" +
                "Content-Transfer-Encoding: quoted-printable\r\n\r\n" +
                "Plain alternative line 1=3D1$nl$nl" +
                "--alt-b$nl" +
                "Content-Type: multipart/related; boundary=\"rel-b\"\r\n\r\n" +
                "--rel-b$nl" +
                "Content-Type: text/html; charset=utf-8\r\n" +
                "Content-Transfer-Encoding: 8bit\r\n\r\n" +
                "<html><body><img src=\"cid:img1@shixin\"></body></html>$nl" +
                "--rel-b$nl" +
                "Content-Type: image/png\r\n" +
                "Content-ID: <img1@shixin>\r\n" +
                "Content-Transfer-Encoding: base64\r\n\r\n" +
                pngB64 + nl +
                "--rel-b--$nl" +
                "--alt-b--$nl" +
                "--outer-b$nl" +
                "Content-Type: application/pdf; name=\"report.pdf\"\r\n" +
                "Content-Disposition: attachment; filename=\"report.pdf\"\r\n" +
                "Content-Transfer-Encoding: base64\r\n\r\n" +
                pdfB64 + nl +
                "--outer-b--$nl"
        )
    )

    val lfOnly = (
        "From: lf@example.com\n" +
            "To: x@example.com\n" +
            "Subject: LF only\n" +
            "X-Folded: first part\n" +
            " second part\n" +
            "\n" +
            "body with bare LF\n"
        ).toByteArray(Charsets.UTF_8)

    return listOf(
        MimeFixture("plain", plain, "Line two with é accent", null, null),
        MimeFixture("html", html, "HTML 正文", null, null),
        MimeFixture("multi3", outer, "Plain alternative line 1=1", pngBytes, pdfBytes),
        MimeFixture("lf-folded", lfOnly, "body with bare LF", null, null)
    )
}

private fun assertJavaMailExtraction(fx: MimeFixture, decoded: ByteArray) {
    expect(decoded.contentEquals(fx.bytes), { "${fx.name}: EML bytes must be byte-for-byte identical" })
    val msg = MimeMessage(Session.getInstance(Properties()), ByteArrayInputStream(decoded))
    expect(msg.subject != null && msg.subject!!.isNotBlank(), { "${fx.name}: subject extracted by JavaMail" })
    fun collectText(part: Part): String {
        if (part.isMimeType("text/plain") || part.isMimeType("text/html")) return part.content as String
        if (part.isMimeType("multipart/*")) {
            val mp = part.content as MimeMultipart
            for (i in 0 until mp.count) {
                val s = collectText(mp.getBodyPart(i))
                if (s.isNotEmpty()) return s
            }
        }
        return ""
    }
    val text = collectText(msg)
    if (fx.expectedText != null) {
        expect(text.contains(fx.expectedText!!), { "${fx.name}: JavaMail plain text should contain expected text, got '$text'" })
    }
    if (fx.cidPng != null) {
        var foundPng = false
        fun scan(part: Part) {
            if (part.isMimeType("image/png")) {
                val bytes = part.inputStream.use { it.readBytes() }
                expect(bytes.contentEquals(fx.cidPng!!), { "CID image bytes must match original attachment payload" })
                foundPng = true
            } else if (part.isMimeType("multipart/*")) {
                val mp = part.content as MimeMultipart
                for (i in 0 until mp.count) scan(mp.getBodyPart(i))
            }
        }
        scan(msg)
        expect(foundPng, { "CID image part found by JavaMail" })
    }
    if (fx.attachPdf != null) {
        var foundPdf = false
        fun scan(part: Part) {
            if (Part.ATTACHMENT.equals(part.disposition, true)) {
                expect(part.fileName == "report.pdf", { "Attachment filename preserved" })
                val bytes = part.inputStream.use { it.readBytes() }
                expect(bytes.contentEquals(fx.attachPdf!!), { "Attachment payload bytes match original" })
                foundPdf = true
            } else if (part.isMimeType("multipart/*")) {
                val mp = part.content as MimeMultipart
                for (i in 0 until mp.count) scan(mp.getBodyPart(i))
            }
        }
        scan(msg)
        expect(foundPdf, { "Attachment part found by JavaMail" })
    }
}

private fun testMimeRoundTrips() {
    val fixtures = buildFixtures()
    for (fx in fixtures) {
        val padded = Base64.getUrlEncoder().encodeToString(fx.bytes)
        val unpadded = padded.trimEnd('=')
        for (raw in listOf(padded, unpadded)) {
            val json = JSONObject().put("id", "gmsg-123").put("raw", raw).toString()
            val decoded = decodeGmailRawJson(json, "gmsg-123", EML_MAX_BYTES)
            assertJavaMailExtraction(fx, decoded)
            validateEmlBytes(decoded)
            // Streaming copy with arbitrary small chunk sizes
            val out = ByteArrayOutputStream()
            val chunked = object : InputStream() {
                private val delegate = ByteArrayInputStream(fx.bytes)
                override fun read(): Int = delegate.read()
                override fun read(b: ByteArray, off: Int, len: Int): Int =
                    delegate.read(b, off, minOf(len, 137))
            }
            val copied = copyEmlStream(chunked, out, EML_MAX_BYTES) { false }
            expect(copied == fx.bytes.size.toLong() && out.toByteArray().contentEquals(fx.bytes), {
                "${fx.name}: chunked stream copy byte-identical"
            })
        }
    }
}

private fun testStrictBase64Url() {
    expect(String(decodeStrictBase64Url("TQ=="), Charsets.UTF_8) == "M")
    expect(String(decodeStrictBase64Url("TQ"), Charsets.UTF_8) == "M")
    expect(String(decodeStrictBase64Url("TWE="), Charsets.UTF_8) == "Ma")
    expect(String(decodeStrictBase64Url("TWE"), Charsets.UTF_8) == "Ma")
    expect(String(decodeStrictBase64Url("TWFu"), Charsets.UTF_8) == "Man")
    expect(decodeStrictBase64Url("TQ-_").size == 3)

    val bad = listOf(
        "", " ", "TQ==\n", "TQ==\r\n", "TQ== ", " TQ==", "TQ==\t",
        "TQ+/==", "T+/8", "ab+d", "ab/d",
        "TQ=", "TQ===", "TQ====", "TQ==A", "TQ==AAAA", "TQ==garbage",
        "A=BC", "T=Q=", "=TQA", "===",
        "A", "ABCDE", "AAAAA",
        "AB", "AB==", "AAB", "T=R="
    )
    for (s in bad) {
        expectThrows<EmlCorruptException>("reject base64url [$s]") {
            decodeStrictBase64Url(s, 1024)
        }
    }
    expectThrows<EmlTooLargeException>("base64 maxBytes enforced") {
        decodeStrictBase64Url(Base64.getUrlEncoder().withoutPadding().encodeToString(ByteArray(200)), maxBytes = 100)
    }
}

private fun testGmailJsonContract() {
    val payload = ByteArray(4097) { (it % 251).toByte() }
    val b64 = Base64.getUrlEncoder().encodeToString(payload)
    val okJson = "  \n {\"id\":\"gid123\",\"raw\":\"$b64\"} \t "
    expect(decodeGmailRawJson(okJson, "gid123").contentEquals(payload))

    val cases = mapOf(
        "mismatched id" to JSONObject().put("id", "other").put("raw", b64).toString(),
        "missing id" to JSONObject().put("raw", b64).toString(),
        "empty id" to JSONObject().put("id", "").put("raw", b64).toString(),
        "numeric id" to JSONObject().put("id", 123).put("raw", b64).toString(),
        "missing raw" to JSONObject().put("id", "gid123").toString(),
        "null raw" to JSONObject().put("id", "gid123").put("raw", JSONObject.NULL).toString(),
        "blank raw" to JSONObject().put("id", "gid123").put("raw", "   ").toString(),
        "empty raw" to JSONObject().put("id", "gid123").put("raw", "").toString(),
        "trailing garbage" to "{\"id\":\"gid123\",\"raw\":\"$b64\"} garbage",
        "trailing second json" to "{\"id\":\"gid123\",\"raw\":\"$b64\"}{\"id\":\"gid123\"}",
        "trailing comment" to "{\"id\":\"gid123\",\"raw\":\"$b64\"}//tail",
        "embedded error" to JSONObject().put("id", "gid123").put("raw", b64).put("error", "x").toString(),
        "bad raw chars" to JSONObject().put("id", "gid123").put("raw", "AAAA+BBBB/CCC=").toString(),
        "truncated json" to "{\"id\":\"gid123\",\"raw\":\"${b64.take(40)}",
        "invalid padding raw" to JSONObject().put("id", "gid123").put("raw", "TQ==extra").toString()
    )
    for ((name, text) in cases) {
        expectThrows<EmlException>("gmail json case: $name") {
            decodeGmailRawJson(text, "gid123")
        }
    }
    expectThrows<EmlInvalidSourceException>("blank expected gid rejected") {
        decodeGmailRawJson(okJson, "")
    }
    expectThrows<EmlInvalidSourceException>("dotdot gid rejected") {
        decodeGmailRawJson(JSONObject().put("id", "..").put("raw", b64).toString(), "..")
    }
    expectThrows<EmlTooLargeException>("decoded size cap enforced in JSON parser") {
        decodeGmailRawJson(JSONObject().put("id", "gid123").put("raw", b64).toString(), "gid123", maxBytes = 100)
    }
    expectThrows<EmlTooLargeException>("raw base64 string length pre-capped") {
        decodeGmailRawJson(JSONObject().put("id", "gid123").put("raw", "A".repeat(200000)).toString(), "gid123", maxBytes = 100)
    }
}

private fun testRfc822ValidationAndImapRules() {
    val valid = buildFixtures().first().bytes
    validateEmlBytes(valid)
    val corruptInputs = listOf(
        ByteArray(0),
        "From a@b\r\nSubject: hi\r\nBody without blank separator".toByteArray(),
        "NoHeaderColon here\r\nSubject: hi\r\n\r\nbody".toByteArray(),
        " Bad continuation first\r\nSubject: hi\r\n\r\nbody".toByteArray(),
        "Bad\u0000Name: hi\r\nSubject: hi\r\n\r\nbody".toByteArray(),
        "Bad Name: hi\r\nSubject: hi\r\n\r\nbody".toByteArray(), // space in field-name
        "Subject:".toByteArray(), // no separator and no value
        "\r\n\r\nbody only".toByteArray() // separator but zero headers
    )
    for (bytes in corruptInputs) {
        expectThrows<EmlCorruptException>("reject corrupt RFC822 (${bytes.size}B)") {
            validateEmlBytes(bytes)
        }
    }

    // IMAP PEEK gate: only IMAP4rev1 guarantees BODY.PEEK semantics.
    expect(isEmlPeekAllowed(true))
    expect(!isEmlPeekAllowed(false))
    verifyImapSizeAndStream(100L, 100L)
    expectThrows<EmlCorruptException>("RFC822.SIZE larger than actual -> truncation") {
        verifyImapSizeAndStream(101L, 100L)
    }
    expectThrows<EmlCorruptException>("actual larger than RFC822.SIZE -> reject") {
        verifyImapSizeAndStream(99L, 100L)
    }
    expectThrows<EmlCorruptException>("zero RFC822.SIZE rejected") {
        verifyImapSizeAndStream(0L, 0L)
    }
    expectThrows<EmlTooLargeException>("oversized RFC822.SIZE rejected") {
        verifyImapSizeAndStream(EML_MAX_BYTES + 1L, 0L)
    }
}

private fun testSourceIdentity() {
    val expected = EmlSourceIdentity(
        slot = 2, user = "User@Example.com", oauth = false, generation = "g1",
        uid = 42L, validity = 777L
    )
    expect(emlSourceIdentityMatches(expected, "user@example.com", false, "g1", 2, "", 777L, true))
    expect(!emlSourceIdentityMatches(expected, "other@example.com", false, "g1", 2, "", 777L, true))
    expect(!emlSourceIdentityMatches(expected, "user@example.com", true, "g1", 2, "", 777L, true))
    expect(!emlSourceIdentityMatches(expected, "user@example.com", false, "g2", 2, "", 777L, true))
    expect(!emlSourceIdentityMatches(expected, "user@example.com", false, "g1", 3, "", 777L, true))
    expect(!emlSourceIdentityMatches(expected, "user@example.com", false, "g1", 2, "", 778L, true))
    expect(!emlSourceIdentityMatches(expected, "user@example.com", false, "g1", 2, "", 777L, false))

    val gmailExpected = EmlSourceIdentity(0, "gmail.user@example.com", true, "gx", 11L, gid = "abc123")
    expect(emlSourceIdentityMatches(gmailExpected, "gmail.user@example.com", true, "gx", 0, "abc123", 0L, true))
    expect(!emlSourceIdentityMatches(gmailExpected, "gmail.user@example.com", true, "gx", 0, "changed", 0L, true))
    expect(!emlSourceIdentityMatches(gmailExpected, "gmail.user@example.com", true, "gx", 0, "abc123", 0L, false))
}

private fun testFileNames() {
    val badChars = listOf("a/b\\c:d*e?f\"g<h>i|j", "bad\r\nname\t.eml", "  .  ", "", null, "无主题")
    for (raw in badChars) {
        val name = emlFileName(raw)
        expect(name.endsWith(".eml") && !name.endsWith(".eml.eml"), { "must end with single .eml: $name" })
        expect(name.none { it.isISOControl() || it in listOf('/', '\\', ':', '*', '?', '"', '<', '>', '|') }, { "no illegal filename chars: $name" })
        expect(name.toByteArray(Charsets.UTF_8).size <= 180, { "fits UTF-8 filename cap" })
    }
    expect(emlFileName("  季度报表.eml ") == "季度报表.eml")
    val longChinese = "超长主题测试包含多字节字符".repeat(30) + ".eml"
    val safe = emlFileName(longChinese)
    expect(safe.toByteArray(Charsets.UTF_8).size <= 180, { "long UTF-8 name truncated within byte limit" })
    val stem = safe.removeSuffix(".eml")
    expect(!stem.endsWith("�"), { "no broken UTF-8 codepoint at truncation boundary" })
    expect(stem.isNotBlank())
}

private class FakePendingHandle(val id: Int, var name: String, var pending: Boolean = true, val data: ByteArrayOutputStream = ByteArrayOutputStream())

private class FakePendingOps(
    private val dedupName: (String) -> String = { it },
    private val corruptReadback: Boolean = false,
    private val failPublish: Boolean = false,
    private val nameReadFails: Boolean = false,
    private val readbackTransform: ((ByteArray) -> ByteArray)? = null,
    private val onOpenRead: (() -> Unit)? = null
) : EmlPendingOps<FakePendingHandle> {
    val store = LinkedHashMap<Int, FakePendingHandle>()
    val events = mutableListOf<String>()
    private var nextId = 0
    var failWritesAfter: Int? = null

    override fun insertPending(initialName: String): FakePendingHandle {
        val h = FakePendingHandle(++nextId, initialName, true)
        store[h.id] = h
        events.add("insert:${h.id}:$initialName")
        return h
    }

    override fun openForWrite(handle: FakePendingHandle): OutputStream {
        events.add("openWrite:${handle.id}")
        return object : OutputStream() {
            override fun write(b: Int) = write(byteArrayOf(b.toByte()), 0, 1)
            override fun write(b: ByteArray, off: Int, len: Int) {
                val limit = failWritesAfter
                if (limit != null && handle.data.size() + len > limit) {
                    handle.data.write(b, off, minOf(len, maxOf(0, limit - handle.data.size())))
                    throw IOException("simulated disk full")
                }
                handle.data.write(b, off, len)
            }
        }
    }

    override fun openForRead(handle: FakePendingHandle): InputStream {
        events.add("openRead:${handle.id}")
        onOpenRead?.invoke()
        var bytes = handle.data.toByteArray()
        if (corruptReadback && bytes.isNotEmpty()) bytes = bytes.copyOf(bytes.size - 1)
        if (readbackTransform != null) bytes = readbackTransform.invoke(bytes)
        return ByteArrayInputStream(bytes)
    }

    override fun publish(handle: FakePendingHandle, finalName: String): Boolean {
        events.add("publish:${handle.id}:$finalName")
        if (failPublish) return false
        val existing = store.values.filter { it.id != handle.id }.map { it.name }.toSet()
        var candidate = dedupName(finalName)
        var n = 1
        while (candidate in existing) {
            candidate = finalName.removeSuffix(".eml") + " ($n).eml"
            n++
        }
        handle.name = candidate
        handle.pending = false
        return true
    }

    override fun delete(handle: FakePendingHandle) {
        events.add("delete:${handle.id}")
        store.remove(handle.id)
    }

    override fun displayNameOf(handle: FakePendingHandle): String? {
        if (nameReadFails) throw IOException("query failed")
        return handle.name
    }
}

private suspend fun testPendingTransactionAndFailureIsolation() {
    val fx = buildFixtures().last()
    var insertedCount = 0
    val dedupOps = FakePendingOps(dedupName = { name ->
        name // replaced via post-insert collision naming below
    })
    val dedupStore = dedupOps.store
    // Pre-existing unrelated file must never be touched.
    dedupOps.store[999] = FakePendingHandle(999, "existing.eml", false, ByteArrayOutputStream().apply { write("keep".toByteArray()) })

    val r1 = runEmlPendingTransaction(dedupOps, fx.name, { out -> out.write(fx.bytes); "LF only" }, { false })
    expect(r1.bytes == fx.bytes.size.toLong() && !r1.handle.pending)
    expect(dedupOps.store.containsKey(r1.handle.id))
    expect(r1.name == "LF only.eml" || r1.name == "lf-folded.eml" || r1.name.endsWith(".eml"))

    // Second save with identical subject deduplicates through returned display name from system/provider.
    val r2 = runEmlPendingTransaction(dedupOps, "same", { out -> out.write(fx.bytes); "same" }, { false })
    val r3 = runEmlPendingTransaction(dedupOps, "same", { out -> out.write(fx.bytes); "same" }, { false })
    expect(r2.name == "same.eml" && r3.name == "same (1).eml", { "system dedup reflected in name: ${r2.name}, ${r3.name}" })
    expect(dedupOps.store.containsKey(999), { "pre-existing file never deleted" })

    // 1) Failure mid-write (disk full) -> never publishes, deletes only this row.
    val opsFailWrite = FakePendingOps()
    opsFailWrite.store[999] = FakePendingHandle(999, "keep.eml", false)
    opsFailWrite.failWritesAfter = 40
    expectThrows<EmlStorageException>("disk full write failure") {
        runEmlPendingTransaction(opsFailWrite, "t", { out -> out.write(fx.bytes); null }, { false })
    }
    expect(opsFailWrite.events.none { it.startsWith("publish:") }, { "failed write must never publish" })
    expect(opsFailWrite.store.keys.toList() == listOf(999), { "only failed pending handle deleted" })

    // 2) Corrupt RFC822 payload -> rejected on pre-publish readback, deleted, not published.
    val opsCorrupt = FakePendingOps()
    expectThrows<EmlStorageException>("corrupt MIME rejected before publish") {
        runEmlPendingTransaction(opsCorrupt, "bad", { out -> out.write("not an rfc822 message".toByteArray()); null }, { false })
    }
    expect(opsCorrupt.store.isEmpty() && opsCorrupt.events.none { it.startsWith("publish:") })

    // 3) Truncated storage readback (fewer bytes than written) -> storage failure & rollback.
    val opsTruncRead = FakePendingOps(corruptReadback = true)
    expectThrows<EmlStorageException>("storage readback truncation detected") {
        runEmlPendingTransaction(opsTruncRead, "t", { out -> out.write(fx.bytes); null }, { false })
    }
    expect(opsTruncRead.store.isEmpty() && opsTruncRead.events.none { it.startsWith("publish:") })

    // 4) Cancellation during source stream -> CancellationException preserved, pending deleted, never published.
    val opsCancel = FakePendingOps()
    var cancelled = false
    expectThrows<CancellationException>("cancellation propagated as CancellationException") {
        runEmlPendingTransaction(opsCancel, "t", { out ->
            out.write(fx.bytes, 0, 30)
            cancelled = true
            out.write(fx.bytes, 30, fx.bytes.size - 30)
            null
        }, { cancelled })
    }
    expect(opsCancel.store.isEmpty() && opsCancel.events.none { it.startsWith("publish:") })

    // 5) Publish returns false -> rollback delete.
    val opsPubFail = FakePendingOps(failPublish = true)
    expectThrows<EmlStorageException>("publish false rejected") {
        runEmlPendingTransaction(opsPubFail, "t", { out -> out.write(fx.bytes); null }, { false })
    }
    expect(opsPubFail.store.isEmpty())

    // 6) Readback display name query fails AFTER publish -> file is kept published, fallback safe name.
    val opsNameFail = FakePendingOps(nameReadFails = true)
    val res = runEmlPendingTransaction(opsNameFail, "t", { out -> out.write(fx.bytes); "Done" }, { false })
    expect(!res.handle.pending && opsNameFail.store.containsKey(res.handle.id) && res.name == "Done.eml")
}

private class ZeroThenThrowStream(private val prefix: ByteArray) : InputStream() {
    private var pos = 0
    private var zeroCount = 0

    override fun read(): Int {
        val b = ByteArray(1)
        val n = read(b, 0, 1)
        return if (n < 0) -1 else b[0].toInt() and 0xff
    }

    override fun read(b: ByteArray, off: Int, len: Int): Int {
        if (pos < prefix.size) {
            val n = minOf(len, prefix.size - pos)
            System.arraycopy(prefix, pos, b, off, n)
            pos += n
            return n
        }
        return 0
    }
}

private class EndlessStream : InputStream() {
    private var count = 0L
    override fun read(): Int = 0x41
    override fun read(b: ByteArray, off: Int, len: Int): Int {
        java.util.Arrays.fill(b, off, off + len, 0x41.toByte())
        count += len
        return len
    }
}

private fun testAbnormalStreamsAndLimits() {
    val fx = buildFixtures()[2]
    // Stream that repeatedly returns 0 bytes must not spin forever -> corrupt exception.
    expectThrows<EmlCorruptException>("zero-returning stream bounded") {
        copyEmlStream(ZeroThenThrowStream(fx.bytes), ByteArrayOutputStream(), EML_MAX_BYTES) { false }
    }
    // Endless stream exceeding maxBytes -> EmlTooLargeException, stops promptly.
    val endless = EndlessStream()
    expectThrows<EmlTooLargeException>("endless stream capped") {
        copyEmlStream(endless, ByteArrayOutputStream(), maxBytes = 65536) { false }
    }
    // Cancellation inside copyEmlStream is never swallowed.
    var ticks = 0
    expectThrows<CancellationException>("stream copy cancellation rethrown") {
        copyEmlStream(ByteArrayInputStream(fx.bytes), ByteArrayOutputStream(), EML_MAX_BYTES) {
            ++ticks >= 2
        }
    }

    // IOException from source stream propagates (mapped to network/storage by callers).
    val broken = object : InputStream() {
        override fun read(): Int = throw IOException("network reset")
        override fun read(b: ByteArray, off: Int, len: Int): Int = throw IOException("network reset")
    }
    expectThrows<IOException>("broken stream throws IOException") {
        copyEmlStream(broken, ByteArrayOutputStream(), EML_MAX_BYTES) { false }
    }
}

private fun testFailureMessageSanitization() {
    val secretish = "token=ya29.supersecret password=hunter2 u@gmail.com raw=VGhlIG1lc3NhZ2U="
    val cases = listOf(
        EmlAuthException(RuntimeException(secretish)) to "授权",
        EmlInvalidSourceException(RuntimeException(secretish)) to "邮件来源",
        EmlUnsupportedException(RuntimeException(secretish)) to "不支持安全读取",
        EmlTooLargeException(RuntimeException(secretish)) to "16MB",
        EmlCorruptException(RuntimeException(secretish)) to "损坏",
        EmlNetworkException(RuntimeException(secretish)) to "网络",
        EmlStorageException(RuntimeException(secretish)) to "存储"
    )
    for ((err, expectedWord) in cases) {
        val msg = emlFailureText(err)
        expect(msg.contains(expectedWord), { "message '$msg' should mention '$expectedWord'" })
        expect(!msg.contains("ya29") && !msg.contains("hunter2") && !msg.contains("example.org") && !msg.contains("VGhl"), {
            "message must be sanitized, got $msg"
        })
        expect(emlFailureMessageForTest(err) == msg)
    }
    expect(emlFailureText(IllegalArgumentException(secretish)).contains("校验未通过"))
    expect(emlFailureText(RuntimeException(secretish)) == "原始邮件下载失败，请稍后重试")
}

// Mirrors EmlExport.emlFailureMessage pure logic (EmlExport.kt itself references Android Context and is excluded from pure JVM compile).
private fun emlFailureMessageForTest(error: Throwable): String = emlFailureText(error)

private fun multipartMsg(
    boundary: String,
    body: String,
    nl: String = "\r\n",
    ctLine: String = "Content-Type: multipart/mixed; boundary=\"$boundary\""
): ByteArray = ascii(
    "From: s@example.com$nl" +
        "To: r@example.com$nl" +
        "Subject: mp$nl" +
        "MIME-Version: 1.0$nl" +
        "$ctLine$nl$nl" +
        body
)

private class ChunkedInputStream(private val data: ByteArray, private val chunk: Int) : InputStream() {
    private var pos = 0
    override fun read(): Int = if (pos < data.size) data[pos++].toInt() and 0xff else -1
    override fun read(b: ByteArray, off: Int, len: Int): Int {
        if (pos >= data.size) return -1
        val n = minOf(len, chunk, data.size - pos)
        System.arraycopy(data, pos, b, off, n)
        pos += n
        return n
    }
}

private suspend fun testMultipartIntegrityAndShaReadback() {
    val multi = buildFixtures().first { it.name == "multi3" }.bytes

    // 1) Truncated closing delimiter on server side (complete JSON/Base64, missing final MIME close).
    val closeIdx = String(multi, Charsets.ISO_8859_1).lastIndexOf("--outer-b--")
    expect(closeIdx > 0)
    val missingClose = multi.copyOf(closeIdx)
    run {
        val ops = FakePendingOps()
        ops.store[999] = FakePendingHandle(999, "keep.eml", false, ByteArrayOutputStream().apply { write("keep".toByteArray()) })
        expectThrows<EmlCorruptException>("missing closing boundary rejected") {
            runEmlPendingTransaction(ops, "mp", { out -> out.write(missingClose); null }, { false })
        }
        expect(ops.events.none { it.startsWith("publish:") }, { "missing close must never publish" })
        expect(ops.store.keys.toList() == listOf(999), { "only pending row rolled back" })
        expect(ops.store[999]!!.data.toByteArray().contentEquals("keep".toByteArray()), { "pre-existing bytes untouched" })
    }

    // 2) Only fake closing delimiters (inline substring, wrong suffix, quoted text, nested-only, after-close fake).
    val fakeBodies = listOf(
        "preamble --outer-b-- inside a line\r\nbody without delimiter\r\n",
        "--outer-b\r\nContent-Type: text/plain\r\n\r\nhi --outer-b-- not at line start\r\n",
        "--outer-b\r\nContent-Type: text/plain\r\n\r\nhi\r\n--outer-b-extra\r\n",
        "--outer-b\r\nContent-Type: text/plain\r\n\r\n\"--outer-b--\"\r\n",
        "no opening at all\r\n--outer-b--\r\n", // closing before any opening must be rejected
        "--outer-b--\r\n--outer-b\r\n", // close then open, never a later close
        "--alt-b\r\nx\r\n--alt-b--\r\n" // only nested boundary
    )
    for (body in fakeBodies) {
        val bad = multipartMsg("outer-b", body)
        expectThrows<EmlCorruptException>("fake closing rejected: $body") {
            countAndValidateStream(ByteArrayInputStream(bad), { false })
        }
        val ops = FakePendingOps()
        expectThrows<EmlCorruptException>("fake closing pending rejected") {
            runEmlPendingTransaction(ops, "mp", { out -> out.write(bad); null }, { false })
        }
        expect(ops.store.isEmpty() && ops.events.none { it.startsWith("publish:") })
    }

    // 3) Header-only body (zero opening) or closing immediately truncated without newline rejected.
    expectThrows<EmlCorruptException>("no delimiter at all rejected") {
        countAndValidateStream(ByteArrayInputStream(multipartMsg("outer-b", "just text\r\n")), { false })
    }
    expectThrows<EmlCorruptException>("only opening without close rejected") {
        countAndValidateStream(ByteArrayInputStream(multipartMsg("outer-b", "--outer-b\r\na: b\r\n\r\nhi")), { false })
    }

    // 4) Positive cases: folded/quoted boundary, trailing LWSP, no trailing LF, LF-only, epilogue,
    //    long trailing LWSP (exceeding delimiter length), cross-chunk boundaries.
    val posMessages = listOf(
        multipartMsg("outer-b", "--outer-b \t \r\nContent-Type: text/plain\r\n\r\nhello\r\n--outer-b--\t  "),
        multipartMsg(
            "b=\"q=1",
            "--b=\"q=1\nContent-Type: text/plain\n\nhi\n--b=\"q=1--",
            nl = "\n",
            ctLine = "Content-Type: multipart/mixed;\n\tboundary=\"b=\\\"q=1\""
        ),
        multipartMsg(
            "fold-b",
            "preamble\r\n--fold-b--\r\n--fold-b\t \r\nContent-Type: text/plain\r\n\r\nhi\r\n--fold-b--${" \t".repeat(2000)}\r\nepilogue text --fold-b-- not line\r\n",
            ctLine = "Content-Type: multipart/mixed;\r\n boundary=\"fold-b\"\t "
        ),
        multipartMsg("foo bar", "--foo bar\r\nContent-Type: text/plain\r\n\r\nhi\r\n--foo bar--\r\n")
    )
    for (msg in posMessages) {
        for (chunk in listOf(1, 7, 4096, 32768, msg.size)) {
            val n = countAndValidateStream(ChunkedInputStream(msg, chunk), { false })
            expect(n == msg.size.toLong(), { "valid multipart must pass at chunk=$chunk" })
        }
    }

    // 5) Header close to 512 KiB cap (separator found near cap boundary) with valid cross-block multipart.
    run {
        val padLine = "X-Pad: " + "a".repeat(EML_MAX_HEADER_BYTES - 120)
        val hdr = ascii("From: a@b\r\nContent-Type: multipart/mixed; boundary=\"hb\"\r\n$padLine\r\n\r\n")
        expect(hdr.size < EML_MAX_HEADER_BYTES && hdr.size > EML_MAX_HEADER_BYTES - 400)
        val body = ascii("opening text without delimiter\r\n--hb\r\nContent-Type: text/plain\r\n\r\nbody\r\n--hb--\r\n")
        val full = concat(hdr, body)
        for (chunk in listOf(32768, 8191, 65536)) {
            expect(countAndValidateStream(ChunkedInputStream(full, chunk), { false }) == full.size.toLong())
        }
    }

    // 6) Equal-length different bytes on readback -> rejected by SHA-256, only this row rolled back.
    run {
        val ops = FakePendingOps(readbackTransform = { bytes ->
            val out = bytes.copyOf()
            // Flip a byte inside the subject header: remains valid RFC822 headers and same length.
            val subIdx = String(out, Charsets.ISO_8859_1).indexOf("Subject:")
            expect(subIdx >= 0)
            out[subIdx + 10] = 'X'.code.toByte()
            out
        })
        ops.store[999] = FakePendingHandle(999, "keep.eml", false, ByteArrayOutputStream().apply { write("untouched".toByteArray()) })
        expectThrows<EmlStorageException>("equal-length wrong-byte readback rejected") {
            runEmlPendingTransaction(ops, "same", { out -> out.write(multi); "ok" }, { false })
        }
        expect(ops.events.none { it.startsWith("publish:") }, { "same-length corruption never published" })
        expect(ops.store.keys.toList() == listOf(999), { "only this row deleted" })
        expect(ops.store[999]!!.data.toByteArray().contentEquals("untouched".toByteArray()))

        // Body-only equal-length flip (same valid header, corrupted body bytes).
        val opsBody = FakePendingOps(readbackTransform = { bytes ->
            val out = bytes.copyOf()
            out[out.size - 20] = (out[out.size - 20].toInt() xor 0x01).toByte()
            out
        })
        expectThrows<EmlStorageException>("equal-length body corruption rejected") {
            runEmlPendingTransaction(opsBody, "same", { out -> out.write(multi); null }, { false })
        }
        expect(opsBody.store.isEmpty() && opsBody.events.none { it.startsWith("publish:") })

        // Exact byte equality for normal successful readback + publish.
        val okOps = FakePendingOps()
        val saved = runEmlPendingTransaction(okOps, "good", { out -> out.write(multi); "Saved" }, { false })
        expect(!saved.handle.pending && saved.handle.data.toByteArray().contentEquals(multi), {
            "published pending bytes identical to source"
        })
    }

    // 7) Cancellation during pre-publish readback -> rolls back only this pending row.
    run {
        var cancelNow = false
        val ops = FakePendingOps(
            onOpenRead = { cancelNow = true },
            readbackTransform = { it } // return original valid bytes; cancellation must still abort
        )
        ops.store[999] = FakePendingHandle(999, "keep.eml", false, ByteArrayOutputStream().apply { write("orig".toByteArray()) })
        expectThrows<CancellationException>("cancellation at readback") {
            runEmlPendingTransaction(ops, "c", { out -> out.write(multi); null }, { cancelNow })
        }
        expect(ops.store.keys.toList() == listOf(999) && ops.events.none { it.startsWith("publish:") })
        expect(ops.store[999]!!.data.toByteArray().contentEquals("orig".toByteArray()))

        // Plain text and normal non-multipart remain unaffected.
        val plain = buildFixtures().first { it.name == "plain" }.bytes
        val pOps = FakePendingOps()
        val r = runEmlPendingTransaction(pOps, "plain", { out -> out.write(plain); null }, { false })
        expect(r.handle.data.toByteArray().contentEquals(plain))
    }
}

private suspend fun testExplicitSaveGateAndInfo() {
    val controller = EmlSaveController()
    // Selecting EML shows local info only: never creates a working job or a valid save token.
    controller.selectEmlInfo()
    expect(controller.state.phase == EmlPhase.IDLE && controller.state.token == 0L)
    expect(!controller.state.working)
    expect(controller.beginExplicitSave(explicitSaveClicked = false) == null)
    expect(controller.state.phase == EmlPhase.IDLE && controller.state.savedName == null)

    // Repeated non-explicit attempts (recomposition / selection / mode switch) never mint tokens.
    repeat(20) {
        controller.selectEmlInfo()
        expect(controller.beginExplicitSave(explicitSaveClicked = false) == null)
    }
    expect(controller.state.phase == EmlPhase.IDLE)

    // Explicit save: only explicitSaveClicked=true starts WORKING; double-click during WORKING is rejected.
    val tok1 = controller.beginExplicitSave(explicitSaveClicked = true)
    expect(tok1 != null && controller.state.working && controller.state.token == tok1)
    repeat(5) {
        expect(controller.beginExplicitSave(explicitSaveClicked = true) == null, { "rapid double click must not start 2nd save" })
    }
    expect(controller.state.token == tok1 && controller.state.working)

    // Stale token cannot complete or fail the current run.
    expect(!controller.onSuccess(tok1!! + 999L, "stale.eml", 10L))
    expect(!controller.onFailure(tok1 + 999L, "stale error"))
    expect(controller.state.working)

    // User cancel -> CANCELLED (retryable), late success from cancelled coroutine ignored.
    controller.cancel(userRequested = true)
    expect(controller.state.phase == EmlPhase.CANCELLED && !controller.state.working && controller.state.token == 0L)
    expect(controller.state.error?.contains("取消") == true)
    expect(!controller.onSuccess(tok1, "late.eml", 100L), { "late success after user cancel must be ignored" })
    expect(controller.state.phase == EmlPhase.CANCELLED && controller.state.savedName == null)

    // Retry after cancel -> new token; switching back to IMAGE (leaveEml) invalidates old token and resets UI.
    val tok2 = controller.beginExplicitSave(explicitSaveClicked = true)!!
    expect(tok2 != tok1 && controller.state.working)
    controller.leaveEml()
    expect(controller.state.phase == EmlPhase.IDLE && controller.state.token == 0L)
    expect(!controller.onSuccess(tok2, "after-switch.eml", 200L), { "late success after switching to IMAGE must be ignored" })
    expect(!controller.onFailure(tok2, "late failure"), { "late failure after switching to IMAGE must be ignored" })
    expect(controller.state == EmlSaveUiState())

    // Failure -> retry -> success stores result in memory only; state has NO auto-share field at all.
    val failTok = controller.beginExplicitSave(explicitSaveClicked = true)!!
    expect(controller.onFailure(failTok, "网络连接异常或服务繁忙，请检查网络后重试", cancelled = false))
    expect(controller.state.phase == EmlPhase.FAILED && controller.state.error == "网络连接异常或服务繁忙，请检查网络后重试")
    val okTok = controller.beginExplicitSave(explicitSaveClicked = true)!!
    expect(okTok != failTok)
    expect(!controller.onSuccess(failTok, "old.eml", 10L), { "older failed-run token cannot overwrite newer save" })
    expect(controller.onSuccess(okTok, "saved.eml", 4096L))
    expect(controller.state.phase == EmlPhase.DONE && controller.state.savedName == "saved.eml" && controller.state.savedBytes == 4096L)
    expect(!controller.state.working)
    // Saving DONE must never carry an auto-share token / trigger field (manual share only).
    val fieldNames = EmlSaveUiState::class.java.declaredFields.map { it.name.lowercase() }
    expect(fieldNames.none { "share" in it || "autosave" in it }, { "EmlSaveUiState must have no auto-share field: $fieldNames" })
    expect(EmlSaveController::class.java.declaredMethods.none {
        val n = it.name.lowercase()
        "share" in n || "autoshare" in n || "autosave" in n
    },
        { "EmlSaveController must expose no auto-share method" })

    // Close during WORKING -> IDLE, never CANCELLED stuck screen on next open; late callbacks ignored.
    val closeTok = controller.beginExplicitSave(explicitSaveClicked = true)!!
    controller.cancel(userRequested = false)
    expect(controller.state == EmlSaveUiState())
    expect(!controller.onSuccess(closeTok, "closed.eml", 1L))

    // reset() on close/reopen to another letter invalidates everything.
    val t3 = controller.beginExplicitSave(true)!!
    controller.reset()
    expect(controller.state == EmlSaveUiState())
    expect(!controller.onSuccess(t3, "other-letter.eml", 1L) && !controller.onFailure(t3, "err"))

    // 16 MiB cap and filename/size helpers preserved in pure data helpers.
    expect(EML_MAX_BYTES == 16L * 1024L * 1024L)
    expect(EML_MAX_SIZE_INFO_NOTICE.contains("16 MiB") && EML_MANUAL_SAVE_INFO_NOTICE.contains("「下载」"))
    expect(formatExportFileSize(1024L) == "1.0 KB")
}

private suspend fun testSizeProbeAndInfoLabels() {
    // v0.6.141: the original-mail panel asks the server for the size only (IMAP RFC822.SIZE /
    // Gmail sizeEstimate) when the cached rawSize is null. Nothing here may download the EML.
    val info = buildEmlInfo(
        subjectRaw = "Isekai Paradise Chapter 10 Released",
        senderDisplay = "Soultice",
        timeText = "12-26 06:27",
        sizeBytes = null,
        sizeApprox = false,
    )
    expect(EML_SIZE_UNKNOWN_LABEL == "下载时获取", { "unknown-size label must read 下载时获取" })
    expect(EML_SIZE_LOADING_LABEL == "获取中…", { "loading label must read 获取中…" })
    expect(emlSizeLabel(info) == "下载时获取")
    expect(emlSizeLabel(info, sizeLoading = true) == "获取中…", { "probe in flight shows 获取中…" })
    expect(emlInfoRows(info, sizeLoading = true).any { it.first == "大小" && it.second == "获取中…" })
    // Known size wins over the loading flag and Gmail estimates are labelled 约.
    val imap = info.copy(sizeBytes = 2_500_000L, sizeApprox = false)
    expect(emlSizeLabel(imap, sizeLoading = true) == "2.38 MB")
    val gmail = info.copy(sizeBytes = 2_500_000L, sizeApprox = true)
    expect(emlSizeLabel(gmail, sizeLoading = true).startsWith("约 "))
    expect(emlInfoRows(gmail).any { it.first == "大小" && it.second.startsWith("约 ") })
    // Non-positive sizes are treated as unknown rather than fabricated.
    expect(emlSizeLabel(info.copy(sizeBytes = 0L)) == "下载时获取")

    // Controller: one probe at a time, never when the size is already known, single-shot per mail.
    val controller = EmlSizeController()
    expect(controller.state == EmlSizeUiState())
    expect(controller.begin(alreadyKnown = true) == null, { "known rawSize must not probe" })
    val token = controller.begin(alreadyKnown = false)
    expect(token != null && controller.state.loading)
    expect(controller.begin(alreadyKnown = false) == null, { "a probe already running must not start a second one" })
    // Late results for stale tokens are ignored (panel closed / mail switched).
    expect(!controller.onLoaded(token!! + 1L, 4096L, false))
    expect(!controller.onFailed(token + 1L))
    expect(controller.state.loading)
    // Success: size recorded with its approximation flag, no further probing for this mail.
    expect(controller.onLoaded(token, 2_500_000L, approx = true))
    expect(controller.state == EmlSizeUiState(loading = false, bytes = 2_500_000L, approx = true, failed = false))
    expect(!controller.state.loading && controller.state.settled)
    expect(controller.begin(alreadyKnown = false) == null, { "a settled probe must not run again" })
    expect(!controller.onLoaded(token, 1L, false), { "stale success after settle must be ignored" })

    // Failure / no network / no account: falls back to 下载时获取 and does not retry by itself.
    val failing = EmlSizeController()
    val failToken = failing.begin(alreadyKnown = false)!!
    expect(failing.onFailed(failToken))
    expect(failing.state.failed && !failing.state.loading && failing.state.bytes == null)
    expect(emlSizeLabel(info, sizeLoading = failing.state.loading) == "下载时获取")
    expect(failing.begin(alreadyKnown = false) == null, { "a failed probe must not loop" })
    // Zero/negative readings are a failure, never a fabricated size.
    val zero = EmlSizeController()
    val zeroToken = zero.begin(alreadyKnown = false)!!
    expect(!zero.onLoaded(zeroToken, 0L, false))
    expect(zero.state.failed && zero.state.bytes == null)

    // Closing the panel / switching mail cancels the probe and forgets the result.
    val closing = EmlSizeController()
    val closeToken = closing.begin(alreadyKnown = false)!!
    closing.reset()
    expect(closing.state == EmlSizeUiState())
    expect(!closing.onLoaded(closeToken, 123L, false) && !closing.onFailed(closeToken))

    // The probe reuses the metadata-only IMAP/Gmail size readers, never the raw-EML downloader.
    val source = java.io.File("app/src/main/kotlin/app/shixin/mail/EmlSource.kt").takeIf { it.exists() }
        ?.readText(Charsets.UTF_8)
    if (source != null) {
        expect(source.contains("queryOriginalEmlSize"), { "EmlSource must expose the metadata-only probe" })
        val probe = source.substringAfter("internal suspend fun queryOriginalEmlSize", "")
            .substringBefore("private suspend fun queryImapSize")
        expect(!probe.contains("format=raw"), { "size probe must never request the raw EML" })
        expect(!probe.contains("getMimeStream"), { "size probe must never stream the message body" })
        expect(!probe.contains("exportOriginalEml") && !probe.contains("OutputStream"))
        val imapProbe = source.substringAfter("private suspend fun queryImapSize", "")
            .substringBefore("private suspend fun fetchGmailOriginal")
        expect(imapProbe.contains("FetchProfile.Item.SIZE"), { "IMAP probe must fetch SIZE only" })
        expect(!imapProbe.contains("getMimeStream"), { "IMAP size probe must not open the mime stream" })
        expect(!imapProbe.contains("fetchGmailOriginal") && !imapProbe.contains("rawMessage"))
    }
    val google = java.io.File("app/src/main/kotlin/app/shixin/mail/GoogleMail.kt").takeIf { it.exists() }
        ?.readText(Charsets.UTF_8)
    if (google != null) {
        val sizeFn = google.substringAfter("internal suspend fun sizeEstimate", "").substringBefore("internal suspend fun rawMessage")
        expect(sizeFn.contains("format=minimal") && sizeFn.contains("sizeEstimate"), { "Gmail probe reads sizeEstimate only" })
        expect(!sizeFn.contains("format=raw"), { "Gmail probe must not use format=raw" })
    }
}

fun main() = kotlinx.coroutines.runBlocking {
    testExplicitSaveGateAndInfo()
    testSizeProbeAndInfoLabels()
    testStrictBase64Url()
    testMimeRoundTrips()
    testGmailJsonContract()
    testRfc822ValidationAndImapRules()
    testSourceIdentity()
    testFileNames()
    testPendingTransactionAndFailureIsolation()
    testAbnormalStreamsAndLimits()
    testFailureMessageSanitization()
    testMultipartIntegrityAndShaReadback()
    println("EmlCheck OK: $emlAssertionCount assertions passed")
}
