package app.shixin.mail

import com.fasterxml.jackson.core.Base64Variant
import com.fasterxml.jackson.core.JacksonException
import com.fasterxml.jackson.core.JsonFactory
import com.fasterxml.jackson.core.JsonFactoryBuilder
import com.fasterxml.jackson.core.JsonParser
import com.fasterxml.jackson.core.JsonToken
import com.fasterxml.jackson.core.StreamReadFeature
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

private const val ATTACHMENT_JSON_ALLOWANCE = 256L * 1024L

private val attachmentJsonBase64 = Base64Variant(
    "URL-safe",
    "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_",
    true,
    '=',
    Int.MAX_VALUE
).withPaddingAllowed()

private val attachmentJsonFactory: JsonFactory = JsonFactoryBuilder()
    .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
    .disable(StreamReadFeature.AUTO_CLOSE_SOURCE)
    .build()

private class AttachmentJsonInput(
    private val source: InputStream,
    private val limit: Long,
    private val check: () -> Unit
) : InputStream() {
    private var counted = 0L

    private fun add(n: Int) {
        if (n.toLong() > limit - counted) throw FileLimit()
        counted += n.toLong()
    }

    override fun read(): Int {
        check()
        val value = source.read()
        if (value < 0) return value
        add(1)
        return value
    }

    override fun read(b: ByteArray, off: Int, len: Int): Int {
        if (off < 0 || len < 0 || off > b.size - len) throw IndexOutOfBoundsException()
        if (len == 0) {
            check()
            return 0
        }
        check()
        val want = minOf(len, ATTACHMENT_BUFFER_SIZE)
        val n = source.read(b, off, want)
        if (n < 0) return n
        if (n == 0 || n > want) throw FileUnavailable()
        add(n)
        return n
    }

    override fun close() = Unit
}

internal fun streamGoogleAttachment(
    input: InputStream,
    file: RemoteFile,
    max: Int,
    out: OutputStream,
    checkActive: () -> Unit
): Long {
    val active: () -> Unit = checkActive
    val sink = AttachmentOutput(out, max, active, {})
    if (file.size < -1L || file.path.size > 10 || file.path.any { it < 0 }) throw FileUnavailable()
    if (file.size > max.toLong()) throw FileLimit()

    val inputLimit = 4L * ((max.toLong() + 2L) / 3L) + ATTACHMENT_JSON_ALLOWANCE
    val source = AttachmentJsonInput(input, inputLimit, active)
    val parser: JsonParser = attachmentJsonFactory.createParser(source)

    var dataSeen = false
    var sizeKnown = false
    var reportedSize = -1L

    fun skipValue(token: JsonToken) {
        if (token == JsonToken.START_OBJECT || token == JsonToken.START_ARRAY) parser.skipChildren()
    }

    fun readData(token: JsonToken) {
        if (token != JsonToken.VALUE_STRING || dataSeen) throw FileUnavailable()
        dataSeen = true
        try {
            parser.readBinaryValue(attachmentJsonBase64, sink)
        } catch (e: IllegalArgumentException) {
            throw FileUnavailable()
        }
    }

    fun readSize(token: JsonToken) {
        if (token != JsonToken.VALUE_NUMBER_INT || sizeKnown) throw FileUnavailable()
        val value = parser.longValue
        if (value < 0L) throw FileUnavailable()
        if (value > max.toLong()) throw FileLimit()
        sizeKnown = true
        reportedSize = value
    }

    fun parseDataContainer(rejectAttachmentId: Boolean) {
        if (parser.currentToken() != JsonToken.START_OBJECT) throw FileUnavailable()
        var idSeen = false
        while (true) {
            val token = parser.nextToken() ?: throw FileUnavailable()
            if (token == JsonToken.END_OBJECT) return
            if (token != JsonToken.FIELD_NAME) throw FileUnavailable()
            val name = parser.currentName()
            val valueToken = parser.nextToken() ?: throw FileUnavailable()
            when (name) {
                "error" -> throw FileUnavailable()
                "data" -> readData(valueToken)
                "size" -> readSize(valueToken)
                "attachmentId" -> {
                    if (rejectAttachmentId || idSeen || valueToken != JsonToken.VALUE_STRING ||
                        parser.getText() != file.partId
                    ) throw FileUnavailable()
                    idSeen = true
                }
                else -> skipValue(valueToken)
            }
        }
    }

    fun parseOtherBody() {
        while (true) {
            val token = parser.nextToken() ?: throw FileUnavailable()
            if (token == JsonToken.END_OBJECT) return
            if (token != JsonToken.FIELD_NAME) throw FileUnavailable()
            val name = parser.currentName()
            val value = parser.nextToken() ?: throw FileUnavailable()
            when (name) {
                "error" -> throw FileUnavailable()
                "size" -> if (value != JsonToken.VALUE_NUMBER_INT || parser.longValue < 0L) throw FileUnavailable()
                "data", "attachmentId" -> if (value != JsonToken.VALUE_STRING) throw FileUnavailable()
                else -> skipValue(value)
            }
        }
    }

    fun parseHeaders() {
        while (true) {
            val token = parser.nextToken() ?: throw FileUnavailable()
            if (token == JsonToken.END_ARRAY) return
            if (token != JsonToken.START_OBJECT) throw FileUnavailable()
            while (true) {
                val field = parser.nextToken() ?: throw FileUnavailable()
                if (field == JsonToken.END_OBJECT) break
                if (field != JsonToken.FIELD_NAME) throw FileUnavailable()
                val name = parser.currentName()
                val value = parser.nextToken() ?: throw FileUnavailable()
                if (name == "name" || name == "value") {
                    if (value != JsonToken.VALUE_STRING) throw FileUnavailable()
                } else skipValue(value)
            }
        }
    }

    var remainingParts = 256
    fun parsePart(depth: Int, selected: Boolean) {
        if (--remainingParts < 0 || depth > 10) throw FileLimit()
        if (parser.currentToken() != JsonToken.START_OBJECT) throw FileUnavailable()
        val targetKey = if (depth < file.path.size) "parts" else "body"
        var found = false
        var mime: String? = null
        var filename = ""
        var bodyFound = false
        var partsFound = false
        var childCount = 0
        while (true) {
            val token = parser.nextToken() ?: throw FileUnavailable()
            if (token == JsonToken.END_OBJECT) break
            if (token != JsonToken.FIELD_NAME) throw FileUnavailable()
            val name = parser.currentName()
            val valueToken = parser.nextToken() ?: throw FileUnavailable()
            if (name == "error") throw FileUnavailable()
            if (selected && name == targetKey) found = true
            when (name) {
                "parts" -> {
                    if (valueToken != JsonToken.START_ARRAY) throw FileUnavailable()
                    partsFound = true
                    var index = 0
                    var targetFound = false
                    while (true) {
                        val item = parser.nextToken() ?: throw FileUnavailable()
                        if (item == JsonToken.END_ARRAY) break
                        if (item != JsonToken.START_OBJECT) throw FileUnavailable()
                        val childSelected = selected && depth < file.path.size && index == file.path[depth]
                        parsePart(depth + 1, childSelected)
                        if (childSelected) targetFound = true
                        index++
                        childCount++
                    }
                    if (selected && depth < file.path.size && !targetFound) throw FileUnavailable()
                }
                "body" -> {
                    if (valueToken != JsonToken.START_OBJECT) throw FileUnavailable()
                    bodyFound = true
                    if (selected && depth == file.path.size) parseDataContainer(true) else parseOtherBody()
                }
                "headers" -> {
                    if (valueToken != JsonToken.START_ARRAY) throw FileUnavailable()
                    parseHeaders()
                }
                "filename", "mimeType" -> {
                    if (valueToken != JsonToken.VALUE_STRING) throw FileUnavailable()
                    if (name == "mimeType") mime = parser.text else filename = parser.text
                    if (selected && depth == file.path.size) {
                        val value = parser.text
                        if (name == "filename" && fileLabel(value) != file.name ||
                            name == "mimeType" && fileType(value) != file.mime) throw FileUnavailable()
                    }
                }
                else -> skipValue(valueToken)
            }
        }
        val actualMime = mime ?: throw FileUnavailable()
        if (actualMime.isBlank()) throw FileUnavailable()
        if (!bodyFound && childCount == 0) throw FileUnavailable()
        if (!partsFound && actualMime.startsWith("multipart/", true)) throw FileUnavailable()
        if (selected && depth == file.path.size &&
            (fileLabel(filename) != file.name || fileType(actualMime) != file.mime)) throw FileUnavailable()
        if (selected && !found) throw FileUnavailable()
    }

    fun parseInlineRoot() {
        if (parser.currentToken() != JsonToken.START_OBJECT) throw FileUnavailable()
        var payloadFound = false
        while (true) {
            val token = parser.nextToken() ?: throw FileUnavailable()
            if (token == JsonToken.END_OBJECT) break
            if (token != JsonToken.FIELD_NAME) throw FileUnavailable()
            val name = parser.currentName()
            val valueToken = parser.nextToken() ?: throw FileUnavailable()
            if (name == "error") throw FileUnavailable()
            if (name == "payload") {
                if (payloadFound) throw FileUnavailable()
                if (valueToken != JsonToken.START_OBJECT) throw FileUnavailable()
                payloadFound = true
                parsePart(0, true)
            } else {
                skipValue(valueToken)
            }
        }
        if (!payloadFound) throw FileUnavailable()
    }

    try {
        active()
        if (parser.nextToken() != JsonToken.START_OBJECT) throw FileUnavailable()
        if (file.partId.isNotBlank()) {
            parseDataContainer(false)
        } else {
            parseInlineRoot()
        }
        if (parser.nextToken() != null) throw FileUnavailable()

        if (!dataSeen && !(sizeKnown && reportedSize == 0L)) throw FileUnavailable()
        val actual = sink.written
        if (sizeKnown && actual != reportedSize) throw FileUnavailable()
        if (file.size >= 0L && actual != file.size) throw FileUnavailable()
        return actual
    } catch (e: JacksonException) {
        throw FileUnavailable()
    } finally {
        try {
            parser.close()
        } catch (_: IOException) {
        }
    }
}
