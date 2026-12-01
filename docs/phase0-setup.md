# Phase 0 setup guide: Mac + watch

Goal of Phase 0: the "hello world" app from this repo is **built on your Mac, installed over Wi‑Fi onto the Galaxy Watch8 Classic, and its log line shows up in your terminal.** That proves the whole toolchain (build → deploy → observe) before we touch Bluetooth.

Rough time: 1–2 hours, most of it Android Studio downloading things.

Anything marked **[UNVERIFIED]** is my best understanding but I could not test it from here. Each one says how to check it.

---

## Part A. Decide: keep the watch as it is, or factory reset?

**Charge the watch first**, then press the top (Home) button.

| What you see | What to do |
|---|---|
| Your normal watch face, apps work, "phone disconnected" icon | **Path 1: no reset (recommended).** Skip to Part B. |
| A setup screen ("Install Galaxy Wearable on your phone…" or a language picker) | It is already reset. Go to **A.3** (set it up with the F41). |
| Watch face shows but things are broken, or you just want a clean slate | **Path 2: reset.** Do A.1 → A.2 → A.3. |

### Why Path 1 is recommended

> **Important [UNVERIFIED for the Watch8 specifically, true for every Galaxy Watch since the Watch4]:** after a factory reset, a Galaxy Watch **cannot finish its setup wizard without an Android phone** running the Galaxy Wearable app. There is no "standalone" or "iPhone" setup option. So a reset means the **Galaxy F41 is needed now**, not just in Phase 4.

If the watch still works, everything Phase 0–3 needs (Wi‑Fi, developer options, installing our app, Bluetooth to the iPhone) can be done **without any phone**. The watch will keep looking for the traded-in S25, which is harmless.

The F41 is still a fine fallback: it meets the Watch8's Android 12+ minimum, and it becomes the home hub in Phase 4 anyway.

### A.1 Before you reset (do these on a laptop browser)

These avoid getting locked out. Think of it like revoking a decommissioned server's credentials before re-imaging it.

1. **Know your passwords.** After a reset the watch may ask for the **Samsung account** and/or **Google account** that were on it ("Reactivation Lock" / "Factory Reset Protection"). Make sure you can sign in to both at account.samsung.com and myaccount.google.com.
2. **Remove the old S25 from your accounts** (it's gone, so do this from the web):
   - Samsung: account.samsung.com → Devices → remove the S25 (and the watch if listed).
   - Google: myaccount.google.com → Security → Your devices → sign out of the S25.
3. **Samsung Wallet / Pay:** cards on the watch are erased by a reset. Nothing to do, just know you'll re-add them.
4. **Health data:** the cloud backup failed, so a reset **will lose on‑watch health history** that never synced. Accept that, or skip the reset.

### A.2 Factory reset the watch

**Method 1: from the watch's Settings (use this if the watch boots normally)**

1. Swipe up from the watch face → **Settings** (gear icon).
2. **General** → **Reset**.
3. If it offers a backup, skip it (there's no phone to back up to).
4. Confirm **Reset**. The watch reboots and wipes itself (a few minutes). Keep it on the charger.
5. It ends on a setup screen asking you to use your phone. Go to A.3.

**Method 2: hardware buttons, only if the watch won't boot or Settings won't open [UNVERIFIED steps for the Watch8 Classic]**

1. Hold **both buttons** until "Rebooting…" appears.
2. Immediately press the **top (Home) button** repeatedly until a reboot menu appears.
3. Press Home to move through the options to **Recovery**, then long‑press Home to select it.
4. In Recovery, choose **Wipe data / factory reset** and confirm.
5. Choose **Reboot system now**.

If the button combination doesn't work, Samsung's support page for "reset Galaxy Watch without phone" has the current steps for your model.

### A.3 Set the watch up with the Galaxy F41 (only if you reset)

1. On the F41, join Wi‑Fi and update **Galaxy Wearable** and **Samsung Health** from the Galaxy Store / Play Store.
2. Open **Galaxy Wearable** → Start → pick your watch when it appears → confirm the matching code on both screens.
3. Sign in with your **Samsung account** when asked (this clears the Reactivation Lock), and the Google account if asked.
4. Finish the wizard. Install Spotify and Strava on the watch from the watch's Play Store if they're missing.
5. **Turn off notification forwarding** on the F41 (Galaxy Wearable → Watch settings → Notifications → off) so it won't duplicate the iPhone's notifications later.

---

## Part B. Set up the Mac

You'll install one app (Android Studio). It brings its own Java runtime, the Android SDK and `adb`.

Glossary for the next steps:
- **Android SDK**: the compilers' "standard library" for Android, plus tools. Like having the AWS provider plugins installed.
- **adb (Android Debug Bridge)**: a CLI that talks to a device over USB or TCP. Think `ssh` + `scp` + `kubectl logs` for Android. You'll use it constantly.
- **Gradle**: the build tool (like `make` + a package manager). The repo includes `./gradlew`, a wrapper script that downloads the exact Gradle version we pin, like a `.terraform-version` file plus tfenv.

### B.1 Install Android Studio

If you don't have Homebrew yet, get it from https://brew.sh. Then:

```bash
brew install --cask android-studio
```

```bash
brew install --cask temurin@21
```

Why the second one: the current Android Studio bundles **Java 25**, but the Gradle version we pin (8.11.1) only runs on Java 17–23. Java 21 sits next to it and the build uses that. (Checked on Adi's Mac, 1 Dec 2026.)

Tip: macOS zsh doesn't treat `#` as a comment when you paste commands. Run `echo 'setopt interactivecomments' >> ~/.zshrc` once so the commented commands in this guide paste cleanly.

1. Open **Android Studio**. Choose **Standard** setup and accept the licences. It downloads the SDK (a few GB) into `~/Library/Android/sdk`. If `ls ~/Library/Android/sdk` says "No such file or directory" afterwards, the SDK wasn't downloaded: open **Settings → Languages & Frameworks → Android SDK**, click **Edit** next to the location, keep `~/Library/Android/sdk`, and let it download.
2. When it finishes, on the welcome screen open **More Actions → SDK Manager**:
   - **SDK Platforms** tab: tick **Android 15 (API 35)**. That's what the app compiles against, even though the watch itself runs API 37 (Wear OS 7). You don't need the API 37 platform yet. (If you skip this, Gradle sync will usually offer to download it for you.)
   - **SDK Tools** tab: make sure **Android SDK Platform-Tools** and **Android SDK Build-Tools** are ticked.
   - Click **Apply**.

Xcode is **not** needed for Phase 0. Install it before Phase 4 (iOS app).

### B.2 Put the tools on your PATH

Add these lines to `~/.zshrc`, then run `source ~/.zshrc`:

```bash
export ANDROID_HOME="$HOME/Library/Android/sdk"
export PATH="$ANDROID_HOME/platform-tools:$PATH"
# Build with Java 21 (not Android Studio's bundled Java 25, which Gradle 8.11.1 can't run on)
export JAVA_HOME="$(/usr/libexec/java_home -v 21)"
# Make Java use IPv4. Without this, the Gradle download timed out on Adi's home network
# (curl worked fine; root cause [UNVERIFIED])
export JAVA_TOOL_OPTIONS="-Djava.net.preferIPv4Stack=true"
```

Check:

```bash
adb version      # should print "Android Debug Bridge version 1.0.41" or similar
java -version    # should print 21
```

Android Studio needs the same setting. When you first open the project it shows **"Please Select Gradle JVM… incompatible with the Gradle JVM version 25"**: click **Use JVM 21**. (Or: **Settings → Build, Execution, Deployment → Build Tools → Gradle** → Gradle JVM / JVM criteria → **21**.) If a Terminal build fails with just `25.0.4.1` as the error, `JAVA_HOME` is still on 25: fix it, then run `./gradlew --stop` so the background build server restarts on 21.

### B.3 Get the code

The repo is private, so git needs to log in to GitHub. Easiest is the GitHub CLI, which stores a token in the macOS keychain (like `aws configure` for git):

```bash
brew install gh
gh auth login          # GitHub.com → HTTPS → "Login with a web browser"
mkdir -p ~/code && cd ~/code
git clone https://github.com/ar-0911/saswatch.git
cd saswatch
```

(If you already use SSH keys with GitHub, `git clone git@github.com:ar-0911/saswatch.git` works too.)

### B.4 First open in Android Studio

1. **File → Open** → choose `~/code/saswatch` → **Trust Project**.
2. Wait for **Gradle sync** to finish (progress bar bottom right; the first one downloads Gradle and libraries and can take 5–10 minutes). It also creates `local.properties` with your SDK path.
3. If it offers to **upgrade the Android Gradle Plugin (AGP)**, click **Don't ask again for this project** / dismiss it for now. We'll do that upgrade deliberately (it's tied to moving to API 37), so a first failure is easy to tell apart from an upgrade failure.
4. If sync fails, copy the first red error line and send it over.

---

## Part C. Turn on developer mode and wireless debugging on the watch

How this works, in networking terms: `adb` on your Mac opens a **TCP connection over your LAN** to a port the watch listens on. A one‑time **pairing step** (6‑digit code) exchanges keys, like trusting an SSH host key, and after that the connection is TLS-authenticated. So:

- **The watch and the Mac must be on the same Wi‑Fi network**, and that network must allow devices to talk to each other. Guest networks, many office networks and some mesh "client isolation" settings block this (like a security group that only allows traffic to the gateway). Your home network is the safest bet.
- The listening **port is random** and changes when you toggle wireless debugging or reboot. Treat it like a DHCP lease: check the screen again if `adb connect` stops working.

### C.1 Join Wi‑Fi on the watch

Settings → **Connections** → **Wi‑Fi** → on → pick your home network → enter the password (the on‑watch keyboard is fiddly but works).

If the Wi‑Fi screen offers **Always on** (instead of "Auto"), pick it while you're developing. With no phone connected the watch may already prefer Wi‑Fi, but this stops it dropping the connection mid‑install. [UNVERIFIED: exact label on One UI Watch 9.]

### C.2 Enable developer options

1. Settings → **About watch** → **Software information**.
2. Tap **Software version** about 7 times, until you see "Developer mode turned on".
3. Go back. **Developer options** now appears at the bottom of Settings.

### C.3 Enable debugging

1. Settings → **Developer options** → turn on **ADB debugging**.
2. In the same menu, turn on **Wireless debugging** (it may be labelled **Debug over Wi‑Fi**) and allow it on this network.
3. Tap **Wireless debugging** → **Pair new device**. The watch shows a **pairing code** and an **IP address:port**. Leave this screen open.

### C.4 Pair and connect from the Mac

```bash
# 1) Pair once. Use the IP:port shown on the "Pair new device" screen.
adb pair 192.168.1.50:37123
# It asks for the 6-digit pairing code from the watch.

# 2) Connect. Go back one screen on the watch: Wireless debugging shows the
#    IP address and a DIFFERENT port. Use that one.
adb connect 192.168.1.50:41234

# 3) Check
adb devices -l
# You should see a line ending in "device" (not "unauthorized" or "offline").
```

If the watch shows **"Allow debugging?"**, tick "Always allow from this computer" and tap OK.

Tips:
- The watch aggressively turns Wi‑Fi off to save battery, and charging alone does **not** keep it awake. Put it on the charger **and** turn on stay-awake, either in Developer options (**Stay awake when charging**) or from the Mac once connected: `adb shell settings put global stay_on_while_plugged_in 7` (use `0` to undo).
- Don't know the current port? `adb mdns services` lists the watch's pairing and connect ports (the `_adb-tls-connect` line is the one for `adb connect`). Right after `adb pair`, adb often connects by itself: check `adb devices -l`.
- If the watch dropped off and won't reconnect, you may need to pair again (Pair new device → `adb pair`).
- Pairing is remembered (the Mac's key lives in `~/.android/adbkey`). Next time you only need step 2, with the current port.

---

## Part D. Build and install the hello world app

### Option 1: from Terminal (recommended, you'll see every step)

```bash
cd ~/code/saswatch
adb connect 192.168.29.195:<port>   # your watch's IP; the port changes on every reconnect
./gradlew installDebug              # build the debug APK and install it on the connected watch
make run       # builds the APK, installs it, and launches it on the watch
make logs      # in a second tab: streams the app's log lines
```

`make` is just shorthand. The raw commands are:

```bash
./gradlew :app:assembleDebug                                # build -> app/build/outputs/apk/debug/app-debug.apk
adb install -r app/build/outputs/apk/debug/app-debug.apk    # copy to watch and install (-r = replace)
adb shell am start -n dev.saswatch/.MainActivity            # launch it
adb logcat -s saswatch                                      # show only our log lines
```

The first `./gradlew` run downloads Gradle and all libraries, so it takes a few minutes. Later builds take seconds.

If Gradle says **"SDK location not found"**: create `local.properties` in the repo root containing `sdk.dir=/Users/<you>/Library/Android/sdk`, or just open the project once in Android Studio, which creates it for you. (This file is in `.gitignore` because the path is per‑machine, like a local `.tfvars`.)

### Option 2: from Android Studio

1. **File → Open** → choose the `saswatch` folder. Wait for "Gradle sync" to finish (bottom status bar).
2. If it offers to **upgrade the Android Gradle Plugin**, dismiss it for now (see B.4).
3. In the device dropdown at the top, pick your watch (it appears once `adb connect` has worked).
4. Click the green **Run ▶** button.

### What success looks like

- The watch shows a black screen with the time at the top, **"saswatch"**, **"Phase 0: hello, wrist"**, and your watch's model code and API level (expected **API 37**: the watch reports Wear OS 7 / One UI Watch 9, SDK 37).
- `make logs` prints something like:
  `I saswatch: Hello from saswatch on SM-L5xx, Android API 37`
- The app appears in the watch's app list as **saswatch** with a teal "S" icon.

---

## Part E. Record a battery baseline

We promised to measure battery drain in later phases. To know what "worse" looks like, we need a "before" number now, while our app does nothing in the background.

1. Charge the watch to 100%, unplug it, and wear it normally for a day (your usual watch face, no extra apps running).
2. Take a reading every few hours, when you're near Wi‑Fi:
   ```bash
   make battery
   ```
3. Write the numbers in the table below and commit them.

| Date/time | Level % | Notes (workout? screen-on a lot?) |
|---|---|---|
| | | |

You can also read the level on the watch (swipe down from the watch face). Without Wi‑Fi, just note the times and percentages by hand.

---

## Troubleshooting

| Symptom | Likely cause | Fix |
|---|---|---|
| `adb pair` hangs or "failed to connect" | Different networks, or client isolation on the Wi‑Fi | Put both on your home Wi‑Fi. Try a phone hotspot if home Wi‑Fi isolates clients. |
| `adb connect` "connection refused" | Used the pairing port instead of the connect port, or the port changed | Re‑read IP:port on the main Wireless debugging screen. |
| `adb devices` shows `unauthorized` | You missed the "Allow debugging?" prompt | `adb disconnect`, then `adb connect` again and accept on the watch. |
| `adb devices` shows `offline` | Watch Wi‑Fi went to sleep | Wake the watch, put it on the charger, `adb connect` again. |
| `INSTALL_FAILED_UPDATE_INCOMPATIBLE` | An older copy was signed with a different key (e.g. built on another machine) | `make uninstall`, then `make install`. |
| Gradle: "Unsupported class file major version", or the error is just `25.0.x` | Gradle is running on Java 25 (Android Studio's bundled one) | Set `JAVA_HOME` to 21 (see B.2), `./gradlew --stop`, retry. In Studio: Use JVM 21. |
| `Downloading … gradle-8.11.1-bin.zip failed: timeout` | Java can't reach the download host on this network | `export JAVA_TOOL_OPTIONS="-Djava.net.preferIPv4Stack=true"` and retry; if it still fails, use a phone hotspot once (it's cached after). |
| `:app:installDebug` → "No connected devices!" | The watch slept during the build and dropped off adb | Wake it, reconnect (see C.4 tips), turn on stay-awake, rerun. The build part is cached, so it takes seconds. |
| Developer options vanished after a reset | Expected | Repeat C.2. |

---

## Phase 0 is done when

- [ ] Watch state checked (Path 1 or Path 2 completed).
- [ ] `adb devices -l` lists the watch over Wi‑Fi.
- [ ] `make run` installs and launches the app; the hello screen shows on the watch.
- [ ] `make logs` shows the "Hello from saswatch…" line.
- [ ] Spotify and Strava confirmed installed on the watch (needed for Phase 2 context).
- [ ] Battery baseline table has at least one full day of readings.
- [ ] The code is pushed to the private GitHub repo.

Report back what you saw (especially the model code and API level), and we start Phase 1a: the Bluetooth spike.
