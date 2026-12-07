import Charts
import MapKit
import SwiftUI

/// One workout: route map coloured by heart rate, stats grid, HR + pace chart.
struct WorkoutView: View {
    let workout: Workout

    private struct RoutePt { let t: Date; let c: CLLocationCoordinate2D; let alt: Double }

    var body: some View {
        let route = decodeRoute()
        let hr = decodeHR()
        let secs = workout.end.timeIntervalSince(workout.start)
        HudScreen(title: WorkoutKind(workout.type).title) {
            HudLabel(workout.start.formatted(.dateTime.weekday(.abbreviated).day().month(.twoDigits).hour().minute()))
                .frame(maxWidth: .infinity)
            if route.count > 1 {
                Map(initialPosition: .automatic, interactionModes: [.zoom, .pan]) {
                    ForEach(segments(route, hr), id: \.0) { seg in
                        MapPolyline(coordinates: seg.1).stroke(seg.2, lineWidth: 5)
                    }
                    Annotation("", coordinate: route[0].c) {
                        Circle().stroke(Hud.orangeHi, lineWidth: 2).background(Circle().fill(.black)).frame(width: 12, height: 12)
                    }
                }
                .mapStyle(.standard(elevation: .flat, emphasis: .muted, pointsOfInterest: .excludingAll))
                .colorScheme(.dark)
                .frame(height: 220)
                .clipShape(RoundedRectangle(cornerRadius: 4))
                .overlay(alignment: .bottomLeading) { HudLabel("Bright = higher HR", size: 8).padding(8) }
                .overlay { Brackets().stroke(Hud.orange, lineWidth: 1.5) }
            }
            let pace: String = {
                guard let d = workout.distanceM, d > 50 else { return "--" }
                let s = secs / (d / 1000)
                return String(format: "%d:%02d", Int(s) / 60, Int(s) % 60)
            }()
            Grid(horizontalSpacing: 0, verticalSpacing: 0) {
                GridRow {
                    cell("Distance", workout.distanceM.map { Fmt.one($0 / 1000) + " km" } ?? "--")
                    cell("Time", Fmt.hm(secs))
                    cell("Pace /km", pace)
                }
                GridRow {
                    cell("Avg HR", Fmt.int(workout.avgHR), accent: true)
                    cell("Elev +", workout.elevGainM.map { Fmt.int($0) + " m" } ?? "--")
                    cell("kcal", Fmt.int(workout.kcal))
                }
            }
            .overlay(RoundedRectangle(cornerRadius: 4).stroke(Hud.line))
            if !hr.isEmpty {
                VStack(alignment: .leading, spacing: 8) {
                    HudLabel("Heart rate")
                    Chart(hr, id: \.t) { p in
                        LineMark(x: .value("t", p.t), y: .value("bpm", p.v))
                            .foregroundStyle(Hud.orange).interpolationMethod(.monotone)
                    }
                    .chartYScale(domain: .automatic(includesZero: false))
                    .chartXAxis(.hidden)
                    .chartYAxis { AxisMarks { _ in AxisGridLine().foregroundStyle(Hud.track); AxisValueLabel().font(Hud.mono(8)).foregroundStyle(Hud.muted) } }
                    .frame(height: 120)
                }
                .hudPanel()
            }
        }
    }

    private func cell(_ l: String, _ v: String, accent: Bool = false) -> some View {
        VStack(alignment: .leading, spacing: 4) {
            HudLabel(l, size: 9)
            Text(v).font(Hud.mono(18, .medium)).foregroundStyle(accent ? Hud.orangeHi : Hud.text).lineLimit(1).minimumScaleFactor(0.7)
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding(12)
        .overlay(Rectangle().stroke(Hud.line, lineWidth: 0.5))
    }

    private func decodeRoute() -> [RoutePt] {
        guard let d = workout.route, let a = try? JSONSerialization.jsonObject(with: d) as? [[Double]] else { return [] }
        return a.compactMap { p in
            p.count >= 3 ? RoutePt(t: Date(timeIntervalSince1970: p[0] / 1000),
                                   c: CLLocationCoordinate2D(latitude: p[1], longitude: p[2]),
                                   alt: p.count > 3 ? p[3] : 0) : nil
        }
    }

    private func decodeHR() -> [Analytics.Point] {
        guard let d = workout.hrSeries, let a = try? JSONSerialization.jsonObject(with: d) as? [[Double]] else { return [] }
        return a.compactMap { $0.count >= 2 ? Analytics.Point(t: Date(timeIntervalSince1970: $0[0] / 1000), v: $0[1]) : nil }
    }

    /// Splits the route into short pieces, each coloured by the heart rate at that time.
    private func segments(_ r: [RoutePt], _ hr: [Analytics.Point]) -> [(Int, [CLLocationCoordinate2D], Color)] {
        let lo = hr.map(\.v).min() ?? 0, hi = hr.map(\.v).max() ?? 1
        var out: [(Int, [CLLocationCoordinate2D], Color)] = []
        let step = max(1, r.count / 60)
        var i = 0
        while i < r.count - 1 {
            let j = min(r.count - 1, i + step)
            let h = hr.min { abs($0.t.timeIntervalSince(r[i].t)) < abs($1.t.timeIntervalSince(r[i].t)) }?.v ?? lo
            let f = hi > lo ? (h - lo) / (hi - lo) : 0.5
            out.append((i, r[i...j].map(\.c), Hud.orange.opacity(0.25 + 0.75 * f)))
            i = j
        }
        return out
    }
}
