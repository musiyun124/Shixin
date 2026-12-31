package app.shixin.mail

import java.util.Locale

internal data class ThirdPartyLibraryItem(
    val id: String,
    val name: String,
    val version: String,
    val licenseSummary: String,
    val component: ThirdPartyComponent,
)

/**
 * Pure presentation shaping for the third-party license list.
 *
 * Every runtime artifact becomes its own list row, while the original
 * [ThirdPartyComponent] stays attached for detail pages and document access.
 * This object never mutates the parsed license index and never infers license
 * terms from project names or artifact coordinates.
 */
internal object ThirdPartyLicensePresentation {
    private const val SUMMARY_APACHE_2_0 = "Apache License 2.0"
    private const val SUMMARY_APACHE_WITH_THIRD_PARTY =
        "Apache License 2.0 · 含第三方许可"
    private const val SUMMARY_MIT = "MIT"
    private const val SUMMARY_MPL_2_0 = "MPL-2.0"
    private const val SUMMARY_JAKARTA_MAIL =
        "EPL-2.0 OR GPL-2.0 + Classpath Exception"
    private const val SUMMARY_JAKARTA_ACTIVATION = "EDL-1.0 (BSD-3-Clause)"
    private const val SUMMARY_COUI = "MPL-2.0 · 资源授权待核实"
    private const val SUMMARY_PROPRIETARY = "专有许可 · 非开源"

    private const val URL_APACHE_2_0 = "https://spdx.org/licenses/Apache-2.0.html"
    private const val URL_MIT = "https://spdx.org/licenses/MIT.html"
    private const val URL_MPL_2_0 = "https://spdx.org/licenses/MPL-2.0.html"
    private const val URL_EPL_2_0 = "https://spdx.org/licenses/EPL-2.0.html"
    private const val URL_GPL_2_0_CLASSPATH =
        "https://spdx.org/licenses/GPL-2.0-with-classpath-exception.html"
    private const val URL_BSD_2_CLAUSE = "https://spdx.org/licenses/BSD-2-Clause.html"
    private const val URL_BSD_3_CLAUSE = "https://spdx.org/licenses/BSD-3-Clause.html"
    private const val URL_BSL_1_0 = "https://spdx.org/licenses/BSL-1.0.html"
    private const val URL_ANDROID_SDK_TERMS =
        "https://developer.android.com/studio/terms.html"

    private const val LICENSE_APACHE_2_0 = "apache license 2.0"
    private const val LICENSE_MIT = "mit license"
    private const val LICENSE_MPL_2_0 = "mozilla public license 2.0"
    private const val LICENSE_JAKARTA_MAIL =
        "eclipse public license 2.0 or gnu gpl 2.0 with classpath exception"
    private const val LICENSE_JAKARTA_ACTIVATION =
        "eclipse distribution license v1.0 (bsd-3-clause)"
    private const val LICENSE_ANDROID_SDK_PREFIX = "android software development kit license"
    private const val LICENSE_JACKSON_CORE =
        "apache license 2.0（内含 fastdoubleparser、fast_float、schubfach、jsoniter-scala mit，" +
            "fast_double_parser boost software license 1.0，bigint bsd-2-clause）"
    private const val LICENSE_KOTLIN_STDLIB =
        "apache license 2.0（含 gwt/guava apache 2.0、threetenbp bsd-3-clause、boost software license 1.0 第三方部分）"

    /**
     * Friendly labels for well-known coordinates. Only the artifact part is
     * shortened; JVM/Android/KTX variants keep explicit suffixes so rows stay
     * distinguishable. Unknown coordinates fall back to the full artifactId.
     */
    private val FRIENDLY_NAMES = mapOf(
        "androidx.activity:activity" to "Activity",
        "androidx.activity:activity-compose" to "Activity Compose",
        "androidx.activity:activity-ktx" to "Activity Kotlin Extensions",
        "androidx.annotation:annotation" to "Annotation",
        "androidx.annotation:annotation-jvm" to "Annotation JVM",
        "androidx.annotation:annotation-experimental" to "Annotation Experimental",
        "androidx.collection:collection" to "Collection",
        "androidx.collection:collection-ktx" to "Collection Kotlin Extensions",
        "androidx.collection:collection-jvm" to "Collection JVM",
        "androidx.core:core" to "Core",
        "androidx.core:core-ktx" to "Core Kotlin Extensions",
        "androidx.core:core-viewtree" to "Core ViewTree",
        "com.fasterxml.jackson.core:jackson-core" to "Jackson Core",
        "com.google.android.gms:play-services-auth" to "Play Services Auth",
        "com.google.android.gms:play-services-auth-api-phone" to "Play Services Auth API Phone",
        "com.google.android.gms:play-services-auth-base" to "Play Services Auth Base",
        "com.google.android.gms:play-services-base" to "Play Services Base",
        "com.google.android.gms:play-services-basement" to "Play Services Basement",
        "com.google.android.gms:play-services-fido" to "Play Services Fido",
        "com.google.android.gms:play-services-tasks" to "Play Services Tasks",
        "com.google.guava:listenablefuture" to "Guava ListenableFuture",
        "com.sun.mail:android-activation" to "Jakarta Activation for Android",
        "com.sun.mail:android-mail" to "Jakarta Mail for Android",
        "io.github.itoseo:coui" to "COUI-Kit",
        "org.jetbrains:annotations" to "JetBrains Java Annotations",
        "org.jetbrains.kotlin:kotlin-stdlib" to "Kotlin Stdlib",
        "org.jetbrains.kotlinx:kotlinx-coroutines-android" to "kotlinx.coroutines Android",
        "org.jetbrains.kotlinx:kotlinx-coroutines-core" to "kotlinx.coroutines Core",
        "org.jetbrains.kotlinx:kotlinx-coroutines-core-jvm" to "kotlinx.coroutines Core JVM",
        "org.jetbrains.kotlinx:kotlinx-coroutines-play-services" to "kotlinx.coroutines Play Services",
        "org.jetbrains.kotlinx:kotlinx-serialization-core" to "kotlinx.serialization Core",
        "org.jetbrains.kotlinx:kotlinx-serialization-core-jvm" to "kotlinx.serialization Core JVM",
        "org.jsoup:jsoup" to "jsoup",
        "org.jspecify:jspecify" to "JSpecify",
    )

    private val ANDROIDX_TOKEN_LABELS = mapOf(
        "api" to "API",
        "customview" to "CustomView",
        "dynamicanimation" to "DynamicAnimation",
        "emoji2" to "Emoji2",
        "jvm" to "JVM",
        "ktx" to "KTX",
        "livedata" to "LiveData",
        "material3" to "Material3",
        "navigation3" to "Navigation3",
        "navigationevent" to "NavigationEvent",
        "poolingcontainer" to "PoolingContainer",
        "profileinstaller" to "ProfileInstaller",
        "savedstate" to "SavedState",
        "ui" to "UI",
        "versionedparcelable" to "VersionedParcelable",
        "viewmodel" to "ViewModel",
        "viewtree" to "ViewTree",
    )

    /**
     * Flattens the index into one item per artifact coordinate, sorted by
     * case-insensitive display name and then by unique coordinate id.
     */
    fun libraries(index: ThirdPartyLicenseIndex): List<ThirdPartyLibraryItem> {
        val items = ArrayList<ThirdPartyLibraryItem>()
        for (component in index.components) {
            val summary = licenseSummary(component)
            for (coordinate in component.artifacts) {
                val parts = coordinate.split(':')
                require(parts.size == 3) { "无效的 artifact 坐标：$coordinate" }
                val group = parts[0]
                val artifact = parts[1]
                val version = parts[2]
                val name = FRIENDLY_NAMES["$group:$artifact"]
                    ?: composeName(group, artifact)
                    ?: androidxName(group, artifact)
                    ?: artifact
                items.add(
                    ThirdPartyLibraryItem(
                        id = coordinate,
                        name = name,
                        version = version,
                        licenseSummary = summary,
                        component = component,
                    )
                )
            }
        }
        items.sortWith(
            compareBy<ThirdPartyLibraryItem> { it.name.lowercase(Locale.ROOT) }
                .thenBy { it.id }
        )
        return items
    }

    /**
     * Returns authoritative license links as (label, https URL) pairs.
     * Unknown or ambiguous license text yields an empty list instead of a
     * guessed URL; non-open-source components never receive an open-source link.
     */
    fun licenseLinks(component: ThirdPartyComponent): List<Pair<String, String>> {
        val normalized = component.license.trim().lowercase(Locale.ROOT)
        return when {
            isCouiResourceLicense(component) -> listOf(
                "MPL-2.0（仅 COUI 自有源码）" to URL_MPL_2_0,
            )
            isAndroidSdkLicense(normalized) -> listOf(
                "Android SDK 许可条款（专有）" to URL_ANDROID_SDK_TERMS,
            )
            ThirdPartyLicensePolicy.isNonOpenSource(component) -> emptyList()
            normalized == LICENSE_APACHE_2_0 -> listOf(
                "Apache-2.0" to URL_APACHE_2_0,
            )
            normalized == LICENSE_MIT -> listOf(
                "MIT" to URL_MIT,
            )
            normalized == LICENSE_MPL_2_0 -> listOf(
                "MPL-2.0" to URL_MPL_2_0,
            )
            normalized == LICENSE_JAKARTA_MAIL -> listOf(
                "EPL-2.0" to URL_EPL_2_0,
                "GPL-2.0 with Classpath Exception" to URL_GPL_2_0_CLASSPATH,
            )
            normalized == LICENSE_JAKARTA_ACTIVATION -> listOf(
                "BSD-3-Clause（EDL-1.0）" to URL_BSD_3_CLAUSE,
            )
            normalized == LICENSE_JACKSON_CORE -> listOf(
                "Apache-2.0" to URL_APACHE_2_0,
                "MIT（FastDoubleParser、fast_float、Schubfach、jsoniter-scala）" to URL_MIT,
                "BSL-1.0（fast_double_parser）" to URL_BSL_1_0,
                "BSD-2-Clause（bigint）" to URL_BSD_2_CLAUSE,
            )
            normalized == LICENSE_KOTLIN_STDLIB -> listOf(
                "Apache-2.0" to URL_APACHE_2_0,
                "BSD-3-Clause（ThreeTenBP）" to URL_BSD_3_CLAUSE,
                "BSL-1.0（Boost）" to URL_BSL_1_0,
            )
            else -> emptyList()
        }
    }

    private fun licenseSummary(component: ThirdPartyComponent): String {
        val normalized = component.license.trim().lowercase(Locale.ROOT)
        return when {
            isCouiResourceLicense(component) -> SUMMARY_COUI
            isAndroidSdkLicense(normalized) ||
                ThirdPartyLicensePolicy.isNonOpenSource(component) -> SUMMARY_PROPRIETARY
            normalized == LICENSE_APACHE_2_0 -> SUMMARY_APACHE_2_0
            normalized == LICENSE_JACKSON_CORE ||
                normalized == LICENSE_KOTLIN_STDLIB -> SUMMARY_APACHE_WITH_THIRD_PARTY
            normalized == LICENSE_MIT -> SUMMARY_MIT
            normalized == LICENSE_MPL_2_0 -> SUMMARY_MPL_2_0
            normalized == LICENSE_JAKARTA_MAIL -> SUMMARY_JAKARTA_MAIL
            normalized == LICENSE_JAKARTA_ACTIVATION -> SUMMARY_JAKARTA_ACTIVATION
            else -> component.license.trim()
        }
    }

    /**
     * Builds readable names for Compose artifacts from their coordinates.
     * The group's package tokens become the prefix and the repeated artifact
     * prefix is removed, while Android/JVM/KTX suffixes stay explicit so
     * variant rows never collide.
     */
    private fun composeName(group: String, artifact: String): String? {
        if (!group.startsWith("androidx.compose.")) return null
        val packageTokens = group.removePrefix("androidx.compose.")
            .split('.')
            .flatMap { it.split('-') }
            .filter { it.isNotBlank() }
        val artifactTokens = artifact.split('-').filter { it.isNotBlank() }
        val remaining = if (
            artifactTokens.size >= packageTokens.size &&
            artifactTokens.take(packageTokens.size).map { it.lowercase(Locale.ROOT) } ==
            packageTokens.map { it.lowercase(Locale.ROOT) }
        ) {
            artifactTokens.drop(packageTokens.size)
        } else {
            artifactTokens
        }
        val tokens = packageTokens + remaining
        return "Compose " + tokens.joinToString(" ") { titleToken(it) }
    }

    /**
     * Gives ordinary AndroidX artifacts readable TitleCase labels while
     * preserving their variant suffixes. Non-AndroidX coordinates return null
     * and keep the raw artifactId fallback.
     */
    private fun androidxName(group: String, artifact: String): String? {
        if (!group.startsWith("androidx.")) return null
        val groupPath = group.removePrefix("androidx.")
        val artifactTokens = artifact.split('-').filter { it.isNotBlank() }
        if (groupPath == "arch.core") {
            val remaining = artifactTokens.dropWhile { it.equals("core", ignoreCase = true) }
            if (remaining.isNotEmpty()) {
                return "Android Arch-" + remaining.joinToString(" ") { titleToken(it) }
            }
        }
        val groupTokens = groupPath
            .split('.')
            .flatMap { it.split('-') }
            .filter { it.isNotBlank() }
        val lastGroupToken = groupTokens.lastOrNull()
        val remaining = if (
            lastGroupToken != null &&
            artifactTokens.firstOrNull()?.equals(lastGroupToken, ignoreCase = true) == true
        ) {
            artifactTokens.drop(1)
        } else {
            artifactTokens
        }
        val prefix = groupTokens.joinToString(" ") { titleToken(it) }
        val tail = remaining.joinToString(" ") { titleToken(it) }
        return when {
            prefix.isEmpty() -> "Android $tail"
            tail.isEmpty() -> "Android $prefix"
            else -> "Android $prefix $tail"
        }
    }

    private fun titleToken(token: String): String {
        ANDROIDX_TOKEN_LABELS[token.lowercase(Locale.ROOT)]?.let { return it }
        return if (token.isEmpty()) {
            token
        } else {
            token[0].uppercaseChar() + token.substring(1)
        }
    }

    private fun isAndroidSdkLicense(normalizedLicense: String): Boolean =
        normalizedLicense.startsWith(LICENSE_ANDROID_SDK_PREFIX)

    private fun isCouiResourceLicense(component: ThirdPartyComponent): Boolean {
        if (component.name == "COUI-Kit" &&
            ThirdPartyLicensePolicy.isUnverifiedStatus(component.status)
        ) {
            return true
        }
        val normalized = component.license.lowercase(Locale.ROOT)
        return normalized.contains("coloros") && normalized.contains(LICENSE_MPL_2_0)
    }
}
