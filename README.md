# saswatch

Make a **Samsung Galaxy Watch8 Classic** (Wear OS 7 / One UI Watch 9, API 37) work with an **iPhone 18 Pro** (iOS 27): notifications, calls, media control, and later health data into Apple Health. No paid third‑party app, no App Store, sideload only.

Personal project, built for fun and learning. Claude writes most of the code and explains it. Adi reviews, runs and tests on real hardware.

> **Want to use it yourself?** Follow [SETUP.md](SETUP.md). Screen designs and screenshots are in [design/](design).

> **Status (2 Dec 2026):** Phase 0 done. Phases 1a–3 code written and compiling, **not yet tested with the iPhone**: follow [docs/phase1-3-test.md](docs/phase1-3-test.md). Phase 4 is a plan: [docs/phase4-plan.md](docs/phase4-plan.md). New Mac? Start with [docs/phase0-setup.md](docs/phase0-setup.md).

---

## How it works (the key idea)

iOS has three Bluetooth Low Energy (BLE) services **built in**, offered to any accessory that has **bonded** (paired with encryption) with the iPhone:

| iOS service | What it gives us | Networking analogy |
|---|---|---|
| **ANCS** (Apple Notification Center Service) | Every notification, plus "positive/negative action" (answer/decline a call, dismiss) | A pub/sub topic you subscribe to, with a small RPC endpoint for details and actions |
| **AMS** (Apple Media Service) | Now playing info, play/pause/skip/volume | Same pattern, for media |
| **CTS** (Current Time Service) | The phone's clock | NTP, basically. Optional, the watch keeps its own time |

So for Phases 1–3 the **iPhone needs no app**. Our Wear OS app on the watch is the BLE client. This is the same mechanism Garmin, Pebble and Fitbit use.

```
 iPhone 18 Pro (ANCS / AMS / CTS, built into iOS)
        ▲
        │ BLE, bonded + encrypted
        │
 Galaxy Watch8 Classic: our Wear OS app (Kotlin)
   - foreground BLE service       - ANCS client -> native notifications
   - reconnect / bonding manager  - AMS client  -> media controls

 Phase 4 only:
 Watch ──BT (at home)──► Galaxy F41 hub (Samsung Health + our small app)
                              └─HTTPS─► Cloudflare Worker relay ◄─HTTPS─ iOS app (HealthKit)
```

---

## Phases

| Phase | Deliverable | Done when… | Status |
|---|---|---|---|
| **0. Setup** | Dev environment + hello world sideloaded to the watch | `adb devices` lists the watch and the app launches | ✅ 1 Dec 2026 |
| **1a. Spike** | Decide how the connection starts (Plan A vs B), bond with the iPhone, read ANCS | One iPhone notification is logged on the watch | 🧪 coded, untested |
| **1b. Notifications + calls** | Native Wear OS notifications from ANCS, dismiss, answer/decline calls | A WhatsApp message and a call are handled from the watch | 🧪 coded, untested |
| **2. Media** | AMS now‑playing screen + controls | Spotify on the iPhone is controllable from the watch | 🧪 coded, untested |
| **3. Reliability** | Foreground service, auto‑reconnect, battery tuning, start on boot | Survives a day of normal use | 🧪 coded, untested |
| **4a. Health → Apple Health** | HR, steps, calories, workouts | Data appears in Apple Health | 📝 [plan](docs/phase4-plan.md) |
| **4b. HRV + stress score** | HRV to Apple Health + our stress score | Score shows on the iPhone | ⏳ |
| **4c. Sleep** | Sleep sessions/stages → Apple Health | Last night appears in Apple Health | ⏳ |
| **4d. Readiness score** | Energy Score‑like widget | Daily score widget on the iPhone | ⏳ |

### Must have
1. iPhone notifications on the watch, with dismiss.
2. Incoming calls ring on the watch; answer or decline from the watch. Call audio stays on the iPhone or earbuds.
3. Spotify control: now playing, play/pause, skip, volume.
4. Reliable background connection: auto‑reconnect and acceptable battery drain.

### Out of scope
- ECG and blood pressure.
- Call audio through the watch speaker (Wear OS doesn't let third‑party apps act as a Bluetooth hands‑free device).
- Play Store / App Store publishing.

---

## Decisions log

| Date | Decision |
|---|---|
| 1 Dec 2026 | Repo: `saswatch`, private, personal GitHub. |
| 1 Dec 2026 | **Plan A first:** the watch advertises as a BLE peripheral with an ANCS service solicitation, and Adi pairs it from iPhone Settings → Bluetooth. **Plan B** (a tiny iOS companion app) only if Plan A fails. **[UNVERIFIED]** that iOS 27 shows and bonds the watch this way. Phase 1a tests it. |
| 1 Dec 2026 | **No paid Apple developer account.** If an iOS app is ever needed, use a free Apple ID (apps must be re‑signed every 7 days). |
| 1 Dec 2026 | **Notification allowlist must be configurable** (editable on the watch / via config), not hard‑coded. Starting set: **phone calls, WhatsApp, Slack, Gmail** (Gmail tentative). Built in Phase 1b. |
| 1 Dec 2026 | **Battery drain must be measured**, not guessed. Phase 0 records a baseline day ([setup guide, Part E](docs/phase0-setup.md#part-e-record-a-battery-baseline)); Phases 1–3 compare against it. No fixed budget yet. |
| 1 Dec 2026 | Watch factory reset is acceptable. Note: after a reset the watch needs an **Android phone (the F41)** to finish setup, so the guide recommends **not** resetting if the watch still works. |
| 1 Dec 2026 | Galaxy F41 is only needed for Phase 4 (unless the watch is reset). |
| 1 Dec 2026 | Build stays on compile/target SDK 35 (runs on the API 37 watch); minSdk raised to 33 in Phase 1a. Toolchain needs **Java 21** on the Mac. |
| 1 Dec 2026 | Adi asked for Phases 1a–3 to be built overnight. Defaults used: Start button asks for permissions; calls get Answer/Decline; messages get "Clear on iPhone"; swiping on the watch only clears the watch; allowlist defaults Phone/WhatsApp/Slack/Gmail, new apps off. |

---

## Repo layout

```
saswatch/
├── README.md                     ← you are here
├── Makefile                      ← make build | install | run | logs | battery
├── docs/
│   ├── phase0-setup.md           ← Mac + watch setup, factory reset, adb over Wi-Fi
│   ├── hello-world-explained.md  ← the build files explained
│   ├── phase1-3-test.md          ← how to test pairing, notifications, media, reconnect
│   ├── how-the-bridge-works.md   ← the Kotlin files for Phases 1–3 explained
│   └── phase4-plan.md            ← health data plan + open questions
├── settings.gradle.kts           ← which modules exist, where libraries come from
├── build.gradle.kts              ← plugin versions for all modules
├── gradle/libs.versions.toml     ← pinned dependency versions
├── gradlew, gradle/wrapper/      ← pinned Gradle (8.11.1), auto-downloaded
└── app/                          ← the Wear OS app
    ├── build.gradle.kts
    └── src/main/
        ├── AndroidManifest.xml
        ├── java/dev/saswatch/
        │   ├── MainActivity.kt        ← the screen: Start/Stop, media, allowlist, log
        │   ├── BleBridgeService.kt    ← the Bluetooth daemon (advertise, pair, connect, reconnect)
        │   ├── NotificationPoster.kt  ← iPhone notification → watch notification
        │   ├── Allowlist.kt           ← which iPhone apps may notify
        │   ├── BootReceiver.kt        ← start on boot
        │   ├── BridgeLog.kt           ← logging to logcat + on-screen
        │   └── ble/                   ← ANCS, AMS, GATT queue (the protocol code)
        └── res/
```

## Quick start

First time on a new Mac: follow [docs/phase0-setup.md](docs/phase0-setup.md) Part B (install Android Studio, clone, first sync). Short version:

```bash
brew install --cask android-studio      # then open it once: Standard setup, accept licences
brew install --cask temurin@21          # the build needs Java 21; Studio bundles 25, which Gradle 8.11.1 can't run on
git clone https://github.com/ar-0911/saswatch.git ~/code/saswatch
# Android Studio → File → Open → ~/code/saswatch → wait for "Gradle sync" to finish
```

Every time after that:

```bash
cd ~/code/saswatch
adb connect 192.168.29.195:<port>   # port from the watch's Wireless debugging screen; it changes every reconnect
./gradlew installDebug               # build + install on the watch (same as: make install)
make run                             # build, install, and launch
make logs                            # stream the app's logs
```

### Build targets (why API 35 on an API 37 watch)

The watch runs **API 37** (Wear OS 7). The app compiles and targets **API 35** on purpose: Android runs apps built for older API levels on newer devices, and the pinned toolchain (AGP 8.7.3, Gradle 8.11.1, Kotlin 2.0.21) is a known-good set for 35. **Verified 1 Dec 2026:** built on the Mac with Java 21 and installed on the watch (reported as `SM-L500 - 17`, i.e. Android 17 / API 37). Moving to 37 means upgrading that whole set together, as its own change. That upgrade would also let the build run on Java 25.

## Hardware

| Device | Role |
|---|---|
| Galaxy Watch8 Classic 46mm, Bluetooth, Wear OS 7 / One UI Watch 9 (API 37) | Runs our app |
| iPhone 18 Pro, iOS 27 | Notification/media source (built‑in ANCS/AMS); Phase 4 iOS app |
| Mac | Development machine (Android Studio; Xcode from Phase 4) |
| Galaxy F41, Android 12 | Phase 4 at‑home health hub; watch setup if reset |

## References

- Apple **ANCS Specification** and **AMS Specification** (Apple developer site, PDFs).
- **Gadgetbridge** (Android): ANCS/AMS handling patterns.
- **InfiniTime** (PineTime firmware): ANCS and AMS client implementations.
- Merge (paid app) is the off‑the‑shelf fallback and a useful benchmark.
