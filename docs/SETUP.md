# Setup guide: from zero to a working saswatch

This guide takes you from a fresh Mac to a Galaxy Watch that shows your iPhone's notifications, controls its music, and sends health data to an iPhone app. Plan on an afternoon. Most of that time is downloads.

Nothing here is on the Play Store or the App Store. You build both apps yourself and sideload them, using free tools and a free Apple ID.

> Tested with: Galaxy Watch8 Classic (SM-L500, Wear OS 7 / One UI Watch 9, API 37), iPhone 18 Pro on iOS 27, and a Mac on macOS 26 (Apple Silicon). Other Galaxy Watches on Wear OS 5+ should work, but haven't been tried. Samsung's sensor kit (HRV, EDA, skin temp, SpO2, body composition) only works on Galaxy Watches.

---

## What you need

| Item | Notes |
|---|---|
| Samsung Galaxy Watch (Wear OS 5 or newer) | Must already be set up and working. Don't factory-reset it: setting it up again needs an Android phone. |
| iPhone on iOS 18 or newer | The phone you want notifications from. |
| A Mac | Xcode only runs on macOS. About 40 GB free for Android Studio and Xcode. |
| Wi‑Fi that both the Mac and the watch can join | Used for installing to the watch (wireless debugging). |
| A free Apple ID | Used to sign the iPhone app. Free signing expires after 7 days, so you reinstall weekly. |
| Optional: Spotify Premium | Only for browsing playlists on the watch. Plain play/pause/skip works with any music app. |
| Optional: a Cloudflare account (free tier) | Only for syncing health data when the phone is away from the watch. |

---

## 1. Mac tools

```bash
# Homebrew first if you don't have it: https://brew.sh
brew install --cask android-studio     # open it once: "Standard" setup, accept the licences
brew install --cask temurin@21         # the Android build needs Java 21
brew install xcodegen                  # generates the Xcode project from ios/project.yml
```

Install **Xcode** from the App Store. Open it once, accept the licence, and when it asks for platforms, tick **iOS**. You don't need the simulator. Then:

```bash
sudo xcode-select -s /Applications/Xcode.app
```

Add this to `~/.zshrc` so the Android build uses Java 21 and finds `adb`:

```bash
export JAVA_HOME="$(/usr/libexec/java_home -v 21)"
export ANDROID_HOME="$HOME/Library/Android/sdk"
export PATH="$ANDROID_HOME/platform-tools:$PATH"
# If Gradle downloads hang on your network, this helped on one ISP:
# export JAVA_TOOL_OPTIONS="-Djava.net.preferIPv4Stack=true"
```

Get the code:

```bash
git clone https://github.com/<you>/saswatch.git ~/code/saswatch
cd ~/code/saswatch
```

---

## 2. Samsung Health Sensor SDK (one download)

The watch app uses Samsung's sensor kit for HRV, stress (EDA), skin temperature, SpO2 and body composition. Its licence doesn't allow redistribution, so it isn't in this repo.

1. Sign in at **developer.samsung.com**, go to Health › Sensor SDK, and download **Samsung Health Sensor SDK 1.4.1** (or newer).
2. Unzip it and copy `samsung-health-sensor-api-1.4.1.aar` into `app/libs/`. Git ignores that folder.

The build fails without this file.

---

## 3. Watch: developer mode and wireless debugging

On the watch:

1. **Settings › Connections › Wi‑Fi**: join the same network as the Mac.
2. **Settings › About watch › Software information**: tap **Software version** 7 times until it says developer mode is on.
3. **Settings › Developer options**: turn on **ADB debugging** and **Wireless debugging**.
4. **Settings › Apps › Health Sensor Service** (called **Health Platform** on older builds): tap its version number repeatedly until **Developer mode** appears, and turn it on. Samsung's sensor kit refuses to connect without this. [UNVERIFIED] The exact menu path varies by One UI Watch version.

Pair the Mac with the watch (once):

```bash
# Watch: Developer options › Wireless debugging › Pair new device. It shows IP:port and a 6-digit code.
adb pair <ip>:<pair-port>
# Then go back one screen: Wireless debugging shows the IP and a DIFFERENT port.
adb connect <ip>:<port>
adb devices          # should list the watch as "device"
```

The connect port changes whenever the watch sleeps or reconnects. If `adb` loses the watch, run `adb connect` again with the new port. `make connect WATCH=<ip>:<port>` does the same.

---

## 4. Build and install the watch app

```bash
cd ~/code/saswatch
./gradlew testDebugUnitTest   # unit tests, about 20 s
make run                      # build, install, launch on the watch
make logs                     # follow the app's log (Ctrl+C to stop)
```

On the watch, open **saswatch** and swipe to **Settings** (the last page). Tap **Bridge** to start the iPhone link, then **Health sync** to start the sensors. Allow everything they ask for: nearby devices (Bluetooth), notifications, body sensors and physical activity. **Workout** asks for location the first time you use it.

---

## 5. Pair the iPhone with the watch

The watch app advertises itself as a Bluetooth accessory. iOS then shares notifications (ANCS) and media controls (AMS) with it, which is the same mechanism fitness bands use.

1. On the iPhone, open **Settings › Bluetooth**. The watch appears under *Other devices* as **saswatch**. Tap it, then **Pair**.
2. Tap **Allow** when iOS asks to share notifications.
3. Within a few seconds, the watch's Settings page should show **iPhone · linked**.

Then tap **Apps** on the watch's Settings page to choose which iPhone apps can notify you. Calls, WhatsApp, Slack and Gmail are on by default.

Tips:
- Pop-ups only appear while you're **wearing** the watch and the watch's sound mode isn't **Mute**. Vibrate is fine.
- If the watch says "iPhone not responding. Turn watch Bluetooth off and on", do exactly that. It clears a stuck Bluetooth link.

---

## 6. iPhone app

The iPhone app receives health data from the watch over Bluetooth. It works out the scores (recovery, sleep, stress, load, VO2 max), writes to Apple Health, and serves Spotify playlists to the watch.

### 6.1 Your settings file

```bash
cd ~/code/saswatch/ios
cp Config/Local.xcconfig.example Config/Local.xcconfig     # git-ignored
```

Edit `Config/Local.xcconfig`:

| Key | What to put |
|---|---|
| `DEVELOPMENT_TEAM` | Your free "Personal Team" ID, 10 characters. In Xcode: Settings › Accounts › add your Apple ID › Manage Certificates › **+** › Apple Development. The team ID is then shown next to "(Personal Team)". |
| `SASWATCH_BUNDLE_ID` | Something unique, e.g. `dev.saswatch.phone.<random letters>`. Apple rejects IDs that someone else already used. |
| `SPOTIFY_CLIENT_ID` | Optional, see 6.3. Leave the placeholder to skip Spotify. |
| `RELAY_HOST`, `PHONE_TOKEN` | Optional, see section 7. Delete these lines to skip the relay. |

### 6.2 Build and install

1. Plug the iPhone into the Mac and tap **Trust**.
2. On the iPhone, turn on **Settings › Privacy & Security › Developer Mode**. The phone restarts. Unlock it and confirm **Turn On**.
3. Build and install:

```bash
cd ~/code/saswatch/ios
xcodegen                                   # makes Saswatch.xcodeproj
open Saswatch.xcodeproj                    # pick your iPhone as the target, press ▶
```

Or from the terminal:

```bash
xcodebuild -project Saswatch.xcodeproj -scheme Saswatch \
  -destination 'id=<your iPhone UDID>' -allowProvisioningUpdates build
xcrun devicectl device install app --device <UDID> \
  ~/Library/Developer/Xcode/DerivedData/Saswatch-*/Build/Products/Debug-iphoneos/Saswatch.app
```

`xcrun devicectl list devices` shows the UDID.

4. The first launch is blocked until you trust yourself as a developer. Go to **Settings › General › VPN & Device Management**, tap your Apple ID, then tap **Trust**.
5. Open saswatch and allow Bluetooth. The Watch tab shows **Syncing** while it pulls the watch's saved readings, which can take a few minutes the first time, then **Linked**.
6. **Setup tab**: enter your age, sex, height and weight. These feed your heart-rate zones, VO2 max and body composition, and the app sends them to the watch automatically. Tap **Apple Health › Turn on** and allow everything.

Free signing lasts **7 days**. After that the app won't open until you build and install it again. Your data stays.

### 6.3 Spotify playlists on the watch (optional)

1. Go to **developer.spotify.com/dashboard › Create app**.
   - Redirect URI: `saswatch://spotify-callback`, exactly.
   - APIs: Web API.
2. Under **User Management**, add the Spotify account you'll log in with. Apps in development mode allow up to 5 users, and the account needs Premium.
3. Copy the **Client ID** into `SPOTIFY_CLIENT_ID` in `Local.xcconfig`. It isn't a secret, and there's no client secret: the app uses PKCE. Rebuild.
4. In the iPhone app: **Setup › Spotify › Connect**. On the watch: **Now Playing › Playlists**.

---

## 7. Cloudflare relay for syncing away from home (optional)

Without it, health data syncs whenever the watch and iPhone are in Bluetooth range. That's usually enough. With it, the watch also uploads over Wi‑Fi to a tiny Cloudflare Worker, and the iPhone app collects from there.

Everything is end-to-end encrypted, using a key only the watch and iPhone know. The relay deletes each batch once it's collected, or after 30 days.

See [relay/README.md](../relay/README.md). In short:

```bash
cd ~/code/saswatch/relay
npm install
npx wrangler login
npx wrangler d1 create saswatch             # paste the database_id into wrangler.toml
npx wrangler d1 execute saswatch --remote --file=schema.sql
npx wrangler secret put WATCH_TOKEN          # paste a random token: openssl rand -hex 32
npx wrangler secret put PHONE_TOKEN          # and another one
npx wrangler deploy
```

Then:
- **Watch**: in `local.properties` (repo root, git-ignored), add `saswatch.relayUrl=https://<worker>.workers.dev` and `saswatch.watchToken=<WATCH_TOKEN>`, and rebuild.
- **iPhone**: set `RELAY_HOST=<worker>.workers.dev` and `PHONE_TOKEN=<PHONE_TOKEN>` in `Local.xcconfig`, and rebuild.

---

## 8. Using it day to day

| On the watch | |
|---|---|
| **Now Playing** | Controls whatever plays on the iPhone. Turn the bezel for volume. **Playlists** needs Spotify (6.3). |
| **Inbox** | Last 20 notifications. Tap one to read it in full. |
| **Health** | Heart rate, HRV, steps, skin temperature, and when it last synced. |
| **Workout** | Run, Walk, Ride or Hike, with GPS, pace and heart rate. Tap **Stop** twice to save. |
| **Measure** | **SpO2**: rest your arm and keep still for 30 s. **Body**: snug strap, middle finger on the top key and ring finger on the bottom key (don't press), hands apart, 15 s. |
| **Settings** | Bridge on/off, health sync on/off, which apps notify, log. |

The iPhone app has the scores and charts: Today, Heart rate, Sleep & stress, Fitness, Workouts, Body, Trends. Apple Health gets heart rate, steps, SpO2, body fat, lean mass and workouts with routes. HRV stays in saswatch, because the watch measures RMSSD and Apple Health only stores SDNN.

---

## Troubleshooting

| Symptom | Fix |
|---|---|
| `adb: failed to connect` | The watch's wireless-debugging port changed or the watch slept. Wake it, check the port, `adb connect` again. If that fails, pair again. |
| Gradle: "Unsupported class file major version" | You're on Android Studio's bundled Java. `export JAVA_HOME="$(/usr/libexec/java_home -v 21)"`. |
| Build fails on `com.samsung.android.service.health` | The SDK `.aar` isn't in `app/libs/` (section 2). |
| Watch log: "Samsung sensors: connect failed … Is Developer mode on?" | Turn on Health Sensor Service developer mode (section 3, step 4). |
| No pop-ups, notifications only in the list | Wear the watch, and switch the sound mode from Mute to Vibrate or Sound. |
| Watch shows "iPhone not responding" | Turn the watch's Bluetooth off and on. |
| iPhone app "Unable to launch … not explicitly trusted" | Settings › General › VPN & Device Management › Trust. |
| iPhone app stopped opening after a week | Free signing expired. Build and install again (6.2). |
| Xcode: "requires a development team" | `DEVELOPMENT_TEAM` is empty or wrong in `Local.xcconfig`. |
| Body measurement keeps failing | Moisten your fingertips slightly, tighten the strap, rest your fingers on the keys without pressing, keep your hands apart, and check your height and weight in the iPhone app's Setup. |

## What it can't do

- Answer calls with the watch's speaker and mic (Wear OS doesn't let third-party apps be a Bluetooth headset). Answer and decline work, and audio stays on the phone or earbuds.
- Reply to WhatsApp or iMessage. iOS only shares notifications, not reply actions.
- Show full email bodies. iOS only shares the preview.
- ECG or blood pressure.
- Read Samsung Health's own scores. saswatch computes its own from the raw sensors.
