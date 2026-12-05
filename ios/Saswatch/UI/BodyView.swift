import Charts
import SwiftUI

/// 06 · Body (Samsung sensor kit): overnight HRV with personal band, SpO2, skin
/// temperature change, skin-conductance stress responses, body composition.
struct BodyView: View {
    @Environment(AppModel.self) private var model

    var body: some View {
        let i = model.insights
        let hrv = i.days.suffix(14).compactMap { d in d.nightRMSSD.map { Analytics.Point(t: d.day, v: $0) } }
        let base = i.baselineRMSSD
        HudScreen(title: "06 · Body") {
            HudLabel("Experimental · Samsung sensor kit", color: Hud.orangeText, size: 9)
            VStack(alignment: .leading, spacing: 8) {
                HStack(alignment: .lastTextBaseline) {
                    VStack(alignment: .leading, spacing: 4) {
                        HudLabel("HRV · overnight")
                        Numeral(value: Fmt.int(i.nightRMSSD), unit: "ms", size: 34, glow: true)
                    }
                    Spacer()
                    if let n = i.nightRMSSD, let b = base {
                        HudLabel(abs(n - b) <= b * 0.15 ? "In your range" : n > b ? "Above range" : "Below range", color: Hud.orangeText)
                    }
                }
                Chart {
                    if let b = base {
                        RectangleMark(yStart: .value("lo", b * 0.85), yEnd: .value("hi", b * 1.15))
                            .foregroundStyle(Hud.orange.opacity(0.08))
                    }
                    ForEach(hrv, id: \.t) { p in
                        LineMark(x: .value("d", p.t), y: .value("ms", p.v)).foregroundStyle(Hud.orange)
                        PointMark(x: .value("d", p.t), y: .value("ms", p.v)).foregroundStyle(Hud.orangeHi).symbolSize(12)
                    }
                }
                .chartXAxis(.hidden).chartYAxis(.hidden)
                .chartYScale(domain: .automatic(includesZero: false))
                .frame(height: 60)
                Text("RMSSD from beat-to-beat intervals while you sleep. The band is your usual range (last 14 nights).")
                    .font(Hud.sans(11)).foregroundStyle(Hud.muted)
            }
            .hudPanel()
            HStack(spacing: 10) {
                VStack(alignment: .leading, spacing: 6) {
                    HudLabel(i.spo2Night != nil ? "SpO2 · night avg" : "SpO2 · latest", size: 9)
                    Numeral(value: i.spo2Night.map { Fmt.int($0.avg) } ?? i.spo2Last.map { Fmt.int($0.value) } ?? "--", unit: "%", size: 26)
                    HudLabel(i.spo2Night.map { "Low \(Fmt.int($0.low)) · \(Fmt.clock($0.at))" }
                             ?? i.spo2Last.map { Fmt.ago($0.at) } ?? "Measure on watch", size: 8)
                }
                .hudPanel(padding: 12)
                VStack(alignment: .leading, spacing: 6) {
                    HudLabel("Skin temp · Δ", size: 9)
                    Numeral(value: i.skinDelta.map { ($0 >= 0 ? "+" : "") + Fmt.one($0) } ?? "--", unit: "°C", size: 26)
                    HudLabel("vs 14-night base", size: 8)
                }
                .hudPanel(padding: 12)
            }
            edaPanel(i.edaToday)
            biaPanel(i)
        }
    }

    private func edaPanel(_ r: [Analytics.Point]) -> some View {
        let day = Calendar.current.startOfDay(for: .now)
        return VStack(alignment: .leading, spacing: 8) {
            HStack {
                HudLabel("EDA · stress responses")
                Spacer()
                HudLabel(String(format: "%02d today", r.count), color: Hud.text)
            }
            Chart(r, id: \.t) { p in
                BarMark(x: .value("t", p.t, unit: .minute), y: .value("rise", min(1, p.v)), width: .fixed(2))
                    .foregroundStyle(p.v > 0.6 ? Hud.orangeHi : p.v > 0.4 ? Hud.orange : Hud.orangeMid)
            }
            .chartXScale(domain: day.addingTimeInterval(6 * 3600)...max(day.addingTimeInterval(7 * 3600), .now))
            .chartXAxis { AxisMarks(values: .stride(by: .hour, count: 6)) { _ in AxisValueLabel(format: .dateTime.hour()).font(Hud.mono(8)).foregroundStyle(Hud.muted) } }
            .chartYAxis(.hidden)
            .frame(height: 50)
            Text("A response is a quick rise in skin conductance: your body reacting to something (stress, excitement, effort).")
                .font(Hud.sans(11)).foregroundStyle(Hud.muted)
        }
        .hudPanel()
    }

    private func biaPanel(_ i: Insights) -> some View {
        VStack(alignment: .leading, spacing: 10) {
            HStack {
                HudLabel("Body composition")
                Spacer()
                HudLabel(i.biaDate.map { "Last · " + $0.formatted(.dateTime.day().month(.twoDigits)) } ?? "Not measured")
            }
            HStack {
                StatCell(label: "Body fat", value: i.bia?["fat_pct"].map { Fmt.one($0) + "%" } ?? "--")
                StatCell(label: "Muscle", value: i.bia?["smm_kg"].map { Fmt.one($0) + " kg" } ?? "--")
                StatCell(label: "Water", value: i.bia?["tbw_kg"].map { Fmt.one($0) + " L" } ?? "--")
            }
            HStack {
                StatCell(label: "Fat mass", value: i.bia?["fat_kg"].map { Fmt.one($0) + " kg" } ?? "--")
                StatCell(label: "Lean mass", value: i.bia?["ffm_kg"].map { Fmt.one($0) + " kg" } ?? "--")
                StatCell(label: "BMR", value: i.bia?["bmr"].map { Fmt.int($0) + " kcal" } ?? "--")
            }
            Text("Measured on the watch: swipe to Measure, tap Body, then rest your middle and ring fingers on the two side keys for 15 seconds. Uses your height, weight, age and sex from Setup.")
                .font(Hud.sans(12)).foregroundStyle(Hud.muted)
        }
        .hudPanel(brackets: false)
    }
}
