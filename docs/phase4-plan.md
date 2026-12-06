# Phase 4 plan: health data into Apple Health

Status: **historical.** Written 2 Dec 2026 before any health code; the built design differs (iPhone app over BLE + optional relay, no Android hub). See [SETUP.md](SETUP.md) for what exists now. Phase 4 needs decisions and hardware steps from the owner before any code is worth writing, and it builds on a working Phase 1–3 link.

## Goal (from the brief)

HR, resting HR, steps, calories, workouts (4a), HRV + a stress score (4b), sleep (4c), and a readiness score widget (4d), landing in **Apple Health** on the iPhone.

## The hard constraint

iPhone apps can only write to Apple Health with **HealthKit**, inside an iOS app we build and sideload with Xcode. With a **free Apple ID**, that app must be re-signed **every 7 days** (plug iPhone into the Mac, run from Xcode). That's the cost of "no paid developer account".

## Two ways to get the data off the watch

| | **Option A: F41 hub (original plan)** | **Option B: straight from the watch (new suggestion)** |
|---|---|---|
| Path | Watch → Galaxy Wearable on F41 → Samsung Health → our F41 app (Health Connect) → Cloudflare Worker → iOS app → HealthKit | Our watch app reads Wear OS **Health Services** → uploads over home Wi‑Fi to Cloudflare Worker → iOS app → HealthKit |
| Watch factory reset | **Yes** [UNVERIFIED but very likely]: a Galaxy Watch can only be companion-paired to one phone, and it's still tied to the old S25 | **No** |
| Data quality | Samsung's processed data: sleep stages, sleep score, stress | Raw-ish: HR, steps, calories, exercise sessions, passive goals. **Sleep stages and Samsung's stress/Energy Score are NOT available** to third-party watch apps [UNVERIFIED for One UI Watch 9]; we'd compute our own (e.g. HRV-based stress, HR/motion-based sleep). |
| Moving parts | F41 must stay on, plugged in, near the watch; Samsung apps on an unpatched Android 12 phone | Fewer: watch + Worker + iOS app |
| Battery | Samsung already syncs | Our app reading sensors costs battery: measure |
| Risk to Phases 1–3 | Samsung companion link + our iPhone link at the same time [UNVERIFIED] | None extra |

**Recommendation:** start with **Option B for 4a** (HR, steps, calories, workouts), because it avoids the reset and the F41. Revisit Option A only if sleep stages turn out to matter more than avoiding a reset.

## Pieces to build (either option)

1. **Cloudflare Worker + D1** (your home turf): `POST /ingest` (from the watch or F41) and `GET /since?cursor=` (from the iPhone). Auth with a shared secret per device in Worker secrets; HTTPS only. Optional Terraform for the Worker/D1/routes.
2. **iOS app (Swift, SwiftUI, HealthKit)**: background fetch from the Worker, write samples to HealthKit with de-duplication (sample UUIDs), and later the stress/readiness widget (WidgetKit).
3. **Producer**: Option B = a `HealthSync` part of our watch app (Health Services passive monitoring, batched upload on Wi‑Fi). Option A = a small F41 Android app (Health Connect reader).

## Open questions before Phase 4 started

1. Option A (F41 + watch reset) or Option B (watch uploads directly)?
2. Cloudflare: which account/zone, and is a `*.workers.dev` URL fine?
3. OK with re-signing the iOS app every 7 days (free Apple ID), or buy the developer account (~₹8.7k/yr)?
4. Xcode installed on the Mac? (Needed for any iOS work.)
5. Which metrics first? Suggest: steps, HR, workouts (4a), then HRV (4b).
6. Privacy: health data passes through your Cloudflare account. Encrypt payloads end-to-end (watch → iPhone) so the Worker only stores ciphertext? Recommended, small extra work.
