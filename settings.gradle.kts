// settings.gradle.kts — the "inventory" file.
// Think of it like a Terraform root module's list of child modules plus the
// provider registry config: it says WHERE to download plugins/libraries from
// and WHICH sub-projects ("modules") make up this build.

pluginManagement {
    repositories {
        google()            // Google's Maven repo: Android Gradle Plugin, AndroidX, Wear libs
        mavenCentral()      // Kotlin and most other open-source libraries
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    // Fail if a module tries to declare its own repositories: one source of truth.
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "saswatch"

// Phase 0 has one module: the Wear OS app. Later phases may add more
// (e.g. ":f41-hub" for the Phase 4 Android app on the Galaxy F41).
include(":app")
