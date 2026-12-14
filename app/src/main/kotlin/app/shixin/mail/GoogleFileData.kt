package app.shixin.mail

import org.json.JSONObject
import java.util.Base64

// Gmail's message part tree is recursive. Ask only for metadata when listing files.
// The extra child level allows the traversal to detect a too-deep tree.
internal fun attachmentFields(): String {
    val meta = "mimeType,filename,headers(name,value),body(attachmentId,size)"
    var select = "partId"
    repeat(11) { select = "$meta,parts($select)" }
    return "payload($select)"
}

internal fun JSONObject.isFilePart(): Boolean {
    if (optString("filename").isNotBlank()) return true
    val headers = optJSONArray("headers") ?: return false
    for (i in 0 until headers.length()) {
        val h = headers.optJSONObject(i) ?: continue
        if (h.optString("name").equals("content-disposition",true) &&
            h.optString("value").substringBefore(';').trim().equals("attachment",true)) return true
    }
    return false
}

internal fun googleFiles(root: JSONObject, source: String): List<RemoteFile> {
    val files = mutableListOf<RemoteFile>()
    var remaining = 256
    fun visit(part: JSONObject, path: List<Int>) {
        if (--remaining < 0 || path.size > 10) throw FileLimit()
        if (part.isFilePart()) {
            val body = part.optJSONObject("body") ?: return
            files.add(RemoteFile(path,fileLabel(part.optString("filename")),fileType(part.optString("mimeType")),
                body.optLong("size",-1L),source,body.optString("attachmentId")))
            return
        }
        val children = part.optJSONArray("parts") ?: return
        for (i in 0 until children.length()) visit(children.getJSONObject(i),path+i)
    }
    visit(root,emptyList())
    return files
}

internal fun inlineGoogleFile(root: JSONObject,source: String,file: RemoteFile): JSONObject {
    if (file.partId.isNotBlank() || file !in googleFiles(root,source)) throw FileUnavailable()
    return file.path.fold(root) { part, index -> part.getJSONArray("parts").getJSONObject(index) }.getJSONObject("body")
}

internal fun decodeGoogleFile(body: JSONObject,expected: Long,max: Int): ByteArray {
    val reported = body.optLong("size",-1)
    if (expected > max || reported > max || max < 0) throw FileLimit()
    val data = if (reported == 0L && !body.has("data")) "" else body.getString("data")
    if (data.length.toLong() > 4L * ((max.toLong()+2)/3)) throw FileLimit()
    val bytes = Base64.getUrlDecoder().decode(data)
    if (bytes.size > max) throw FileLimit()
    if (listOf(reported,expected).any { it >= 0 && it != bytes.size.toLong() }) throw FileUnavailable()
    return bytes
}
