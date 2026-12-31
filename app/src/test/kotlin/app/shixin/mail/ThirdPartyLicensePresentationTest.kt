package app.shixin.mail

import java.io.File
import java.io.FileInputStream
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class ThirdPartyLicensePresentationTest {
    private val apacheUrl = "https://spdx.org/licenses/Apache-2.0.html"
    private val mitUrl = "https://spdx.org/licenses/MIT.html"
    private val mplUrl = "https://spdx.org/licenses/MPL-2.0.html"
    private val eplUrl = "https://spdx.org/licenses/EPL-2.0.html"
    private val gplClasspathUrl =
        "https://spdx.org/licenses/GPL-2.0-with-classpath-exception.html"
    private val bsd2Url = "https://spdx.org/licenses/BSD-2-Clause.html"
    private val bsd3Url = "https://spdx.org/licenses/BSD-3-Clause.html"
    private val bslUrl = "https://spdx.org/licenses/BSL-1.0.html"
    private val googleTermsUrl = "https://developer.android.com/studio/terms.html"

    private val authoritativeUrls = setOf(
        apacheUrl,
        mitUrl,
        mplUrl,
        eplUrl,
        gplClasspathUrl,
        bsd2Url,
        bsd3Url,
        bslUrl,
        googleTermsUrl,
    )

    private val jacksonLicense =
        "Apache License 2.0（内含 FastDoubleParser、fast_float、Schubfach、jsoniter-scala MIT，" +
            "fast_double_parser Boost Software License 1.0，bigint BSD-2-Clause）"
    private val expectedJacksonLinks = listOf(
        "Apache-2.0" to apacheUrl,
        "MIT（FastDoubleParser、fast_float、Schubfach、jsoniter-scala）" to mitUrl,
        "BSL-1.0（fast_double_parser）" to bslUrl,
        "BSD-2-Clause（bigint）" to bsd2Url,
    )

    private val couiLicense =
        "Mozilla Public License 2.0（仅 COUI 自有源码）；内置 ColorOS 系统图像/矢量授权未明，不适用 MPL-2.0"
    private val googleLicense =
        "Android Software Development Kit License（专有，非开源；内含第三方开源声明）"

    private fun doc(assetPath: String = "third_party/licenses/Apache-2.0.txt") =
        ThirdPartyDocument(title = "License", assetPath = assetPath)

    private fun component(
        name: String = "Test Component",
        version: String = "1.0.0",
        artifacts: List<String>,
        projectUrl: String = "https://example.com/project",
        license: String = "Apache License 2.0",
        status: String = "已核实",
        documents: List<ThirdPartyDocument> = listOf(doc()),
    ) = ThirdPartyComponent(
        name = name,
        version = version,
        artifacts = artifacts,
        projectUrl = projectUrl,
        license = license,
        status = status,
        documents = documents,
    )

    private fun index(vararg components: ThirdPartyComponent) =
        ThirdPartyLicenseIndex(components.toList())

    private fun linksFor(license: String, status: String = "已核实"): List<Pair<String, String>> =
        ThirdPartyLicensePresentation.licenseLinks(
            component(artifacts = listOf("example:demo:1.0"), license = license, status = status)
        )

    @Test
    fun librariesCreatesOneItemPerArtifactWithCoordinateVersionAndId() {
        val multi = component(
            name = "Google Play services",
            version = "多版本（见 artifacts）",
            artifacts = listOf(
                "com.google.android.gms:play-services-auth:22.0.0",
                "com.google.android.gms:play-services-base:18.5.0",
            ),
            license = googleLicense,
            status = "已核实（非开源）",
        )
        val single = component(
            name = "jsoup",
            version = "1.18.3",
            artifacts = listOf("org.jsoup:jsoup:1.18.3"),
            license = "MIT License",
        )
        val licenseIndex = index(multi, single)
        val items = ThirdPartyLicensePresentation.libraries(licenseIndex)
        assertEquals(3, items.size)
        val byId = items.associateBy { it.id }
        assertEquals(3, byId.size)

        val auth = byId.getValue("com.google.android.gms:play-services-auth:22.0.0")
        assertEquals("Play Services Auth", auth.name)
        assertEquals("22.0.0", auth.version)
        assertEquals("专有许可 · 非开源", auth.licenseSummary)
        assertSame(multi, auth.component)

        val base = byId.getValue("com.google.android.gms:play-services-base:18.5.0")
        assertEquals("Play Services Base", base.name)
        assertEquals("18.5.0", base.version)
        assertSame(multi, base.component)

        val jsoup = byId.getValue("org.jsoup:jsoup:1.18.3")
        assertEquals("jsoup", jsoup.name)
        assertEquals("1.18.3", jsoup.version)
        assertEquals("MIT", jsoup.licenseSummary)
        assertSame(single, jsoup.component)
    }

    @Test
    fun librariesSplitsActivityAndKeepsVariantNamesDistinct() {
        val artifacts = listOf(
            "androidx.activity:activity:1.13.0",
            "androidx.activity:activity-compose:1.13.0",
            "androidx.activity:activity-ktx:1.13.0",
            "androidx.annotation:annotation:1.10.0",
            "androidx.annotation:annotation-jvm:1.10.0",
            "androidx.compose.ui:ui:1.13.0",
            "androidx.compose.ui:ui-android:1.13.0",
            "org.jetbrains.kotlinx:kotlinx-coroutines-core:1.9.0",
            "org.jetbrains.kotlinx:kotlinx-coroutines-core-jvm:1.9.0",
            "org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0",
            "example:widget:1.0",
            "example:widget-jvm:1.0",
            "example:widget-android:1.0",
        )
        val items = ThirdPartyLicensePresentation.libraries(
            index(component(name = "Mixed", version = "多版本", artifacts = artifacts))
        )
        val names = items.associate { it.id to it.name }
        assertEquals("Activity", names["androidx.activity:activity:1.13.0"])
        assertEquals("Activity Compose", names["androidx.activity:activity-compose:1.13.0"])
        assertEquals(
            "Activity Kotlin Extensions",
            names["androidx.activity:activity-ktx:1.13.0"],
        )
        assertEquals("Annotation", names["androidx.annotation:annotation:1.10.0"])
        assertEquals("Annotation JVM", names["androidx.annotation:annotation-jvm:1.10.0"])
        assertEquals("Compose UI", names["androidx.compose.ui:ui:1.13.0"])
        assertEquals("Compose UI Android", names["androidx.compose.ui:ui-android:1.13.0"])
        assertEquals(
            "kotlinx.coroutines Core",
            names["org.jetbrains.kotlinx:kotlinx-coroutines-core:1.9.0"],
        )
        assertEquals(
            "kotlinx.coroutines Core JVM",
            names["org.jetbrains.kotlinx:kotlinx-coroutines-core-jvm:1.9.0"],
        )
        assertEquals(
            "kotlinx.coroutines Android",
            names["org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0"],
        )
        assertEquals("widget", names["example:widget:1.0"])
        assertEquals("widget-jvm", names["example:widget-jvm:1.0"])
        assertEquals("widget-android", names["example:widget-android:1.0"])
        assertEquals(13, items.size)
        assertEquals(13, items.map { it.name }.toSet().size)
    }

    @Test
    fun librariesSortsByNameCaseInsensitivelyWithRootLocaleThenId() {
        val licenseIndex = index(
            component(
                name = "Sorting",
                version = "多版本",
                artifacts = listOf(
                    "z:Zeta:1.0",
                    "d:Alpha:4.0",
                    "f:Beta:6.0",
                    "b:item:2.0",
                    "c:ITEM:3.0",
                    "a:Item:1.0",
                ),
            )
        )
        val items = ThirdPartyLicensePresentation.libraries(licenseIndex)
        assertEquals(
            listOf(
                "d:Alpha:4.0",
                "f:Beta:6.0",
                "a:Item:1.0",
                "b:item:2.0",
                "c:ITEM:3.0",
                "z:Zeta:1.0",
            ),
            items.map { it.id },
        )
        for (i in 0 until items.size - 1) {
            val current = items[i]
            val next = items[i + 1]
            val cmp = current.name.lowercase(Locale.ROOT)
                .compareTo(next.name.lowercase(Locale.ROOT))
            assertTrue(cmp < 0 || (cmp == 0 && current.id < next.id))
        }
        assertEquals(items, ThirdPartyLicensePresentation.libraries(licenseIndex))
    }

    @Test
    fun librariesRejectCoordinatesWithoutExactlyThreeFields() {
        val missingVersion = index(
            component(artifacts = listOf("example:demo"))
        )
        assertThrows(IllegalArgumentException::class.java) {
            ThirdPartyLicensePresentation.libraries(missingVersion)
        }
        val extraField = index(
            component(artifacts = listOf("example:demo:1.0:extra"))
        )
        assertThrows(IllegalArgumentException::class.java) {
            ThirdPartyLicensePresentation.libraries(extraField)
        }
    }

    @Test
    fun licenseSummaryMarksCouiPendingAndGoogleProprietary() {
        val items = ThirdPartyLicensePresentation.libraries(
            index(
                component(
                    name = "COUI-Kit",
                    version = "17.0.3",
                    artifacts = listOf("io.github.itoseo:coui:17.0.3"),
                    license = couiLicense,
                    status = "待核实",
                ),
                component(
                    name = "Google Play services",
                    version = "多版本（见 artifacts）",
                    artifacts = listOf("com.google.android.gms:play-services-auth:22.0.0"),
                    license = googleLicense,
                    status = "已核实（非开源）",
                ),
                component(
                    name = "Apache",
                    artifacts = listOf("a:apache:1.0"),
                    license = "Apache License 2.0",
                ),
                component(
                    name = "MIT",
                    artifacts = listOf("a:mit:1.0"),
                    license = "MIT License",
                ),
                component(
                    name = "Verified MPL",
                    artifacts = listOf("a:mpl:1.0"),
                    license = "Mozilla Public License 2.0",
                ),
                component(
                    name = "Other Proprietary",
                    artifacts = listOf("a:prop:1.0"),
                    license = "Commercial License",
                    status = "已核实（非开源）",
                ),
                component(
                    name = "Custom",
                    artifacts = listOf("a:custom:1.0"),
                    license = "Custom Terms",
                ),
                component(
                    name = "Jakarta Mail for Android",
                    artifacts = listOf("com.sun.mail:android-mail:1.6.7"),
                    license = "Eclipse Public License 2.0 OR GNU GPL 2.0 with Classpath Exception",
                ),
            )
        ).associateBy { it.id }
        assertEquals(
            "MPL-2.0 · 资源授权待核实",
            items.getValue("io.github.itoseo:coui:17.0.3").licenseSummary,
        )
        assertEquals(
            "专有许可 · 非开源",
            items.getValue("com.google.android.gms:play-services-auth:22.0.0").licenseSummary,
        )
        assertEquals("专有许可 · 非开源", items.getValue("a:prop:1.0").licenseSummary)
        assertEquals("Apache License 2.0", items.getValue("a:apache:1.0").licenseSummary)
        assertEquals("MIT", items.getValue("a:mit:1.0").licenseSummary)
        assertEquals("MPL-2.0", items.getValue("a:mpl:1.0").licenseSummary)
        assertEquals("Custom Terms", items.getValue("a:custom:1.0").licenseSummary)
        assertEquals(
            "EPL-2.0 OR GPL-2.0 + Classpath Exception",
            items.getValue("com.sun.mail:android-mail:1.6.7").licenseSummary,
        )
    }

    @Test
    fun longLicenseSummariesStayConciseAndKeepFullComponentDetails() {
        val kotlinLicense =
            "Apache License 2.0（含 GWT/Guava Apache 2.0、ThreeTenBP BSD-3-Clause、Boost Software License 1.0 第三方部分）"
        val mailLicense =
            "Eclipse Public License 2.0 OR GNU GPL 2.0 with Classpath Exception"
        val activationLicense = "Eclipse Distribution License v1.0 (BSD-3-Clause)"
        val documents = listOf(
            doc("third_party/licenses/jackson-core/thirdparty-LICENSE.txt"),
            doc("third_party/licenses/jackson-core/FastDoubleParser-LICENSE.txt"),
        )
        val items = ThirdPartyLicensePresentation.libraries(
            index(
                component(
                    name = "Jackson Core",
                    version = "2.23.1",
                    artifacts = listOf("com.fasterxml.jackson.core:jackson-core:2.23.1"),
                    license = jacksonLicense,
                    documents = documents,
                ),
                component(
                    name = "Kotlin Stdlib",
                    version = "2.4.20",
                    artifacts = listOf("org.jetbrains.kotlin:kotlin-stdlib:2.4.20"),
                    license = kotlinLicense,
                ),
                component(
                    name = "Jakarta Mail for Android",
                    artifacts = listOf("com.sun.mail:android-mail:1.6.7"),
                    license = mailLicense,
                ),
                component(
                    name = "Jakarta Activation for Android",
                    artifacts = listOf("com.sun.mail:android-activation:1.6.7"),
                    license = activationLicense,
                ),
            )
        ).associateBy { it.id }

        val jackson = items.getValue("com.fasterxml.jackson.core:jackson-core:2.23.1")
        assertEquals("Apache License 2.0 · 含第三方许可", jackson.licenseSummary)
        assertFalse(jackson.licenseSummary.contains("FastDoubleParser"))
        assertEquals(jacksonLicense, jackson.component.license)
        assertEquals(documents, jackson.component.documents)
        assertEquals(expectedJacksonLinks, ThirdPartyLicensePresentation.licenseLinks(jackson.component))

        val unknown = jackson.component.copy(license = "$jacksonLicense OR Custom Terms")
        val unknownItem = ThirdPartyLicensePresentation.libraries(index(unknown)).single()
        assertEquals(unknown.license, unknownItem.licenseSummary)
        assertTrue(ThirdPartyLicensePresentation.licenseLinks(unknown).isEmpty())

        val kotlin = items.getValue("org.jetbrains.kotlin:kotlin-stdlib:2.4.20")
        assertEquals("Apache License 2.0 · 含第三方许可", kotlin.licenseSummary)
        assertFalse(kotlin.licenseSummary.contains("ThreeTenBP"))
        assertEquals(kotlinLicense, kotlin.component.license)

        val mail = items.getValue("com.sun.mail:android-mail:1.6.7")
        assertEquals("EPL-2.0 OR GPL-2.0 + Classpath Exception", mail.licenseSummary)
        assertFalse(mail.licenseSummary.contains("AND"))
        assertEquals(mailLicense, mail.component.license)

        val activation = items.getValue("com.sun.mail:android-activation:1.6.7")
        assertEquals("EDL-1.0 (BSD-3-Clause)", activation.licenseSummary)
        assertEquals(activationLicense, activation.component.license)
    }

    @Test
    fun composeVariantsReceiveReadableDistinctNames() {
        val artifacts = listOf(
            "androidx.compose.ui:ui:1.13.0",
            "androidx.compose.ui:ui-android:1.13.0",
            "androidx.compose.ui:ui-geometry:1.13.0",
            "androidx.compose.ui:ui-geometry-android:1.13.0",
            "androidx.compose.animation:animation:1.13.0",
            "androidx.compose.animation:animation-core:1.13.0",
            "androidx.compose.animation:animation-core-android:1.13.0",
            "androidx.compose.material3:material3:1.4.0",
            "androidx.compose.material3:material3-android:1.4.0",
            "androidx.compose.runtime:runtime:1.13.0",
            "androidx.compose.runtime:runtime-android:1.13.0",
        )
        val items = ThirdPartyLicensePresentation.libraries(
            index(component(name = "Compose", version = "多版本", artifacts = artifacts))
        )
        val names = items.associate { it.id to it.name }
        assertEquals("Compose UI", names["androidx.compose.ui:ui:1.13.0"])
        assertEquals("Compose UI Android", names["androidx.compose.ui:ui-android:1.13.0"])
        assertEquals("Compose UI Geometry", names["androidx.compose.ui:ui-geometry:1.13.0"])
        assertEquals(
            "Compose UI Geometry Android",
            names["androidx.compose.ui:ui-geometry-android:1.13.0"],
        )
        assertEquals("Compose Animation", names["androidx.compose.animation:animation:1.13.0"])
        assertEquals(
            "Compose Animation Core",
            names["androidx.compose.animation:animation-core:1.13.0"],
        )
        assertEquals(
            "Compose Animation Core Android",
            names["androidx.compose.animation:animation-core-android:1.13.0"],
        )
        assertEquals("Compose Material3", names["androidx.compose.material3:material3:1.4.0"])
        assertEquals(
            "Compose Material3 Android",
            names["androidx.compose.material3:material3-android:1.4.0"],
        )
        assertEquals("Compose Runtime", names["androidx.compose.runtime:runtime:1.13.0"])
        assertEquals(
            "Compose Runtime Android",
            names["androidx.compose.runtime:runtime-android:1.13.0"],
        )
        assertEquals(artifacts.size, items.map { it.name }.toSet().size)
    }

    @Test
    fun ordinaryAndroidxFallbacksUseReadableTitleCaseAndUnknownKeepsArtifactId() {
        val artifacts = listOf(
            "androidx.arch.core:core-common:2.2.0",
            "androidx.arch.core:core-runtime:2.2.0",
            "androidx.graphics:graphics-path:1.1.0",
            "androidx.graphics:graphics-shapes:1.0.1",
            "androidx.graphics:graphics-shapes-android:1.0.1",
            "androidx.lifecycle:lifecycle-runtime:2.10.0",
            "androidx.lifecycle:lifecycle-runtime-android:2.10.0",
            "androidx.lifecycle:lifecycle-runtime-compose-android:2.10.0",
            "androidx.lifecycle:lifecycle-viewmodel-savedstate:2.10.0",
            "androidx.navigation3:navigation3-runtime:1.2.1",
            "androidx.navigation3:navigation3-runtime-android:1.2.1",
            "androidx.navigation3:navigation3-ui:1.2.1",
            "example:some-artifact:1.0",
            "example:some-artifact-jvm:1.0",
        )
        val items = ThirdPartyLicensePresentation.libraries(
            index(component(name = "AndroidX", version = "多版本", artifacts = artifacts))
        )
        val names = items.associate { it.id to it.name }
        assertEquals("Android Arch-Common", names["androidx.arch.core:core-common:2.2.0"])
        assertEquals("Android Arch-Runtime", names["androidx.arch.core:core-runtime:2.2.0"])
        assertEquals("Android Graphics Path", names["androidx.graphics:graphics-path:1.1.0"])
        assertEquals("Android Graphics Shapes", names["androidx.graphics:graphics-shapes:1.0.1"])
        assertEquals(
            "Android Graphics Shapes Android",
            names["androidx.graphics:graphics-shapes-android:1.0.1"],
        )
        assertEquals(
            "Android Lifecycle Runtime",
            names["androidx.lifecycle:lifecycle-runtime:2.10.0"],
        )
        assertEquals(
            "Android Lifecycle Runtime Android",
            names["androidx.lifecycle:lifecycle-runtime-android:2.10.0"],
        )
        assertEquals(
            "Android Lifecycle Runtime Compose Android",
            names["androidx.lifecycle:lifecycle-runtime-compose-android:2.10.0"],
        )
        assertEquals(
            "Android Lifecycle ViewModel SavedState",
            names["androidx.lifecycle:lifecycle-viewmodel-savedstate:2.10.0"],
        )
        assertEquals(
            "Android Navigation3 Runtime",
            names["androidx.navigation3:navigation3-runtime:1.2.1"],
        )
        assertEquals(
            "Android Navigation3 Runtime Android",
            names["androidx.navigation3:navigation3-runtime-android:1.2.1"],
        )
        assertEquals("Android Navigation3 UI", names["androidx.navigation3:navigation3-ui:1.2.1"])
        assertEquals("some-artifact", names["example:some-artifact:1.0"])
        assertEquals("some-artifact-jvm", names["example:some-artifact-jvm:1.0"])
        assertEquals(artifacts.size, items.map { it.name }.toSet().size)
    }

    @Test
    fun licenseLinksMapOnlyKnownAuthoritativeUrls() {
        assertEquals(listOf("Apache-2.0" to apacheUrl), linksFor("Apache License 2.0"))
        assertEquals(listOf("MIT" to mitUrl), linksFor("MIT License"))
        assertEquals(listOf("MPL-2.0" to mplUrl), linksFor("Mozilla Public License 2.0"))
        assertEquals(
            listOf("MPL-2.0（仅 COUI 自有源码）" to mplUrl),
            linksFor(couiLicense, status = "待核实"),
        )
        assertEquals(
            listOf("Android SDK 许可条款（专有）" to googleTermsUrl),
            linksFor(googleLicense, status = "已核实（非开源）"),
        )
        assertEquals(
            listOf(
                "EPL-2.0" to eplUrl,
                "GPL-2.0 with Classpath Exception" to gplClasspathUrl,
            ),
            linksFor("Eclipse Public License 2.0 OR GNU GPL 2.0 with Classpath Exception"),
        )
        assertEquals(
            listOf("BSD-3-Clause（EDL-1.0）" to bsd3Url),
            linksFor("Eclipse Distribution License v1.0 (BSD-3-Clause)"),
        )
        assertEquals(expectedJacksonLinks, linksFor(jacksonLicense))
        assertEquals(
            listOf(
                "Apache-2.0" to apacheUrl,
                "BSD-3-Clause（ThreeTenBP）" to bsd3Url,
                "BSL-1.0（Boost）" to bslUrl,
            ),
            linksFor(
                "Apache License 2.0（含 GWT/Guava Apache 2.0、ThreeTenBP BSD-3-Clause、Boost Software License 1.0 第三方部分）"
            ),
        )
    }

    @Test
    fun licenseLinksReturnEmptyForUnknownOrAmbiguousLicenses() {
        assertTrue(linksFor("Custom Terms").isEmpty())
        assertTrue(linksFor("Apache License 2.0 OR MIT License").isEmpty())
        assertTrue(linksFor("Commercial License", status = "已核实（非开源）").isEmpty())
        assertTrue(linksFor("Proprietary").isEmpty())
        assertTrue(linksFor("Apache License 2.0", status = "待核实").isNotEmpty())
    }

    @Test
    fun nonOpenSourceStatusOverridesKnownOpenSourceLicenseText() {
        val proprietary = component(
            name = "Proprietary Apache",
            artifacts = listOf("example:proprietary:1.0"),
            license = "Apache License 2.0",
            status = "已核实（非开源）",
        )
        val items = ThirdPartyLicensePresentation.libraries(index(proprietary))
        assertEquals("专有许可 · 非开源", items.single().licenseSummary)
        assertTrue(ThirdPartyLicensePresentation.licenseLinks(proprietary).isEmpty())
    }

    @Test
    fun pendingNonCouiKeepsOriginalLicenseAndKnownLinks() {
        val pendingKnown = component(
            name = "Pending MPL Library",
            artifacts = listOf("example:pending-mpl:1.0"),
            license = "Mozilla Public License 2.0",
            status = "待核实",
        )
        val pendingKnownItem =
            ThirdPartyLicensePresentation.libraries(index(pendingKnown)).single()
        assertEquals("MPL-2.0", pendingKnownItem.licenseSummary)
        assertEquals(
            listOf("MPL-2.0" to mplUrl),
            ThirdPartyLicensePresentation.licenseLinks(pendingKnown),
        )

        val pendingUnknown = component(
            name = "Pending Custom Library",
            artifacts = listOf("example:pending-custom:1.0"),
            license = "Custom Terms",
            status = "待核实",
        )
        val pendingUnknownItem =
            ThirdPartyLicensePresentation.libraries(index(pendingUnknown)).single()
        assertEquals("Custom Terms", pendingUnknownItem.licenseSummary)
        assertTrue(ThirdPartyLicensePresentation.licenseLinks(pendingUnknown).isEmpty())
    }

    @Test
    fun librariesDoNotMutateIndexOrComponentDocuments() {
        val documents = listOf(
            doc("third_party/licenses/Apache-2.0.txt"),
            doc("third_party/licenses/androidx/LICENSE.txt"),
        )
        val component = component(
            name = "AndroidX Activity",
            version = "1.13.0",
            artifacts = listOf(
                "androidx.activity:activity:1.13.0",
                "androidx.activity:activity-compose:1.13.0",
            ),
            projectUrl = "https://developer.android.com/jetpack/androidx/releases/activity#1.13.0",
            license = "Apache License 2.0",
            status = "已核实",
            documents = documents,
        )
        val licenseIndex = index(component)
        val snapshot = component.copy()
        val items = ThirdPartyLicensePresentation.libraries(licenseIndex)
        assertEquals(2, items.size)
        items.forEach { item ->
            assertSame(component, item.component)
            assertEquals(documents, item.component.documents)
            assertEquals("已核实", item.component.status)
            assertEquals(
                "https://developer.android.com/jetpack/androidx/releases/activity#1.13.0",
                item.component.projectUrl,
            )
        }
        assertEquals(snapshot, component)
        assertEquals(listOf(component), licenseIndex.components)
        assertEquals(snapshot.artifacts, licenseIndex.components.single().artifacts)
    }

    @Test
    fun realIndexAssetContractCoversEveryArtifactAndDocument() {
        val root = listOf(
            File("src/main/assets"),
            File("app/src/main/assets"),
        ).firstOrNull { File(it, ThirdPartyLicensePolicy.INDEX_ASSET_PATH).isFile }
            ?: error("real assets directory not found from ${File(".").absolutePath}")
        val licenseIndex = FileInputStream(File(root, ThirdPartyLicensePolicy.INDEX_ASSET_PATH)).use {
            ThirdPartyLicensePolicy.loadIndex(it)
        }
        assertEquals(45, licenseIndex.components.size)
        val documentPaths = licenseIndex.components.flatMap { it.documents }.map { it.assetPath }
        assertEquals(121, documentPaths.size)
        assertEquals(51, documentPaths.toSet().size)
        val expectedCoordinates = licenseIndex.components.flatMap { it.artifacts }
        assertEquals(119, expectedCoordinates.size)
        assertEquals(119, expectedCoordinates.toSet().size)

        val items = ThirdPartyLicensePresentation.libraries(licenseIndex)
        assertEquals(119, items.size)
        assertEquals(119, items.map { it.id }.toSet().size)
        assertEquals(119, items.map { it.name.lowercase(Locale.ROOT) }.toSet().size)
        assertEquals(expectedCoordinates.toSet(), items.map { it.id }.toSet())

        val componentByCoordinate = HashMap<String, ThirdPartyComponent>()
        licenseIndex.components.forEach { component ->
            component.artifacts.forEach { componentByCoordinate[it] = component }
        }
        for (item in items) {
            val parts = item.id.split(':')
            assertEquals(3, parts.size)
            assertEquals(parts[2], item.version)
            assertSame(componentByCoordinate.getValue(item.id), item.component)
            assertTrue(item.name.isNotBlank())
            assertTrue(item.licenseSummary.isNotBlank())
            for (document in item.component.documents) {
                val file = File(root, document.assetPath)
                assertTrue("missing document ${document.assetPath}", file.isFile)
                assertTrue("empty document ${document.assetPath}", file.length() > 0)
            }
        }
        for (i in 0 until items.size - 1) {
            val current = items[i]
            val next = items[i + 1]
            val cmp = current.name.lowercase(Locale.ROOT)
                .compareTo(next.name.lowercase(Locale.ROOT))
            assertTrue("not sorted at index $i", cmp < 0 || (cmp == 0 && current.id < next.id))
        }

        val activityItems = items.filter { it.component.name == "AndroidX Activity" }
        assertEquals(3, activityItems.size)
        assertEquals(
            setOf("Activity", "Activity Compose", "Activity Kotlin Extensions"),
            activityItems.map { it.name }.toSet(),
        )

        val composeUiItems = items.filter { it.component.name == "AndroidX Compose UI" }
        assertEquals(12, composeUiItems.size)
        assertEquals(
            "Compose UI",
            composeUiItems.single { it.id == "androidx.compose.ui:ui:1.13.1" }.name,
        )
        assertEquals(
            "Compose UI Android",
            composeUiItems.single { it.id == "androidx.compose.ui:ui-android:1.13.1" }.name,
        )
        assertEquals(
            "Compose Animation Core",
            items.single {
                it.id == "androidx.compose.animation:animation-core:1.13.1"
            }.name,
        )
        assertEquals(
            mapOf(
                "androidx.compose.material3:material3:1.5.0" to "Compose Material3",
                "androidx.compose.material3:material3-android:1.5.0" to "Compose Material3 Android",
                "androidx.compose.material3:material3-ripple:1.5.0" to "Compose Material3 Ripple",
                "androidx.compose.material3:material3-ripple-android:1.5.0" to "Compose Material3 Ripple Android",
            ),
            items.filter { it.component.name == "AndroidX Compose Material3" }.associate { it.id to it.name },
        )
        assertEquals(
            mapOf(
                "androidx.compose.material:material-ripple:1.13.1" to "Compose Material Ripple",
                "androidx.compose.material:material-ripple-android:1.13.1" to "Compose Material Ripple Android",
            ),
            items.filter { it.component.name == "AndroidX Compose Material Ripple" }.associate { it.id to it.name },
        )

        val jackson = items.single {
            it.id == "com.fasterxml.jackson.core:jackson-core:2.23.1"
        }
        assertEquals("Apache License 2.0 · 含第三方许可", jackson.licenseSummary)
        assertEquals(jacksonLicense, jackson.component.license)
        assertEquals(expectedJacksonLinks, ThirdPartyLicensePresentation.licenseLinks(jackson.component))

        val jsoup = items.single { it.id == "org.jsoup:jsoup:1.24.1" }
        assertEquals("MIT", jsoup.licenseSummary)
        assertEquals(listOf("MIT" to mitUrl), ThirdPartyLicensePresentation.licenseLinks(jsoup.component))

        val kotlinStdlib = items.single {
            it.id == "org.jetbrains.kotlin:kotlin-stdlib:2.5.0"
        }
        assertEquals("Apache License 2.0 · 含第三方许可", kotlinStdlib.licenseSummary)
        assertTrue(kotlinStdlib.component.license.contains("ThreeTenBP"))
        val kotlinLinks = ThirdPartyLicensePresentation.licenseLinks(kotlinStdlib.component)
        assertTrue(kotlinLinks.isNotEmpty())
        assertEquals(
            listOf(
                "Apache-2.0" to apacheUrl,
                "BSD-3-Clause（ThreeTenBP）" to bsd3Url,
                "BSL-1.0（Boost）" to bslUrl,
            ),
            kotlinLinks,
        )

        val coui = items.single { it.id == "io.github.itoseo:coui:17.0.3" }
        assertEquals("COUI-Kit", coui.name)
        assertEquals("17.0.3", coui.version)
        assertEquals(couiLicense, coui.component.license)
        assertEquals("MPL-2.0 · 资源授权待核实", coui.licenseSummary)
        assertEquals(
            listOf("MPL-2.0（仅 COUI 自有源码）" to mplUrl),
            ThirdPartyLicensePresentation.licenseLinks(coui.component),
        )

        val googleItems = items.filter { it.component.name == "Google Play services" }
        assertEquals(7, googleItems.size)
        assertEquals(
            setOf(
                "com.google.android.gms:play-services-auth:22.0.0",
                "com.google.android.gms:play-services-auth-api-phone:18.0.2",
                "com.google.android.gms:play-services-auth-base:18.0.10",
                "com.google.android.gms:play-services-base:18.5.0",
                "com.google.android.gms:play-services-basement:18.9.0",
                "com.google.android.gms:play-services-fido:20.0.1",
                "com.google.android.gms:play-services-tasks:18.2.0",
            ),
            googleItems.map { it.id }.toSet(),
        )
        googleItems.forEach { item ->
            assertEquals(googleLicense, item.component.license)
            assertEquals("专有许可 · 非开源", item.licenseSummary)
            assertEquals("多版本（见 artifacts）", item.component.version)
            assertEquals(
                listOf("Android SDK 许可条款（专有）" to googleTermsUrl),
                ThirdPartyLicensePresentation.licenseLinks(item.component),
            )
        }

        for (component in licenseIndex.components) {
            val links = ThirdPartyLicensePresentation.licenseLinks(component)
            assertTrue("missing license link for ${component.name}", links.isNotEmpty())
            links.forEach { (label, url) ->
                assertTrue(label.isNotBlank())
                assertTrue("unexpected URL $url", url in authoritativeUrls)
                assertTrue(url.startsWith("https://"))
            }
            assertEquals(links.size, links.map { it.second }.toSet().size)
        }
        val activityComponent = licenseIndex.components.first { it.name == "AndroidX Activity" }
        assertEquals(
            listOf("Apache-2.0" to apacheUrl),
            ThirdPartyLicensePresentation.licenseLinks(activityComponent),
        )
        assertEquals(
            "Apache License 2.0",
            items.first { it.component.name == "AndroidX Activity" }.licenseSummary,
        )
        assertFalse(
            ThirdPartyLicensePresentation.libraries(licenseIndex)
                .any { it.licenseSummary.contains("非开源") && it.component.name == "AndroidX Activity" }
        )
    }
}
