plugins {
 id("com.android.application") version "9.4.1"
 id("org.jetbrains.kotlin.plugin.compose") version "2.4.20"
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
  versionCode = 185
  versionName = "0.6.165"
  ndk { abiFilters += "arm64-v8a" }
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
 implementation("androidx.navigation3:navigation3-ui:1.2.1")
 implementation("androidx.compose.material3:material3:1.4.0")
 implementation("org.jsoup:jsoup:1.18.3")
 implementation("com.sun.mail:android-mail:1.6.7")
 implementation("com.sun.mail:android-activation:1.6.7")
 implementation("androidx.activity:activity-compose:1.13.0")
 implementation("androidx.compose.foundation:foundation:1.13.0")
 implementation("io.github.itoseo:coui:17.0.2")
 implementation("com.fasterxml.jackson.core:jackson-core:2.20.1")
 testImplementation("junit:junit:4.13.2")
 testImplementation("org.json:json:20240303")
}
