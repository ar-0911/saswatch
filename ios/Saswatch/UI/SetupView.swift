import SwiftUI

/// Profile (for zones, load and VO2 max) and connections (Apple Health, Spotify).
struct SetupView: View {
    @Environment(AppModel.self) private var model
    @State private var healthBusy = false

    var body: some View {
        @Bindable var p = model.profile
        HudScreen(title: "Setup") {
            VStack(alignment: .leading, spacing: 12) {
                HudLabel("About you")
                Stepper(value: $p.age, in: 13...99) { row("Age", "\(p.age)") }
                Picker(selection: $p.female) {
                    Text("Male").tag(false)
                    Text("Female").tag(true)
                } label: { row("Sex (for load & VO2)", "") }
                .pickerStyle(.segmented)
                Stepper(value: $p.weightKg, in: 30...200, step: 0.5) { row("Weight", Fmt.one(p.weightKg) + " kg") }
                Stepper(value: $p.heightCm, in: 120...220, step: 1) { row("Height", Fmt.int(p.heightCm) + " cm") }
                Stepper(value: $p.stepGoal, in: 2000...30000, step: 500) { row("Step goal", "\(p.stepGoal)") }
                Stepper(value: $p.maxHROverride, in: 0...220, step: 1) {
                    row("Max HR", p.maxHROverride == 0 ? "Auto (\(Fmt.int(p.maxHR)))" : "\(p.maxHROverride)")
                }
            }
            .tint(Hud.orange)
            .hudPanel()
            // The watch's body-composition sensor needs these; send updates as they change.
            .onChange(of: [p.heightCm, p.weightKg, Double(p.age), p.female ? 1 : 0]) { model.pushProfile() }

            VStack(alignment: .leading, spacing: 12) {
                HudLabel("Connections")
                HStack {
                    row("Apple Health", model.health.enabled ? "Writing ✓" : "Off")
                    Button(model.health.enabled ? "Re-check" : "Turn on") {
                        healthBusy = true
                        Task { _ = await model.health.requestAccess(); await model.health.export(model.ctx); healthBusy = false }
                    }
                    .disabled(healthBusy)
                }
                HStack {
                    row("Spotify", model.spotify.connected ? (model.spotify.userName ?? "Connected ✓") : "Not connected")
                    if model.spotify.connected {
                        Button("Disconnect", role: .destructive) { model.spotify.logout(); model.pushPlaylists() }
                    } else {
                        Button("Connect") { Task { await model.spotify.login(); model.pushPlaylists() } }
                            .disabled(!model.spotify.configured)
                    }
                }
                if let e = model.spotify.lastError { Text(e).font(Hud.sans(12)).foregroundStyle(Hud.orangeText) }
                Text("Apple Health gets heart rate, steps, SpO2, body composition and workouts. HRV stays in saswatch: the watch measures RMSSD and Apple Health only stores a different HRV measure (SDNN).")
                    .font(Hud.sans(11)).foregroundStyle(Hud.muted)
            }
            .font(Hud.mono(12))
            .hudPanel()

            VStack(alignment: .leading, spacing: 6) {
                HudLabel("About")
                Text("saswatch \(Bundle.main.object(forInfoDictionaryKey: "CFBundleShortVersionString") as? String ?? "")")
                    .font(Hud.mono(12)).foregroundStyle(Hud.text)
                Text("Your data stays on this iPhone and in Apple Health. The Cloudflare relay only holds encrypted batches until this app picks them up (30 days max).")
                    .font(Hud.sans(11)).foregroundStyle(Hud.muted)
            }
            .hudPanel(brackets: false)
        }
    }

    private func row(_ l: String, _ v: String) -> some View {
        HStack {
            Text(l).font(Hud.sans(14)).foregroundStyle(Hud.text)
            Spacer()
            Text(v).font(Hud.mono(13)).foregroundStyle(Hud.orangeHi)
        }
    }
}
