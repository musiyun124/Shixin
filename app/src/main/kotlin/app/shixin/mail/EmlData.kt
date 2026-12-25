package app.shixin.mail

import java.io.InputStream
import java.io.OutputStream
import java.util.Base64
import org.json.JSONObject

internal const val EML_MIME_TYPE = "message/rfc822"
internal const val EML_DOWNLOAD_DIR = "Download/拾信"
internal const val EML_DOWNLOAD_RELATIVE_PATH = "Download/拾信"
// Decoded RFC822 cap (independent of Gmail sizeEstimate and attachment limits).
// Conservative 16 MiB cap keeps Gmail base64 JSON + decoded bytes well below OOM budgets.
internal const val EML_MAX_BYTES: Long = 16L * 1024L * 1024L
// Bounded JSON response cap: 16 MiB -> ~22.4 MiB base64url, plus 1.6 MiB envelope slack.
internal const val EML_MAX_JSON_BYTES: Int = 24 * 1024 * 1024

internal open class EmlException(message: String, cause: Throwable? = null) : Exception(message, cause)
internal class EmlAuthException(cause: Throwable? = null) : EmlException("eml-auth", cause)
internal class EmlInvalidSourceException(cause: Throwable? = null) : EmlException("eml-invalid-source", cause)
internal class EmlCorruptException(cause: Throwable? = null) : EmlException("eml-corrupt", cause)
internal class EmlTooLargeException(cause: Throwable? = null) : EmlException("eml-too-large", cause)
internal class EmlNetworkException(cause: Throwable? = null) : EmlException("eml-network", cause)
internal class EmlStorageException(cause: Throwable? = null) : EmlException("eml-storage", cause)
internal class EmlUnsupportedException(cause: Throwable? = null) : EmlException("eml-unsupported", cause)

/** Identity of a cached inbox source; checked before and after remote transfer without holding locks. */
internal data class EmlSourceIdentity(
    val slot: Int,
    val user: String,
    val oauth: Boolean,
    val generation: String,
    val uid: Long,
    val gid: String = "",
    val key: String = "",
    val validity: Long = 0L
)

internal fun emlSourceIdentityMatches(
    expected: EmlSourceIdentity,
    metaUser: String,
    metaOauth: Boolean,
    metaGen: String,
    metaSlot: Int,
    metaGid: String,
    metaValidity: Long,
    mailMatches: Boolean
): Boolean {
    if (!mailMatches || expected.slot != metaSlot) return false
    if (expected.user.isBlank() || !expected.user.equals(metaUser, true)) return false
    if (expected.oauth != metaOauth || expected.generation != metaGen) return false
    if (expected.uid !in 1L..0xffffffffL) return false
    return if (expected.oauth) {
        expected.gid.isNotBlank() && expected.gid == metaGid
    } else {
        expected.validity in 1L..0xffffffffL && expected.validity == metaValidity
    }
}

internal fun isEmlPeekAllowed(isRev1: Boolean): Boolean = isRev1

/** RFC822.SIZE must be a positive length within cap and match actual bytes read exactly. */
internal fun verifyImapSizeAndStream(rfcSize: Long, actualBytes: Long, maxBytes: Long = EML_MAX_BYTES) {
    if (rfcSize > maxBytes || actualBytes > maxBytes) throw EmlTooLargeException()
    if (rfcSize <= 0L) throw EmlCorruptException()
    if (rfcSize != actualBytes) throw EmlCorruptException()
}

private val B64URL_VALUES = IntArray(128) { -1 }.apply {
    for (c in 'A'..'Z') this[c.code] = c - 'A'
    for (c in 'a'..'z') this[c.code] = c - 'a' + 26
    for (c in '0'..'9') this[c.code] = c - '0' + 52
    this['-'.code] = 62
    this['_'.code] = 63
}

/**
 * Strict RFC 4648 base64url (optional canonical padding).
 * Rejects whitespace, standard '+'/'/' alphabet, interior/excess '=', length%4==1,
 * trailing garbage after padding, non-zero unused bits and oversized results.
 */
internal fun decodeStrictBase64Url(raw: String, maxBytes: Long = EML_MAX_BYTES): ByteArray {
    if (maxBytes <= 0L) throw EmlTooLargeException()
    if (raw.isEmpty()) throw EmlCorruptException()
    val len = raw.length
    var pad = 0
    if (raw[len - 1] == '=') {
        pad++
        if (len >= 2 && raw[len - 2] == '=') pad++
    }
    val dataLen = len - pad
    if (dataLen == 0) throw EmlCorruptException()
    if (pad > 0) {
        if (len % 4 != 0 || pad != (4 - (dataLen % 4)) % 4) throw EmlCorruptException()
    } else {
        val rem = dataLen % 4
        if (rem == 1) throw EmlCorruptException()
        // Unpadded length may also be interpreted as padded: bound canonical byte count.
    }
    val unpaddedMod = dataLen % 4
    if (unpaddedMod == 1) throw EmlCorruptException()
    // Ensure padding itself contains no non-'=' characters (e.g. "A=BC").
    for (i in dataLen until len) if (raw[i] != '=') throw EmlCorruptException()
    for (i in 0 until dataLen) {
        val c = raw[i].code
        if (c >= 128 || B64URL_VALUES[c] < 0) throw EmlCorruptException()
    }
    val lastVal = B64URL_VALUES[raw[dataLen - 1].code]
    if (unpaddedMod == 2 && (lastVal and 0x0F) != 0) throw EmlCorruptException()
    if (unpaddedMod == 3 && (lastVal and 0x03) != 0) throw EmlCorruptException()

    val decodedLen = (dataLen.toLong() * 6L) / 8L
    if (decodedLen <= 0L || decodedLen > maxBytes) {
        if (decodedLen > maxBytes) throw EmlTooLargeException()
        throw EmlCorruptException()
    }
    return try {
        val bytes = Base64.getUrlDecoder().decode(raw)
        if (bytes.isEmpty() || bytes.size.toLong() > maxBytes) throw EmlTooLargeException()
        bytes
    } catch (e: IllegalArgumentException) {
        throw EmlCorruptException(e)
    } catch (e: OutOfMemoryError) {
        throw EmlTooLargeException(e)
    }
}

private fun topLevelJsonObjectEnd(text: String): Int {
    var start = -1
    var depth = 0
    var inString = false
    var escaped = false
    var i = 0
    while (i < text.length) {
        val ch = text[i]
        if (inString) {
            if (escaped) escaped = false
            else if (ch == '\\') escaped = true
            else if (ch == '"') inString = false
        } else {
            when (ch) {
                '"' -> inString = true
                '{' -> {
                    if (start < 0) start = i
                    depth++
                    if (depth > 64) throw EmlCorruptException()
                }
                '}' -> {
                    if (depth == 0) throw EmlCorruptException()
                    depth--
                    if (depth == 0) {
                        val end = i
                        for (j in i + 1 until text.length) {
                            if (!text[j].isWhitespace()) throw EmlCorruptException()
                        }
                        return end
                    }
                }
                ']' -> if (depth > 0) throw EmlCorruptException()
            }
        }
        i++
    }
    throw EmlCorruptException()
}

/**
 * Parses `messages/{gid}?format=raw&fields=id,raw` strictly:
 * one complete JSON object, no `error`, `id == expectedGid`, non-blank string `raw`,
 * strict base64url decode and decoded size cap.
 */
internal fun decodeGmailRawJson(
    jsonText: String,
    expectedGid: String,
    maxBytes: Long = EML_MAX_BYTES
): ByteArray {
    if (expectedGid.isBlank() || expectedGid == "." || expectedGid == "..") throw EmlInvalidSourceException()
    val endInclusive = try {
        topLevelJsonObjectEnd(jsonText)
    } catch (e: EmlCorruptException) {
        throw e
    }
    val obj = try {
        JSONObject(jsonText.substring(0, endInclusive + 1))
    } catch (e: Exception) {
        throw EmlCorruptException(e)
    }
    if (obj.has("error")) throw EmlCorruptException()
    val id = obj.opt("id")
    if (id !is String || id != expectedGid) throw EmlCorruptException()
    if (!obj.has("raw") || obj.isNull("raw")) throw EmlCorruptException()
    val raw = obj.opt("raw")
    if (raw !is String || raw.isBlank()) throw EmlCorruptException()
    // Approximate base64 length bound before allocating decoded bytes.
    val maxChars = ((maxBytes + 2L) / 3L) * 4L + 8L
    if (raw.length.toLong() > maxChars) throw EmlTooLargeException()
    return decodeStrictBase64Url(raw, maxBytes)
}

internal const val EML_MAX_HEADER_BYTES = 512 * 1024

/** Validates non-empty RFC822 message with complete header block and header/body separator. */
internal fun validateEmlBytes(bytes: ByteArray, maxBytes: Long = EML_MAX_BYTES) {
    if (bytes.isEmpty()) throw EmlCorruptException()
    if (bytes.size.toLong() > maxBytes) throw EmlTooLargeException()
    val limit = minOf(bytes.size, EML_MAX_HEADER_BYTES)
    var sepEnd = -1
    var i = 0
    while (i < limit) {
        if (i + 3 < limit && bytes[i] == '\r'.code.toByte() && bytes[i + 1] == '\n'.code.toByte() &&
            bytes[i + 2] == '\r'.code.toByte() && bytes[i + 3] == '\n'.code.toByte()
        ) {
            sepEnd = i + 4
            break
        }
        if (i + 1 < limit && bytes[i] == '\n'.code.toByte() && bytes[i + 1] == '\n'.code.toByte()) {
            sepEnd = i + 2
            break
        }
        if (bytes[i] == 0.toByte()) throw EmlCorruptException()
        i++
    }
    if (sepEnd < 0) throw EmlCorruptException()
    var lineStart = 0
    var headers = 0
    var prevWasHeader = false
    val cr = '\r'.code.toByte()
    val lf = '\n'.code.toByte()
    while (lineStart < sepEnd) {
        var lineEnd = lineStart
        while (lineEnd < sepEnd && bytes[lineEnd] != lf) lineEnd++
        var contentEnd = lineEnd
        if (contentEnd > lineStart && bytes[contentEnd - 1] == cr) contentEnd--
        if (contentEnd == lineStart) break // blank separator line
        val first = bytes[lineStart]
        if (first == ' '.code.toByte() || first == '\t'.code.toByte()) {
            if (!prevWasHeader) throw EmlCorruptException()
        } else {
            val colon = (lineStart until contentEnd).firstOrNull { bytes[it] == ':'.code.toByte() } ?: -1
            if (colon <= lineStart) throw EmlCorruptException()
            for (j in lineStart until colon) {
                val b = bytes[j].toInt() and 0xff
                if (b !in 33..57 && b !in 59..126) throw EmlCorruptException()
            }
            headers++
            prevWasHeader = true
        }
        lineStart = lineEnd + 1
    }
    if (headers == 0 || sepEnd > bytes.size) throw EmlCorruptException()
}

/** Bounded, cancellable stream copy. Never assumes available() or content-length is exact. */
internal fun copyEmlStream(
    input: InputStream,
    output: OutputStream,
    maxBytes: Long = EML_MAX_BYTES,
    checkCancelled: () -> Boolean = { false }
): Long {
    if (maxBytes <= 0L) throw EmlTooLargeException()
    val buf = ByteArray(32 * 1024)
    var total = 0L
    var emptyReads = 0
    while (true) {
        if (checkCancelled() || Thread.currentThread().isInterrupted) {
            throw java.util.concurrent.CancellationException("EML export cancelled")
        }
        if (Thread.currentThread().isInterrupted) {
            throw java.util.concurrent.CancellationException("EML export interrupted")
        }
        val n = input.read(buf, 0, buf.size)
        if (n < 0) break
        if (n == 0) {
            if (++emptyReads > 16) throw EmlCorruptException()
            continue
        }
        emptyReads = 0
        if (total + n > maxBytes) throw EmlTooLargeException()
        output.write(buf, 0, n)
        total += n
    }
    return total
}

private val EML_BAD_FILENAME_CHARS = Regex("""[\p{Cc}\p{Cf}\p{Zl}\p{Zp}:*?"<>|;/\\]""")
private val EML_WHITESPACE = Regex("""\s+""")

/** Safe `.eml` display name derived only from decoded subject; always ends with `.eml`. */
internal fun emlFileName(rawSubject: String?, maxUtf8Bytes: Int = 180): String {
    val limit = maxOf(16, maxUtf8Bytes)
    val decoded = if (rawSubject.isNullOrBlank()) "" else
        runCatching { javax.mail.internet.MimeUtility.decodeText(rawSubject) }.getOrDefault(rawSubject)
    var stem = decoded.replace(EML_BAD_FILENAME_CHARS, "_")
        .replace(EML_WHITESPACE, " ")
        .trim(' ', '.', '-', '_')
    while (stem.endsWith(".eml", ignoreCase = true)) {
        stem = stem.dropLast(4).trim(' ', '.', '-', '_')
    }
    if (stem.isBlank() || stem == "无主题" || stem == "（无主题）" || stem.equals("(no subject)", true)) {
        stem = "邮件原件"
    }
    val suffix = ".eml"
    val maxStemBytes = maxOf(8, limit - suffix.toByteArray(Charsets.UTF_8).size)
    if (stem.toByteArray(Charsets.UTF_8).size > maxStemBytes) {
        val sb = StringBuilder()
        var bytes = 0
        var idx = 0
        while (idx < stem.length) {
            val cp = stem.codePointAt(idx)
            val piece = String(Character.toChars(cp))
            val w = piece.toByteArray(Charsets.UTF_8).size
            if (bytes + w > maxStemBytes - 3) break // reserve 3 bytes for ellipsis
            sb.append(piece)
            bytes += w
            idx += Character.charCount(cp)
        }
        stem = sb.toString().trimEnd(' ', '.') + "…"
    }
    stem = stem.trim(' ', '.').ifBlank { "邮件原件" }
    return stem + suffix
}

/** Pure classification returning a sanitized Chinese user-facing message (never logs/echoes raw error text). */
internal fun emlFailureText(error: Throwable): String {
    var cur: Throwable? = error
    var depth = 0
    while (cur != null && depth < 12) {
        when (cur) {
            is java.util.concurrent.CancellationException -> return "已取消下载"
            is EmlAuthException -> return "邮箱授权已失效，请在「设置 → 我的邮箱」重新授权后再导出"
            is EmlInvalidSourceException -> return "邮件来源已变化或已移出收件箱，请刷新收件箱后重试"
            is EmlUnsupportedException -> return "当前邮箱服务器不支持安全读取原始邮件，未修改已读状态"
            is EmlTooLargeException -> return "原始邮件超过 16MB 导出上限，请前往网页邮箱下载"
            is EmlCorruptException -> return "原始邮件数据不完整或已损坏，请稍后重试"
            is EmlNetworkException -> return "网络连接异常或服务繁忙，请检查网络后重试"
            is EmlStorageException -> return "保存原始邮件失败，请检查存储空间后重试"
            is javax.mail.AuthenticationFailedException -> return "邮箱登录失败，请检查专用密码或授权码"
            is com.sun.mail.iap.BadCommandException, is com.sun.mail.iap.CommandFailedException ->
                return "当前邮箱服务器不支持安全读取原始邮件，未修改已读状态"
            is com.sun.mail.iap.ConnectionException -> return "网络连接中断，请检查网络后重试"
            is javax.mail.FolderClosedException, is javax.mail.StoreClosedException ->
                return "邮箱连接已断开，请稍后重试"
            is java.net.SocketTimeoutException, is java.net.ConnectException,
            is java.net.UnknownHostException, is javax.net.ssl.SSLException ->
                return "网络连接异常，请检查网络后重试"
            is java.io.IOException -> return "网络或数据传输异常，请稍后重试"
            is SecurityException -> return "没有保存或分享文件的权限，请稍后重试"
        }
        cur = cur.cause
        depth++
    }
    if (error is IllegalStateException || error is IllegalArgumentException) {
        return "原始邮件校验未通过，请刷新收件箱后重试"
    }
    return "原始邮件下载失败，请稍后重试"
}

/** Abstracts pending-download storage so publish-or-rollback lifecycle is verifiable on pure JVM. */
internal interface EmlPendingOps<H : Any> {
    fun insertPending(initialName: String): H
    fun openForWrite(handle: H): java.io.OutputStream
    fun openForRead(handle: H): InputStream
    fun publish(handle: H, finalName: String): Boolean
    fun delete(handle: H)
    fun displayNameOf(handle: H): String?
}

internal data class EmlPendingResult<H : Any>(val handle: H, val name: String, val bytes: Long)

internal class EmlPendingResultData(val subject: String?, val bytes: Long)

/**
 * Full IS_PENDING transaction:
 * insert pending -> stream & count -> read back & validate exact size + header structure
 * -> publish IS_PENDING=0 -> read back final display name.
 * Any failure, cancellation or exception before publish deletes ONLY this handle.
 */
internal suspend fun <H : Any> runEmlPendingTransaction(
    ops: EmlPendingOps<H>,
    initialTitle: String?,
    writeSource: suspend (java.io.OutputStream) -> String?,
    isCancelled: () -> Boolean
): EmlPendingResult<H> {
    val handle = try {
        ops.insertPending(emlFileName(initialTitle))
    } catch (e: EmlException) {
        throw e
    } catch (e: Throwable) {
        throw EmlStorageException(e)
    }
    var published = false
    try {
        val pair: Pair<String?, Long> = try {
            if (isCancelled()) throw java.util.concurrent.CancellationException()
            val counter = CountingOutput(ops.openForWrite(handle))
            val writeResult = counter.use { w -> writeSource(w).also { w.flush() } }
            val fetchSubject = writeResult
            val expectedDigest = counter.digest()
            if (isCancelled()) throw java.util.concurrent.CancellationException()
            val counted = countAndValidateStream(ops.openForRead(handle), isCancelled, expectedDigest)
            // Exact byte count and SHA-256 of bytes written vs bytes read back.
            if (counter.count <= 0L || counter.count != counted) throw EmlStorageException()
            Pair(fetchSubject, counted)
        } catch (ce: java.util.concurrent.CancellationException) {
            throw ce
        } catch (e: EmlException) {
            throw e
        } catch (e: java.io.IOException) {
            throw EmlStorageException(e)
        } catch (e: Throwable) {
            if (e is java.util.concurrent.CancellationException || isCancelled()) {
                throw java.util.concurrent.CancellationException()
            }
            throw EmlStorageException(e)
        }
        val subject: String? = pair.first
        val verifiedBytes: Long = pair.second
        val finalName = emlFileName(subject ?: initialTitle)
        if (isCancelled()) throw java.util.concurrent.CancellationException()
        val ok = try {
            ops.publish(handle, finalName)
        } catch (e: Throwable) {
            if (e is java.util.concurrent.CancellationException || isCancelled()) {
                throw java.util.concurrent.CancellationException()
            }
            throw EmlStorageException(e)
        }
        if (!ok) throw EmlStorageException()
        published = true
        val resolved = (try {
            ops.displayNameOf(handle)
        } catch (_: Throwable) {
            null as String?
        })?.takeIf { it.isNotBlank() && it.endsWith(".eml", true) } ?: finalName
        return EmlPendingResult(handle, resolved, verifiedBytes)
    } finally {
        if (!published) {
            try {
                ops.delete(handle)
            } catch (_: Throwable) {
                // Best-effort rollback of this pending row only.
            }
        }
    }
}

internal fun countAndValidateStream(
    input: InputStream?,
    isCancelled: () -> Boolean,
    expectedSha256: ByteArray? = null
): Long {
    if (input == null) throw EmlStorageException()
    val header = java.io.ByteArrayOutputStream(minOf(65536, EML_MAX_HEADER_BYTES))
    val digest = java.security.MessageDigest.getInstance("SHA-256")
    input.use { stream ->
        var total = 0L
        val buf = ByteArray(32 * 1024)
        var sepEnd = -1
        var scanner: MultipartDelimiterScanner? = null
        while (true) {
            if (isCancelled() || Thread.currentThread().isInterrupted) {
                throw java.util.concurrent.CancellationException()
            }
            val n = stream.read(buf)
            if (n < 0) break
            total += n
            if (total > EML_MAX_BYTES) throw EmlStorageException()
            digest.update(buf, 0, n)
            if (sepEnd < 0) {
                val headerSizeBefore = header.size()
                val rem = EML_MAX_HEADER_BYTES - headerSizeBefore
                val w = minOf(n, rem)
                if (w > 0) header.write(buf, 0, w)
                val hb = header.toByteArray()
                sepEnd = findHeaderEnd(hb) ?: -1
                if (sepEnd >= 0) {
                    validateEmlBytes(hb.copyOfRange(0, sepEnd))
                    val boundary = topLevelMultipartBoundary(hb.copyOfRange(0, sepEnd))
                    if (boundary != null) {
                        val s = MultipartDelimiterScanner(boundary)
                        scanner = s
                        val hbBodyEnd = headerSizeBefore + w
                        if (sepEnd < hbBodyEnd) s.feed(hb, sepEnd, hbBodyEnd - sepEnd, isCancelled)
                        if (w < n) s.feed(buf, w, n - w, isCancelled)
                    }
                } else if (header.size() >= EML_MAX_HEADER_BYTES) {
                    throw EmlStorageException()
                }
            } else {
                scanner?.feed(buf, 0, n, isCancelled)
            }
        }
        if (expectedSha256 != null &&
            !java.security.MessageDigest.isEqual(digest.digest(), expectedSha256)
        ) {
            throw EmlStorageException()
        }
        if (sepEnd < 0) throw EmlStorageException()
        scanner?.verifyComplete()
        return total
    }
}

/** Parses bounded raw header bytes (unmodified) with InternetHeaders + ContentType. */
private fun topLevelMultipartBoundary(headerBlock: ByteArray): String? {
    val contentTypeRaw = try {
        val headers = javax.mail.internet.InternetHeaders(java.io.ByteArrayInputStream(headerBlock))
        headers.getHeader("Content-Type", null)
    } catch (e: Exception) {
        throw EmlCorruptException(e)
    } ?: return null
    val contentType = try {
        javax.mail.internet.ContentType(contentTypeRaw)
    } catch (e: Exception) {
        throw EmlCorruptException(e)
    }
    if (!contentType.primaryType.equals("multipart", ignoreCase = true)) return null
    return contentType.getParameter("boundary")?.takeIf { it.isNotEmpty() }
        ?: throw EmlCorruptException()
}

/**
 * O(1)-memory line scanner over top-level MIME body: matches whole lines equal to
 * `--boundary` (opening) and `--boundary--` (closing) with optional trailing LWSP only.
 * Requires an opening delimiter followed later by the exact closing delimiter.
 */
private class MultipartDelimiterScanner(boundary: String) {
    private val openDelim = "--$boundary".toByteArray(Charsets.ISO_8859_1)
    private val closeDelim = "--$boundary--".toByteArray(Charsets.ISO_8859_1)
    private val core = ByteArray(maxOf(openDelim.size, closeDelim.size))
    private var coreLen = 0
    private var inTail = false
    private var invalidLine = false
    private var sawOpening = false
    private var closed = false

    fun feed(buf: ByteArray, off: Int, len: Int, isCancelled: () -> Boolean) {
        val end = off + len
        var i = off
        var tick = 0
        while (i < end) {
            if ((++tick and 0xfff) == 0 && isCancelled()) {
                throw java.util.concurrent.CancellationException()
            }
            val b = buf[i++]
            if (b == LF) {
                finishLine()
                coreLen = 0
                inTail = false
                invalidLine = false
            } else if (!closed) {
                if (!inTail && coreLen >= openDelim.size && (b == SP || b == TAB || b == CR)) {
                    inTail = true
                }
                if (inTail) {
                    if (b != SP && b != TAB && b != CR) invalidLine = true
                } else {
                    if (coreLen < core.size) {
                        core[coreLen] = b
                        coreLen++
                    } else {
                        invalidLine = true
                    }
                }
            }
        }
    }

    fun verifyComplete() {
        finishLine()
        if (!sawOpening || !closed) throw EmlCorruptException()
    }

    private fun finishLine() {
        if (invalidLine) return
        if (!sawOpening) {
            if (coreLen == openDelim.size && matches(core, coreLen, openDelim)) sawOpening = true
        } else if (!closed) {
            // Closing delimiter is only accepted strictly after an opening delimiter.
            if (coreLen == closeDelim.size && matches(core, coreLen, closeDelim)) closed = true
        }
    }

    private fun matches(buf: ByteArray, n: Int, expected: ByteArray): Boolean {
        if (n != expected.size) return false
        for (k in 0 until n) if (buf[k] != expected[k]) return false
        return true
    }

    private companion object {
        val CR = '\r'.code.toByte()
        val LF = '\n'.code.toByte()
        val SP = ' '.code.toByte()
        val TAB = '\t'.code.toByte()
    }
}

private class CountingOutput(private val delegate: java.io.OutputStream) : java.io.OutputStream() {
    var count: Long = 0L
        private set
    private val digest = java.security.MessageDigest.getInstance("SHA-256")

    override fun write(b: Int) {
        delegate.write(b)
        digest.update(b.toByte())
        count++
    }

    override fun write(b: ByteArray, off: Int, len: Int) {
        delegate.write(b, off, len)
        digest.update(b, off, len)
        count += len
    }

    fun digest(): ByteArray = digest.digest()

    override fun flush() = delegate.flush()
    override fun close() = delegate.close()
}

private fun findHeaderEnd(b: ByteArray): Int? {
    var i = 0
    while (i < b.size) {
        if (i + 3 < b.size && b[i] == '\r'.code.toByte() && b[i + 1] == '\n'.code.toByte() &&
            b[i + 2] == '\r'.code.toByte() && b[i + 3] == '\n'.code.toByte()
        ) return i + 4
        if (i + 1 < b.size && b[i] == '\n'.code.toByte() && b[i + 1] == '\n'.code.toByte()) return i + 2
        i++
    }
    return null
}
