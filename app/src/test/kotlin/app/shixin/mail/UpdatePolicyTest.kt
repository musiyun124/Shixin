package app.shixin.mail

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdatePolicyTest {
    private val sha = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef"
    private val apkName = "shixin-0.6.160-arm64-v8a-release.apk"
    private val apkBytes = "123456"
    private val basePage = "https://github.com/musiyun124/Shixin/releases/tag/v0.6.160"
    private val baseDownload = "https://github.com/musiyun124/Shixin/releases/download/v0.6.160"
    private val baseManifestUrl = "$baseDownload/update.json"

    private fun assetJson(
        name: String = "update.json",
        tag: String = "v0.6.160",
        size: String = "500",
        url: String? = null,
    ): String {
        val download = url ?: "https://github.com/musiyun124/Shixin/releases/download/$tag/$name"
        return """{"name":"$name","browser_download_url":"$download","size":$size}"""
    }

    private fun defaultAssets(
        tag: String = "v0.6.160",
        apk: String = apkName,
        size: String = apkBytes,
    ): String = "[${assetJson("update.json", tag, "500")},${assetJson(apk, tag, size)}]"

    private fun releaseJson(
        tag: String = "v0.6.160",
        draft: String = "false",
        prerelease: String = "false",
        htmlUrl: String? = null,
        bodyJson: String = "\"修复若干问题\"",
        assetsJson: String? = null,
    ): String {
        val page = htmlUrl ?: "https://github.com/musiyun124/Shixin/releases/tag/$tag"
        val assets = assetsJson ?: defaultAssets(tag)
        return """{"tag_name":"$tag","draft":$draft,"prerelease":$prerelease,"html_url":"$page","body":$bodyJson,"assets":$assets}"""
    }

    private fun manifestJson(
        versionCode: String = "180",
        versionName: String = "0.6.160",
        schemaVersion: String = "1",
        minSdk: String = "31",
        abiJson: String = "\"arm64-v8a\"",
        apkNameJson: String = "\"$apkName\"",
        bytes: String = apkBytes,
        shaJson: String = "\"$sha\"",
        extra: String = "",
    ): String = """{"schemaVersion":$schemaVersion,"versionCode":$versionCode,"versionName":"$versionName","minSdk":$minSdk,"abi":$abiJson,"apkName":$apkNameJson,"apkBytes":$bytes,"sha256":$shaJson$extra}"""

    private fun releaseFor(version: String): PublishedRelease {
        val tag = "v$version"
        val name = "shixin-$version-arm64-v8a-release.apk"
        val json = releaseJson(
            tag = tag,
            assetsJson = defaultAssets(tag = tag, apk = name, size = apkBytes),
        )
        return UpdatePolicy.parseRelease(json)
    }

    private fun manifestFor(
        version: String,
        versionCode: String,
        currentCode: Long,
        currentName: String,
    ): UpdateCheckResult {
        val release = releaseFor(version)
        val json = manifestJson(
            versionCode = versionCode,
            versionName = version,
            apkNameJson = "\"shixin-$version-arm64-v8a-release.apk\"",
        )
        return UpdatePolicy.parseManifest(json, release, currentCode, currentName)
    }

    private fun assertInvalid(block: () -> Unit) {
        assertThrows(IllegalArgumentException::class.java) { block() }
    }

    @Test
    fun parseReleaseValidReturnsOfficialMetadata() {
        val release = UpdatePolicy.parseRelease(releaseJson())
        assertEquals("v0.6.160", release.tag)
        assertEquals(basePage, release.pageUrl)
        assertEquals("修复若干问题", release.notes)
        assertEquals(baseManifestUrl, release.manifestUrl)
        assertEquals(2, release.assets.size)
        assertEquals("update.json", release.assets[0].name)
        assertEquals(baseManifestUrl, release.assets[0].downloadUrl)
        assertEquals(500L, release.assets[0].bytes)
        assertEquals(apkName, release.assets[1].name)
        assertEquals("$baseDownload/$apkName", release.assets[1].downloadUrl)
        assertEquals(123456L, release.assets[1].bytes)
    }

    @Test
    fun parseReleaseWithoutManifestReturnsNullManifestUrl() {
        val assets = "[${assetJson(apkName, size = apkBytes)}]"
        val release = UpdatePolicy.parseRelease(releaseJson(assetsJson = assets))
        assertNull(release.manifestUrl)
        assertEquals(1, release.assets.size)
        assertEquals(apkName, release.assets.single().name)
    }

    @Test
    fun parseReleaseNullAndMissingBodyBecomeEmptyNotes() {
        val nullBody = UpdatePolicy.parseRelease(releaseJson(bodyJson = "null"))
        assertEquals("", nullBody.notes)
        val raw = """{"tag_name":"v0.6.160","draft":false,"prerelease":false,"html_url":"$basePage","assets":${defaultAssets()}}"""
        val missingBody = UpdatePolicy.parseRelease(raw)
        assertEquals("", missingBody.notes)
    }

    @Test
    fun parseReleaseAcceptsTagWithoutLeadingV() {
        val release = UpdatePolicy.parseRelease(
            releaseJson(
                tag = "0.6.160",
                assetsJson = defaultAssets(tag = "0.6.160"),
            )
        )
        assertEquals("0.6.160", release.tag)
        assertEquals("https://github.com/musiyun124/Shixin/releases/tag/0.6.160", release.pageUrl)
        assertEquals(
            "https://github.com/musiyun124/Shixin/releases/download/0.6.160/update.json",
            release.manifestUrl,
        )
    }

    @Test
    fun parseReleaseRejectsDraftPrereleaseAndWrongBooleanTypes() {
        assertInvalid { UpdatePolicy.parseRelease(releaseJson(draft = "true")) }
        assertInvalid { UpdatePolicy.parseRelease(releaseJson(prerelease = "true")) }
        assertInvalid { UpdatePolicy.parseRelease(releaseJson(draft = "\"false\"")) }
        assertInvalid { UpdatePolicy.parseRelease(releaseJson(prerelease = "0")) }
        val missingDraft = """{"tag_name":"v0.6.160","prerelease":false,"html_url":"$basePage","assets":${defaultAssets()}}"""
        assertInvalid { UpdatePolicy.parseRelease(missingDraft) }
        val missingPrerelease = """{"tag_name":"v0.6.160","draft":false,"html_url":"$basePage","assets":${defaultAssets()}}"""
        assertInvalid { UpdatePolicy.parseRelease(missingPrerelease) }
    }

    @Test
    fun parseReleaseRejectsMalformedJsonAndNonObjects() {
        assertInvalid { UpdatePolicy.parseRelease("") }
        assertInvalid { UpdatePolicy.parseRelease("[]") }
        assertInvalid { UpdatePolicy.parseRelease("\"text\"") }
        assertInvalid { UpdatePolicy.parseRelease("{") }
        assertInvalid { UpdatePolicy.parseRelease("{}") }
        assertInvalid { UpdatePolicy.parseRelease(releaseJson() + "{}") }
        assertInvalid { UpdatePolicy.parseRelease("null") }
    }

    @Test
    fun parseReleaseRejectsInvalidReleaseTags() {
        val badTags = listOf(
            "1",
            "v1",
            "0.6.160-beta",
            "0.6.160+1",
            "v01.6.160",
            "v0.6.0160",
            "V0.6.160",
            "0.6..1",
            "0.6.160 ",
        )
        for (tag in badTags) {
            assertInvalid { UpdatePolicy.parseRelease(releaseJson(tag = tag)) }
        }
        val longTag = "v1." + "0".repeat(63)
        assertInvalid { UpdatePolicy.parseRelease(releaseJson(tag = longTag)) }
    }

    @Test
    fun parseReleaseRejectsWrongPageUrls() {
        val badPages = listOf(
            "http://github.com/musiyun124/Shixin/releases/tag/v0.6.160",
            "https://github.com/musiyun124/Shixin/releases",
            "https://github.com/musiyun124/Shixin/releases/tag/v0.6.159",
            "https://github.com/other/Shixin/releases/tag/v0.6.160",
            "https://github.com/musiyun124/Other/releases/tag/v0.6.160",
            "$basePage?x=1",
            "$basePage#notes",
            "$basePage/",
            "https://user@github.com/musiyun124/Shixin/releases/tag/v0.6.160",
            "https://github.com:443/musiyun124/Shixin/releases/tag/v0.6.160",
            "https://evil.example/musiyun124/Shixin/releases/tag/v0.6.160",
        )
        for (page in badPages) {
            assertInvalid { UpdatePolicy.parseRelease(releaseJson(htmlUrl = page)) }
        }
    }

    @Test
    fun parseReleaseRejectsNonStringReleaseFields() {
        val badTagType = """{"tag_name":123,"draft":false,"prerelease":false,"html_url":"$basePage","assets":${defaultAssets()}}"""
        assertInvalid { UpdatePolicy.parseRelease(badTagType) }
        val badPageType = """{"tag_name":"v0.6.160","draft":false,"prerelease":false,"html_url":null,"assets":${defaultAssets()}}"""
        assertInvalid { UpdatePolicy.parseRelease(badPageType) }
        val badBodyType = releaseJson(bodyJson = "123")
        assertInvalid { UpdatePolicy.parseRelease(badBodyType) }
        val badBodyArray = releaseJson(bodyJson = "[]")
        assertInvalid { UpdatePolicy.parseRelease(badBodyArray) }
    }

    @Test
    fun parseReleaseRejectsAssetsShapeAndMissingFields() {
        assertInvalid { UpdatePolicy.parseRelease(releaseJson(assetsJson = "{}")) }
        assertInvalid { UpdatePolicy.parseRelease(releaseJson(assetsJson = "null")) }
        assertInvalid { UpdatePolicy.parseRelease(releaseJson(assetsJson = "[1]")) }
        assertInvalid { UpdatePolicy.parseRelease(releaseJson(assetsJson = "[\"x\"]")) }
        val missingAssets = """{"tag_name":"v0.6.160","draft":false,"prerelease":false,"html_url":"$basePage"}"""
        assertInvalid { UpdatePolicy.parseRelease(missingAssets) }
        val missingUrl = """[{"name":"update.json","size":10}]"""
        assertInvalid { UpdatePolicy.parseRelease(releaseJson(assetsJson = missingUrl)) }
        val missingName = """[{"browser_download_url":"$baseManifestUrl","size":10}]"""
        assertInvalid { UpdatePolicy.parseRelease(releaseJson(assetsJson = missingName)) }
        val missingSize = """[{"name":"update.json","browser_download_url":"$baseManifestUrl"}]"""
        assertInvalid { UpdatePolicy.parseRelease(releaseJson(assetsJson = missingSize)) }
    }

    @Test
    fun parseReleaseRejectsDuplicateAssets() {
        val duplicateManifest = "[${assetJson("update.json")},${assetJson("update.json")}]"
        assertInvalid { UpdatePolicy.parseRelease(releaseJson(assetsJson = duplicateManifest)) }
        val duplicateApk = "[${assetJson(apkName, size = apkBytes)},${assetJson(apkName, size = apkBytes)}]"
        assertInvalid { UpdatePolicy.parseRelease(releaseJson(assetsJson = duplicateApk)) }
    }

    @Test
    fun parseReleaseRejectsUntrustedAssetDownloadUrls() {
        val badUrls = listOf(
            "http://github.com/musiyun124/Shixin/releases/download/v0.6.160/update.json",
            "https://github.com/musiyun124/Shixin/releases/download/v0.6.159/update.json",
            "https://github.com/other/Shixin/releases/download/v0.6.160/update.json",
            "https://github.com/musiyun124/Other/releases/download/v0.6.160/update.json",
            "https://user@github.com/musiyun124/Shixin/releases/download/v0.6.160/update.json",
            "https://github.com:443/musiyun124/Shixin/releases/download/v0.6.160/update.json",
            "https://github.com/musiyun124/Shixin/releases/download/v0.6.160/update.json?x=1",
            "https://github.com/musiyun124/Shixin/releases/download/v0.6.160/update.json#x",
            "https://github.com/musiyun124/Shixin/releases/download/v0.6.160/other.json",
            "https://github.com/musiyun124/Shixin/releases/download/v0.6.160/sub/update.json",
            "https://github.com/musiyun124/Shixin/releases/download/v0.6.160/update%2Ejson",
            "https://GITHUB.com/musiyun124/Shixin/releases/download/v0.6.160/update.json",
            "https://evil.example/update.json",
            "//github.com/musiyun124/Shixin/releases/download/v0.6.160/update.json",
        )
        for (url in badUrls) {
            assertInvalid {
                UpdatePolicy.parseRelease(releaseJson(assetsJson = "[${assetJson("update.json", url = url)}]"))
            }
        }
    }

    @Test
    fun parseReleaseRejectsInvalidAssetNames() {
        val badNames = listOf(
            "",
            ".",
            "..",
            ".hidden",
            "../update.json",
            "dir/update.json",
            "a\\b.json",
            "update json",
            "更新.json",
            "update%2ejson",
            "a".repeat(129),
        )
        for (name in badNames) {
            val asset = """{"name":"$name","browser_download_url":"$baseDownload/$name","size":10}"""
            assertInvalid { UpdatePolicy.parseRelease(releaseJson(assetsJson = "[$asset]")) }
        }
    }

    @Test
    fun parseReleaseRejectsInvalidAssetSizes() {
        val badSizes = listOf("\"500\"", "500.0", "500.5", "5e2", "-1", "true", "null", "9223372036854775808")
        for (size in badSizes) {
            assertInvalid {
                UpdatePolicy.parseRelease(releaseJson(assetsJson = "[${assetJson("update.json", size = size)}]"))
            }
        }
    }

    @Test
    fun parseManifestAvailableReturnsCompleteUpdate() {
        val release = UpdatePolicy.parseRelease(releaseJson())
        val result = UpdatePolicy.parseManifest(
            manifestJson(),
            release,
            currentVersionCode = 179L,
            currentVersionName = "0.6.159",
        )
        assertTrue(result is UpdateCheckResult.Available)
        val update = (result as UpdateCheckResult.Available).update
        assertEquals(180L, update.versionCode)
        assertEquals("0.6.160", update.versionName)
        assertEquals("修复若干问题", update.notes)
        assertEquals("$baseDownload/$apkName", update.apkUrl)
        assertEquals(123456L, update.apkBytes)
        assertEquals(sha, update.sha256)
        assertEquals(basePage, update.releaseUrl)
    }

    @Test
    fun parseManifestWorksWithTagWithoutV() {
        val release = UpdatePolicy.parseRelease(
            releaseJson(tag = "0.6.160", assetsJson = defaultAssets(tag = "0.6.160"))
        )
        val result = UpdatePolicy.parseManifest(
            manifestJson(),
            release,
            currentVersionCode = 179L,
            currentVersionName = "0.6.159",
        )
        assertTrue(result is UpdateCheckResult.Available)
        val update = (result as UpdateCheckResult.Available).update
        assertEquals("https://github.com/musiyun124/Shixin/releases/download/0.6.160/$apkName", update.apkUrl)
        assertEquals("https://github.com/musiyun124/Shixin/releases/tag/0.6.160", update.releaseUrl)
    }

    @Test
    fun parseManifestEqualVersionReturnsCurrent() {
        val release = UpdatePolicy.parseRelease(releaseJson())
        val result = UpdatePolicy.parseManifest(
            manifestJson(versionCode = "180"),
            release,
            currentVersionCode = 180L,
            currentVersionName = "0.6.160",
        )
        assertEquals(UpdateCheckResult.Current("0.6.160"), result)
    }

    @Test
    fun parseManifestOlderPublishedVersionReturnsCurrentWithoutDowngrade() {
        val release = releaseFor("0.6.159")
        val json = manifestJson(
            versionCode = "179",
            versionName = "0.6.159",
            apkNameJson = "\"shixin-0.6.159-arm64-v8a-release.apk\"",
        )
        val result = UpdatePolicy.parseManifest(
            json,
            release,
            currentVersionCode = 180L,
            currentVersionName = "0.6.160",
        )
        assertEquals(UpdateCheckResult.Current("0.6.159"), result)
    }

    @Test
    fun parseManifestDevelopmentBuildAheadOfReleaseReturnsCurrent() {
        val higherPatch = manifestFor("0.6.160", "180", 181L, "0.6.161")
        assertEquals(UpdateCheckResult.Current("0.6.160"), higherPatch)
        val higherMinor = manifestFor("0.6.160", "180", 190L, "0.7.0")
        assertEquals(UpdateCheckResult.Current("0.6.160"), higherMinor)
    }

    @Test
    fun parseManifestRejectsVersionCodeAndNameContradictions() {
        // Published code is higher, but published name is lower than current.
        assertInvalid { manifestFor("0.6.158", "180", 179L, "0.6.159") }
        // Published name is higher, but published code is not higher than current.
        assertInvalid { manifestFor("0.6.160", "178", 179L, "0.6.159") }
        // Same code but different name.
        assertInvalid { manifestFor("0.6.160", "179", 179L, "0.6.159") }
        // Same name but different code.
        assertInvalid { manifestFor("0.6.160", "180", 179L, "0.6.160") }
        // Lower code with same name is also contradictory.
        assertInvalid { manifestFor("0.6.160", "178", 179L, "0.6.160") }
    }

    @Test
    fun parseManifestRejectsInvalidSchemaVersion() {
        val release = UpdatePolicy.parseRelease(releaseJson())
        for (bad in listOf("0", "2", "\"1\"", "1.0", "true", "null")) {
            assertInvalid {
                UpdatePolicy.parseManifest(
                    manifestJson(schemaVersion = bad),
                    release,
                    179L,
                    "0.6.159",
                )
            }
        }
        val missing = manifestJson().replace("\"schemaVersion\":1,", "")
        assertInvalid { UpdatePolicy.parseManifest(missing, release, 179L, "0.6.159") }
    }

    @Test
    fun parseManifestRejectsInvalidVersionCodeTypesAndRanges() {
        val release = UpdatePolicy.parseRelease(releaseJson())
        val badValues = listOf(
            "0",
            "-1",
            "\"180\"",
            "180.0",
            "180.5",
            "1e2",
            "true",
            "null",
            "9223372036854775808",
        )
        for (bad in badValues) {
            assertInvalid {
                UpdatePolicy.parseManifest(
                    manifestJson(versionCode = bad),
                    release,
                    179L,
                    "0.6.159",
                )
            }
        }
        val missing = manifestJson().replace("\"versionCode\":180,", "")
        assertInvalid { UpdatePolicy.parseManifest(missing, release, 179L, "0.6.159") }
    }

    @Test
    fun parseManifestRejectsInvalidMinSdk() {
        val release = UpdatePolicy.parseRelease(releaseJson())
        for (bad in listOf("30", "32", "\"31\"", "31.0", "true", "null")) {
            assertInvalid {
                UpdatePolicy.parseManifest(manifestJson(minSdk = bad), release, 179L, "0.6.159")
            }
        }
        val missing = manifestJson().replace("\"minSdk\":31,", "")
        assertInvalid { UpdatePolicy.parseManifest(missing, release, 179L, "0.6.159") }
    }

    @Test
    fun parseManifestRejectsInvalidAbi() {
        val release = UpdatePolicy.parseRelease(releaseJson())
        val badValues = listOf(
            "\"armeabi-v7a\"",
            "\"x86_64\"",
            "\"arm64-v8a,armeabi-v7a\"",
            "\"\"",
            "64",
            "null",
        )
        for (bad in badValues) {
            assertInvalid {
                UpdatePolicy.parseManifest(manifestJson(abiJson = bad), release, 179L, "0.6.159")
            }
        }
        val missing = manifestJson().replace("\"abi\":\"arm64-v8a\",", "")
        assertInvalid { UpdatePolicy.parseManifest(missing, release, 179L, "0.6.159") }
    }

    @Test
    fun parseManifestRejectsVersionNameNotBoundToReleaseTag() {
        val release = UpdatePolicy.parseRelease(releaseJson())
        val badNames = listOf(
            "0.6.161",
            "0.6.159",
            "v0.6.160",
            "0.06.160",
            "0.6.160-beta",
            "0.6.160.0",
            "dev",
            "",
        )
        for (bad in badNames) {
            assertInvalid {
                UpdatePolicy.parseManifest(
                    manifestJson(versionName = bad),
                    release,
                    179L,
                    "0.6.159",
                )
            }
        }
        val missing = manifestJson().replace("\"versionName\":\"0.6.160\",", "")
        assertInvalid { UpdatePolicy.parseManifest(missing, release, 179L, "0.6.159") }
    }

    @Test
    fun parseManifestRejectsInvalidApkNamesAndMissingAssets() {
        val release = UpdatePolicy.parseRelease(releaseJson())
        val badNames = listOf(
            "\"../shixin.apk\"",
            "\"dir/shixin.apk\"",
            "\"update.json\"",
            "\"shixin.apk.exe\"",
            "\"shixin.apk\"",
            "\"\"",
            "123",
            "null",
        )
        for (bad in badNames) {
            assertInvalid {
                UpdatePolicy.parseManifest(
                    manifestJson(apkNameJson = bad),
                    release,
                    179L,
                    "0.6.159",
                )
            }
        }
        val missing = manifestJson().replace("\"apkName\":\"$apkName\",", "")
        assertInvalid { UpdatePolicy.parseManifest(missing, release, 179L, "0.6.159") }
    }

    @Test
    fun parseManifestRejectsInvalidApkBytes() {
        val release = UpdatePolicy.parseRelease(releaseJson())
        val badValues = listOf(
            "0",
            "-1",
            "\"123456\"",
            "123456.0",
            "1e5",
            "true",
            "123457",
            (UpdatePolicy.MAX_APK_BYTES + 1L).toString(),
        )
        for (bad in badValues) {
            assertInvalid {
                UpdatePolicy.parseManifest(manifestJson(bytes = bad), release, 179L, "0.6.159")
            }
        }
        val missing = manifestJson().replace("\"apkBytes\":$apkBytes,", "")
        assertInvalid { UpdatePolicy.parseManifest(missing, release, 179L, "0.6.159") }
    }

    @Test
    fun parseManifestAcceptsMaximumApkBytesWhenAssetMatches() {
        val release = UpdatePolicy.parseRelease(
            releaseJson(
                assetsJson = defaultAssets(size = UpdatePolicy.MAX_APK_BYTES.toString()),
            )
        )
        val result = UpdatePolicy.parseManifest(
            manifestJson(bytes = UpdatePolicy.MAX_APK_BYTES.toString()),
            release,
            179L,
            "0.6.159",
        )
        assertTrue(result is UpdateCheckResult.Available)
        assertEquals(
            UpdatePolicy.MAX_APK_BYTES,
            (result as UpdateCheckResult.Available).update.apkBytes,
        )
    }

    @Test
    fun parseManifestRejectsInvalidSha256() {
        val release = UpdatePolicy.parseRelease(releaseJson())
        val badValues = listOf(
            "\"${sha.dropLast(1)}\"",
            "\"${sha}a\"",
            "\"${sha.uppercase()}\"",
            "\"${sha.dropLast(1)}g\"",
            "\"${sha.dropLast(1)} \"",
            "\"$sha \"",
            "123",
            "null",
        )
        for (bad in badValues) {
            assertInvalid {
                UpdatePolicy.parseManifest(manifestJson(shaJson = bad), release, 179L, "0.6.159")
            }
        }
        val missing = manifestJson().replace(",\"sha256\":\"$sha\"", "")
        assertInvalid { UpdatePolicy.parseManifest(missing, release, 179L, "0.6.159") }
    }

    @Test
    fun parseManifestRejectsUnknownFieldsIncludingArbitraryUrls() {
        val release = UpdatePolicy.parseRelease(releaseJson())
        val withUrl = manifestJson(extra = ",\"apkUrl\":\"https://evil.example/app.apk\"")
        assertInvalid { UpdatePolicy.parseManifest(withUrl, release, 179L, "0.6.159") }
        val withDownload = manifestJson(extra = ",\"downloadUrl\":\"$baseDownload/$apkName\"")
        assertInvalid { UpdatePolicy.parseManifest(withDownload, release, 179L, "0.6.159") }
        val withExtra = manifestJson(extra = ",\"extra\":1")
        assertInvalid { UpdatePolicy.parseManifest(withExtra, release, 179L, "0.6.159") }
    }

    @Test
    fun parseManifestRejectsMalformedJsonAndNonObject() {
        val release = UpdatePolicy.parseRelease(releaseJson())
        for (bad in listOf("", "[]", "\"x\"", "{", manifestJson() + "{}")) {
            assertInvalid { UpdatePolicy.parseManifest(bad, release, 179L, "0.6.159") }
        }
    }

    @Test
    fun parseManifestRejectsInvalidCurrentVersionArguments() {
        val release = UpdatePolicy.parseRelease(releaseJson())
        for (badName in listOf("", "dev", "0.6.159-beta", "v0.6.159", "0.06.159")) {
            assertInvalid {
                UpdatePolicy.parseManifest(manifestJson(), release, 179L, badName)
            }
        }
        for (badCode in listOf(0L, -1L)) {
            assertInvalid {
                UpdatePolicy.parseManifest(manifestJson(), release, badCode, "0.6.159")
            }
        }
    }

    @Test
    fun parseManifestValidatesManuallyConstructedRelease() {
        val goodAssets = listOf(
            ReleaseAsset("update.json", baseManifestUrl, 500L),
            ReleaseAsset(apkName, "$baseDownload/$apkName", 123456L),
        )
        val goodRelease = PublishedRelease(
            tag = "v0.6.160",
            pageUrl = basePage,
            notes = "说明",
            manifestUrl = baseManifestUrl,
            assets = goodAssets,
        )
        val result = UpdatePolicy.parseManifest(manifestJson(), goodRelease, 179L, "0.6.159")
        assertTrue(result is UpdateCheckResult.Available)

        val badPage = goodRelease.copy(pageUrl = "https://github.com/musiyun124/Shixin/releases")
        assertInvalid { UpdatePolicy.parseManifest(manifestJson(), badPage, 179L, "0.6.159") }

        val badTag = goodRelease.copy(tag = "v0.6.160-beta")
        assertInvalid { UpdatePolicy.parseManifest(manifestJson(), badTag, 179L, "0.6.159") }

        val externalUrl = goodRelease.copy(
            assets = listOf(
                ReleaseAsset("update.json", baseManifestUrl, 500L),
                ReleaseAsset(apkName, "https://evil.example/app.apk", 123456L),
            )
        )
        assertInvalid { UpdatePolicy.parseManifest(manifestJson(), externalUrl, 179L, "0.6.159") }

        val crossRepoTarget = goodRelease.copy(
            assets = listOf(
                ReleaseAsset("update.json", baseManifestUrl, 500L),
                ReleaseAsset(
                    apkName,
                    "https://github.com/musiyun124/Shixin/releases/download/v0.6.159/$apkName",
                    123456L,
                ),
            )
        )
        assertInvalid { UpdatePolicy.parseManifest(manifestJson(), crossRepoTarget, 179L, "0.6.159") }

        val duplicateAssets = goodRelease.copy(
            assets = goodAssets + ReleaseAsset(apkName, "$baseDownload/$apkName", 123456L),
        )
        assertInvalid { UpdatePolicy.parseManifest(manifestJson(), duplicateAssets, 179L, "0.6.159") }

        val emptyAssets = goodRelease.copy(assets = emptyList())
        assertInvalid { UpdatePolicy.parseManifest(manifestJson(), emptyAssets, 179L, "0.6.159") }
    }

    @Test
    fun parseManifestDerivesApkUrlFromReleaseAssetOnly() {
        val release = UpdatePolicy.parseRelease(releaseJson())
        val json = manifestJson()
        assertFalse(json.contains("http://"))
        assertFalse(json.contains("https://"))
        val result = UpdatePolicy.parseManifest(json, release, 179L, "0.6.159")
        val update = (result as UpdateCheckResult.Available).update
        assertEquals(release.assets.single { it.name == apkName }.downloadUrl, update.apkUrl)
        assertEquals(release.pageUrl, update.releaseUrl)
    }

    @Test
    fun parseManifestRejectsAssetSizeMismatchAndWrongExtension() {
        val release = UpdatePolicy.parseRelease(releaseJson())
        val mismatch = manifestJson(bytes = "123457")
        assertInvalid { UpdatePolicy.parseManifest(mismatch, release, 179L, "0.6.159") }

        val nonApkAssets = "[${assetJson("update.json")},${assetJson("shixin.zip", size = apkBytes)}]"
        val nonApkRelease = UpdatePolicy.parseRelease(releaseJson(assetsJson = nonApkAssets))
        val nonApkManifest = manifestJson(apkNameJson = "\"shixin.zip\"")
        assertInvalid { UpdatePolicy.parseManifest(nonApkManifest, nonApkRelease, 179L, "0.6.159") }
    }

    @Test
    fun trustedDownloadUrlAcceptsExactOfficialReleaseAssetUrls() {
        assertTrue(UpdatePolicy.trustedDownloadUrl("$baseDownload/update.json"))
        assertTrue(UpdatePolicy.trustedDownloadUrl("$baseDownload/$apkName"))
        assertTrue(
            UpdatePolicy.trustedDownloadUrl(
                "https://github.com/musiyun124/Shixin/releases/download/0.6.160/shixin-0.6.160.apk"
            )
        )
        assertTrue(
            UpdatePolicy.trustedDownloadUrl(
                "https://github.com/musiyun124/Shixin/releases/download/v1.0.0/A_b-2.3.apk"
            )
        )
    }

    @Test
    fun trustedDownloadUrlRejectsEverythingElse() {
        val badUrls = listOf(
            "",
            "http://github.com/musiyun124/Shixin/releases/download/v0.6.160/update.json",
            "https://github.com/musiyun124/Shixin/releases/download/v0.6.160/",
            "https://github.com/musiyun124/Shixin/releases/download/v0.6.160",
            "https://github.com/musiyun124/Shixin/releases/download//update.json",
            "https://github.com/musiyun124/Shixin/releases/download/v0.6.160/sub/update.json",
            "https://github.com/musiyun124/Shixin/releases/download/v0.6.160/update.json?x=1",
            "https://github.com/musiyun124/Shixin/releases/download/v0.6.160/update.json#x",
            "https://user@github.com/musiyun124/Shixin/releases/download/v0.6.160/update.json",
            "https://github.com:443/musiyun124/Shixin/releases/download/v0.6.160/update.json",
            "https://github.com/other/Shixin/releases/download/v0.6.160/update.json",
            "https://github.com/musiyun124/Other/releases/download/v0.6.160/update.json",
            "https://github.com/musiyun124/Shixin/releases/download/v0.6.160-beta/update.json",
            "https://github.com/musiyun124/Shixin/releases/download/v01.6.160/update.json",
            "https://github.com/musiyun124/Shixin/releases/download/v0.6.160/..",
            "https://github.com/musiyun124/Shixin/releases/download/v0.6.160/a%20b.apk",
            "https://github.com/musiyun124/Shixin/releases/download/v0.6.160/a\\b.apk",
            "https://GITHUB.COM/musiyun124/Shixin/releases/download/v0.6.160/update.json",
            "https://github.com/musiyun124/Shixin/releases/download/v0.6.160/update.json\n",
            "https://github.com/musiyun124/Shixin/releases/download/v0.6.160/update.json ",
            "https://evil.example/musiyun124/Shixin/releases/download/v0.6.160/update.json",
            "//github.com/musiyun124/Shixin/releases/download/v0.6.160/update.json",
            "https://github.com/musiyun124/Shixin/releases/download/v1./update.json",
            "https://github.com/musiyun124/Shixin/releases/download/v0.6.160/" + "a".repeat(129),
            "https://github.com/musiyun124/Shixin/releases/download/v1." + "0".repeat(63) + "/update.json",
        )
        for (url in badUrls) {
            assertFalse(url, UpdatePolicy.trustedDownloadUrl(url))
        }
    }

    @Test
    fun policyConstantsMatchOfficialRepository() {
        assertEquals(
            "https://api.github.com/repos/musiyun124/Shixin/releases/latest",
            UpdatePolicy.LATEST_URL,
        )
        assertEquals(
            "https://github.com/musiyun124/Shixin/releases",
            UpdatePolicy.RELEASES_URL,
        )
        assertEquals(150L * 1024 * 1024, UpdatePolicy.MAX_APK_BYTES)
    }
}
