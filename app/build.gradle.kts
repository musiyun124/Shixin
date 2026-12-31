plugins {
 id("com.android.application") version "9.4.1"
 id("org.jetbrains.kotlin.plugin.compose") version "2.5.0"
}
// Keep the existing local signing configuration. Only the APK for device testing
// disables runtime debugging; an ordinary assembleDebug can still use a debugger.
val deviceApk = providers.gradleProperty("shixinDeviceApk").orNull == "true"
// Release defaults to R8 minification and resource shrinking. The existing
// shixinShrinkEvaluation property remains an explicit override: false builds the
// unshrunk baseline, true enables shrinking; unset means true. Invalid values fail.
val releaseShrinkEnabled = providers.gradleProperty("shixinShrinkEvaluation")
 .map { it.toBooleanStrict() }
 .getOrElse(true)
android {
 if (deviceApk) {
  buildTypes { getByName("debug") { isDebuggable = false } }
 }
 namespace = "app.shixin.mail"
 buildToolsVersion = "37.0.0"
 compileSdk { version = release(37) { minorApiLevel = 1 } }
 defaultConfig {
  applicationId = "app.shixin.mail"
  minSdk = 31
  targetSdk = 37
  versionCode = 198
  versionName = "0.6.178"
  ndk { abiFilters += "arm64-v8a" }
 }
 compileOptions {
  isCoreLibraryDesugaringEnabled = true
 }
 buildFeatures {
  compose = true
  buildConfig = true
 }
 buildTypes {
  release {
   isMinifyEnabled = releaseShrinkEnabled
   isShrinkResources = releaseShrinkEnabled
   proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
  }
 }
 packaging {
  resources {
   merges += setOf("META-INF/NOTICE.md", "META-INF/LICENSE.md")
  }
 }
}
dependencies {
 implementation("com.google.android.gms:play-services-auth:22.0.0")
 implementation("androidx.activity:activity-compose:1.13.1")
 implementation("androidx.navigation3:navigation3-ui:1.2.2")
 implementation(platform("androidx.compose:compose-bom:2026.12.00"))
 implementation("androidx.compose.foundation:foundation")
 implementation("androidx.compose.material3:material3")
 implementation("io.github.itoseo:coui:17.0.3")
 implementation("androidx.core:core-ktx:1.20.0")
 implementation("androidx.lifecycle:lifecycle-runtime-compose:2.11.1")
 implementation("androidx.lifecycle:lifecycle-viewmodel:2.11.1")
 implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0")
 implementation(platform("org.jetbrains.kotlinx:kotlinx-serialization-bom:1.13.0"))
 implementation("org.jsoup:jsoup:1.24.1")
 // jsoup requires the NIO variant of core library desugaring on Android.
 coreLibraryDesugaring("com.android.tools:desugar_jdk_libs_nio:2.1.5")
 implementation("com.sun.mail:android-mail:1.6.8")
 implementation("com.sun.mail:android-activation:1.6.8")
 implementation("com.fasterxml.jackson.core:jackson-core:2.23.1")
 testImplementation("junit:junit:4.13.2")
 testImplementation("org.json:json:20261213")
}
