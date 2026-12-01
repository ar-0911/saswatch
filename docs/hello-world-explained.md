# The hello world app, file by file

This walks through every file in the repo and what it does, with infra analogies. You don't need to memorise any of it. Come back here when a later phase changes one of these files.

## The big picture

An Android (and Wear OS) app is built like this:

```
Kotlin source + resources + manifest
        │   ./gradlew assembleDebug   (Gradle + Android Gradle Plugin)
        ▼
   app-debug.apk   ← a signed zip file, like a container image
        │   adb install
        ▼
   installed on the watch, started by the OS when you tap the icon
```

- **APK** = the deployable artifact. Debug builds are signed automatically with a throwaway "debug key" that Android Studio creates on your Mac. That's enough for sideloading.
- **Gradle** = the build system. **AGP** (Android Gradle Plugin) teaches it how to build Android apps.
- **Kotlin** = the language. Think "modern Java with less boilerplate".
- **Jetpack Compose** = the UI framework. You write functions that describe the screen, and it redraws when data changes. Conceptually like Terraform: declare the desired state, and the engine reconciles.

## Build files

| File | What it is | Analogy |
|---|---|---|
| `settings.gradle.kts` | Where to download plugins and libraries from, and which modules exist (`:app`). | Terraform root: provider registry + list of modules. |
| `build.gradle.kts` (root) | Declares plugin versions once for all modules, without applying them. | `required_providers` block. |
| `gradle/libs.versions.toml` | The **version catalog**: every dependency and its pinned version. | A pinned versions file / lockfile-lite. |
| `gradle.properties` | Build-wide flags (memory for the build daemon, use AndroidX). | Environment variables for the build. |
| `gradle/wrapper/*`, `gradlew` | Downloads and runs the exact Gradle version we pinned (8.11.1). | `tfenv` + `.terraform-version`. |
| `app/build.gradle.kts` | How to build the watch app: app ID, SDK levels, Compose on, dependencies. | A Dockerfile + build args for one service. |
| `Makefile` | Shortcuts: `make run`, `make logs`, `make battery`. | Exactly what you'd expect. |
| `.gitignore` | Keeps build output, IDE files and `local.properties` out of git. | Same as anywhere. |

### Key settings in `app/build.gradle.kts`

- `applicationId = "dev.saswatch"`: the app's unique identity on the device, like a DNS name. If it changes, Android sees a brand-new app.
- `minSdk = 30`: oldest Android version allowed (30 = Wear OS 3). The Watch8 Classic runs Wear OS 7 (API 37).
- `compileSdk` / `targetSdk = 35`: the API we compile against, and whose behaviour rules we opt into. The watch is API 37 (confirmed with `adb shell getprop ro.build.version.sdk`, 1 Dec 2026). Apps targeting 35 install and run on 37; Android keeps older apps working on newer versions. [UNVERIFIED: no API 37 behaviour change affects this hello world app; the first install on the watch will confirm it.]
- `versionCode`: an integer the OS uses to decide "is this an upgrade?". We'll bump it when it matters.

## App files

### `app/src/main/AndroidManifest.xml`

The app's declaration to the OS, read at install time. Like a Kubernetes manifest:

- `<uses-feature android.hardware.type.watch>`: this is a watch app.
- `com.google.android.wearable.standalone = true`: the app does not need a companion app on a phone. True for us: on the iPhone side we use iOS's **built‑in** Bluetooth services (ANCS/AMS), so there's no iOS app until Phase 4.
- `<activity .MainActivity>` with the `MAIN`/`LAUNCHER` intent filter: "list me in the app launcher and start this screen when tapped". An **intent filter** is like a routing rule: which messages (intents) this component accepts.
- **No permissions** yet. Phase 1 adds Bluetooth permissions (`BLUETOOTH_SCAN`, `BLUETOOTH_CONNECT`, `BLUETOOTH_ADVERTISE`) and a foreground service, and you'll see them appear here first.

### `app/src/main/java/dev/saswatch/MainActivity.kt`

The only code file. Two parts:

1. **`MainActivity`**: an **Activity** is one screen plus its lifecycle. The OS calls `onCreate()` when the app opens (like a handler for a new connection). We:
   - write one log line with `Log.i("saswatch", …)`. You read it on the Mac with `adb logcat -s saswatch`. Every later phase logs under the same tag, so this is our observability pipeline.
   - call `setContent { HelloScreen(...) }` to hand the screen to Compose.
2. **`HelloScreen(...)`**: a `@Composable` function. Same inputs → same UI, like a module with variables. It draws a black background (black pixels are switched off on an AMOLED screen, which saves battery), the clock along the curved top edge (`TimeText`), and three lines of text, including the device's model and API level so you can confirm what you're running on.

`HelloScreenPreview()` exists only so Android Studio can draw the screen in its design pane without a watch.

### `app/src/main/res/…`

`res` = resources: things that aren't code.

- `values/strings.xml`: the app name shown under the icon. Strings live here instead of in code so they can be translated later.
- `drawable/ic_launcher.xml`: the app icon, as a vector drawing (a teal circle with an "S"), so there are no image files to manage.

## What's deliberately NOT here yet

- No Bluetooth, no background service, no permissions (Phase 1a).
- No notification allowlist (Phase 1b; see the README for the agreed starting list).
- No tests. Phase 1 adds unit tests for the ANCS packet parser, which is pure logic and easy to test on the Mac without a watch.
