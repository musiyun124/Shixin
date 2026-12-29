package app.shixin.mail

import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.URI
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener

internal class ThirdPartyLicenseException(message: String, cause: Throwable? = null) :
    Exception(message, cause)

internal data class ThirdPartyDocument(
    val title: String,
    val assetPath: String,
)

internal data class ThirdPartyComponent(
    val name: String,
    val version: String,
    val artifacts: List<String>,
    val projectUrl: String,
    val license: String,
    val status: String,
    val documents: List<ThirdPartyDocument>,
)

internal data class ThirdPartyLicenseIndex(
    val components: List<ThirdPartyComponent>,
)

/**
 * Pure validation and text-shaping rules for the offline third-party license pages.
 * Asset access stays in the UI layer so this object can be exercised by JVM unit tests.
 */
internal object ThirdPartyLicensePolicy {
    const val INDEX_ASSET_PATH = "third_party/index.json"
    const val MAX_INDEX_BYTES = 512 * 1024
    const val MAX_DOCUMENT_BYTES = 1024 * 1024
    const val DEFAULT_CHUNK_CHARS = 2000

    private val ALLOWED_DOCUMENT_PREFIXES = listOf(
        "third_party/",
        "licenses/coui-load-older/",
    )
    private val SAFE_DOCUMENT_PATH = Regex("^[A-Za-z0-9._/-]+$")
    private val ARTIFACT_COORDINATE =
        Regex("^[A-Za-z0-9_.-]+:[A-Za-z0-9_.-]+:[A-Za-z0-9_.+-]+$")
    private val ROOT_KEYS = setOf("schemaVersion", "components")
    private val COMPONENT_KEYS = setOf(
        "name",
        "version",
        "artifacts",
        "projectUrl",
        "license",
        "status",
        "documents",
    )
    private val DOCUMENT_KEYS = setOf("title", "assetPath")

    fun validateDocumentAssetPath(assetPath: String): String {
        if (assetPath.isEmpty()) fail("许可文档路径为空")
        if (assetPath.length > 1024) fail("许可文档路径过长")
        if (!SAFE_DOCUMENT_PATH.matches(assetPath)) {
            fail("许可文档路径包含不允许的字符：$assetPath")
        }
        if (assetPath.startsWith("/")) fail("许可文档路径不能是绝对路径：$assetPath")
        val allowedPrefix = ALLOWED_DOCUMENT_PREFIXES.firstOrNull { assetPath.startsWith(it) }
            ?: fail("许可文档路径不在允许的本地目录内：$assetPath")
        val segments = assetPath.split('/')
        if (segments.any { it.isEmpty() || it == "." || it == ".." }) {
            fail("许可文档路径必须为规范相对路径：$assetPath")
        }
        if (assetPath == allowedPrefix || assetPath.removePrefix(allowedPrefix).isEmpty()) {
            fail("许可文档路径缺少文件名：$assetPath")
        }
        return assetPath
    }

    fun isUnverifiedStatus(status: String): Boolean = status.contains("待核实")

    fun isNonOpenSource(component: ThirdPartyComponent): Boolean =
        component.status.contains("非开源") ||
            component.license.contains("非开源") ||
            component.license.contains("专有")

    fun statusCounts(components: List<ThirdPartyComponent>): List<Pair<String, Int>> {
        val counts = LinkedHashMap<String, Int>()
        for (component in components) {
            counts[component.status] = (counts[component.status] ?: 0) + 1
        }
        return counts.map { it.key to it.value }
    }

    fun parseIndex(json: String): ThirdPartyLicenseIndex {
        if (json.toByteArray(StandardCharsets.UTF_8).size > MAX_INDEX_BYTES) {
            fail("许可索引超过 512 KiB 上限")
        }
        val root = parseJsonObject(json, "许可索引")
        if (objectKeys(root) != ROOT_KEYS) fail("许可索引顶层字段不符合 schemaVersion 1 约定")
        requireExactInt(root, "schemaVersion", 1L, "许可索引")
        val array = root.opt("components") as? JSONArray
            ?: fail("许可索引 components 必须是数组")
        if (array.length() == 0) fail("许可索引 components 不能为空")
        val components = ArrayList<ThirdPartyComponent>(array.length())
        val seenArtifacts = HashSet<String>()
        for (index in 0 until array.length()) {
            val label = "components[$index]"
            val obj = array.opt(index) as? JSONObject ?: fail("许可索引 $label 必须是对象")
            if (objectKeys(obj) != COMPONENT_KEYS) {
                fail("许可索引 $label 字段不符合约定")
            }
            val name = requireNonBlankString(obj, "name", label)
            val version = requireNonBlankString(obj, "version", label)
            val componentLabel = "$name（$version）"
            val artifactsArray = obj.opt("artifacts") as? JSONArray
                ?: fail("组件 $componentLabel 的 artifacts 必须是数组")
            if (artifactsArray.length() == 0) {
                fail("组件 $componentLabel 的 artifacts 不能为空")
            }
            val artifacts = ArrayList<String>(artifactsArray.length())
            for (artifactIndex in 0 until artifactsArray.length()) {
                val coordinate = artifactsArray.opt(artifactIndex) as? String
                    ?: fail("组件 $componentLabel 的 artifact 必须是字符串")
                if (!ARTIFACT_COORDINATE.matches(coordinate)) {
                    fail("组件 $componentLabel 的 artifact 坐标无效：$coordinate")
                }
                if (!seenArtifacts.add(coordinate)) {
                    fail("artifact 坐标重复：$coordinate")
                }
                if (coordinate.split(':')[1].endsWith("-bom")) {
                    fail("组件 $componentLabel 不应把 BOM 列为 runtime artifact：$coordinate")
                }
                artifacts.add(coordinate)
            }
            val projectUrl = requireNonBlankString(obj, "projectUrl", componentLabel)
            validateProjectUrl(projectUrl, componentLabel)
            val license = requireNonBlankString(obj, "license", componentLabel)
            val status = requireNonBlankString(obj, "status", componentLabel)
            val documentsArray = obj.opt("documents") as? JSONArray
                ?: fail("组件 $componentLabel 的 documents 必须是数组")
            if (documentsArray.length() == 0) {
                fail("组件 $componentLabel 的 documents 不能为空")
            }
            val documents = ArrayList<ThirdPartyDocument>(documentsArray.length())
            for (documentIndex in 0 until documentsArray.length()) {
                val documentLabel = "$componentLabel documents[$documentIndex]"
                val document = documentsArray.opt(documentIndex) as? JSONObject
                    ?: fail("$documentLabel 必须是对象")
                if (objectKeys(document) != DOCUMENT_KEYS) {
                    fail("$documentLabel 字段不符合约定")
                }
                val title = requireNonBlankString(document, "title", documentLabel)
                val assetPath = requireNonBlankString(document, "assetPath", documentLabel)
                validateDocumentAssetPath(assetPath)
                documents.add(ThirdPartyDocument(title = title, assetPath = assetPath))
            }
            components.add(
                ThirdPartyComponent(
                    name = name,
                    version = version,
                    artifacts = artifacts,
                    projectUrl = projectUrl,
                    license = license,
                    status = status,
                    documents = documents,
                )
            )
        }
        return ThirdPartyLicenseIndex(components)
    }

    fun validateIndexBytes(bytes: ByteArray): ThirdPartyLicenseIndex {
        if (bytes.size > MAX_INDEX_BYTES) fail("许可索引超过 512 KiB 上限")
        if (bytes.isEmpty()) fail("许可索引为空")
        var text = decodeUtf8(bytes, "许可索引")
        if (text.startsWith("\uFEFF")) text = text.substring(1)
        return parseIndex(text)
    }

    fun loadIndex(input: InputStream): ThirdPartyLicenseIndex {
        val bytes = readBounded(input, MAX_INDEX_BYTES, "许可索引")
        return validateIndexBytes(bytes)
    }

    fun validateDocumentBytes(bytes: ByteArray): String {
        if (bytes.size > MAX_DOCUMENT_BYTES) fail("许可文档超过 1 MiB 上限")
        if (bytes.isEmpty()) fail("许可文档为空")
        var text = decodeUtf8(bytes, "许可文档")
        if (text.startsWith("\uFEFF")) text = text.substring(1)
        if (text.isBlank()) fail("许可文档内容为空")
        return text
    }

    fun loadDocument(input: InputStream, assetPath: String): String {
        validateDocumentAssetPath(assetPath)
        val bytes = readBounded(input, MAX_DOCUMENT_BYTES, "许可文档")
        return validateDocumentBytes(bytes)
    }

    /**
     * Splits text into bounded, selectable blocks without dropping or rewriting any character.
     * Concatenating the returned chunks always yields the original [text].
     */
    fun splitDocumentChunks(text: String, maxChars: Int = DEFAULT_CHUNK_CHARS): List<String> {
        if (maxChars <= 0) fail("分段长度必须大于 0")
        if (text.isEmpty()) return emptyList()
        val chunks = ArrayList<String>()
        var start = 0
        while (start < text.length) {
            val hardEnd = minOf(start + maxChars, text.length)
            var end = hardEnd
            if (hardEnd < text.length) {
                val paragraph = if (hardEnd >= start + 2) {
                    text.lastIndexOf("\n\n", hardEnd - 2)
                } else {
                    -1
                }
                val line = text.lastIndexOf('\n', hardEnd - 1)
                val softLimit = start + maxChars / 2
                end = when {
                    paragraph >= softLimit -> paragraph + 2
                    line >= softLimit -> line + 1
                    paragraph > start -> paragraph + 2
                    line > start -> line + 1
                    else -> hardEnd
                }
            }
            if (end <= start) end = hardEnd
            chunks.add(text.substring(start, end))
            start = end
        }
        return chunks
    }

    private fun readBounded(input: InputStream, maxBytes: Int, label: String): ByteArray {
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        var total = 0
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            if (read == 0) continue
            total += read
            if (total > maxBytes) {
                fail("$label 超过大小上限（${limitLabel(maxBytes)}）")
            }
            output.write(buffer, 0, read)
        }
        return output.toByteArray()
    }

    private fun limitLabel(maxBytes: Int): String =
        if (maxBytes == MAX_DOCUMENT_BYTES) "1 MiB" else "${maxBytes / 1024} KiB"

    private fun decodeUtf8(bytes: ByteArray, label: String): String {
        val decoder = StandardCharsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
        return try {
            decoder.decode(ByteBuffer.wrap(bytes)).toString()
        } catch (e: CharacterCodingException) {
            throw ThirdPartyLicenseException("$label 不是有效的 UTF-8 文本", e)
        }
    }

    private fun parseJsonObject(json: String, label: String): JSONObject {
        val trimmed = json.removePrefix("\uFEFF").trim()
        if (trimmed.length < 2 || !trimmed.startsWith("{") || !trimmed.endsWith("}")) {
            fail("$label 不是有效的 JSON 对象")
        }
        val tokener = JSONTokener(trimmed)
        val value = try {
            tokener.nextValue()
        } catch (e: Exception) {
            throw ThirdPartyLicenseException("$label 不是有效的 JSON", e)
        }
        if (value !is JSONObject) fail("$label 不是 JSON 对象")
        val trailing = try {
            tokener.nextClean()
        } catch (e: Exception) {
            throw ThirdPartyLicenseException("$label 包含无效字符", e)
        }
        if (trailing != '\u0000') fail("$label 包含多余内容")
        return value
    }

    // Android 的 org.json.JSONObject 没有 keySet()（只有 keys()），不能依赖 JVM org.json 的行为。
    private fun objectKeys(obj: JSONObject): Set<String> =
        obj.keys().asSequence().toSet()

    private fun requireNonBlankString(obj: JSONObject, key: String, label: String): String {
        val value = if (obj.has(key) && !obj.isNull(key)) obj.opt(key) else null
        val text = value as? String ?: fail("$label 字段 $key 必须是字符串")
        if (text.isBlank()) fail("$label 字段 $key 不能为空")
        return text
    }

    private fun requireExactInt(obj: JSONObject, key: String, expected: Long, label: String) {
        val value = if (obj.has(key) && !obj.isNull(key)) obj.opt(key) else null
        val number = when (value) {
            is Int -> value.toLong()
            is Long -> value
            else -> fail("$label 字段 $key 必须是整数")
        }
        if (number != expected) fail("$label 字段 $key 必须为 $expected")
    }

    private fun validateProjectUrl(url: String, label: String) {
        if (url.any { it.isWhitespace() || it.code < 0x20 || it.code == 0x7F }) {
            fail("组件 $label 的 projectUrl 包含无效字符")
        }
        val uri = try {
            URI(url)
        } catch (e: Exception) {
            throw ThirdPartyLicenseException("组件 $label 的 projectUrl 无效", e)
        }
        val scheme = uri.scheme?.lowercase()
        if (scheme != "https" && scheme != "http") {
            fail("组件 $label 的 projectUrl 必须为 http(s) 地址")
        }
        if (uri.host.isNullOrBlank()) fail("组件 $label 的 projectUrl 缺少主机名")
    }

    private fun fail(message: String): Nothing = throw ThirdPartyLicenseException(message)
}
