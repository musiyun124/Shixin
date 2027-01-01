package app.shixin.mail

import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.util.UUID
import javax.mail.Multipart
import javax.mail.Part
import javax.mail.internet.MimeUtility

internal object AttachmentPolicy {
    private const val MIB = 1024 * 1024
    private const val MAX_COUNT = 10
    private const val OUTGOING = 8 * MIB
    private const val INCOMING = 12 * MIB
    // 按 MIME/Base64 编码前的原始大小计量；参数非法或超限返回 -1。
    fun remaining(used: Long, current: Int, adding: Int): Int {
        if (used !in 0L..OUTGOING.toLong() || current !in 0..MAX_COUNT ||
            adding !in 0..(MAX_COUNT - current)) return -1
        return OUTGOING - used.toInt()
    }
    fun incomingLimit(): Int = INCOMING
}
internal class FileLimit : Exception()
internal class FileUnavailable : Exception()
internal data class FileSpec(val name: String, val mime: String, val size: Int,
                             val id: String = UUID.randomUUID().toString())
internal fun validateFiles(files: List<FileSpec>) {
    if (files.any { it.size < 0 } || AttachmentPolicy.remaining(files.sumOf { it.size.toLong() },files.size,0) < 0) throw FileLimit()
    require(files.distinctBy { it.id }.size == files.size)
    files.forEach { require(UUID.fromString(it.id).toString() == it.id && fileLabel(it.name) == it.name && fileType(it.mime) == it.mime) }
}
internal class MailFile(val spec: FileSpec, val bytes: ByteArray) {
    init {
        require(spec.size == bytes.size && spec.name == fileLabel(spec.name) && spec.mime == fileType(spec.mime))
    }
}
internal data class RemoteFile(val path: List<Int>, val name: String, val mime: String,
                               val size: Long, val source: String, val partId: String = "")

private val badName = Regex("""[\p{Cc}\p{Cf}\p{Zl}\p{Zp}:*?"<>|;]""")
private val mimePattern = Regex("""[a-z0-9][a-z0-9.+_-]{0,50}/[a-z0-9][a-z0-9.+_-]{0,96}""")
internal fun fileType(raw: String?): String {
    val type = raw.orEmpty().substringBefore(';').trim().lowercase()
    return if (mimePattern.matches(type) && !type.startsWith("multipart/") && !type.startsWith("message/")) type
           else "application/octet-stream"
}
internal fun fileLabel(raw: String?): String {
    val base = raw.orEmpty().substringAfterLast('/').substringAfterLast('\\')
        .replace(badName, "_").trim(' ', '.').ifBlank { "附件.bin" }
    if (base.toByteArray().size <= 180) return base
    val ext = base.substringAfterLast('.', "").takeIf { it.length in 1..14 && it.all(Char::isLetterOrDigit) }
    val stem = if (ext == null) base else base.dropLast(ext.length + 1)
    val stop = stem.offsetByCodePoints(0, minOf(32, stem.codePointCount(0,stem.length)))
    return stem.substring(0,stop) + "…" + (ext?.let { ".$it" } ?: "")
}

// Provider-reported lengths may be missing or stale. Cap the actual stream, too.
internal fun InputStream.readCapped(max: Int): ByteArray {
    if (max < 0) throw FileLimit()
    val result = ByteArrayOutputStream(minOf(32768, max))
    streamAttachment(this, max, result, {}, {})
    return result.toByteArray()
}

internal fun imapFiles(root: Part, source: String): List<RemoteFile> {
    val result = mutableListOf<RemoteFile>()
    var remaining = 256
    fun visit(p: Part, path: List<Int>) {
        if (--remaining < 0 || path.size > 10) throw FileLimit()
        val name = p.fileName.orEmpty()
        if (name.isNotBlank() || p.disposition.equals(Part.ATTACHMENT, true)) {
            val decoded = try { MimeUtility.decodeText(name) } catch (_: java.io.UnsupportedEncodingException) { name }
            val size = p.size.toLong()
            if (size < -1L) throw FileUnavailable()
            result.add(RemoteFile(path, fileLabel(decoded), fileType(p.contentType), size, source))
        } else if (p.isMimeType("multipart/*")) {
            val parts = p.content as? Multipart ?: throw FileUnavailable()
            val count = parts.count
            if (count < 0) throw FileUnavailable()
            if (count > remaining) throw FileLimit()
            for (i in 0 until count) visit(parts.getBodyPart(i), path + i)
        }
    }
    visit(root, emptyList())
    return result
}
internal fun imapFileStream(
    root: Part, target: RemoteFile, source: String, max: Int,
    out: java.io.OutputStream, checkActive: () -> Unit, progress: (Long) -> Unit
): Long {
    if (max < 0) throw FileLimit()
    if (source != target.source || target.path.size > 10 || target.path.any { it < 0 } || target.size < -1L) throw FileUnavailable()
    checkActive()
    if (target !in imapFiles(root,source)) throw FileUnavailable()
    checkActive()
    val part = target.path.fold(root) { p, index ->
        if (!p.isMimeType("multipart/*")) throw FileUnavailable()
        val parts = p.content as? Multipart ?: throw FileUnavailable()
        if (index !in 0 until parts.count) throw FileUnavailable()
        parts.getBodyPart(index)
    }
    checkActive()
    return part.inputStream.use { streamAttachment(it, max, out, checkActive, progress) }
}

// Compatibility wrapper for byte-array callers; new code streams to an OutputStream.
internal fun imapFileBytes(root: Part, target: RemoteFile, source: String, max: Int): ByteArray {
    val out = ByteArrayOutputStream(minOf(32768, maxOf(max, 0)))
    imapFileStream(root, target, source, max, out, {}, {})
    return out.toByteArray()
}
