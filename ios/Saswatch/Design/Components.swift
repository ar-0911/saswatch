import Charts
import SwiftUI

/// Thin glowing line chart for cards (no axes).
struct Sparkline: View {
    let points: [Analytics.Point]
    var color: Color = Hud.orange
    var body: some View {
        Chart(points, id: \.t) { p in
            LineMark(x: .value("t", p.t), y: .value("v", p.v))
                .foregroundStyle(color)
                .lineStyle(StrokeStyle(lineWidth: 2))
                .interpolationMethod(.monotone)
        }
        .chartXAxis(.hidden)
        .chartYAxis(.hidden)
        .chartYScale(domain: .automatic(includesZero: false))
        .shadow(color: color.opacity(0.6), radius: 4)
    }
}

/// Segmented ring (the recovery dial): dashes, the filled part glows orange.
struct SegmentRing: View {
    let fraction: Double
    var lineWidth: CGFloat = 10
    var body: some View {
        ZStack {
            Circle().trim(from: 0, to: 1)
                .stroke(Hud.track, style: StrokeStyle(lineWidth: lineWidth, dash: [3, 2]))
            Circle().trim(from: 0, to: max(0, min(1, fraction)))
                .stroke(Hud.orange, style: StrokeStyle(lineWidth: lineWidth, dash: [3, 2]))
                .shadow(color: Hud.orange.opacity(0.8), radius: 6)
            Circle().inset(by: lineWidth + 6).stroke(Hud.line2, lineWidth: 1)
        }
        .rotationEffect(.degrees(-90))
    }
}

/// Horizontal progress bar with glow.
struct GlowBar: View {
    let fraction: Double
    var height: CGFloat = 6
    var body: some View {
        GeometryReader { g in
            ZStack(alignment: .leading) {
                Capsule().fill(Hud.track)
                Capsule().fill(Hud.orange)
                    .frame(width: g.size.width * max(0, min(1, fraction)))
                    .shadow(color: Hud.orange.opacity(0.6), radius: 4)
            }
        }
        .frame(height: height)
    }
}

/// Mini hypnogram for cards and the sleep screen.
struct Hypnogram: View {
    let epochs: [Analytics.Epoch]
    var showLabels = false
    var body: some View {
        Chart {
            ForEach(Array(epochs.enumerated()), id: \.offset) { _, e in
                RectangleMark(xStart: .value("s", e.start), xEnd: .value("e", e.start.addingTimeInterval(300)),
                              yStart: .value("lo", Double(e.stage.rawValue) - 0.35), yEnd: .value("hi", Double(e.stage.rawValue) + 0.35))
                    .foregroundStyle(color(e.stage))
            }
        }
        .chartYScale(domain: -0.5...3.5)
        .chartYAxis {
            AxisMarks(values: [0, 1, 2, 3]) { v in
                AxisGridLine().foregroundStyle(Hud.track)
                AxisValueLabel { Text(Analytics.Stage(rawValue: v.as(Int.self) ?? 0)?.label ?? "").font(Hud.mono(8)).foregroundStyle(Hud.muted) }
            }
        }
        .chartYAxis(showLabels ? .visible : .hidden)
        .chartXAxis(showLabels ? .automatic : .hidden)
    }

    private func color(_ s: Analytics.Stage) -> Color {
        switch s {
        case .awake: return Hud.dim
        case .rem: return Hud.orangeHi
        case .light: return Hud.orangeMid
        case .deep: return Hud.orange
        }
    }
}

/// Small "label / value" cell used in stat rows.
struct StatCell: View {
    let label: String
    let value: String
    var accent = false
    var body: some View {
        VStack(alignment: .leading, spacing: 3) {
            HudLabel(label, size: 9)
            Text(value).font(Hud.mono(16, .medium)).foregroundStyle(accent ? Hud.orangeHi : Hud.text)
        }
        .frame(maxWidth: .infinity, alignment: .leading)
    }
}

/// Status pill like "● LINK · BT · E2E".
struct Pill: View {
    let text: String
    var on = true
    var body: some View {
        HStack(spacing: 6) {
            Circle().fill(on ? Hud.orange : Hud.dim).frame(width: 6, height: 6)
                .shadow(color: on ? Hud.orange : .clear, radius: 4)
            Text(text.uppercased()).font(Hud.mono(9)).tracking(1.4).foregroundStyle(on ? Hud.orangeHi : Hud.muted)
        }
        .padding(.horizontal, 10).frame(height: 24)
        .overlay(Capsule().stroke(on ? Hud.orangeDeep : Hud.line2, lineWidth: 1))
    }
}

/// Segmented control in the HUD style (D / W / M).
struct HudTabs<T: Hashable>: View {
    let options: [(T, String)]
    @Binding var selection: T
    var body: some View {
        HStack(spacing: 0) {
            ForEach(options, id: \.0) { opt in
                Button { selection = opt.0 } label: {
                    Text(opt.1.uppercased()).font(Hud.mono(10)).tracking(1.5)
                        .frame(maxWidth: .infinity, minHeight: 32)
                        .foregroundStyle(selection == opt.0 ? Color.black : Hud.muted)
                        .background(selection == opt.0 ? Hud.orange : Color.clear)
                }
                .buttonStyle(.plain)
            }
        }
        .overlay(RoundedRectangle(cornerRadius: 4).stroke(Hud.line2))
        .clipShape(RoundedRectangle(cornerRadius: 4))
    }
}

struct EmptyHint: View {
    let text: String
    var body: some View {
        Text(text).font(Hud.sans(12)).foregroundStyle(Hud.muted).frame(maxWidth: .infinity, alignment: .leading)
    }
}
