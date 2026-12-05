import BackgroundTasks
import Foundation
import Observation
import SwiftData

/// Wires the pieces together, like a small service mesh:
///   watch (Bluetooth) ─┐
///                      ├─> decrypt -> database -> scores (Insights) -> screens
///   relay (internet) ──┘                     └──> Apple Health
///   watch "playlists"/"play" events <-> Spotify Web API
@MainActor
@Observable
final class AppModel {
    static let bgTask = "dev.saswatch.sync"

    let container: ModelContainer
    let link = WatchLink()
    let insights = Insights()
    let profile = Profile()
    let spotify = Spotify()
    let health = HealthKitWriter()
    let relay = RelayClient.fromBundle()

    private(set) var relayStatus = "Not set up"
    private(set) var relayLast: Date? = UserDefaults.standard.object(forKey: "relay.last") as? Date
    private(set) var log: [String] = []

    var ctx: ModelContext { container.mainContext }

    init() {
        do {
            container = try ModelContainer(for: HRSample.self, IBIMinute.self, EDAMinute.self, SkinTemp.self,
                                           DailyTotal.self, Workout.self, SpotCheck.self, ActivityEvent.self)
        } catch {
            fatalError("Database failed to open: \(error)")
        }
        if relay != nil { relayStatus = "Ready" }
        link.onBatch = { [weak self] text in
            guard let self else { return false }
            let r = Ingest.apply(text: text, into: self.ctx)
            self.note("Watch: +\(r.records) readings")
            return true
        }
        link.onSynced = { [weak self] in
            Task { await self?.afterSync() }
        }
        link.onEvent = { [weak self] e in
            Task { await self?.handleWatchEvent(e) }
        }
        insights.refresh(ctx, profile: profile)
    }

    /// Pull from everywhere, then recompute and export. Called on app open, pull-to-refresh,
    /// and by the background task.
    func syncAll() async {
        link.sync()
        await pullRelay()
        await afterSync()
    }

    func pullRelay() async {
        guard let relay else { relayStatus = "Not set up"; return }
        guard let key = Keychain.get(WatchLink.keyAccount) else {
            relayStatus = "Waiting for key from watch"; return
        }
        do {
            let n = try await relay.drain(key: key) { [weak self] text in
                guard let self else { return false }
                _ = Ingest.apply(text: text, into: self.ctx)
                return true
            }
            relayLast = .now
            UserDefaults.standard.set(relayLast, forKey: "relay.last")
            relayStatus = n == 0 ? "Up to date" : "Picked up \(n) batches"
            if n > 0 { note("Relay: \(n) batches") }
        } catch {
            relayStatus = "Error: \(error.localizedDescription)"
        }
    }

    private func afterSync() async {
        insights.refresh(ctx, profile: profile)
        await health.export(ctx)
    }

    // MARK: watch <-> Spotify

    private func handleWatchEvent(_ e: [String: Any]) async {
        switch e["op"] as? String {
        case "playlists":
            await spotify.refreshPlaylists()
            pushPlaylists()
        case "profile":
            pushProfile()
        case "play":
            guard let uri = e["uri"] as? String else { return }
            let err = await spotify.play(uri: uri)
            link.push(["op": "played", "uri": uri, "error": (err as Any?) ?? NSNull()] as [String: Any])
            note(err.map { "Play failed: \($0)" } ?? "Playing \(uri)")
        default:
            break
        }
    }

    /// Height, weight, age and sex for the watch's body-composition sensor.
    func pushProfile() {
        link.push(["op": "profile", "h": profile.heightCm, "w": profile.weightKg,
                   "age": profile.age, "female": profile.female] as [String: Any])
    }

    func pushPlaylists() {
        let list = spotify.playlists.prefix(60).map { ["n": $0.name, "u": $0.uri, "c": $0.tracks, "o": $0.own] as [String: Any] }
        let msg: [String: Any] = spotify.connected
            ? ["op": "playlists", "items": Array(list)]
            : ["op": "playlists", "items": [], "error": "Connect Spotify in the iPhone app"]
        link.push(msg)
    }

    // MARK: background

    static func registerBackground(model: @escaping () -> AppModel?) {
        BGTaskScheduler.shared.register(forTaskWithIdentifier: bgTask, using: nil) { task in
            Task { @MainActor in
                await model()?.syncAll()
                task.setTaskCompleted(success: true)
                scheduleBackground()
            }
        }
    }

    static func scheduleBackground() {
        let r = BGAppRefreshTaskRequest(identifier: bgTask)
        r.earliestBeginDate = Date.now.addingTimeInterval(30 * 60)
        try? BGTaskScheduler.shared.submit(r)
    }

    private func note(_ s: String) {
        log.append("\(Fmt.clock(.now)) \(s)")
        if log.count > 50 { log.removeFirst(log.count - 50) }
    }
}
