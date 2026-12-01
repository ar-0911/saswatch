// app/build.gradle.kts — how to build the watch app itself.
// Analogy: this is the Dockerfile + build args for one service.

plugins {
    alias(libs.plugins.android.application)   // "this module produces an installable APK"
    alias(libs.plugins.kotlin.android)         // compile Kotlin for Android
    alias(libs.plugins.kotlin.compose)         // enable Jetpack Compose (declarative UI)
}

android {
    // The Kotlin package for generated code (e.g. the R class for resources).
    namespace = "dev.saswatch"

    // Which Android API level we compile against (35 = Android 15).
    // Wear OS 6 is based on Android 16 (API 36). Compiling against 35 still runs fine on it.
    compileSdk = 35

    defaultConfig {
        // The app's unique ID on the device, like a DNS name. Must never change once
        // installed, or Android treats it as a different app.
        applicationId = "dev.saswatch"

        // Oldest Wear OS we support. 30 = Wear OS 3, plenty for the Watch8 (Wear OS 6).
        minSdk = 30
        // The API level whose behaviour rules we opt into (background limits, permissions).
        targetSdk = 35

        versionCode = 1          // integer, bump on every build you want to "upgrade" over
        versionName = "0.0.1-phase0"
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
}
