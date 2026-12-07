# How the bridge works (Phases 1–3), file by file

This explains the Kotlin code added on 1–2 Dec 2026, with network analogies. For the build files, see [hello-world-explained.md](hello-world-explained.md). For testing it, see [phase1-3-test.md](phase1-3-test.md).

## The picture

```
 iPhone (GATT server: ANCS + AMS)                        Watch (our app)
 ───────────────────────────────                         ─────────────────────────────────────
                                   ◄── advert: "I want ANCS" ──  BleBridgeService (advertiser)
 Settings → Bluetooth → tap   ──── connect (link layer) ──►     GATT server callback: "someone connected"
 "Pair?" pop-up               ◄─── createBond() ───────────     pairing (keys exchanged, link encrypted)
                              ◄─── GATT client on same link ─   connectGatt → discover services
 ANCS Notification Source     ──── 8-byte events ─────────►     AncsClient → fetch details
 ANCS Control Point           ◄─── "get attrs uid 42" ──────
 ANCS Data Source             ──── title/message chunks ───►   ResponseAssembler → NotificationPoster
 AMS Entity Update            ──── track/playing/volume ───►   AmsClient → screen
 AMS Remote Command           ◄─── 1 byte: play/next/... ───   screen buttons
```

Analogy: the watch opens a **listening socket** (advertising), the iPhone **connects in**, they do a **TLS-style handshake once** (bonding), and then the watch acts as a **client** making requests over that same connection. After pairing, the watch remembers the iPhone and reconnects itself (Phase 3), like a client with a saved endpoint and retry loop.

## Files

| File | What it does | Analogy |
|---|---|---|
| `MainActivity.kt` | The one screen. Start (asks for Bluetooth + notification permissions, then starts the service), Stop, media controls, the allowlist toggles, and the last 40 log lines. | A small admin dashboard for a daemon. |
| `BleBridgeService.kt` | The long-running **foreground service**: advertising, accepting the iPhone's link, pairing, opening the GATT client, discovering ANCS/AMS, reconnecting, reacting to Bluetooth off/on. Also receives button taps from watch notifications. | A systemd service with `Restart=always`. |
| `ble/GattOpQueue.kt` | Android Bluetooth can do one request at a time per connection. This queue runs them in order, with a 5 s timeout. | A single-worker job queue. |
| `ble/GattUtil.kt` | Helpers: "subscribe to pushes from X" and "write Y to X". | Thin client library. |
| `ble/Ancs.kt` | ANCS byte formats: UUIDs, event parsing, request building, and stitching multi-packet answers. No Android code, so it has unit tests (`app/src/test/.../AncsTest.kt`). | A protocol codec. |
| `ble/AncsClient.kt` | Subscribes to ANCS, fetches details for each new notification (one at a time), and passes finished notifications on. Sends Answer/Decline/Clear back. | An event consumer that calls back for the payload. |
| `ble/AmsClient.kt` | Subscribes to now-playing info and sends media commands. | A watch/subscribe API plus a tiny RPC. |
| `NotificationPoster.kt` | Turns an iPhone notification into a watch notification, with buttons. Uses the iPhone's notification id, so removals stay in sync. | A message transformer + sink. |
| `Allowlist.kt` | Which iPhone apps (by bundle id like `net.whatsapp.WhatsApp`) may notify the watch. Saved on the watch. New apps show up in the list, off by default. | An allow-list in a config file. |
| `BootReceiver.kt` | Starts the service after the watch reboots, if you left it on. | `systemctl enable`. |
| `BridgeLog.kt` | Logs to logcat (`make logs`) and to the on-screen list. | A log shipper with two sinks. |

## Permissions (AndroidManifest.xml)

| Permission | Why | Asked on screen? |
|---|---|---|
| `BLUETOOTH_ADVERTISE` | Broadcast "I'm here" | Yes ("Nearby devices") |
| `BLUETOOTH_CONNECT` | Pair and talk to the iPhone | Yes ("Nearby devices") |
| `POST_NOTIFICATIONS` | Show iPhone notifications on the watch | Yes |
| `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_CONNECTED_DEVICE` | Run the long-lived Bluetooth service | No |
| `RECEIVE_BOOT_COMPLETED` | Start after reboot | No |

## Things that are deliberately simple for now

- Media controls live in the app screen, not a tile.
- Only the first 3 notifications already on the iPhone at connect time are fetched (to avoid a flood); they're logged, not shown.
- No reply-from-watch (ANCS doesn't support it).
- Battery tuning is basic: fast adverts only until paired, then low-power; advertising stops while connected.
