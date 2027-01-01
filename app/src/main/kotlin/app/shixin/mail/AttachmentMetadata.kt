package app.shixin.mail

import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener

internal fun encodeRemoteFiles(files: List<RemoteFile>): String {
    val array = JSONArray()
    for (f in files) array.put(JSONObject().put("p", JSONArray(f.path)).put("n", f.name).put("m", f.mime)
        .put("s", f.size).put("src", f.source).put("id", f.partId))
    return array.toString()
}

// Cache corruption is a cache MISS, never a partial listing or a fabricated empty list.
// Do not use opt*, numeric coercion or continue here: one bad entry invalidates the lot.
internal fun decodeRemoteFiles(raw: String): List<RemoteFile> {
    require(raw.length <= 1024 * 1024)
    val reader = JSONTokener(raw)
    val array = reader.nextValue() as? JSONArray ?: throw FileUnavailable()
    require(reader.nextClean() == '\u0000' && array.length() <= 256)
    fun JSONObject.text(key: String): String = get(key) as? String ?: throw FileUnavailable()
    val result = List(array.length()) { index ->
        val item = array.get(index) as? JSONObject ?: throw FileUnavailable()
        val path = item.get("p") as? JSONArray ?: throw FileUnavailable()
        require(path.length() <= 10)
        val parts = List(path.length()) { position ->
            val value = path.get(position)
            require(value is Int || value is Long)
            val number = (value as Number).toLong()
            require(number in 0L..Int.MAX_VALUE.toLong())
            number.toInt()
        }
        val name = item.text("n")
        val mime = item.text("m")
        val source = item.text("src")
        val id = item.text("id")
        val sizeValue = item.get("s")
        require(sizeValue is Int || sizeValue is Long)
        val size = (sizeValue as Number).toLong()
        require(size >= -1 && name == fileLabel(name) && mime == fileType(mime))
        require(source.isNotBlank() && source.length <= 256 && id.length <= 2048)
        RemoteFile(parts, name, mime, size, source, id)
    }
    require(result.map { it.path }.distinct().size == result.size)
    require(result.map { it.source }.distinct().size <= 1)
    return result
}

internal fun encodeRemoteFileCache(source:String, files:List<RemoteFile>):String {
    require(source.isNotBlank() && source.length <= 256 && files.all { it.source == source })
    return JSONObject().put("source",source).put("files",JSONArray(encodeRemoteFiles(files))).toString()
}

internal fun decodeRemoteFileCache(raw:String, expectedSource:String):List<RemoteFile> {
    require(raw.length <= 1024 * 1024 && expectedSource.isNotBlank())
    val reader=JSONTokener(raw)
    val envelope=reader.nextValue() as? JSONObject ?: throw FileUnavailable()
    require(reader.nextClean() == '\u0000')
    require(envelope.get("source") is String && envelope.get("source") == expectedSource)
    val files=envelope.get("files") as? JSONArray ?: throw FileUnavailable()
    return decodeRemoteFiles(files.toString()).also { require(it.all { file -> file.source == expectedSource }) }
}

// Use ceiling division: a 3199px dimension sampled by 2 is still 1600px, while
// integer-floor based decisions can accidentally allow larger allocations.
internal fun attachmentImageSample(width: Int, height: Int, edge: Int = 1600): Int {
    require(width in 1..32768 && height in 1..32768 && edge > 0)
    require(width.toLong() * height <= 80_000_000L)
    var sample = 1
    while ((maxOf(width, height).toLong() + sample - 1) / sample > edge) sample *= 2
    return sample
}
