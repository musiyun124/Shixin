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
    @Test
    fun inlineStreamRejectsPartErrorsWrongMetadataAndMalformedSibling() {
        val file = RemoteFile(emptyList(), "a.bin", "application/octet-stream", 3, "s")
        val bad = listOf(
            """{"payload":{}}""",
            """{"payload":{"mimeType":"application/octet-stream","filename":"a.bin","error":{},"body":{"size":3,"data":"AQID"}}}""",
            """{"payload":{"mimeType":"application/octet-stream","filename":"different.bin","body":{"size":3,"data":"AQID"}}}""",
            """{"payload":{"mimeType":"text/plain","filename":"a.bin","body":{"size":3,"data":"AQID"}}}""",
            """{"payload":{"mimeType":"application/octet-stream","filename":"a.bin","body":{"size":3,"data":"AQID"},"parts":[null]}}""",
            """{"payload":{"mimeType":"application/octet-stream","filename":"a.bin","body":{"size":3,"data":"AQID"},"parts":[{"mimeType":"text/plain","body":{"error":{}}}]}}""",
            """{"payload":{"mimeType":"application/octet-stream","filename":"a.bin","body":{"size":3,"data":"AQID"},"headers":[{"name":"other","value":3}]}}"""
        )
        for (json in bad) {
            assertThrows(FileUnavailable::class.java) {
                streamGoogleAttachment(json.byteInputStream(), file, 3, ByteArrayOutputStream()) {}
            }
        }
    }

    @Test
    fun inlineStreamEnforcesWholeTreeNodeAndDepthLimits() {
        fun leaf() = org.json.JSONObject().put("mimeType", "text/plain").put("body", org.json.JSONObject().put("size", 0))
        fun root(extra: org.json.JSONObject? = null, siblings: Int = 0): String {
            val part = org.json.JSONObject().put("mimeType", "application/octet-stream").put("filename", "a.bin")
                .put("body", org.json.JSONObject().put("size", 0))
            val children = org.json.JSONArray()
            repeat(siblings) { children.put(leaf()) }
            if (extra != null) children.put(extra)
            part.put("parts", children)
            return org.json.JSONObject().put("payload", part).toString()
        }
        val file = RemoteFile(emptyList(), "a.bin", "application/octet-stream", 0, "s")
        assertEquals(0L, streamGoogleAttachment(root(siblings = 255).byteInputStream(), file, 0, ByteArrayOutputStream()) {})
        assertThrows(FileLimit::class.java) {
            streamGoogleAttachment(root(siblings = 256).byteInputStream(), file, 0, ByteArrayOutputStream()) {}
        }
        fun deep(n: Int): org.json.JSONObject {
            var node = leaf()
            repeat(n) { node = org.json.JSONObject().put("mimeType", "multipart/mixed").put("parts", org.json.JSONArray().put(node)) }
            return node
        }
        assertEquals(0L, streamGoogleAttachment(root(extra = deep(9)).byteInputStream(), file, 0, ByteArrayOutputStream()) {})
        assertThrows(FileLimit::class.java) {
            streamGoogleAttachment(root(extra = deep(10)).byteInputStream(), file, 0, ByteArrayOutputStream()) {}
        }
    }

    @Test
    fun metadataAndInlineStreamAgreeOnSelectedFileAndExactLength() {
        val root = org.json.JSONObject().put("mimeType", "application/octet-stream").put("filename", "a.bin")
            .put("body", org.json.JSONObject().put("size", 3).put("data", "AQID"))
        val file = googleFiles(root, "s").single()
        val out = ByteArrayOutputStream()
        assertEquals(3L, streamGoogleAttachment(org.json.JSONObject().put("payload", root).toString().byteInputStream(), file, 3, out) {})
        assertArrayEquals(byteArrayOf(1, 2, 3), out.toByteArray())
        root.getJSONObject("body").put("size", "3")
        assertThrows(FileUnavailable::class.java) { googleFiles(root, "s") }
        assertThrows(FileUnavailable::class.java) {
            streamGoogleAttachment(org.json.JSONObject().put("payload", root).toString().byteInputStream(), file, 3, ByteArrayOutputStream()) {}
        }
    }

    @Test
    fun responseSizeTypesAndUnknownLengthAreValidated() {
        val file = RemoteFile(emptyList(), "a.bin", "application/octet-stream", -1, "s", "g-one")
        for (size in listOf("-1", "3.5", "\"3\"", "null", "true", "9223372036854775808")) {
            assertThrows(FileUnavailable::class.java) {
                streamGoogleAttachment("""{"size":$size,"data":"AQID"}""".byteInputStream(), file, 3, ByteArrayOutputStream()) {}
            }
        }
        val out = ByteArrayOutputStream()
        assertEquals(3L, streamGoogleAttachment("""{"data":"AQID"}""".byteInputStream(), file, 3, out) {})
        assertArrayEquals(byteArrayOf(1, 2, 3), out.toByteArray())
        assertThrows(FileLimit::class.java) {
            streamGoogleAttachment("""{"data":"AQIDBA"}""".byteInputStream(), file, 3, ByteArrayOutputStream()) {}
        }
    }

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
