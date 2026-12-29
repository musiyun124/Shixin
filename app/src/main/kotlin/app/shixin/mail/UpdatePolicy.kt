package app.shixin.mail

import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener

internal data class ReleaseAsset(
    val name: String,
    val downloadUrl: String,
    val bytes: Long,
)

internal data class PublishedRelease(
    val tag: String,
    val pageUrl: String,
    val notes: String,
    val manifestUrl: String?,
    val assets: List<ReleaseAsset> = emptyList(),
)

internal data class AppUpdate(
    val versionCode: Long,
    val versionName: String,
    val notes: String,
    val apkUrl: String,
    val apkBytes: Long,
    val sha256: String,
    val releaseUrl: String,
)

internal sealed interface UpdateCheckResult {
    data class Current(val publishedVersion: String?) : UpdateCheckResult
    data class Available(val update: AppUpdate) : UpdateCheckResult
}

internal object UpdatePolicy {
    const val LATEST_URL = "https://api.github.com/repos/musiyun124/Shixin/releases/latest"
    const val RELEASES_URL = "https://github.com/musiyun124/Shixin/releases"
    const val MAX_APK_BYTES: Long = 150L * 1024 * 1024

    private const val REPO = "musiyun124/Shixin"
    private const val RELEASE_PAGE_PREFIX = "https://github.com/$REPO/releases/tag/"
    private const val DOWNLOAD_PREFIX = "https://github.com/$REPO/releases/download/"
    private const val MANIFEST_ASSET = "update.json"
    private const val MAX_ASSETS = 200
    private const val MAX_VERSION_LENGTH = 64
    private const val MAX_URL_LENGTH = 300

    private val VERSION_PATTERN =
        Regex("""(?:0|[1-9][0-9]*)(?:\.(?:0|[1-9][0-9]*))+\z""")
    private val TAG_PATTERN =
        Regex("""v?(?:0|[1-9][0-9]*)(?:\.(?:0|[1-9][0-9]*))+\z""")
    private val ASSET_NAME_PATTERN =
        Regex("""[A-Za-z0-9][A-Za-z0-9._-]{0,127}\z""")
    private val SHA256_PATTERN =
        Regex("""[0-9a-f]{64}\z""")
    private val DOWNLOAD_URL_PATTERN = Regex(
        """https://github\.com/musiyun124/Shixin/releases/download/""" +
            """(v?(?:0|[1-9][0-9]*)(?:\.(?:0|[1-9][0-9]*))+)/""" +
            """([A-Za-z0-9][A-Za-z0-9._-]{0,127})\z"""
    )

    private val MANIFEST_KEYS = setOf(
        "schemaVersion",
        "versionCode",
        "versionName",
        "minSdk",
        "abi",
        "apkName",
        "apkBytes",
        "sha256",
    )

    fun parseRelease(json: String): PublishedRelease {
        val root = parseJsonObject(json, "Release JSON")
        val draft = requireBoolean(root, "draft", "Release JSON")
        if (draft) fail("该发布为草稿，不能用于更新")
        val prerelease = requireBoolean(root, "prerelease", "Release JSON")
        if (prerelease) fail("该发布为预发布，不能用于更新")
        val tag = requireString(root, "tag_name", "Release JSON")
        validateTag(tag, "Release tag")
        val pageUrl = requireString(root, "html_url", "Release JSON")
        if (pageUrl != "$RELEASE_PAGE_PREFIX$tag") {
            fail("Release 页面地址不是官方仓库对应标签的发布页")
        }
        val notes = readNotes(root)
        val assetsValue = requireField(root, "assets", "Release JSON")
        val array = assetsValue as? JSONArray
            ?: fail("Release JSON 字段 assets 必须是数组")
        if (array.length() > MAX_ASSETS) fail("Release assets 数量过多")
        val assets = ArrayList<ReleaseAsset>(array.length())
        val names = HashSet<String>()
        var manifestUrl: String? = null
        for (index in 0 until array.length()) {
            val item = array.get(index)
            val obj = item as? JSONObject
                ?: fail("Release assets[$index] 必须是对象")
            val name = requireString(obj, "name", "Release asset")
            if (!ASSET_NAME_PATTERN.matches(name)) {
                fail("Release asset 名称不合法：$name")
            }
            if (!names.add(name)) fail("Release asset 名称重复：$name")
            val url = requireString(obj, "browser_download_url", "Release asset")
            val expectedUrl = "$DOWNLOAD_PREFIX$tag/$name"
            if (url != expectedUrl || !trustedDownloadUrl(url)) {
                fail("Release asset 下载地址不受信任：$name")
            }
            val bytes = requireLongInRange(
                obj,
                "size",
                "Release asset",
                0L,
                Long.MAX_VALUE,
            )
            assets.add(ReleaseAsset(name = name, downloadUrl = url, bytes = bytes))
            if (name == MANIFEST_ASSET) manifestUrl = url
        }
        return PublishedRelease(
            tag = tag,
            pageUrl = pageUrl,
            notes = notes,
            manifestUrl = manifestUrl,
            assets = assets,
        )
    }

    fun parseManifest(
        json: String,
        release: PublishedRelease,
        currentVersionCode: Long,
        currentVersionName: String,
    ): UpdateCheckResult {
        if (currentVersionCode <= 0L) fail("当前版本码无效")
        validateVersionName(currentVersionName, "当前版本名")
        validateTag(release.tag, "Release tag")
        if (release.pageUrl != "$RELEASE_PAGE_PREFIX${release.tag}") {
            fail("Release 页面地址不是官方仓库对应标签的发布页")
        }
        val normalizedTag = release.tag.removePrefix("v")

        val root = parseJsonObject(json, "更新清单")
        val actualKeys = HashSet<String>()
        val iterator = root.keys()
        while (iterator.hasNext()) actualKeys.add(iterator.next())
        if (actualKeys != MANIFEST_KEYS) {
            fail("更新清单包含缺失或未知字段")
        }

        requireExactInt(root, "schemaVersion", 1L, "更新清单")
        val versionCode = requireLongInRange(
            root,
            "versionCode",
            "更新清单",
            1L,
            Long.MAX_VALUE,
        )
        val versionName = requireString(root, "versionName", "更新清单")
        validateVersionName(versionName, "更新清单 versionName")
        if (versionName != normalizedTag) {
            fail("更新清单 versionName 与 Release tag 不一致")
        }
        requireExactInt(root, "minSdk", 31L, "更新清单")
        val abi = requireString(root, "abi", "更新清单")
        if (abi != "arm64-v8a") fail("更新清单 abi 必须为 arm64-v8a")
        val apkName = requireString(root, "apkName", "更新清单")
        if (!ASSET_NAME_PATTERN.matches(apkName) || !apkName.endsWith(".apk")) {
            fail("更新清单 apkName 不合法")
        }
        val apkBytes = requireLongInRange(
            root,
            "apkBytes",
            "更新清单",
            1L,
            MAX_APK_BYTES,
        )
        val sha256 = requireString(root, "sha256", "更新清单")
        if (!SHA256_PATTERN.matches(sha256)) {
            fail("更新清单 sha256 必须是 64 位小写十六进制")
        }

        val codeComparison = versionCode.compareTo(currentVersionCode)
        val nameComparison = compareVersionNames(versionName, currentVersionName)
        val consistent = when {
            codeComparison > 0 -> nameComparison > 0
            codeComparison == 0 -> nameComparison == 0
            else -> nameComparison < 0
        }
        if (!consistent) fail("更新清单版本码与版本名矛盾")

        val nameCounts = HashMap<String, Int>()
        for (asset in release.assets) {
            if (!ASSET_NAME_PATTERN.matches(asset.name)) {
                fail("Release asset 名称不合法：${asset.name}")
            }
            nameCounts[asset.name] = (nameCounts[asset.name] ?: 0) + 1
        }
        if (nameCounts.values.any { it != 1 }) {
            fail("Release asset 名称重复")
        }
        if ((nameCounts[apkName] ?: 0) != 1) {
            fail("Release 中缺少唯一的 APK 资产：$apkName")
        }
        val asset = release.assets.single { it.name == apkName }
        val expectedUrl = "$DOWNLOAD_PREFIX${release.tag}/$apkName"
        if (asset.downloadUrl != expectedUrl || !trustedDownloadUrl(asset.downloadUrl)) {
            fail("APK 下载地址不受信任")
        }
        if (asset.bytes != apkBytes) {
            fail("更新清单 apkBytes 与 Release 资产大小不一致")
        }

        if (codeComparison <= 0) {
            return UpdateCheckResult.Current(publishedVersion = versionName)
        }
        return UpdateCheckResult.Available(
            AppUpdate(
                versionCode = versionCode,
                versionName = versionName,
                notes = release.notes,
                apkUrl = asset.downloadUrl,
                apkBytes = apkBytes,
                sha256 = sha256,
                releaseUrl = release.pageUrl,
            )
        )
    }

    fun trustedDownloadUrl(url: String): Boolean {
        if (url.length > MAX_URL_LENGTH) return false
        val match = DOWNLOAD_URL_PATTERN.matchEntire(url) ?: return false
        val tag = match.groupValues[1]
        if (tag.length > MAX_VERSION_LENGTH) return false
        return true
    }

    private fun parseJsonObject(json: String, label: String): JSONObject {
        val trimmed = json.trim()
        if (trimmed.length < 2 || !trimmed.startsWith("{") || !trimmed.endsWith("}")) {
            fail("$label 不是有效的 JSON 对象")
        }
        val tokener = JSONTokener(trimmed)
        val value = try {
            tokener.nextValue()
        } catch (e: Exception) {
            throw IllegalArgumentException("$label 不是有效的 JSON", e)
        }
        if (value !is JSONObject) fail("$label 不是 JSON 对象")
        val trailing = try {
            tokener.nextClean()
        } catch (e: Exception) {
            throw IllegalArgumentException("$label 包含无效字符", e)
        }
        if (trailing != '\u0000') fail("$label 包含多余内容")
        return value
    }

    private fun requireField(obj: JSONObject, key: String, label: String): Any {
        if (!obj.has(key) || obj.isNull(key)) fail("$label 缺少字段 $key")
        return obj.get(key)
    }

    private fun requireString(obj: JSONObject, key: String, label: String): String {
        val value = requireField(obj, key, label)
        return value as? String ?: fail("$label 字段 $key 必须是字符串")
    }

    private fun requireBoolean(obj: JSONObject, key: String, label: String): Boolean {
        val value = requireField(obj, key, label)
        return value as? Boolean ?: fail("$label 字段 $key 必须是布尔值")
    }

    private fun requireExactInt(
        obj: JSONObject,
        key: String,
        expected: Long,
        label: String,
    ) {
        val value = requireField(obj, key, label)
        val number = when (value) {
            is Int -> value.toLong()
            is Long -> value
            else -> fail("$label 字段 $key 必须是整数")
        }
        if (number != expected) fail("$label 字段 $key 必须为 $expected")
    }

    private fun requireLongInRange(
        obj: JSONObject,
        key: String,
        label: String,
        minimum: Long,
        maximum: Long,
    ): Long {
        val value = requireField(obj, key, label)
        val number = when (value) {
            is Int -> value.toLong()
            is Long -> value
            else -> fail("$label 字段 $key 必须是整数")
        }
        if (number < minimum || number > maximum) {
            fail("$label 字段 $key 超出允许范围")
        }
        return number
    }

    private fun readNotes(root: JSONObject): String {
        if (!root.has("body") || root.isNull("body")) return ""
        val value = root.get("body")
        return value as? String ?: fail("Release JSON 字段 body 必须是字符串或 null")
    }

    private fun validateTag(tag: String, label: String) {
        if (tag.length > MAX_VERSION_LENGTH || !TAG_PATTERN.matches(tag)) {
            fail("$label 不是受支持的正式数字点版本标签")
        }
    }

    private fun validateVersionName(name: String, label: String) {
        if (name.length > MAX_VERSION_LENGTH || !VERSION_PATTERN.matches(name)) {
            fail("$label 不是正式数字点版本")
        }
    }

    private fun compareVersionNames(left: String, right: String): Int {
        val a = left.split('.')
        val b = right.split('.')
        val count = maxOf(a.size, b.size)
        for (index in 0 until count) {
            val x = a.getOrNull(index) ?: "0"
            val y = b.getOrNull(index) ?: "0"
            if (x.length != y.length) return x.length.compareTo(y.length)
            val compared = x.compareTo(y)
            if (compared != 0) return compared
        }
        return 0
    }

    private fun fail(message: String): Nothing = throw IllegalArgumentException(message)
}
