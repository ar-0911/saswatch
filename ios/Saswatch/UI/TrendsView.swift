import Charts
import SwiftUI

/// Weekly report plus long-term trends (7 / 30 / 90 days) for the main numbers.
struct TrendsView: View {
    @Environment(AppModel.self) private var model
    @State private var span = 30

    private struct Metric: Identifiable {
        let id: String; let unit: String; let value: (Insights.DayStats) -> Double?; let lowerIsBetter: Bool
    }

    private let metrics: [Metric] = [
        .init(id: "Resting HR", unit: "bpm", value: { $0.restHR }, lowerIsBetter: true),
        .init(id: "HRV · night", unit: "ms", value: { $0.nightRMSSD }, lowerIsBetter: false),
        .init(id: "Sleep", unit: "h", value: { $0.sleepSec.map { $0 / 3600 } }, lowerIsBetter: false),
        .init(id: "Recovery", unit: "/100", value: { $0.recovery.map(Double.init) }, lowerIsBetter: false),
        .init(id: "Stress", unit: "/100", value: { $0.stressAvg }, lowerIsBetter: true),
        .init(id: "Steps", unit: "", value: { $0.steps }, lowerIsBetter: false),
        .init(id: "Training load", unit: "TRIMP", value: { $0.trimp > 0 ? $0.trimp : nil }, lowerIsBetter: false),
    ]

    var body: some View {
        let days = Array(model.insights.days.suffix(span))
        HudScreen(title: "Trends") {
            weekly
            HudTabs(options: [(7, "7 d"), (30, "30 d"), (90, "90 d")], selection: $span)
            ForEach(metrics) { m in
                let pts = days.compactMap { d in m.value(d).map { Analytics.Point(t: d.day, v: $0) } }
                VStack(alignment: .leading, spacing: 6) {
                    HStack {
                        HudLabel(m.id)
                        Spacer()
                        Text(pts.last.map { fmt($0.v, m) } ?? "--").font(Hud.mono(14, .medium)).foregroundStyle(Hud.text)
                        HudLabel(m.unit, size: 8)
                    }
                    if pts.count >= 2 {
                        Chart(pts, id: \.t) { p in
                            LineMark(x: .value("d", p.t), y: .value("v", p.v)).foregroundStyle(Hud.orange).interpolationMethod(.monotone)
                            AreaMark(x: .value("d", p.t), y: .value("v", p.v))
                                .foregroundStyle(LinearGradient(colors: [Hud.orange.opacity(0.25), .clear], startPoint: .top, endPoint: .bottom))
                                .interpolationMethod(.monotone)
                        }
                        .chartYScale(domain: .automatic(includesZero: m.id == "Steps"))
                        .chartXAxis { AxisMarks(values: .automatic(desiredCount: 4)) { _ in AxisValueLabel(format: .dateTime.day().month(.defaultDigits)).font(Hud.mono(8)).foregroundStyle(Hud.muted) } }
                        .chartYAxis { AxisMarks(values: .automatic(desiredCount: 3)) { _ in AxisGridLine().foregroundStyle(Hud.track); AxisValueLabel().font(Hud.mono(8)).foregroundStyle(Hud.muted) } }
                        .frame(height: 90)
                    } else {
                        EmptyHint(text: "Needs a few days of data.")
                    }
                }
                .hudPanel(brackets: false)
            }
        }
    }

    /// This week vs last week, in plain words.
    private var weekly: some View {
        let d = model.insights.days
        let this = d.suffix(7), last = d.dropLast(7).suffix(7)
        func avg(_ s: ArraySlice<Insights.DayStats>, _ f: (Insights.DayStats) -> Double?) -> Double? {
            let v = s.compactMap(f); return v.isEmpty ? nil : Analytics.mean(v)
        }
        let rows: [(String, Double?, Double?, String, Bool)] = [
            ("Resting HR", avg(this, \.restHR), avg(last, \.restHR), "bpm", true),
            ("HRV", avg(this, \.nightRMSSD), avg(last, \.nightRMSSD), "ms", false),
            ("Sleep", avg(this) { $0.sleepSec.map { $0 / 3600 } }, avg(last) { $0.sleepSec.map { $0 / 3600 } }, "h", false),
            ("Steps / day", avg(this, \.steps), avg(last, \.steps), "", false),
            ("Stress", avg(this, \.stressAvg), avg(last, \.stressAvg), "", true),
            ("Load", this.map(\.trimp).reduce(0, +), last.map(\.trimp).reduce(0, +), "", false),
        ]
        return VStack(alignment: .leading, spacing: 8) {
            HStack { HudLabel("Weekly report", color: Hud.orangeText); Spacer(); HudLabel("vs last week") }
            ForEach(rows, id: \.0) { r in
                HStack {
                    Text(r.0).font(Hud.sans(13)).foregroundStyle(Hud.text)
                    Spacer()
                    Text(r.1.map { r.0 == "Sleep" ? Fmt.one($0) : Fmt.int($0) } ?? "--").font(Hud.mono(13, .medium)).foregroundStyle(Hud.text)
                    Text(change(r.1, r.2, lowerIsBetter: r.4)).font(Hud.mono(11)).foregroundStyle(Hud.orangeText).frame(width: 64, alignment: .trailing)
                }
            }
        }
        .hudPanel()
    }

    private func change(_ a: Double?, _ b: Double?, lowerIsBetter: Bool) -> String {
        guard let a, let b, b != 0 else { return "–" }
        let pct = (a - b) / abs(b) * 100
        if abs(pct) < 2 { return "≈" }
        return (pct > 0 ? "↑" : "↓") + Fmt.int(abs(pct)) + "%"
    }

    private func fmt(_ v: Double, _ m: Metric) -> String { m.unit == "h" ? Fmt.one(v) : Fmt.int(v) }
}
