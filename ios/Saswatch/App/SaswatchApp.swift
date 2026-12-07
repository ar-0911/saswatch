import SwiftUI

@main
struct SaswatchApp: App {
    @State private var model = AppModel()
    @Environment(\.scenePhase) private var phase

    init() {
        // Background refresh must be registered before the app finishes launching.
        let holder = ModelHolder.shared
        AppModel.registerBackground { holder.model }
    }

    var body: some Scene {
        WindowGroup {
            RootView()
                .environment(model)
                .modelContainer(model.container)
                .tint(Hud.orange)
                .onAppear { ModelHolder.shared.model = model }
        }
        .onChange(of: phase) { _, p in
            if p == .active { Task { await model.syncAll() } }
            if p == .background { AppModel.scheduleBackground() }
        }
    }
}

/// Lets the background task reach the app's model once the UI has created it.
@MainActor
final class ModelHolder {
    static let shared = ModelHolder()
    var model: AppModel?
}
