// Root build file. It only *declares* plugin versions (apply false) so that
// every module uses the same versions. The real config lives in app/build.gradle.kts.
plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.kotlin.android) apply false
    alias(libs.plugins.kotlin.compose) apply false
}
