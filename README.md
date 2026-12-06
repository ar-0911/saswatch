# saswatch

<img src="ios/Saswatch/Assets.xcassets/AppIcon.appiconset/icon-1024.png" width="96" align="right" alt="saswatch icon">

Use a **Samsung Galaxy Watch** with an **iPhone**: notifications, calls, music control, health tracking and your own health scores. Samsung doesn't support this pairing. saswatch makes it work with two sideloaded apps and no paid services.

Built and tested on a Galaxy Watch8 Classic (Wear OS 7 / One UI Watch 9) with an iPhone 18 Pro (iOS 27). It's a personal project, shared as-is.

**→ Want to run it yourself? Start with the [setup guide](docs/SETUP.md).**

<p>
<img src="docs/design/watch/01-now-playing.png" width="200" alt="Watch: now playing">
<img src="docs/design/watch/04-health.png" width="200" alt="Watch: health">
<img src="docs/design/iphone/01-today-dark.png" width="185" alt="iPhone: today">
<img src="docs/design/iphone/07-body.png" width="185" alt="iPhone: body">
</p>

More screens: [docs/design](docs/design/README.md).

---

## What it does

**On the watch** (Wear OS app, Kotlin + Compose)
- iPhone notifications as native watch notifications, with pop-ups, per-app badges, and an allowlist of which apps may notify.
- Incoming calls ring on the watch. Answer or decline from your wrist; audio stays on the phone or earbuds.
- Music control for whatever plays on the iPhone: play/pause, skip, like, and volume on the bezel. Spotify playlists can be browsed and started from the watch.
- Health data straight from the sensors: heart rate, beat-to-beat HRV, skin conductance (EDA, a stress signal), skin temperature, steps and calories.
- Workouts (run, walk, ride, hike) with GPS route, pace and heart rate.
- Spot checks: blood oxygen (SpO2) and body composition (fat, muscle, water, BMR). SpO2 is also attempted hourly while you sleep.

**On the iPhone** (SwiftUI app)
- Pulls the watch's data over Bluetooth, end-to-end encrypted, and keeps it on the phone.
- Its own scores: recovery, sleep stages and score, stress through the day, HR zones, training load, VO2 max estimate, trends and weekly report.
- Writes to Apple Health: heart rate, steps, SpO2, body fat, lean mass, and workouts with routes.
- Serves your Spotify playlists to the watch.

**Optional:** a Cloudflare Worker relay, so the watch can sync over Wi‑Fi when the iPhone isn't nearby. It only ever holds encrypted batches, for 30 days at most.

## How it works

iOS shares notifications (**ANCS**) and media controls (**AMS**) over Bluetooth Low Energy with any accessory that pairs with it. That's how fitness bands do it. The watch app pretends to be such an accessory, so the iPhone needs no app for notifications, calls and music.

Health data goes the other way. The watch app also runs its own Bluetooth service, which the iPhone app connects to and pulls encrypted batches from.

```
                 ┌────────────── iPhone ──────────────┐
                 │  iOS (built in)    saswatch app    │
                 │  ANCS · AMS        scores, charts, │
                 │                    Apple Health,   │
                 │                    Spotify API     │
                 └────▲─────────────────▲─────────────┘
       notifications, │                 │ health batches (AES-GCM),
       calls, media   │ BLE             │ playlists, body profile
                 ┌────┴─────────────────┴─────────────┐
                 │        Galaxy Watch: saswatch      │
                 │ ANCS/AMS client · health GATT svc  │
                 │ Health Services · Samsung sensors  │
                 └───────────────┬────────────────────┘
                                 │ Wi‑Fi (optional)
                         Cloudflare Worker relay ──► iPhone app
```

More detail: [docs/how-the-bridge-works.md](docs/how-the-bridge-works.md).

## Repo layout

```
saswatch/
├── README.md
├── Makefile                 make build | install | run | logs | connect | battery
├── docs/
│   ├── SETUP.md             ← start here: full setup from scratch
│   ├── design/              iPhone + watch designs (PNG + HTML) and design tokens
│   ├── how-the-bridge-works.md
│   ├── phase0-setup.md      detailed Mac + watch setup notes (first build)
│   ├── phase1-3-test.md     test plan for pairing, notifications, media, reconnect
│   ├── phase4-plan.md       health data plan (historical)
│   └── hello-world-explained.md
├── app/                     Wear OS app (Kotlin, Jetpack Compose for Wear)
│   ├── libs/                put Samsung's Health Sensor SDK .aar here (not in git)
│   └── src/main/java/dev/saswatch/
│       ├── BleBridgeService.kt    the Bluetooth daemon: advertise, pair, reconnect
│       ├── ble/                   ANCS, AMS, GATT op queue
│       ├── health/                Health Services, Samsung sensors, workouts,
│       │                          SpO2/body measure, encrypted buffer, BLE health service
│       ├── ui/                    watch screens (HUD theme)
│       └── …                      notifications, calls, inbox, playlists
├── ios/                     iPhone app (SwiftUI, SwiftData, Swift Charts, HealthKit)
│   ├── project.yml          XcodeGen spec (run `xcodegen`)
│   ├── Config/              Base.xcconfig + your Local.xcconfig (not in git)
│   └── Saswatch/            App, Sync, Data, Analytics, Health, Spotify, UI
└── relay/                   optional Cloudflare Worker + D1 mailbox
```

## Build quick reference

```bash
# Watch (Java 21, Samsung SDK .aar in app/libs/)
adb connect <watch-ip>:<port>
./gradlew testDebugUnitTest
make run

# iPhone (Xcode, xcodegen, ios/Config/Local.xcconfig filled in)
cd ios && xcodegen && open Saswatch.xcodeproj
```

The watch app compiles against API 35 and runs on the API 37 watch. Moving to API 37 means upgrading AGP, Gradle and Kotlin together, as a separate change.

## Limits

- No call audio on the watch: Wear OS doesn't let third-party apps act as a Bluetooth headset.
- No replies to messages: iOS doesn't share reply actions over ANCS. Email shows only the preview.
- Free iPhone signing expires every 7 days, so you rebuild and reinstall weekly.
- No ECG or blood pressure. Samsung Health's own scores aren't readable, so saswatch computes its own.
- Samsung's sensor kit needs its developer mode on, and its licence doesn't allow redistributing the SDK.

## Key decisions

| Decision | Why |
|---|---|
| Watch pairs with iOS as a BLE accessory (ANCS/AMS) | No iPhone app needed for the core features, and it survives the iPhone app being closed. |
| No paid Apple developer account | Free Apple ID signing is enough for personal use. |
| Health data via the iPhone app over BLE, plus an optional encrypted relay | Data stays on your devices. The relay is a dumb, temporary mailbox. |
| HRV stays in saswatch, not Apple Health | The watch measures RMSSD; Apple Health only stores SDNN. |
| Own scores instead of Samsung's | Samsung Health's computed scores aren't available to third-party apps. |
| Compile/target API 35 on an API 37 watch | Known-good toolchain; upgrade separately. |

## References

- Apple **ANCS** and **AMS** specifications (Apple developer site).
- **Gadgetbridge** and **InfiniTime**: open-source ANCS/AMS clients.
- Samsung **Health Sensor SDK** and Android **Health Services** documentation.
