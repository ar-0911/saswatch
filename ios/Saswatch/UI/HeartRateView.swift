import Charts
import SwiftData
import SwiftUI

/// 01 · Heart rate: range bars (min–max per hour/day), resting line, stats, insight.
struct HeartRateView: View {
    @Environment(AppModel.self) private var model
    enum Range: String, Hashable { case day = "D", week = "W", month = "M" }
    @State private var range: Range = .day
    @State private var selected: Bar?

    struct Bar: Identifiable, Equatable { let id: Date; let lo: Double; let hi: Double; let avg: Double }

    var body: some View {
        let bars = makeBars()
        let all = bars.flatMap { [$0.lo, $0.hi] }
        let rest = model.insights.restHR
        HudScreen(title: "01 · Heart rate") {
            HudTabs(options: [(Range.day, "Day"), (.week, "Week"), (.month, "Month")], selection: $range)
            VStack(alignment: .leading, spacing: 8) {
                HStack {
                    if let s = selected {
                        HudLabel("\(label(s.id)) · \(Fmt.int(s.lo))–\(Fmt.int(s.hi)) bpm", color: Hud.orangeText)
                    } else {
                        HudLabel("Range · min to max")
                    }
                    Spacer()
                }
                Chart {
                    ForEach(bars) { b in
                        BarMark(x: .value("t", b.id, unit: unit), yStart: .value("lo", b.lo), yEnd: .value("hi", b.hi), width: .ratio(0.55))
                            .foregroundStyle(selected == b ? Hud.orangeHi : Hud.orange)
                            .clipShape(Capsule())
                    }
                    if let rest {
                        RuleMark(y: .value("rest", rest))
                            .foregroundStyle(Hud.muted)
                            .lineStyle(StrokeStyle(lineWidth: 1, dash: [3, 3]))
                    }
                }
                .chartYScale(domain: .automatic(includesZero: false))
                .chartXAxis { AxisMarks { _ in AxisValueLabel().font(Hud.mono(8)).foregroundStyle(Hud.muted) } }
                .chartYAxis { AxisMarks { _ in AxisGridLine().foregroundStyle(Hud.track); AxisValueLabel().font(Hud.mono(8)).foregroundStyle(Hud.muted) } }
                .chartOverlay { proxy in
                    GeometryReader { _ in
                        Rectangle().fill(.clear).contentShape(Rectangle())
                            .gesture(DragGesture(minimumDistance: 0).onChanged { g in
                                if let d: Date = proxy.value(atX: g.location.x) {
                                    selected = bars.min { abs($0.id.timeIntervalSince(d)) < abs($1.id.timeIntervalSince(d)) }
                                }
                            })
                    }
                }
                .frame(height: 220)
            }
            .hudPanel()
            Text("Tap or drag across the bars for exact ranges. The dashed line is your resting rate.")
                .font(Hud.sans(12)).foregroundStyle(Hud.muted)
            HStack {
                StatCell(label: "Resting", value: Fmt.int(rest))
                StatCell(label: "Average", value: Fmt.int(all.isEmpty ? nil : bars.map(\.avg).reduce(0, +) / Double(bars.count)))
                StatCell(label: "Peak", value: Fmt.int(all.max()), accent: true)
            }
            .hudPanel(brackets: false)
            VStack(alignment: .leading, spacing: 4) {
                HudLabel("Insight", color: Hud.orangeText)
                Text(insight()).font(Hud.sans(14)).foregroundStyle(Hud.text)
            }
            .hudPanel()
        }
        .onChange(of: range) { selected = nil }
    }

    private var unit: Calendar.Component { range == .day ? .hour : .day }

    private func makeBars() -> [Bar] {
        let now = Date.now, cal = Calendar.current
        let from: Date
        switch range {
        case .day: from = cal.startOfDay(for: now)
        case .week: from = cal.date(byAdding: .day, value: -6, to: cal.startOfDay(for: now))!
        case .month: from = cal.date(byAdding: .day, value: -29, to: cal.startOfDay(for: now))!
        }
        let pts = model.insights.hr(model.ctx, from: from, to: now)
        let groups = Dictionary(grouping: pts) { cal.dateInterval(of: unit, for: $0.t)!.start }
        return groups.map { k, v in
            let vals = v.map(\.v)
            return Bar(id: k, lo: vals.min()!, hi: vals.max()!, avg: Analytics.mean(vals))
        }.sorted { $0.id < $1.id }
    }

    private func label(_ d: Date) -> String {
        range == .day ? Fmt.clock(d) : d.formatted(.dateTime.weekday(.abbreviated).day())
    }

    private func insight() -> String {
        let days = model.insights.days.compactMap { d in d.restHR.map { (d.day, $0) } }
        let last7 = days.suffix(7).map(\.1), prev7 = days.dropLast(7).suffix(7).map(\.1)
        guard last7.count >= 3, prev7.count >= 3 else {
            return "Keep wearing the watch: weekly comparisons start after about two weeks."
        }
        let d = Analytics.mean(last7) - Analytics.mean(prev7)
        if abs(d) < 1 { return "Resting rate is steady compared with last week." }
        return "Resting rate is \(Fmt.int(abs(d))) bpm \(d < 0 ? "lower" : "higher") than last week."
            + (d > 3 ? " That can mean stress, illness or hard training: take it easier." : "")
    }
}
