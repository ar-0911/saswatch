# Set up saswatch yourself

saswatch connects a **Samsung Galaxy Watch (Wear OS)** to an **iPhone**. You get iPhone notifications and calls on the
watch, music control, Spotify playlists, and your watch's health data (heart rate, HRV, stress, skin temperature,
steps, SpO2, body composition, workouts) in an iPhone app and in Apple Health.

There's no store listing. You build both apps from this repo and sideload them. You need about an hour the first time.

> Built and tested on a Galaxy Watch8 Classic (SM-L500, Wear OS 7 / API 37) with an iPhone 18 Pro on iOS 27 and a Mac
> running macOS 26. Other Galaxy Watches with Wear OS 4+ should work. The health sensors (SpO2, body composition, EDA)
> need a Samsung watch that supports the Samsung Health Sensor SDK.

## What you need

| | |
|---|---|
| A Mac | Apple Silicon or Intel, about 40 GB free (Xcode is big) |
| Galaxy Watch | On the same Wi-Fi as the Mac while you install |
| iPhone | iOS 18 or later, and a USB cable to the Mac |
| Apple ID | A free one is fine. With a free account the iPhone app has to be re-installed every 7 days |
| Samsung developer account | Free, to download the Samsung Health Sensor SDK |
| Spotify developer app | Free, only for the playlist feature. Spotify Premium is needed to start playback |
| Cloudflare account | Optional, free. Only for syncing health data when the phone is out of range (see Part 4) |

---

## Part 1: Mac tools (once)

```bash
brew install --cask android-studio
```

```bash
brew install --cask temurin@21
```

```bash
brew install xcodegen
```

```bash
git clone https://github.com/ar-0911/saswatch.git ~/code/saswatch
```

1. Open **Android Studio** once, pick **Standard** setup and accept the licences. That installs the Android SDK and `adb`.
2. Install **Xcode** from the App Store. Open it once, accept the licence, and when it asks which platforms to install,
   tick **iOS**.
3. Point the command line at Xcode (asks for your Mac password):

   ```bash
   sudo xcode-select -s /Applications/Xcode.app
   ```

4. The watch build needs Java 21. Put this in your shell profile (`~/.zshrc`):

   ```bash
   export JAVA_HOME="$(/usr/libexec/java_home -v 21)"
   ```

---

## Part 2: The watch app

### 2.1 Turn on debugging on the watch

1. Watch: **Settings → About watch → Software → Software version**. Tap it 5 times until "Developer mode turned on".
2. **Settings → Developer options**: turn on **ADB debugging** and **Wireless debugging**.
3. Open **Wireless debugging**. Note the IP address and port. The port changes every time Wi-Fi reconnects.
4. Pair the Mac once: tap **Pair new device** on the watch, then on the Mac:

   ```bash
   adb pair <ip>:<pairing-port>
   ```

   Type the 6-digit code from the watch. Then connect (use the port shown on the main Wireless debugging screen):

   ```bash
   adb connect <ip>:<port>
   ```

   `adb mdns services` lists the watch's current address if you lose it.

### 2.2 Add the Samsung Health Sensor SDK

Samsung doesn't allow redistributing the SDK, so it isn't in this repo.

1. Download **Samsung Health Sensor SDK** (v1.4.1 or later) from
   [developer.samsung.com/health/sensor](https://developer.samsung.com/health/sensor/overview.html). You need to sign in.
2. Unzip it and copy the `.aar` into `app/libs/`:

   ```bash
   cp ~/Downloads/samsung-health-sensor-sdk-v1.4.1/1.4.1/libs/samsung-health-sensor-api-1.4.1.aar ~/code/saswatch/app/libs/
   ```

   `app/libs/*.aar` is git-ignored. Never commit it.
3. Turn on the SDK's developer mode on the watch. Third-party apps can't read the raw sensors without it.
   Watch: **Settings → Apps → Health Platform**. Tap the **Health Platform** title about 10 times until
   **[Dev mode]** appears.

### 2.3 Build and install

```bash
cd ~/code/saswatch
```

```bash
./gradlew testDebugUnitTest installDebug
```

Then grant the health permissions. Every reinstall resets them, so run this after each install:

```bash
for p in BODY_SENSORS BODY_SENSORS_BACKGROUND health.READ_HEART_RATE health.READ_HEALTH_DATA_IN_BACKGROUND ACTIVITY_RECOGNITION; do adb shell pm grant dev.saswatch android.permission.$p; done
```

`make run` builds, installs and opens the app. `make logs` streams its log.

### 2.4 Pair the watch with the iPhone

1. On the watch, open **saswatch**. Swipe to **Settings** (the last page) and turn **Bridge** on. Allow the
   Nearby devices and Notifications prompts.
2. If the watch is still paired to an Android phone, unpair it there first.
3. iPhone: **Settings → Bluetooth**. The watch appears under **Other Devices** within about 30 seconds. Tap it and
   accept the pairing on both devices.
4. When the iPhone asks to **allow the watch to receive your notifications**, tap **Allow**.
5. The watch's Settings page shows **IPHONE · LINKED**. Send yourself a message to test.

Choose which iPhone apps may notify the watch under **Settings → Apps** on the watch. An app shows up there after it first sends a notification.

---

## Part 3: The iPhone app

### 3.1 Create a Spotify developer app (for playlists)

Skip this if you don't want playlists on the watch.

1. Go to [developer.spotify.com/dashboard](https://developer.spotify.com/dashboard) and log in.
2. **Create app**:
   - Redirect URI: `saswatch://spotify-callback` (exactly this)
   - APIs: tick **Web API** and **iOS**
3. Open the app's **Settings** and copy the **Client ID**. You don't need the Client Secret.
4. In development mode only listed users can sign in. Add your own Spotify account under **User Management** if it
   isn't the owner.

### 3.2 Configure and build

1. In Xcode: **Settings → Accounts → +** and sign in with your Apple ID. Select it, click **Manage Certificates… →
   + → Apple Development**.
2. Find your Team ID. It's the 10-character code next to "(Personal Team)" in Xcode's Accounts pane, or run:

   ```bash
   security find-certificate -c "Apple Development" -p | openssl x509 -noout -subject
   ```

   and use the `OU=` value.
3. Create your local config. It's git-ignored:

   ```bash
   cp ios/Config/Local.xcconfig.example ios/Config/Local.xcconfig
   ```

   Edit `ios/Config/Local.xcconfig`:

   | Key | Value |
   |---|---|
   | `DEVELOPMENT_TEAM` | Your Team ID |
   | `SASWATCH_BUNDLE_ID` | Something unique to you, e.g. `dev.saswatch.phone.yourname` |
   | `SPOTIFY_CLIENT_ID` | From 3.1, or leave it empty |
   | `RELAY_HOST`, `PHONE_TOKEN` | Only if you set up Part 4. Delete these lines otherwise |

4. Plug the iPhone into the Mac, unlock it, and tap **Trust This Computer**. Then on the iPhone turn on
   **Settings → Privacy & Security → Developer Mode**. The phone restarts; confirm **Turn On** after unlocking.
5. Generate the Xcode project and build:

   ```bash
   cd ~/code/saswatch/ios && xcodegen
   ```

   ```bash
   open Saswatch.xcodeproj
   ```

   In Xcode pick your iPhone as the run destination and press **Run** (⌘R). From the command line instead:

   ```bash
   xcrun devicectl list devices
   ```

   ```bash
   xcodebuild -project Saswatch.xcodeproj -scheme Saswatch -destination 'id=<your iPhone UDID>' -allowProvisioningUpdates build
   ```

   ```bash
   xcrun devicectl device install app --device <UDID> ~/Library/Developer/Xcode/DerivedData/Saswatch-*/Build/Products/Debug-iphoneos/Saswatch.app
   ```

6. The first launch fails until you trust yourself as a developer. iPhone: **Settings → General → VPN & Device
   Management → Apple Development: you → Trust**.

### 3.3 First run

1. Open **Saswatch** on the iPhone and allow **Bluetooth** and **Health** access.
2. The app finds the watch on its own (the watch's Bridge must be on). The status pill goes **Linked**, then
   **Syncing** while it copies the health readings the watch has saved, then back to **Linked**. The first sync can
   take a few minutes.
3. **Setup** tab: enter your height, weight, age and sex. The watch needs them for body composition.
4. **Setup** tab: sign in to Spotify to send your playlists to the watch.

With a free Apple ID, re-run step 3.2.5 at least every 7 days or the app stops opening.

---

## Part 4 (optional): Sync when the phone is away

The watch syncs straight to the iPhone over Bluetooth when they're close. If you want it to also upload when the
iPhone is out of range (for example, the watch is on home Wi-Fi while you're out), deploy the small Cloudflare
Worker in [`relay/`](relay). Data is encrypted on the watch before upload; Cloudflare can't read it. Follow
[`relay/README.md`](relay/README.md), then put `RELAY_HOST` and `PHONE_TOKEN` in `Local.xcconfig` and rebuild both
apps.

---

## Using it

| Watch page | What it does |
|---|---|
| 1 · Now playing | Play/pause/skip on the iPhone. Turn the bezel for volume. **Playlists** starts a Spotify playlist |
| 2 · Inbox | Recent iPhone notifications. Tap one to read all of it |
| 3 · Health | Live heart rate, HRV, steps, skin temperature |
| 4 · Workout | Run, walk, ride, hike with GPS, pace and heart rate |
| 5 · Measure | **SpO2** (30 s): watch snug and a little higher on the wrist, elbow on a table, keep still. **Body** (15 s): off the charger, middle finger on the top key and ring finger on the bottom key, hands apart, arms slightly away from your body |
| 6 · Settings | Bridge on/off, health sync, which apps may notify |

---

## Troubleshooting

| Problem | Fix |
|---|---|
| Notifications don't pop up over the watch face | The watch's sound mode must not be **Mute**: use Sound or Vibrate. Pop-ups are also hidden while the watch is off your wrist or charging |
| Status says "iPhone not responding. Turn watch Bluetooth off and on" | Do exactly that. The iPhone sometimes caches an old connection; a Bluetooth toggle on the watch clears it |
| Health page shows `--` after an update | Reinstalling resets permissions. Run the `pm grant` loop from 2.3 |
| "Samsung sensors: PERMISSION_ERROR" in the log | Health Platform dev mode (2.2 step 3) is off, or the `pm grant` loop wasn't run |
| `adb` can't find the watch | The port changed. Run `adb mdns services`, then `adb connect` with the new port |
| iPhone app says "Unable to launch … not trusted" | Settings → General → VPN & Device Management → Trust (3.2.6) |
| iPhone app won't open after a week | The free signing expired. Rebuild and reinstall (3.2.5) |
| Spotify's own watch app can't connect | It needs internet on the watch. Use Wi-Fi or turn on the iPhone's Personal Hotspot. saswatch's own Now playing page works over Bluetooth with no internet |
| Body composition fails | Make sure the watch is tight and dry, fingers stay on both keys, and your profile on the iPhone is filled in |

More detail: [docs/how-the-bridge-works.md](docs/how-the-bridge-works.md) explains the Bluetooth side, and
[design/](design) has the screen designs.
