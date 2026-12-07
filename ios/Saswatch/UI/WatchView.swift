import SwiftUI

/// Everything about the link to the watch: Bluetooth state, last syncs, relay,
/// playlists sent to the watch, and a short activity log.
struct WatchView: View {
    @Environment(AppModel.self) private var model

    var body: some View {
        let link = model.link
        HudScreen(title: "Watch") {
            VStack(alignment: .leading, spacing: 10) {
                HStack {
                    HudLabel("Galaxy Watch8 Classic")
                    Spacer()
                    Pill(text: link.state.rawValue, on: link.state == .ready || link.state == .syncing)
                }
                HStack {
                    StatCell(label: "Last BT sync", value: Fmt.ago(link.lastSync))
                    StatCell(label: "This session", value: "\(link.receivedSamples)")
                }
                HStack {
                    StatCell(label: "Relay", value: model.relayStatus)
                    StatCell(label: "Last relay", value: Fmt.ago(model.relayLast))
                }
                HStack {
                    StatCell(label: "Encryption key", value: link.hasKey ? "From watch ✓" : "Not yet", accent: !link.hasKey)
                }
                if let e = link.lastError { Text(e).font(Hud.sans(12)).foregroundStyle(Hud.orangeText) }
                Button { Task { await model.syncAll() } } label: {
                    Text("SYNC NOW").font(Hud.mono(12, .medium)).tracking(2)
                        .frame(maxWidth: .infinity, minHeight: 44)
                        .foregroundStyle(.black).background(Hud.orange, in: RoundedRectangle(cornerRadius: 4))
                }
            }
            .hudPanel()

            VStack(alignment: .leading, spacing: 8) {
                HStack {
                    HudLabel("Playlists on the watch")
                    Spacer()
                    HudLabel(model.spotify.connected ? "\(model.spotify.playlists.count)" : "Spotify off", color: Hud.orangeText)
                }
                if model.spotify.connected {
                    ForEach(model.spotify.playlists.prefix(8)) { p in
                        HStack {
                            Text(p.name).font(Hud.sans(13)).foregroundStyle(Hud.text).lineLimit(1)
                            Spacer()
                            HudLabel("\(p.tracks)", size: 9)
                        }
                    }
                    Button("Send to watch now") {
                        Task { await model.spotify.refreshPlaylists(); model.pushPlaylists() }
                    }
                    .font(Hud.mono(11))
                } else {
                    EmptyHint(text: "Connect Spotify in Setup to browse playlists on the watch.")
                }
            }
            .hudPanel(brackets: false)

            VStack(alignment: .leading, spacing: 4) {
                HudLabel("Activity")
                ForEach(model.log.reversed(), id: \.self) { l in
                    Text(l).font(Hud.mono(10)).foregroundStyle(Hud.muted)
                }
                if model.log.isEmpty { EmptyHint(text: "Nothing yet this session.") }
            }
            .hudPanel(brackets: false)
        }
    }
}
