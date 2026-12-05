// app/build.gradle.kts — how to build the watch app itself.
// Analogy: this is the Dockerfile + build args for one service.

import java.util.Properties

plugins {
    alias(libs.plugins.android.application)   // "this module produces an installable APK"
    alias(libs.plugins.kotlin.android)         // compile Kotlin for Android
    alias(libs.plugins.kotlin.compose)         // enable Jetpack Compose (declarative UI)
}

android {
    // The Kotlin package for generated code (e.g. the R class for resources).
    namespace = "dev.saswatch"

    // Which Android API level we compile against (35 = Android 15).
    // The real watch runs Wear OS 7 / One UI Watch 9 = API 37 (checked with adb, 1 Dec 2026).
    // We deliberately stay on 35: Android runs apps built for older API levels on newer
    // devices (like an old client talking to a newer, backwards-compatible server API).
    // Raising this to 37 also means upgrading AGP/Gradle/Kotlin together, which we can't
    // test from the cloud. Do that as its own small change once the Mac build works.
    compileSdk = 35

    defaultConfig {
        // The app's unique ID on the device, like a DNS name. Must never change once
        // installed, or Android treats it as a different app.
        applicationId = "dev.saswatch"

        // Oldest Android version we support. 33 = Android 13 / Wear OS 4. Raised from 30 in
        // Phase 1a: the Bluetooth APIs we use got simpler, safer versions in 33, and the only
        // device this ever runs on is the Watch8 Classic (API 37).
        minSdk = 33
        // The API level whose behaviour rules we opt into (background limits, permissions).
        // 35 on an API 37 watch is fine for sideloading. The Play Store's "must target a
        // recent API" rule doesn't apply to us (no store publishing).
        targetSdk = 35

        versionCode = 8          // integer, bump on every build you want to "upgrade" over
        versionName = "0.7.0-sensors"

        // Phase 4: where the watch uploads health data when away from the iPhone.
        // Read from local.properties (git-ignored, like a .env file), so the token
        // never lands in the repo. Missing = no Cloudflare uploads, Bluetooth only.
        val local = Properties().apply {
            rootProject.file("local.properties").takeIf { it.exists() }?.inputStream()?.use { load(it) }
        }
        buildConfigField("String", "RELAY_URL", "\"${local.getProperty("saswatch.relayUrl", "")}\"")
        buildConfigField("String", "WATCH_TOKEN", "\"${local.getProperty("saswatch.watchToken", "")}\"")
    }

    buildTypes {
        release {
            // No code shrinking yet. We only sideload debug builds in Phase 0.
            isMinifyEnabled = false
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)

    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.foundation)   // layout basics: Box, Column, background
    implementation(libs.compose.ui.tooling.preview)
    debugImplementation(libs.compose.ui.tooling)   // only in debug builds: powers previews in Android Studio

    implementation(libs.wear.compose.material)
    implementation(libs.wear.compose.foundation)

    // Coroutines/Flow: how the Bluetooth service publishes its state to the screen.
    implementation(libs.kotlinx.coroutines.android)

    // Phase 4: health data (Health Services) + background upload (WorkManager).
    implementation(libs.health.services)
    implementation(libs.work.runtime)
    implementation(libs.androidx.media)
    implementation(libs.guava)
    implementation(libs.kotlinx.coroutines.guava)

    // Phase 4c: Samsung Health Sensor SDK (HRV beats, skin conductance, skin temperature).
    // Not on Maven and its licence forbids sharing it, so each developer downloads it from
    // developer.samsung.com into app/libs/ (git-ignored). The build fails without it.
    implementation(fileTree(mapOf("dir" to "libs", "include" to listOf("*.aar"))))

    // Unit tests that run on the Mac (no watch): ./gradlew testDebugUnitTest
    testImplementation(libs.junit)
}
