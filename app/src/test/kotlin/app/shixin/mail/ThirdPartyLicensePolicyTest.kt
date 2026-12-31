package app.shixin.mail

import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileInputStream
import java.io.InputStream
import java.nio.charset.StandardCharsets
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class ThirdPartyLicensePolicyTest {
    private fun docJson(
        title: String = "Apache License 2.0",
        assetPath: String = "third_party/licenses/Apache-2.0.txt",
    ): String = """{"title":"$title","assetPath":"$assetPath"}"""

    private fun componentJson(
        name: String = "AndroidX Activity",
        version: String = "1.13.0",
        artifacts: String = """["androidx.activity:activity-compose:1.13.0"]""",
        projectUrl: String = "https://developer.android.com/jetpack/androidx",
        license: String = "Apache License 2.0",
        status: String = "已核实",
        documents: String = "[${docJson()}]",
        extra: String = "",
    ): String = """{"name":"$name","version":"$version","artifacts":$artifacts,"projectUrl":"$projectUrl","license":"$license","status":"$status","documents":$documents$extra}"""

    private fun indexJson(
        components: String = "[${componentJson()}]",
        schemaVersion: String = "1",
        extraRoot: String = "",
    ): String = """{"schemaVersion":$schemaVersion,"components":$components$extraRoot}"""

    private fun assertInvalid(block: () -> Unit) {
        val error = assertThrows(ThirdPartyLicenseException::class.java) { block() }
        assertNotNull(error.message)
        assertTrue(error.message!!.isNotBlank())
    }

    @Test
    fun parseIndexReturnsComponentsAndDocuments() {
        val json = indexJson(
            components = "[" + componentJson() + "," + componentJson(
                name = "COUI-Kit",
                version = "17.0.3",
                artifacts = """["io.github.itoseo:coui:17.0.3"]""",
                projectUrl = "https://github.com/ItosEO/COUI-Kit",
                license = "Mozilla Public License 2.0（仅 COUI 自有源码）；内置 ColorOS 系统图像/矢量授权未明，不适用 MPL-2.0",
                status = "待核实",
                documents = "[${docJson("MPL", "licenses/coui-load-older/MPL-2.0.txt")}]",
            ) + "]",
        )
        val index = ThirdPartyLicensePolicy.parseIndex(json)
        assertEquals(2, index.components.size)
        val first = index.components[0]
        assertEquals("AndroidX Activity", first.name)
        assertEquals("1.13.0", first.version)
        assertEquals(listOf("androidx.activity:activity-compose:1.13.0"), first.artifacts)
        assertEquals("https://developer.android.com/jetpack/androidx", first.projectUrl)
        assertEquals("Apache License 2.0", first.license)
        assertEquals("已核实", first.status)
        assertEquals(1, first.documents.size)
        assertEquals("Apache License 2.0", first.documents[0].title)
        assertEquals("third_party/licenses/Apache-2.0.txt", first.documents[0].assetPath)
        val second = index.components[1]
        assertEquals("待核实", second.status)
        assertEquals("licenses/coui-load-older/MPL-2.0.txt", second.documents[0].assetPath)
    }

    @Test
    fun parseIndexAcceptsBomAndMultipleArtifacts() {
        val json = "\uFEFF" + indexJson(
            components = "[" + componentJson(
                artifacts = """["a.b:c-d:1.0","a.b:e_f:2.0+build"]""",
            ) + "]",
        )
        val index = ThirdPartyLicensePolicy.parseIndex(json)
        assertEquals(2, index.components.single().artifacts.size)
    }

    @Test
    fun parseIndexRejectsInvalidRootShape() {
        assertInvalid { ThirdPartyLicensePolicy.parseIndex("") }
        assertInvalid { ThirdPartyLicensePolicy.parseIndex("[]") }
        assertInvalid { ThirdPartyLicensePolicy.parseIndex("null") }
        assertInvalid { ThirdPartyLicensePolicy.parseIndex("{}") }
        assertInvalid { ThirdPartyLicensePolicy.parseIndex(indexJson(schemaVersion = "2")) }
        assertInvalid { ThirdPartyLicensePolicy.parseIndex(indexJson(schemaVersion = "\"1\"")) }
        assertInvalid { ThirdPartyLicensePolicy.parseIndex(indexJson(extraRoot = ""","extra":1""")) }
        assertInvalid { ThirdPartyLicensePolicy.parseIndex(indexJson(components = "[]")) }
        assertInvalid { ThirdPartyLicensePolicy.parseIndex(indexJson(components = "[1]")) }
        assertInvalid { ThirdPartyLicensePolicy.parseIndex(indexJson() + "{}") }
    }

    @Test
    fun parseIndexRejectsInvalidComponentFields() {
        val missingName = """{"version":"1","artifacts":["a:b:1"],"projectUrl":"https://example.com","license":"MIT","status":"已核实","documents":[${docJson()}]}"""
        assertInvalid { ThirdPartyLicensePolicy.parseIndex(indexJson(components = "[$missingName]")) }
        assertInvalid {
            ThirdPartyLicensePolicy.parseIndex(
                indexJson(components = "[${componentJson(extra = ",\"extra\":\"x\"")}]")
            )
        }
        assertInvalid {
            ThirdPartyLicensePolicy.parseIndex(indexJson(components = "[${componentJson(name = "  ")}]"))
        }
        assertInvalid {
            ThirdPartyLicensePolicy.parseIndex(indexJson(components = "[${componentJson(version = "")}]"))
        }
        assertInvalid {
            ThirdPartyLicensePolicy.parseIndex(indexJson(components = "[${componentJson(license = " ")}]"))
        }
        assertInvalid {
            ThirdPartyLicensePolicy.parseIndex(indexJson(components = "[${componentJson(status = "")}]"))
        }
    }

    @Test
    fun parseIndexRejectsInvalidArtifacts() {
        assertInvalid {
            ThirdPartyLicensePolicy.parseIndex(indexJson(components = "[${componentJson(artifacts = "[]")}]"))
        }
        assertInvalid {
            ThirdPartyLicensePolicy.parseIndex(indexJson(components = "[${componentJson(artifacts = "\"a:b:1\"")}]"))
        }
        assertInvalid {
            ThirdPartyLicensePolicy.parseIndex(indexJson(components = "[${componentJson(artifacts = """["not-a-coordinate"]""")}]"))
        }
        assertInvalid {
            ThirdPartyLicensePolicy.parseIndex(indexJson(components = "[${componentJson(artifacts = """["a:b:1","a:b:1"]""")}]"))
        }
        assertInvalid {
            ThirdPartyLicensePolicy.parseIndex(
                indexJson(
                    components = "[${componentJson(artifacts = """["a:b:1"]""")},${componentJson(name = "B", artifacts = """["a:b:1"]""")}]"
                )
            )
        }
        assertInvalid {
            ThirdPartyLicensePolicy.parseIndex(indexJson(components = "[${componentJson(artifacts = """["com.fasterxml.jackson:jackson-bom:2.20.1"]""")}]"))
        }
        assertInvalid {
            ThirdPartyLicensePolicy.parseIndex(indexJson(components = "[${componentJson(artifacts = "[1]")}]"))
        }
    }

    @Test
    fun parseIndexRejectsInvalidProjectUrls() {
        for (url in listOf(
            "ftp://example.com/file",
            "javascript:alert(1)",
            "https://",
            "https://example.com/has space",
            "not a url",
        )) {
            assertInvalid {
                ThirdPartyLicensePolicy.parseIndex(indexJson(components = "[${componentJson(projectUrl = url)}]"))
            }
        }
    }

    @Test
    fun parseIndexRejectsInvalidDocuments() {
        assertInvalid {
            ThirdPartyLicensePolicy.parseIndex(indexJson(components = "[${componentJson(documents = "[]")}]"))
        }
        assertInvalid {
            ThirdPartyLicensePolicy.parseIndex(indexJson(components = "[${componentJson(documents = "\"doc\"")}]"))
        }
        assertInvalid {
            ThirdPartyLicensePolicy.parseIndex(
                indexJson(components = "[${componentJson(documents = """[{"title":"A","assetPath":"third_party/a.txt","extra":1}]""")}]")
            )
        }
        assertInvalid {
            ThirdPartyLicensePolicy.parseIndex(
                indexJson(components = "[${componentJson(documents = "[${docJson(title = " ")}]")}]")
            )
        }
        assertInvalid {
            ThirdPartyLicensePolicy.parseIndex(
                indexJson(components = "[${componentJson(documents = "[${docJson(assetPath = "../secret.txt")}]")}]")
            )
        }
    }

    @Test
    fun validateDocumentAssetPathAcceptsWhitelistedNormalizedPaths() {
        val accepted = listOf(
            "third_party/licenses/Apache-2.0.txt",
            "third_party/licenses/google-play-services/third-party-notices-auth-22.0.0.txt",
            "third_party/licenses/javamail/speclicense.html",
            "third_party/a.txt",
            "licenses/coui-load-older/NOTICE.txt",
            "licenses/coui-load-older/MPL-2.0.txt",
            "licenses/coui-load-older/sub/file_v1.2-rc.txt",
        )
        for (path in accepted) {
            assertEquals(path, ThirdPartyLicensePolicy.validateDocumentAssetPath(path))
        }
    }

    @Test
    fun validateDocumentAssetPathRejectsUnsafePaths() {
        val rejected = listOf(
            "",
            "third_party/",
            "licenses/coui-load-older/",
            "third_party/index.json/",
            "/third_party/licenses/Apache-2.0.txt",
            "/licenses/coui-load-older/MPL-2.0.txt",
            "../third_party/licenses/Apache-2.0.txt",
            "third_party/../licenses/coui-load-older/MPL-2.0.txt",
            "third_party/licenses/../../AndroidManifest.xml",
            "third_party/licenses/./Apache-2.0.txt",
            "third_party//licenses/Apache-2.0.txt",
            "third_party\\licenses\\Apache-2.0.txt",
            "third_party/licenses/%2e%2e/Apache-2.0.txt",
            "third_party/licenses/Apache%2D2.0.txt",
            "third_party/licenses/Apache 2.0.txt",
            "third_party/licenses/Apache-2.0.txt?raw=1",
            "third_party/licenses/Apache-2.0.txt#x",
            "licenses/other/file.txt",
            "licenses/coui-load-older-evil/file.txt",
            "assets/third_party/licenses/Apache-2.0.txt",
            "third_party/licenses/中文.txt",
            "third_party/licenses/Apache-2.0.txt\u0000",
        )
        for (path in rejected) {
            assertInvalid { ThirdPartyLicensePolicy.validateDocumentAssetPath(path) }
        }
    }

    @Test
    fun validateIndexBytesRejectsOversizeEmptyAndInvalidUtf8() {
        val valid = indexJson().toByteArray(StandardCharsets.UTF_8)
        assertEquals(1, ThirdPartyLicensePolicy.validateIndexBytes(valid).components.size)
        assertInvalid { ThirdPartyLicensePolicy.validateIndexBytes(ByteArray(0)) }
        assertInvalid {
            ThirdPartyLicensePolicy.validateIndexBytes(ByteArray(ThirdPartyLicensePolicy.MAX_INDEX_BYTES + 1) { ' '.code.toByte() })
        }
        assertInvalid {
            ThirdPartyLicensePolicy.validateIndexBytes(byteArrayOf(0x7B, 0xC3.toByte(), 0x28, 0x7D))
        }
        val bom = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) + valid
        assertEquals(1, ThirdPartyLicensePolicy.validateIndexBytes(bom).components.size)
    }

    @Test
    fun loadIndexReadsBoundedStreamAndRejectsOversize() {
        val valid = indexJson().toByteArray(StandardCharsets.UTF_8)
        val index = ThirdPartyLicensePolicy.loadIndex(ByteArrayInputStream(valid))
        assertEquals(1, index.components.size)
        assertInvalid {
            ThirdPartyLicensePolicy.loadIndex(
                ByteArrayInputStream(ByteArray(ThirdPartyLicensePolicy.MAX_INDEX_BYTES + 1) { ' '.code.toByte() })
            )
        }
    }

    @Test
    fun validateDocumentBytesAcceptsTextAndRejectsInvalidContent() {
        val text = "Apache License 2.0\n中文正文\n"
        assertEquals(text, ThirdPartyLicensePolicy.validateDocumentBytes(text.toByteArray(StandardCharsets.UTF_8)))
        val bom = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) +
            text.toByteArray(StandardCharsets.UTF_8)
        assertEquals(text, ThirdPartyLicensePolicy.validateDocumentBytes(bom))
        assertInvalid { ThirdPartyLicensePolicy.validateDocumentBytes(ByteArray(0)) }
        assertInvalid {
            ThirdPartyLicensePolicy.validateDocumentBytes(" \n\t ".toByteArray(StandardCharsets.UTF_8))
        }
        assertInvalid {
            ThirdPartyLicensePolicy.validateDocumentBytes(
                ByteArray(ThirdPartyLicensePolicy.MAX_DOCUMENT_BYTES + 1) { 'a'.code.toByte() }
            )
        }
        assertInvalid {
            ThirdPartyLicensePolicy.validateDocumentBytes(byteArrayOf(0x61, 0xFF.toByte(), 0x62))
        }
        val exactLimit = ByteArray(ThirdPartyLicensePolicy.MAX_DOCUMENT_BYTES) { 'a'.code.toByte() }
        assertEquals(ThirdPartyLicensePolicy.MAX_DOCUMENT_BYTES, ThirdPartyLicensePolicy.validateDocumentBytes(exactLimit).length)
    }

    @Test
    fun loadDocumentValidatesPathBeforeReadingStream() {
        val unreadable = object : InputStream() {
            override fun read(): Int = throw AssertionError("path must be validated before opening/reading")
        }
        assertInvalid {
            ThirdPartyLicensePolicy.loadDocument(unreadable, "../third_party/licenses/Apache-2.0.txt")
        }
        assertInvalid {
            ThirdPartyLicensePolicy.loadDocument(unreadable, "licenses/other/NOTICE.txt")
        }
    }

    @Test
    fun loadDocumentReadsValidTextAndRejectsOversize() {
        val text = "MIT License\n\nCopyright (c) Example\n"
        val loaded = ThirdPartyLicensePolicy.loadDocument(
            ByteArrayInputStream(text.toByteArray(StandardCharsets.UTF_8)),
            "third_party/licenses/jsoup-MIT.txt",
        )
        assertEquals(text, loaded)
        assertInvalid {
            ThirdPartyLicensePolicy.loadDocument(
                ByteArrayInputStream(ByteArray(ThirdPartyLicensePolicy.MAX_DOCUMENT_BYTES + 1) { 'a'.code.toByte() }),
                "third_party/licenses/jsoup-MIT.txt",
            )
        }
    }

    @Test
    fun splitDocumentChunksPreservesAllTextWithinBounds() {
        val paragraph = "Paragraph line with some text.\nSecond line.\n\n"
        val unbroken = "x".repeat(5000)
        val text = paragraph.repeat(300) + unbroken + "\n" + "y".repeat(1234)
        for (maxChars in listOf(1, 2, 7, 64, 500, 2000)) {
            val chunks = ThirdPartyLicensePolicy.splitDocumentChunks(text, maxChars)
            assertTrue(chunks.isNotEmpty())
            assertTrue(chunks.all { it.isNotEmpty() })
            assertTrue(chunks.all { it.length <= maxChars })
            assertEquals(text, chunks.joinToString(""))
        }
    }

    @Test
    fun splitDocumentChunksPrefersParagraphBoundaries() {
        val text = "a".repeat(800) + "\n\n" + "b".repeat(800)
        val chunks = ThirdPartyLicensePolicy.splitDocumentChunks(text, 1000)
        assertEquals(2, chunks.size)
        assertEquals("a".repeat(800) + "\n\n", chunks[0])
        assertEquals("b".repeat(800), chunks[1])
    }

    @Test
    fun splitDocumentChunksHandlesEmptyAndRejectsInvalidLimit() {
        assertEquals(emptyList<String>(), ThirdPartyLicensePolicy.splitDocumentChunks(""))
        assertEquals(listOf("short"), ThirdPartyLicensePolicy.splitDocumentChunks("short", 100))
        assertInvalid { ThirdPartyLicensePolicy.splitDocumentChunks("text", 0) }
        assertInvalid { ThirdPartyLicensePolicy.splitDocumentChunks("text", -5) }
    }

    @Test
    fun statusClassificationDistinguishesUnverifiedAndNonOpenSource() {
        assertTrue(ThirdPartyLicensePolicy.isUnverifiedStatus("待核实"))
        assertFalse(ThirdPartyLicensePolicy.isUnverifiedStatus("已核实"))
        assertFalse(ThirdPartyLicensePolicy.isUnverifiedStatus("已核实（非开源）"))

        val coui = ThirdPartyComponent(
            name = "COUI-Kit",
            version = "17.0.3",
            artifacts = listOf("io.github.itoseo:coui:17.0.3"),
            projectUrl = "https://github.com/ItosEO/COUI-Kit",
            license = "Mozilla Public License 2.0（仅 COUI 自有源码）；内置 ColorOS 系统图像/矢量授权未明，不适用 MPL-2.0",
            status = "待核实",
            documents = listOf(ThirdPartyDocument("MPL", "licenses/coui-load-older/MPL-2.0.txt")),
        )
        assertTrue(ThirdPartyLicensePolicy.isUnverifiedStatus(coui.status))
        assertFalse(ThirdPartyLicensePolicy.isNonOpenSource(coui))

        val gms = ThirdPartyComponent(
            name = "Google Play services",
            version = "多版本（见 artifacts）",
            artifacts = listOf("com.google.android.gms:play-services-auth:22.0.0"),
            projectUrl = "https://developers.google.com/android/guides/overview",
            license = "Android Software Development Kit License（专有，非开源；内含第三方开源声明）",
            status = "已核实（非开源）",
            documents = listOf(ThirdPartyDocument("Android SDK License", "third_party/licenses/google-play-services/Android-SDK-License.txt")),
        )
        assertFalse(ThirdPartyLicensePolicy.isUnverifiedStatus(gms.status))
        assertTrue(ThirdPartyLicensePolicy.isNonOpenSource(gms))
    }

    @Test
    fun statusCountsPreserveOrderAndCountAllStatuses() {
        fun component(name: String, status: String) = ThirdPartyComponent(
            name = name,
            version = "1",
            artifacts = listOf("a:b:1"),
            projectUrl = "https://example.com",
            license = "MIT",
            status = status,
            documents = listOf(ThirdPartyDocument("Doc", "third_party/licenses/a.txt")),
        )
        val counts = ThirdPartyLicensePolicy.statusCounts(
            listOf(
                component("A", "已核实"),
                component("B", "待核实"),
                component("C", "已核实"),
                component("D", "已核实（非开源）"),
            )
        )
        assertEquals(
            listOf("已核实" to 2, "待核实" to 1, "已核实（非开源）" to 1),
            counts,
        )
    }

    private fun assertRuntimeVersions(byName: Map<String, ThirdPartyComponent>) {
        // Pin a coordinate in each upgraded family; CI compares the full graph with Gradle.
        val required = mapOf(
            "AndroidX Activity" to "androidx.activity:activity-compose:1.13.1",
            "AndroidX Compose Animation" to "androidx.compose.animation:animation:1.13.1",
            "AndroidX Compose Foundation" to "androidx.compose.foundation:foundation:1.13.1",
            "AndroidX Compose Material Ripple" to "androidx.compose.material:material-ripple:1.13.1",
            "AndroidX Compose Material3" to "androidx.compose.material3:material3-ripple:1.5.0",
            "AndroidX Compose Runtime" to "androidx.compose.runtime:runtime:1.13.1",
            "AndroidX Compose UI" to "androidx.compose.ui:ui:1.13.1",
            "AndroidX Core" to "androidx.core:core-ktx:1.20.0",
            "AndroidX Lifecycle" to "androidx.lifecycle:lifecycle-runtime-compose:2.11.1",
            "AndroidX Navigation3" to "androidx.navigation3:navigation3-ui:1.2.2",
            "Jackson Core" to "com.fasterxml.jackson.core:jackson-core:2.23.1",
            "Kotlin Stdlib" to "org.jetbrains.kotlin:kotlin-stdlib:2.5.0",
            "kotlinx.coroutines" to "org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0",
            "kotlinx.serialization" to "org.jetbrains.kotlinx:kotlinx-serialization-core:1.13.0",
            "jsoup" to "org.jsoup:jsoup:1.24.1",
        )
        for ((name, coordinate) in required) {
            val component = byName.getValue(name)
            assertTrue("missing $coordinate in $name", coordinate in component.artifacts)
            assertEquals(name, coordinate.substringAfterLast(':'), component.version)
        }
    }

    private fun assertLicenseDocuments(component: ThirdPartyComponent, vararg paths: String) {
        assertEquals(
            component.name,
            paths.map { "third_party/licenses/$it" }.sorted(),
            component.documents.map { it.assetPath }.sorted(),
        )
    }

    private fun assertSupplementalDocuments(byName: Map<String, ThirdPartyComponent>) {
        assertLicenseDocuments(
            byName.getValue("Jackson Core"),
            "Apache-2.0.txt",
            "jackson-core/NOTICE.txt",
            "jackson-core/FastDoubleParser-LICENSE.txt",
            "jackson-core/FastDoubleParser-ThirdParty-LICENSE.txt",
            "jackson-core/Schubfach-LICENSE.txt",
            "jackson-core/jsoniter-scala-LICENSE.txt",
            "jackson-core/FastDoubleParser-NOTICE.txt",
            "jackson-core/thirdparty-LICENSE.txt",
            "jackson-core/FastDoubleParser-Pinned-LICENSE.txt",
            "jackson-core/FastDoubleParser-BSL-1.0.txt",
            "jackson-core/FastDoubleParser-BSL-ATTRIBUTION.md",
        )
        val coroutines = byName.getValue("kotlinx.coroutines")
        assertEquals("Apache License 2.0", coroutines.license)
        assertLicenseDocuments(coroutines, "kotlinx/coroutines-LICENSE.txt", "kotlinx/coroutines-NOTICE.txt")
        val serialization = byName.getValue("kotlinx.serialization")
        assertEquals("Apache License 2.0", serialization.license)
        assertLicenseDocuments(
            serialization,
            "Apache-2.0.txt",
            "kotlinx/serialization-COPYRIGHT.txt",
            "kotlinx/serialization-NOTICE.txt",
        )
        val jsoup = byName.getValue("jsoup")
        assertEquals("MIT License", jsoup.license)
        assertEquals(listOf("org.jsoup:jsoup:1.24.1"), jsoup.artifacts)
        assertLicenseDocuments(
            jsoup,
            "jsoup-MIT.txt",
            "desugar/ATTRIBUTION.md",
            "desugar/GPL-2.0-with-Classpath-Exception.txt",
            "desugar/ADDITIONAL_LICENSE_INFO.txt",
            "desugar/ASSEMBLY_EXCEPTION.txt",
            "desugar/JDK-NOTICES.txt",
            "desugar/R8-BSD-3-Clause.txt",
            "Apache-2.0.txt",
        )
    }

    @Test
    fun realAssetIndexPassesValidationAndKeepsRiskInvariants() {
        val assetsRoot = listOf(
            File("src/main/assets"),
            File("app/src/main/assets"),
        ).firstOrNull { File(it, ThirdPartyLicensePolicy.INDEX_ASSET_PATH).isFile }
            ?: error("real assets directory not found from ${File(".").absolutePath}")
        val indexFile = File(assetsRoot, ThirdPartyLicensePolicy.INDEX_ASSET_PATH)
        val index = FileInputStream(indexFile).use { ThirdPartyLicensePolicy.loadIndex(it) }
        assertEquals(45, index.components.size)
        val coordinates = index.components.flatMap { it.artifacts }
        assertEquals(119, coordinates.size)
        assertEquals(119, coordinates.map { it.substringBeforeLast(':') }.toSet().size)
        assertFalse(coordinates.any { it.startsWith("com.android.tools:desugar_jdk_libs") })

        val byName = index.components.associateBy { it.name }
        assertEquals(index.components.size, byName.size)
        assertRuntimeVersions(byName)
        assertEquals(
            mapOf("已核实" to 43, "待核实" to 1, "已核实（非开源）" to 1),
            ThirdPartyLicensePolicy.statusCounts(index.components).toMap(),
        )
        val coui = requireNotNull(byName["COUI-Kit"])
        assertEquals("待核实", coui.status)
        assertTrue(coui.license.contains("ColorOS"))
        assertTrue(coui.license.contains("MPL"))
        assertFalse(ThirdPartyLicensePolicy.isNonOpenSource(coui))
        val gms = requireNotNull(byName["Google Play services"])
        assertEquals("已核实（非开源）", gms.status)
        assertTrue(gms.license.contains("Android Software Development Kit License"))
        assertTrue(ThirdPartyLicensePolicy.isNonOpenSource(gms))
        val mail = byName.getValue("Jakarta Mail for Android")
        assertEquals("1.6.8", mail.version)
        assertEquals(listOf("com.sun.mail:android-mail:1.6.8"), mail.artifacts)
        assertEquals("Eclipse Public License 2.0 OR GNU GPL 2.0 with Classpath Exception", mail.license)
        val activation = requireNotNull(byName["Jakarta Activation for Android"])
        assertEquals("1.6.8", activation.version)
        assertEquals(listOf("com.sun.mail:android-activation:1.6.8"), activation.artifacts)
        assertEquals("Eclipse Distribution License v1.0 (BSD-3-Clause)", activation.license)
        assertSupplementalDocuments(byName)

        var documentRefs = 0
        val documentPaths = mutableSetOf<String>()
        for (component in index.components) {
            if (component != gms) {
                for (coordinate in component.artifacts) {
                    assertEquals(coordinate, component.version, coordinate.substringAfterLast(':'))
                }
            }
            for (document in component.documents) {
                documentPaths.add(document.assetPath)
                ThirdPartyLicensePolicy.validateDocumentAssetPath(document.assetPath)
                val file = File(assetsRoot, document.assetPath)
                assertTrue("missing document ${document.assetPath}", file.isFile)
                val text = FileInputStream(file).use {
                    ThirdPartyLicensePolicy.loadDocument(it, document.assetPath)
                }
                assertTrue(text.isNotBlank())
                val chunks = ThirdPartyLicensePolicy.splitDocumentChunks(text)
                assertEquals(text, chunks.joinToString(""))
                documentRefs++
            }
        }
        assertEquals(121, documentRefs)
        assertEquals(51, documentPaths.size)
    }
}
