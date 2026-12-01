# Testing Phases 1a–3 on the watch and iPhone

The code for Phases 1a (pairing + ANCS), 1b (notifications on the watch), 2 (media controls) and 3 (staying connected) was written overnight on 1–2 Dec 2026. It **compiles on the Mac**, but none of it has been tried against the iPhone yet. That's this guide.

Do the steps in order. Each one has a "you should see" check. If one fails, stop and send the log (see "Getting logs" at the bottom).

---

## 0. Before you start (2 minutes)

1. **Watch:** Settings → Connections → Bluetooth → if the old **S25** is listed, tap it → **Unpair / Forget**.
2. **iPhone:** Bluetooth on. If you already see the watch listed under My Devices from an earlier attempt, tap ⓘ → **Forget This Device**.
3. **Mac:** in `~/code/saswatch`:

   ```bash
   git checkout claude/project-thread-yhkf5i
   ```

   ```bash
   git pull
   ```

4. Connect to the watch and install (same as Phase 0):

   ```bash
   adb mdns services
   ```

   ```bash
   adb connect 192.168.29.195:PORT
   ```

   ```bash
   ./gradlew installDebug
   ```

5. In a second Terminal tab, start the log stream and leave it running:

   ```bash
   adb logcat -s saswatch
   ```

---

## 1a. Pair the iPhone and see one notification in the log

1. On the watch, open **saswatch**, tap **Start**. Tap **Allow** on each permission prompt (Nearby devices, Notifications).
   - **You should see:** status `Advertising (ANCS)` on the watch and `STATUS: Advertising (ANCS)` in the log.
2. On the iPhone: **Settings → Bluetooth**. Look under **Other Devices** for the watch (its Bluetooth name, something like "Galaxy Watch8 Classic (XXXX)"). It may take up to 30 seconds.
   - **This is the big unknown of Plan A** [UNVERIFIED]: iOS is supposed to list accessories that ask for ANCS. If nothing shows up after a minute, that's the Plan A failure case. Send the log; we then switch to Plan B (a tiny iPhone app that makes the first connection).
3. Tap the watch in the iPhone list.
   - **You should see:** a pairing pop-up on the **iPhone** and, possibly, a pairing prompt or code on the **watch**. Accept both (if a 6-digit code shows on both, check they match).
   - The iPhone may then ask **"Allow … to receive your iPhone notifications?"**. Tap **Allow**. (This is iOS's own ANCS permission.)
   - Log: `Bond …: bonding → bonded`, `STATUS: Paired ✔`, `STATUS: Connected to iPhone`, `Subscribed to 22eac6e9`, `Subscribed to 9fbf120d`, `STATUS: ANCS ready`.
4. Send yourself a WhatsApp (or any) message from another device, with the iPhone **locked**.
   - **You should see** in the log: `ANCS event: Added …` and `ANCS notification: [net.whatsapp.WhatsApp] <name> — <message>`.

✅ **Phase 1a passes** when that `ANCS notification:` line appears.

## 1b. Notifications on the watch, dismiss, and calls

1. Send another WhatsApp message.
   - **You should see:** a real notification on the watch (title = sender, text = message), with a **Clear on iPhone** button.
2. Tap **Clear on iPhone**. The notification should disappear from the iPhone's Notification Centre too.
3. Clear a notification on the **iPhone**: it should disappear from the watch.
4. Have someone **call** the iPhone.
   - **You should see:** the watch vibrates with a call notification showing **Answer** / **Decline** (labels come from iOS).
   - Tap **Decline**: the iPhone stops ringing. Call again, tap **Answer**: the call is answered on the iPhone (audio stays on the iPhone/earbuds).
5. Allowlist: on the watch app screen, scroll to **Notify me from**. Turn **Slack** off, have a Slack message sent: it should NOT appear on the watch (log says `Not on allowlist`). Any new app that sends a notification appears in this list, off by default.

✅ **Phase 1b passes** when a WhatsApp message and a call are handled from the watch.

## 2. Spotify controls

1. Play something in Spotify on the iPhone.
   - **You should see:** on the watch app screen, the track title and artist, with ⏮ ▶/⏸ ⏭ and Vol −/+ buttons. Log: `Now playing: …`.
2. Tap each button and check the iPhone reacts.

✅ **Phase 2 passes** when Spotify on the iPhone is controllable from the watch.

Note: the controls live inside the saswatch app for now. A proper "media" tile/watch-face complication can come later.

## 3. Staying connected

Try each and watch the log:

| Test | Expected |
|---|---|
| Walk away from the iPhone until it disconnects, then come back | `Disconnected, reconnecting` … then `Connected to iPhone` and `ANCS ready` within a minute or two, no tapping |
| Turn Bluetooth off and on on the **watch** | `Bluetooth turned off` → `Bluetooth back on` → reconnects |
| Turn Bluetooth off and on on the **iPhone** | reconnects on its own |
| Restart the watch | the bridge starts by itself (notification "iPhone bridge running" appears), reconnects |
| Wear it for a normal day | record `make battery` readings like the Phase 0 baseline and compare |

✅ **Phase 3 passes** when it survives a day of normal use.

---

## Getting logs

The watch app keeps the last 40 lines on screen (scroll down). For the full thing, from the Mac:

```bash
adb logcat -d -s saswatch > ~/saswatch-log.txt
```

```bash
adb logcat -b crash -d > ~/saswatch-crash.txt
```

Paste or attach those files in the thread.

## Known unknowns [UNVERIFIED]

- Whether iOS 27 lists a Wear OS watch soliciting ANCS in Settings → Bluetooth (Plan A). If not: Plan B.
- Whether Samsung's own Bluetooth stack/apps on the watch interfere (e.g. grab the connection).
- Whether the iPhone answers ANCS before the "Allow notifications" prompt is accepted.
- Whether Wear OS 7 starts a connected-device service at boot without restriction.
- Battery cost of keeping the link up all day: to be measured.
