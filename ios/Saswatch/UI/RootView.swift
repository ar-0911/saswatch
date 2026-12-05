import SwiftUI

/// Bottom tabs from the design: TODAY · TRENDS · WATCH · SETUP.
struct RootView: View {
    var body: some View {
        TabView {
            NavigationStack { TodayView() }
                .tabItem { Label("Today", systemImage: "circle.circle") }
            NavigationStack { TrendsView() }
                .tabItem { Label("Trends", systemImage: "chart.xyaxis.line") }
            NavigationStack { WatchView() }
                .tabItem { Label("Watch", systemImage: "applewatch.side.right") }
            NavigationStack { SetupView() }
                .tabItem { Label("Setup", systemImage: "slider.horizontal.3") }
        }
        .toolbarBackground(Hud.bg, for: .tabBar)
        .toolbarBackground(.visible, for: .tabBar)
    }
}
