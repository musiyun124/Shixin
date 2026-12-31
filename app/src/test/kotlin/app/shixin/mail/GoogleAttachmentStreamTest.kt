package app.shixin.mail

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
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
import java.util.concurrent.CancellationException

class GoogleAttachmentStreamTest {
    private val smallFile = RemoteFile(
        emptyList(), "a.bin", "application/octet-stream", 4L, "msg-1", "g-one"
    )

    @Test
    fun decodesTopLevelUrlSafeBase64WithAndWithoutPadding() {
        val bytes = byteArrayOf(0xfb.toByte(), 0xff.toByte(), 0xfe.toByte(), 0x00)
        val padded = Base64.getUrlEncoder().encodeToString(bytes)
        val unpadded = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
        assertTrue(padded.endsWith("="))
        assertTrue(unpadded.any { it == '-' || it == '_' })
        val file = smallFile.copy(size = bytes.size.toLong())
        for (encoded in listOf(padded, unpadded)) {
            val out = ByteArrayOutputStream()
            val json = """{"attachmentId":"g-one","size":${bytes.size},"data":"$encoded"}"""
            val total = streamGoogleAttachment(
                json.byteInputStream(Charsets.UTF_8), file, bytes.size, out
            ) {}
            assertEquals(bytes.size.toLong(), total)
            assertArrayEquals(bytes, out.toByteArray())
        }
    }

    @Test
    fun streamsUnpaddedUrlSafeDataAcrossSplitQuartetsAtExactCap() {
        val bytes = ByteArray(64 * 1024 + 1) { it.toByte() }
        val file = smallFile.copy(size = bytes.size.toLong())
        val encoded = gEncode(bytes, padded = false)
        val json = """{"data":"$encoded","size":${file.size},"attachmentId":"${file.partId}"}"""
        val chunkSize = 257 // Successive reads split Base64 quartets at different offsets.
        val input = object : ByteArrayInputStream(json.toByteArray(Charsets.UTF_8)) {
            override fun read(b: ByteArray, off: Int, len: Int): Int =
                super.read(b, off, minOf(len, chunkSize))
        }
        val out = ByteArrayOutputStream(bytes.size)
        var streamed = false
        val total = streamGoogleAttachment(input, file, bytes.size, out) {
            if (out.size() in 1 until bytes.size && input.available() > chunkSize) streamed = true
        }
        assertTrue("Expected partial output before consuming the entire data field", streamed)
        assertEquals(file.size, total)
        assertArrayEquals(bytes, out.toByteArray())
    }

    @Test
    fun acceptsEmptyTopLevelAttachment() {
        val empty = RemoteFile(
            emptyList(), "empty.bin", "application/octet-stream", 0L, "msg-1", "g-empty"
        )
        val out = ByteArrayOutputStream()
        val total = streamGoogleAttachment(
            """{"attachmentId":"g-empty","size":0,"data":""}""".byteInputStream(Charsets.UTF_8),
            empty, 16, out
        ) {}
        assertEquals(0L, total)
        assertEquals(0, out.size())

        val noDataOut = ByteArrayOutputStream()
        val noData = streamGoogleAttachment(
            """{"attachmentId":"g-empty","size":0}""".byteInputStream(Charsets.UTF_8),
            empty, 0, noDataOut
        ) {}
        assertEquals(0L, noData)
        assertEquals(0, noDataOut.size())
    }

    @Test
    fun rejectsSizeMismatchAgainstFileAndResponse() {
        val bytes = byteArrayOf(1, 2, 3, 4)
        val encoded = gEncode(bytes, padded = false)
        val good = smallFile.copy(size = 4L)
        assertThrows(FileUnavailable::class.java) {
            streamGoogleAttachment(
                """{"attachmentId":"g-one","size":3,"data":"$encoded"}""".byteInputStream(Charsets.UTF_8),
                good, 10, ByteArrayOutputStream()
            ) {}
        }
        assertThrows(FileUnavailable::class.java) {
            streamGoogleAttachment(
                """{"attachmentId":"g-one","size":4,"data":"$encoded"}""".byteInputStream(Charsets.UTF_8),
                good.copy(size = 5L), 10, ByteArrayOutputStream()
            ) {}
        }
    }

    @Test
    fun enforcesMaxAgainstFileResponseAndDecodedLength() {
        val bytes = ByteArray(5) { (it + 1).toByte() }
        val encoded = gEncode(bytes, padded = false)
        val file = smallFile.copy(size = 5L)
        assertThrows(FileLimit::class.java) {
            streamGoogleAttachment(
                """{"attachmentId":"g-one","size":5,"data":"$encoded"}""".byteInputStream(Charsets.UTF_8),
                file, 4, ByteArrayOutputStream()
            ) {}
        }
        assertThrows(FileLimit::class.java) {
            streamGoogleAttachment(
                """{"attachmentId":"g-one","size":6,"data":"$encoded"}""".byteInputStream(Charsets.UTF_8),
                file.copy(size = -1L), 4, ByteArrayOutputStream()
            ) {}
        }
        assertThrows(FileLimit::class.java) {
            streamGoogleAttachment(
                """{"attachmentId":"g-one","size":4,"data":"$encoded"}""".byteInputStream(Charsets.UTF_8),
                file.copy(size = -1L), 4, ByteArrayOutputStream()
            ) {}
        }
        assertThrows(FileLimit::class.java) {
            streamGoogleAttachment(
                """{"attachmentId":"g-one","size":0,"data":""}""".byteInputStream(Charsets.UTF_8),
                file.copy(size = 0L), -1, ByteArrayOutputStream()
            ) {}
        }
    }

    @Test
    fun capsRawJsonAtBase64BudgetPlusSlack() {
        val bytes = byteArrayOf(1, 2, 3)
        val encoded = gEncode(bytes, padded = false)
        val file = smallFile.copy(size = 3L)
        val body = """{"attachmentId":"g-one","size":3,"data":"$encoded"}"""
        val max = 3
        val limit = 4L * ((max.toLong() + 2L) / 3L) + 256L * 1024L

        val okOut = ByteArrayOutputStream()
        val okJson = body + " ".repeat(1024)
        val total = streamGoogleAttachment(
            okJson.byteInputStream(Charsets.UTF_8), file, max, okOut
        ) {}
        assertEquals(3L, total)
        assertArrayEquals(bytes, okOut.toByteArray())

        val overSpaces = (limit - body.length.toLong() + 1L).toInt()
        assertTrue(overSpaces > 0)
        val overJson = body + " ".repeat(overSpaces)
        assertTrue(overJson.length.toLong() > limit)
        assertThrows(FileLimit::class.java) {
            streamGoogleAttachment(
                overJson.byteInputStream(Charsets.UTF_8), file, max, ByteArrayOutputStream()
            ) {}
        }
    }

    @Test
    fun rejectsMalformedTruncatedDuplicateAndTrailingInput() {
        val encoded = gEncode(byteArrayOf(1, 2, 3), padded = false)
        val file = smallFile.copy(size = 3L)
        val bad = listOf(
            """{"attachmentId":"g-one","size":3,"data":"!!!!"}""",
            """{"attachmentId":"g-one","size":3,"data":"+/+/"}""",
            """{"attachmentId":"g-one","size":3,"data":"AQ=A"}""",
            """{"attachmentId":"g-one","size":3,"data":"AQ"}""",
            "{\"attachmentId\":\"g-one\",\"size\":3,\"data\":\"$encoded\"",
            """{"attachmentId":"g-one","size":3 "data":"$encoded"}""",
            """{"attachmentId":"g-one","size":3,"data":"$encoded","data":"AQID"}""",
            """{"attachmentId":"g-one","size":3,"size":3,"data":"$encoded"}""",
            """{"attachmentId":"g-one","size":3}""",
            """{"attachmentId":"g-one","size":3,"data":"$encoded"} trailing""",
            """{"attachmentId":"g-one","size":3,"data":"$encoded"}{"size":0}"""
        )
        for (json in bad) {
            assertThrows(FileUnavailable::class.java) {
                streamGoogleAttachment(
                    json.byteInputStream(Charsets.UTF_8), file, 16, ByteArrayOutputStream()
                ) {}
            }
        }
    }

    @Test
    fun locatesInlinePartByNestedPayloadPathAndSkipsSiblings() {
        val target = byteArrayOf(-5, -1, 0, 5)
        val sibling = "sibling-html".toByteArray(Charsets.UTF_8)
        val json = gInlineJson(target, sibling)
        val file = RemoteFile(listOf(1, 1), "说明.txt", "text/plain", target.size.toLong(), "msg-inline", "")
        val out = ByteArrayOutputStream()
        val total = streamGoogleAttachment(
            json.byteInputStream(Charsets.UTF_8), file, target.size, out
        ) {}
        assertEquals(target.size.toLong(), total)
        assertArrayEquals(target, out.toByteArray())
    }

    @Test
    fun rejectsWrongInlinePathsAndPartIdMode() {
        val target = byteArrayOf(-5, -1, 0, 5)
        val json = gInlineJson(target, "sibling".toByteArray(Charsets.UTF_8))
        val base = RemoteFile(listOf(1, 1), "说明.txt", "text/plain", target.size.toLong(), "msg-inline", "")
        for (path in listOf(emptyList<Int>(), listOf(0), listOf(1), listOf(1, 0), listOf(1, 1, 0), listOf(2), listOf(3))) {
            assertThrows(FileUnavailable::class.java) {
                streamGoogleAttachment(
                    json.byteInputStream(Charsets.UTF_8),
                    base.copy(path = path),
                    2_000,
                    ByteArrayOutputStream()
                ) {}
            }
        }
        assertThrows(FileUnavailable::class.java) {
            streamGoogleAttachment(
                json.byteInputStream(Charsets.UTF_8),
                base.copy(partId = "g-one"),
                2_000,
                ByteArrayOutputStream()
            ) {}
        }
    }

    @Test
    fun honoursCancellationForTopLevelAndInlineStreams() {
        val cancel = CancellationException("cancel")
        val bytes = byteArrayOf(1, 2, 3)
        val topJson = """{"attachmentId":"g-one","size":3,"data":"${gEncode(bytes, false)}"}"""
        val topFile = smallFile.copy(size = 3L)
        val topSeen = assertThrows(CancellationException::class.java) {
            streamGoogleAttachment(
                topJson.byteInputStream(Charsets.UTF_8), topFile, 3, ByteArrayOutputStream()
            ) { throw cancel }
        }
        assertSame(cancel, topSeen)

        val target = byteArrayOf(-5, -1, 0, 5)
        val inlineFile = RemoteFile(listOf(1, 1), "说明.txt", "text/plain", 4L, "msg-inline", "")
        val inlineSeen = assertThrows(CancellationException::class.java) {
            streamGoogleAttachment(
                gInlineJson(target, "sibling".toByteArray(Charsets.UTF_8)).byteInputStream(Charsets.UTF_8),
                inlineFile, 4, ByteArrayOutputStream()
            ) { throw cancel }
        }
        assertSame(cancel, inlineSeen)
    }

    @Test
    fun rejectsTopLevelErrorAndMismatchedAttachmentId() {
        val encoded = gEncode(byteArrayOf(1, 2, 3), padded = false)
        val file = smallFile.copy(size = 3L)
        val bad = listOf(
            """{"error":{"code":403,"message":"denied"}}""",
            """{"attachmentId":"g-other","size":3,"data":"$encoded"}""",
            """{"attachmentId":"g-one","attachmentId":"g-one","size":3,"data":"$encoded"}"""
        )
        for (json in bad) {
            assertThrows(FileUnavailable::class.java) {
                streamGoogleAttachment(
                    json.byteInputStream(Charsets.UTF_8), file, 16, ByteArrayOutputStream()
                ) {}
            }
        }
        val inlineError = """{"error":{"code":404},"payload":{"body":{"size":0,"data":""}}}"""
        val inlineFile = RemoteFile(emptyList(), "a.bin", "application/octet-stream", 0L, "msg-1", "")
        assertThrows(FileUnavailable::class.java) {
            streamGoogleAttachment(
                inlineError.byteInputStream(Charsets.UTF_8), inlineFile, 16, ByteArrayOutputStream()
            ) {}
        }
    }

    @Test
    fun rejectsInvalidInlinePaths() {
        val target = byteArrayOf(1, 2, 3, 4)
        val json = gInlineJson(target, "sibling".toByteArray(Charsets.UTF_8))
        val base = RemoteFile(listOf(1, 1), "说明.txt", "text/plain", 4L, "msg-inline", "")
        for (path in listOf(listOf(-1), listOf(1, -1), List(11) { 0 })) {
            assertThrows(FileUnavailable::class.java) {
                streamGoogleAttachment(
                    json.byteInputStream(Charsets.UTF_8), base.copy(path = path),
                    2_000, ByteArrayOutputStream()
                ) {}
            }
        }
    }

    @Test
    fun propagatesInputAndOutputIoFailures() {
        val bytes = byteArrayOf(1, 2, 3, 4)
        val json = """{"attachmentId":"g-one","size":4,"data":"${gEncode(bytes, false)}"}"""
        val file = smallFile.copy(size = 4L)
        val outputFailure = IOException("disk full")
        val out = object : OutputStream() {
            override fun write(b: Int) = throw outputFailure
            override fun write(b: ByteArray, off: Int, len: Int) = throw outputFailure
        }
        val outputSeen = assertThrows(IOException::class.java) {
            streamGoogleAttachment(json.byteInputStream(Charsets.UTF_8), file, 16, out) {}
        }
        assertSame(outputFailure, outputSeen)

        val inputFailure = IOException("network")
        val input = object : InputStream() {
            override fun read(): Int = throw inputFailure
            override fun read(b: ByteArray, off: Int, len: Int): Int = throw inputFailure
        }
        val inputSeen = assertThrows(IOException::class.java) {
            streamGoogleAttachment(input, file, 16, ByteArrayOutputStream()) {}
        }
        assertSame(inputFailure, inputSeen)
    }

    @Test
    fun cancelsLargeMultiBlockStreamMidway() {
        val bytes = ByteArray(200_000) { (it * 31).toByte() }
        val encoded = gEncode(bytes, padded = false)
        val file = smallFile.copy(size = bytes.size.toLong())
        val json = """{"attachmentId":"g-one","size":${bytes.size},"data":"$encoded"}"""
        val cancel = CancellationException("midway")
        val out = ByteArrayOutputStream()
        var checks = 0
        val thrown = assertThrows(CancellationException::class.java) {
            streamGoogleAttachment(
                json.byteInputStream(Charsets.UTF_8), file, bytes.size, out
            ) {
                checks++
                if (checks == 8) throw cancel
            }
        }
        assertSame(cancel, thrown)
        assertTrue(out.size() > 0 && out.size() < bytes.size)
    }
}

private fun gEncode(data: ByteArray, padded: Boolean): String =
    if (padded) Base64.getUrlEncoder().encodeToString(data)
    else Base64.getUrlEncoder().withoutPadding().encodeToString(data)

private fun gInlineJson(target: ByteArray, sibling: ByteArray): String = """
{"id":"msg-inline","payload":{"mimeType":"multipart/mixed","parts":[
  {"mimeType":"text/plain","body":{"size":3,"data":"YWJj"}},
  {"mimeType":"multipart/related","parts":[
    {"mimeType":"text/html","body":{"size":${sibling.size},"data":"${gEncode(sibling, true)}"}},
    {"filename":"说明.txt","mimeType":"text/plain","body":{"size":${target.size},"data":"${gEncode(target, false)}"}}
  ]},
  {"mimeType":"application/pdf","filename":"资料.pdf","body":{"attachmentId":"g-one","size":987}},
  {"mimeType":"application/octet-stream","headers":[{"name":"Content-Disposition","value":"attachment"}],"body":{"size":0}}
]}}
""".trimIndent()
