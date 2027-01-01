package app.shixin.mail

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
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

class AttachmentTransferTest {
    @Test
    fun mimeTreeBudgetAccepts256NodesAndDepth10Only() {
        fun leaf() = javax.mail.internet.MimeBodyPart().apply { setText("body") }
        fun branch(children: List<javax.mail.BodyPart>) = javax.mail.internet.MimeBodyPart().apply {
            setContent(javax.mail.internet.MimeMultipart("mixed").apply { children.forEach { addBodyPart(it) } })
            setHeader("Content-Type", "multipart/mixed")
        }
        assertTrue(imapFiles(branch(List(255) { leaf() }), "s").isEmpty())
        assertThrows(FileLimit::class.java) { imapFiles(branch(List(256) { leaf() }), "s") }
        fun deep(depth: Int): Part {
            var part: javax.mail.BodyPart = leaf()
            repeat(depth) { part = branch(listOf(part)) }
            return part
        }
        assertTrue(imapFiles(deep(10), "s").isEmpty())
        assertThrows(FileLimit::class.java) { imapFiles(deep(11), "s") }
    }

    @Test
    fun mimeWrongMultipartContentIsUnavailableNotClassCast() {
        val root = object : javax.mail.internet.MimeBodyPart() {
            override fun isMimeType(mimeType: String): Boolean = mimeType == "multipart/*"
            override fun getContent(): Any = "not a multipart"
        }
        assertThrows(FileUnavailable::class.java) { imapFiles(root, "s") }
    }

    @Test
    fun decodedMimeUnknownSizeAcceptsExactCapAndRejectsExtraByte() {
        val payload = ByteArray(13) { (it * 17).toByte() }
        val root = atMimeRoot(payload, byteArrayOf())
        val target = imapFiles(root, "s").single { it.name == "nested.bin" }
        assertArrayEquals(payload, imapFileBytes(root, target, "s", payload.size))
        assertThrows(FileLimit::class.java) { imapFileBytes(root, target, "s", payload.size - 1) }
        assertThrows(FileLimit::class.java) { imapFileBytes(root, target, "s", -1) }
        assertThrows(FileUnavailable::class.java) { imapFileBytes(root, target.copy(path = listOf(-1)), "s", 20) }
        assertThrows(FileUnavailable::class.java) { imapFileBytes(root, target.copy(path = List(11) { 0 }), "s", 20) }
    }

    @Test
    fun readCappedUsesProductionCopyContractForBoundaryAndBrokenReads() {
        assertArrayEquals(byteArrayOf(1, 2, 3), AtChunkedInput(byteArrayOf(1, 2, 3), 1).readCapped(3))
        assertThrows(FileLimit::class.java) { ByteArrayInputStream(byteArrayOf(1)).readCapped(0) }
        assertThrows(FileUnavailable::class.java) { AtZeroInput(byteArrayOf()).readCapped(1) }
        val broken = object : InputStream() {
            override fun read(): Int = 0
            override fun read(b: ByteArray, off: Int, len: Int): Int = len + 1
        }
        assertThrows(FileUnavailable::class.java) { broken.readCapped(100_000) }
    }

    @Test
    fun copiesShortReadsUpToExactCapWithCumulativeProgress() {
        val payload = ByteArray(10_000) { ((it * 13 + 7) and 0xff).toByte() }
        val chunk = 777
        val out = ByteArrayOutputStream()
        val progress = mutableListOf<Long>()
        var checks = 0
        val total = streamAttachment(
            AtChunkedInput(payload, chunk),
            payload.size,
            out,
            { checks++ },
            { progress.add(it) }
        )
        assertEquals(payload.size.toLong(), total)
        assertArrayEquals(payload, out.toByteArray())
        val expected = mutableListOf<Long>()
        var sum = 0L
        while (sum < payload.size.toLong()) {
            sum += minOf(chunk.toLong(), payload.size.toLong() - sum)
            expected.add(sum)
        }
        assertEquals(expected, progress)
        assertTrue(checks > 0)
    }

    @Test
    fun enforcesActualCapAtAndOverLimit() {
        val overflowOut = ByteArrayOutputStream()
        assertThrows(FileLimit::class.java) {
            streamAttachment(ByteArrayInputStream(ByteArray(33)), 32, overflowOut, {}, {})
        }
        assertTrue(overflowOut.size() <= 32)

        val largeOut = ByteArrayOutputStream()
        assertThrows(FileLimit::class.java) {
            streamAttachment(ByteArrayInputStream(ByteArray(100_001)), 100_000, largeOut, {}, {})
        }
        assertTrue(largeOut.size() <= 100_000)

        val zeroCapOut = ByteArrayOutputStream()
        assertThrows(FileLimit::class.java) {
            streamAttachment(ByteArrayInputStream(ByteArray(1)), 0, zeroCapOut, {}, {})
        }
        assertEquals(0, zeroCapOut.size())
        assertThrows(FileLimit::class.java) {
            streamAttachment(ByteArrayInputStream(ByteArray(1)), -1, ByteArrayOutputStream(), {}, {})
        }
    }

    @Test
    fun acceptsEmptyInputAndReportsZero() {
        val out = ByteArrayOutputStream()
        val progress = mutableListOf<Long>()
        var checks = 0
        val total = streamAttachment(
            ByteArrayInputStream(ByteArray(0)), 0, out, { checks++ }, { progress.add(it) }
        )
        assertEquals(0L, total)
        assertEquals(0, out.size())
        assertTrue(progress.isEmpty())
        assertTrue(checks > 0)

        val out2 = ByteArrayOutputStream()
        val total2 = streamAttachment(ByteArrayInputStream(ByteArray(0)), 10, out2, {}, {})
        assertEquals(0L, total2)
        assertEquals(0, out2.size())
    }

    @Test
    fun treatsZeroLengthReadAsUnavailable() {
        val partial = ByteArrayOutputStream()
        assertThrows(FileUnavailable::class.java) {
            streamAttachment(AtZeroInput(ByteArray(40)), 100, partial, {}, {})
        }
        assertTrue(partial.size() <= 100)

        assertThrows(FileUnavailable::class.java) {
            streamAttachment(AtZeroInput(ByteArray(0)), 100, ByteArrayOutputStream(), {}, {})
        }
    }

    @Test
    fun cancellationStopsBeforeNextChunkAndBeforeAnyRead() {
        val cancel = CancellationException("cancel")
        val out = ByteArrayOutputStream()
        val seen = assertThrows(CancellationException::class.java) {
            streamAttachment(
                AtChunkedInput(ByteArray(100), 7), 100, out,
                { if (out.size() >= 7) throw cancel },
                {}
            )
        }
        assertSame(cancel, seen)
        assertEquals(7, out.size())

        val never = ByteArrayOutputStream()
        assertThrows(CancellationException::class.java) {
            streamAttachment(ByteArrayInputStream(ByteArray(10)), 10, never, { throw cancel }, {})
        }
        assertEquals(0, never.size())
    }

    @Test
    fun outputFailurePropagatesAndKeepsDestinationOpen() {
        val destination = AtFailingOutput(4)
        val progress = mutableListOf<Long>()
        val error = assertThrows(IOException::class.java) {
            streamAttachment(
                AtChunkedInput(ByteArray(20) { 1 }, 4),
                20,
                destination,
                {},
                { progress.add(it) }
            )
        }
        assertEquals("destination failed", error.message)
        assertEquals(4, destination.accepted)
        assertEquals(4, destination.bytes().size)
        assertEquals(listOf(4L), progress)
        assertEquals(0, destination.closeCalls)
    }

    @Test
    fun imapStreamRoundTripsNestedMimeAttachment() {
        val nested = ByteArray(70_003) { ((it * 37 + 11) and 0xff).toByte() }
        val note = "note payload".toByteArray(Charsets.US_ASCII)
        val root = atMimeRoot(nested, note)
        val source = "imap:INBOX:7"
        val target = imapFiles(root, source).single { it.name == "nested.bin" }
        assertEquals(listOf(1, 1), target.path)

        val out = ByteArrayOutputStream()
        val progress = mutableListOf<Long>()
        val total = imapFileStream(root, target, source, nested.size, out, {}, { progress.add(it) })
        assertEquals(nested.size.toLong(), total)
        assertArrayEquals(nested, out.toByteArray())
        assertTrue(progress.isNotEmpty())
        assertEquals(total, progress.last())
        assertTrue(progress.zipWithNext().all { (a, b) -> b > a })
    }

    @Test
    fun imapStreamEnforcesExactCap() {
        val nested = ByteArray(40_000) { ((it * 7 + 3) and 0xff).toByte() }
        val root = atMimeRoot(nested, "note".toByteArray(Charsets.US_ASCII))
        val source = "imap:INBOX:9"
        val target = imapFiles(root, source).single { it.name == "nested.bin" }

        val exactOut = ByteArrayOutputStream()
        val total = imapFileStream(root, target, source, nested.size, exactOut, {}, {})
        assertEquals(nested.size.toLong(), total)
        assertArrayEquals(nested, exactOut.toByteArray())

        val overOut = ByteArrayOutputStream()
        assertThrows(FileLimit::class.java) {
            imapFileStream(root, target, source, nested.size - 1, overOut, {}, {})
        }
        assertTrue(overOut.size() <= nested.size - 1)
    }

    @Test
    fun imapStreamRejectsSourceMismatchAndWrongPath() {
        val root = atMimeRoot(ByteArray(100) { it.toByte() }, "note".toByteArray(Charsets.US_ASCII))
        val source = "imap:INBOX:8"
        val target = imapFiles(root, source).single { it.name == "nested.bin" }
        val out = ByteArrayOutputStream()

        assertThrows(FileUnavailable::class.java) {
            imapFileStream(root, target.copy(source = "imap:OTHER"), source, target.size.toInt(), out, {}, {})
        }
        assertThrows(FileUnavailable::class.java) {
            imapFileStream(root, target.copy(path = listOf(0)), source, target.size.toInt(), out, {}, {})
        }
        assertThrows(FileUnavailable::class.java) {
            imapFileStream(root, target.copy(name = "other.bin"), source, target.size.toInt(), out, {}, {})
        }
        assertEquals(0, out.size())
    }

    @Test
    fun imapStreamHonoursCancellation() {
        val nested = ByteArray(70_003) { ((it * 29 + 5) and 0xff).toByte() }
        val root = atMimeRoot(nested, "note".toByteArray(Charsets.US_ASCII))
        val source = "imap:INBOX:10"
        val target = imapFiles(root, source).single { it.name == "nested.bin" }
        val out = ByteArrayOutputStream()
        val cancel = CancellationException("cancel")
        val seen = assertThrows(CancellationException::class.java) {
            imapFileStream(
                root, target, source, nested.size, out,
                { if (out.size() >= 1) throw cancel },
                {}
            )
        }
        assertSame(cancel, seen)
        assertTrue(out.size() in 1 until nested.size)
    }

    @Test
    fun onlyExactProviderSizeIsRejectedBeforeDownload() {
        val cap = 12 * 1024 * 1024
        assertTrue(providerSizeWithinCap(cap.toLong(), cap, true))
        assertFalse(providerSizeWithinCap(cap + 1L, cap, true))
        // IMAP: base64-encoded size may exceed the cap while decoded bytes fit; only the stream limits.
        assertTrue(providerSizeWithinCap(cap + 1L, cap, false))
        assertTrue(providerSizeWithinCap(20L * 1024 * 1024, cap, false))
        assertFalse(providerSizeWithinCap(0L, -1, false))
        assertFalse(providerSizeWithinCap(0L, -1, true))

        val payload = ByteArray(30_000) { ((it * 5 + 1) and 0xff).toByte() }
        val root = atMimeRoot(payload, "note".toByteArray(Charsets.US_ASCII))
        val source = "imap:INBOX:11"
        val target = imapFiles(root, source).single { it.name == "nested.bin" }
        assertTrue(providerSizeWithinCap(target.size, payload.size, false))
        val out = ByteArrayOutputStream()
        val total = imapFileStream(root, target, source, payload.size, out, {}, {})
        assertEquals(payload.size.toLong(), total)
        assertArrayEquals(payload, out.toByteArray())
    }
}

private fun atMimeRoot(nested: ByteArray, note: ByteArray): Part {
    val encoder = Base64.getMimeEncoder(76, "\r\n".toByteArray(Charsets.US_ASCII))
    val raw = buildString {
        append("From: alice@example.com\r\n")
        append("To: bob@example.com\r\n")
        append("Subject: transfer fixture\r\n")
        append("MIME-Version: 1.0\r\n")
        append("Content-Type: multipart/mixed; boundary=\"outer\"\r\n\r\n")
        append("--outer\r\n")
        append("Content-Type: text/plain; charset=us-ascii\r\n\r\n")
        append("plain body\r\n")
        append("--outer\r\n")
        append("Content-Type: multipart/mixed; boundary=\"inner\"\r\n\r\n")
        append("--inner\r\n")
        append("Content-Type: text/plain; charset=us-ascii\r\n\r\n")
        append("inner sibling\r\n")
        append("--inner\r\n")
        append("Content-Type: application/octet-stream; name=\"nested.bin\"\r\n")
        append("Content-Disposition: attachment; filename=\"nested.bin\"\r\n")
        append("Content-Transfer-Encoding: base64\r\n\r\n")
        append(encoder.encodeToString(nested)).append("\r\n")
        append("--inner--\r\n")
        append("--outer\r\n")
        append("Content-Type: text/plain; name=\"note.txt\"\r\n")
        append("Content-Disposition: attachment; filename=\"note.txt\"\r\n")
        append("Content-Transfer-Encoding: base64\r\n\r\n")
        append(encoder.encodeToString(note)).append("\r\n")
        append("--outer--\r\n")
    }
    val session = Session.getInstance(Properties())
    return MimeMessage(session, ByteArrayInputStream(raw.toByteArray(Charsets.US_ASCII)))
}

private class AtChunkedInput(private val data: ByteArray, private val chunk: Int) : InputStream() {
    private var pos = 0

    override fun read(): Int {
        if (pos >= data.size) return -1
        return data[pos++].toInt() and 0xff
    }

    override fun read(b: ByteArray, off: Int, len: Int): Int {
        if (pos >= data.size) return -1
        val n = minOf(len, chunk, data.size - pos)
        if (n <= 0) return 0
        System.arraycopy(data, pos, b, off, n)
        pos += n
        return n
    }
}

private class AtZeroInput(private val data: ByteArray) : InputStream() {
    private var stage = 0

    override fun read(): Int = 0

    override fun read(b: ByteArray, off: Int, len: Int): Int {
        if (stage++ == 0) {
            val n = minOf(len, data.size)
            System.arraycopy(data, 0, b, off, n)
            return n
        }
        return 0
    }
}

private class AtFailingOutput(private val allow: Int) : OutputStream() {
    private val kept = ByteArrayOutputStream()
    var accepted = 0
        private set
    var closeCalls = 0
        private set

    override fun write(b: Int) {
        if (accepted >= allow) throw IOException("destination failed")
        kept.write(b)
        accepted++
    }

    override fun write(b: ByteArray, off: Int, len: Int) {
        if (accepted + len > allow) throw IOException("destination failed")
        kept.write(b, off, len)
        accepted += len
    }

    override fun close() {
        closeCalls++
    }

    fun bytes(): ByteArray = kept.toByteArray()
}
