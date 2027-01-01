package app.shixin.mail

import org.json.JSONArray
import org.json.JSONObject
import java.util.Base64

// Unknown is represented only by an absent field, never by coercing strings, fractions,
// JSON null, booleans or overflowing integers into plausible provider metadata.
internal fun attachmentSize(json: JSONObject, key: String = "size"): Long {
    if (!json.has(key)) return -1L
    val size = when (val value = json.opt(key)) {
        is Int -> value.toLong()
        is Long -> value
        else -> throw FileUnavailable()
    }
    if (size < 0L) throw FileUnavailable()
    return size
}

private fun JSONObject.attachmentString(key: String): String =
    if (!has(key)) "" else opt(key) as? String ?: throw FileUnavailable()

private fun JSONObject.attachmentArray(key: String): JSONArray? =
    if (!has(key)) null else optJSONArray(key) ?: throw FileUnavailable()

private fun JSONObject.requireAttachmentMetadata() {
    if (has("error")) throw FileUnavailable()
    attachmentString("filename")
    val mime = attachmentString("mimeType")
    if (mime.isBlank()) throw FileUnavailable()
}

// Gmail's message part tree is recursive. Ask only for metadata when listing files.
// The extra child level allows the traversal to detect a too-deep tree.
internal fun attachmentFields(): String {
    val meta = "mimeType,filename,headers(name,value),body(attachmentId,size)"
    var select = "partId"
    repeat(11) { select = "$meta,parts($select)" }
    return "payload($select)"
}

// GoogleMail.body uses this only to skip attachments. Keep unrelated metadata optional.
internal fun JSONObject.isFilePart(): Boolean {
    if (optString("filename").isNotBlank()) return true
    val headers = optJSONArray("headers") ?: return false
    for (i in 0 until headers.length()) {
        val h = headers.optJSONObject(i) ?: continue
        if (h.optString("name").equals("content-disposition", true) &&
            h.optString("value").substringBefore(';').trim().equals("attachment", true)) return true
    }
    return false
}

private fun JSONObject.isFilePartStrict(): Boolean {
    requireAttachmentMetadata()
    var attached = attachmentString("filename").isNotBlank()
    val headers = attachmentArray("headers") ?: return attached
    for (i in 0 until headers.length()) {
        val h = headers.optJSONObject(i) ?: throw FileUnavailable()
        val name = h.attachmentString("name")
        val value = h.attachmentString("value")
        if (name.equals("content-disposition", true) &&
            value.substringBefore(';').trim().equals("attachment", true)) attached = true
    }
    return attached
}

internal fun googleFiles(root: JSONObject, source: String): List<RemoteFile> {
    val files = mutableListOf<RemoteFile>()
    var remaining = 256
    fun visit(part: JSONObject, path: List<Int>, collect: Boolean) {
        if (--remaining < 0 || path.size > 10) throw FileLimit()
        val attached = part.isFilePartStrict()
        val children = part.attachmentArray("parts")
        val body = if (!part.has("body")) null else part.optJSONObject("body") ?: throw FileUnavailable()
        if (body?.has("error") == true) throw FileUnavailable()
        val size = body?.let { attachmentSize(it) } ?: -1L
        val id = body?.attachmentString("attachmentId").orEmpty()
        if (id.isNotEmpty() && id.isBlank()) throw FileUnavailable()
        if (attached) {
            if (body == null) throw FileUnavailable()
            if (collect) files.add(RemoteFile(path, fileLabel(part.attachmentString("filename")),
                fileType(part.attachmentString("mimeType")), size, source, id))
        }
        if (body == null && children?.length() == 0) throw FileUnavailable()
        if (children == null) {
            if (part.attachmentString("mimeType").startsWith("multipart/", true) || body == null) throw FileUnavailable()
            return
        }
        if (children.length() > remaining) throw FileLimit()
        for (i in 0 until children.length()) visit(children.optJSONObject(i) ?: throw FileUnavailable(), path + i, collect && !attached)
    }
    visit(root, emptyList(), true)
    return files
}

internal fun inlineGoogleFile(root: JSONObject, source: String, file: RemoteFile): JSONObject {
    if (file.partId.isNotBlank() || file !in googleFiles(root, source)) throw FileUnavailable()
    var part = root
    for (index in file.path) {
        part = part.optJSONArray("parts")?.optJSONObject(index) ?: throw FileUnavailable()
    }
    return part.optJSONObject("body") ?: throw FileUnavailable()
}

internal fun decodeGoogleFile(body: JSONObject, expected: Long, max: Int): ByteArray {
    if (body.has("error") || expected < -1L) throw FileUnavailable()
    val reported = attachmentSize(body)
    if (expected > max || reported > max || max < 0) throw FileLimit()
    val data = if (reported == 0L && !body.has("data")) "" else body.opt("data") as? String ?: throw FileUnavailable()
    if (data.length.toLong() > 4L * ((max.toLong() + 2) / 3)) throw FileLimit()
    val bytes = try { Base64.getUrlDecoder().decode(data) } catch (_: IllegalArgumentException) { throw FileUnavailable() }
    if (bytes.size > max) throw FileLimit()
    if (listOf(reported, expected).any { it >= 0 && it != bytes.size.toLong() }) throw FileUnavailable()
    return bytes
}
