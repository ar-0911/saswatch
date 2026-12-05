import Charts
import SwiftUI

/// 03 · Sleep / 04 · Stress. Stress is scrollable through time: drag across the bars
/// (or pick another day) to read the score at any half hour.
struct SleepStressView: View {
    @Environment(AppModel.self) private var model
    @State private var dayOffset = 0
    @State private var picked: Analytics.Point?

    var body: some View {
        let cal = Calendar.current
        let day = cal.date(byAdding: .day, value: -dayOffset, to: cal.startOfDay(for: .now))!
        let sleep = dayOffset == 0 ? model.insights.sleep : model.insights.sleepSummary(ending: day, ctx: model.ctx)
        let stress = dayOffset == 0 ? model.insights.stressToday : model.insights.stressFor(day: day, ctx: model.ctx, profile: model.profile)
        HudScreen(title: "03 · Sleep / 04 · Stress") {
            HStack {
                Button { dayOffset += 1; picked = nil } label: { Image(systemName: "chevron.left") }
                Spacer()
                HudLabel(dayOffset == 0 ? "Today" : day.formatted(.dateTime.weekday(.abbreviated).day().month()), color: Hud.text, size: 11)
                Spacer()
                Button { dayOffset = max(0, dayOffset - 1); picked = nil } label: { Image(systemName: "chevron.right") }
                    .disabled(dayOffset == 0)
            }
            .foregroundStyle(Hud.orange)
            sleepPanel(sleep)
            stressPanel(stress)
            Text("Sleep stages and stress are saswatch's own estimates from heart rate, HRV and the watch's sleep detection. They aren't Samsung's numbers or a medical measurement.")
                .font(Hud.sans(12)).foregroundStyle(Hud.muted)
        }
    }

    @ViewBuilder private func sleepPanel(_ s: Analytics.SleepSummary?) -> some View {
        VStack(alignment: .leading, spacing: 12) {
            HStack(alignment: .lastTextBaseline) {
                VStack(alignment: .leading, spacing: 4) {
                    HudLabel("Asleep")
                    Numeral(value: s.map { Fmt.hm($0.asleep) } ?? "--", size: 34, glow: true)
                }
                Spacer()
                if let s {
                    VStack(alignment: .trailing, spacing: 4) {
                        HudLabel("Score \(s.score)", color: Hud.orangeText)
                        HudLabel("\(Fmt.clock(s.window.start)) → \(Fmt.clock(s.window.end))")
                    }
                }
            }
            if let s {
                Hypnogram(epochs: s.epochs, showLabels: true).frame(height: 130)
                HStack {
                    StatCell(label: "Deep", value: Fmt.hm(s.time(.deep)))
                    StatCell(label: "REM", value: Fmt.hm(s.time(.rem)))
                    StatCell(label: "Wake-ups", value: String(format: "%02d", s.wakeUps))
                }
                if !s.window.fromWatch {
                    HudLabel("Sleep times estimated from heart rate", size: 8)
                }
            } else {
                EmptyHint(text: "No sleep found for this night. Wear the watch to bed with saswatch running.")
            }
        }
        .hudPanel()
    }

    @ViewBuilder private func stressPanel(_ pts: [Analytics.Point]) -> some View {
        let shown = picked ?? pts.last
        let peak = pts.max { $0.v < $1.v }
        VStack(alignment: .leading, spacing: 10) {
            HStack(alignment: .lastTextBaseline) {
                VStack(alignment: .leading, spacing: 4) {
                    HudLabel(shown.map { "Stress @ \(Fmt.clock($0.t))" } ?? "Stress")
                    HStack(alignment: .firstTextBaseline, spacing: 8) {
                        Numeral(value: shown.map { Fmt.int($0.v) } ?? "--", unit: "/100", size: 34, glow: true)
                        if let shown { HudLabel(Analytics.stressLabel(shown.v), color: Hud.orangeText) }
                    }
                }
                Spacer()
                if let peak { HudLabel("Peak \(Fmt.int(peak.v)) @ \(Fmt.clock(peak.t))") }
            }
            Chart(pts, id: \.t) { p in
                BarMark(x: .value("t", p.t, unit: .minute), y: .value("v", p.v), width: .fixed(5))
                    .foregroundStyle(p.t == shown?.t ? Hud.orangeHi : (p.v >= 51 ? Hud.orange : Hud.orangeMid))
            }
            .chartYScale(domain: 0...100)
            .chartXAxis { AxisMarks(values: .stride(by: .hour, count: 6)) { _ in AxisValueLabel(format: .dateTime.hour()).font(Hud.mono(8)).foregroundStyle(Hud.muted) } }
            .chartYAxis(.hidden)
            .chartOverlay { proxy in
                GeometryReader { _ in
                    Rectangle().fill(.clear).contentShape(Rectangle())
                        .gesture(DragGesture(minimumDistance: 0).onChanged { g in
                            if let d: Date = proxy.value(atX: g.location.x) {
                                picked = pts.min { abs($0.t.timeIntervalSince(d)) < abs($1.t.timeIntervalSince(d)) }
                            }
                        })
                }
            }
            .frame(height: 120)
            if pts.isEmpty {
                EmptyHint(text: "Stress needs heart-rate data from this day.")
            } else {
                Text("Drag across the bars to read the score at any time. Workouts are left out.")
                    .font(Hud.sans(12)).foregroundStyle(Hud.muted)
            }
        }
        .hudPanel()
    }
}
