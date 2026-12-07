import Charts
import SwiftData
import SwiftUI

/// 05 · Fitness: VO2 max estimate with level scale and history, HR zones (7 days),
/// training load, workouts list.
struct FitnessView: View {
    @Environment(AppModel.self) private var model
    @Query(sort: \Workout.start, order: .reverse) private var workouts: [Workout]

    var body: some View {
        let i = model.insights
        HudScreen(title: "05 · Fitness") {
            vo2Panel(i)
            zonesPanel(i)
            HStack(spacing: 10) {
                VStack(alignment: .leading, spacing: 4) {
                    HudLabel("Training load", size: 9)
                    Text(i.load.label).font(Hud.mono(15, .medium)).foregroundStyle(Hud.orangeHi)
                    if let r = i.load.ratio { HudLabel("7d / 28d = \(Fmt.one(r))", size: 8) }
                }
                .hudPanel(brackets: false, padding: 12)
                if let w = i.lastWorkout {
                    NavigationLink { WorkoutView(workout: w) } label: {
                        VStack(alignment: .leading, spacing: 4) {
                            HudLabel("Last workout", size: 9)
                            Text("\(WorkoutKind(w.type).title.uppercased())\(w.distanceM.map { " · " + Fmt.one($0 / 1000) + " KM" } ?? "") →")
                                .font(Hud.mono(13, .medium)).foregroundStyle(Hud.text).lineLimit(1)
                        }
                        .hudPanel(brackets: false, padding: 12)
                    }
                    .buttonStyle(.plain)
                }
            }
            VStack(alignment: .leading, spacing: 8) {
                HudLabel("Workouts")
                if workouts.isEmpty { EmptyHint(text: "Start a workout on the watch (saswatch > Workout) to record route, pace and heart rate.") }
                ForEach(workouts.prefix(20)) { w in
                    NavigationLink { WorkoutView(workout: w) } label: {
                        HStack {
                            Text(WorkoutKind(w.type).title).font(Hud.sans(14, .medium)).foregroundStyle(Hud.text)
                            Spacer()
                            HudLabel(w.start.formatted(.dateTime.day().month(.abbreviated)), size: 9)
                            HudLabel(Fmt.hm(w.end.timeIntervalSince(w.start)), color: Hud.orangeText, size: 9)
                        }
                        .padding(.vertical, 6)
                    }
                    .buttonStyle(.plain)
                    Divider().overlay(Hud.line)
                }
            }
            .hudPanel(brackets: false)
        }
    }

    private func vo2Panel(_ i: Insights) -> some View {
        let p = model.profile
        let band = i.vo2.map { Analytics.vo2Band($0.value, age: p.age, female: p.female) }
        let names = ["Poor", "Fair", "Good", "Excellent", "Superior"]
        return VStack(alignment: .leading, spacing: 12) {
            HStack(alignment: .lastTextBaseline) {
                VStack(alignment: .leading, spacing: 4) {
                    HudLabel("VO2 max · est")
                    Numeral(value: i.vo2.map { Fmt.int($0.value) } ?? "--", unit: "ml/kg/min", size: 34, glow: true)
                }
                Spacer()
                HudLabel(i.vo2.map { $0.fromRuns > 0 ? "From \($0.fromRuns) runs" : "From resting HR" } ?? "Needs data", color: Hud.orangeText)
            }
            HStack(spacing: 3) {
                ForEach(0..<5) { k in
                    VStack(spacing: 4) {
                        Rectangle().fill(k == band ? Hud.orange : Hud.track).frame(height: 6)
                            .shadow(color: k == band ? Hud.orange : .clear, radius: 4)
                        Text(names[k].uppercased()).font(Hud.mono(7)).foregroundStyle(k == band ? Hud.orangeHi : Hud.dim)
                    }
                }
            }
            if i.vo2History.count >= 2 {
                Sparkline(points: i.vo2History).frame(height: 60)
            }
            Text("Estimated from heart rate and pace on outdoor walks and runs (otherwise from resting heart rate). More runs make it more accurate.")
                .font(Hud.sans(12)).foregroundStyle(Hud.muted)
        }
        .hudPanel()
    }

    private func zonesPanel(_ i: Insights) -> some View {
        let maxT = max(1, i.zones7d.max() ?? 1)
        return VStack(alignment: .leading, spacing: 10) {
            HudLabel("HR zones · 7d · max \(Fmt.int(model.profile.maxHR))")
            ForEach((0..<5).reversed(), id: \.self) { z in
                HStack(spacing: 10) {
                    Text("Z\(z + 1)").font(Hud.mono(11)).foregroundStyle(Hud.muted).frame(width: 24, alignment: .leading)
                    GlowBar(fraction: i.zones7d[z] / maxT, height: 8)
                    Text(Fmt.hm(i.zones7d[z])).font(Hud.mono(11)).foregroundStyle(Hud.text).frame(width: 44, alignment: .trailing)
                }
            }
        }
        .hudPanel()
    }
}
