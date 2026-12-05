import Foundation

/// saswatch's own scores, computed from raw watch data. These are estimates built
/// from published methods (cited per function), not Samsung's numbers and not a
/// medical measurement. All functions are pure (arrays in, numbers out), so they're
/// unit-tested without a watch.
enum Analytics {
    struct Point: Equatable { let t: Date; let v: Double }

    // MARK: profile-derived

    /// Tanaka et al. 2001: HRmax ≈ 208 − 0.7 × age. Used unless the user sets their own.
    static func maxHR(age: Int, override: Int?) -> Double {
        if let o = override, o > 100 { return Double(o) }
        return 208 - 0.7 * Double(age)
    }

    // MARK: resting heart rate

    /// Resting HR for a stretch of samples: the 5th percentile, which ignores
    /// sensor glitches but tracks the true quiet floor (sleep or calm sitting).
    static func restingHR(_ hr: [Point]) -> Double? {
        let v = hr.map(\.v).filter { $0 >= 30 && $0 <= 200 }.sorted()
        guard v.count >= 20 else { return nil }
        return v[Int(Double(v.count - 1) * 0.05)]
    }

    // MARK: sleep

    struct SleepWindow: Equatable { let start: Date; let end: Date; let fromWatch: Bool
        var duration: TimeInterval { end.timeIntervalSince(start) } }

    enum Stage: Int, CaseIterable { case awake = 0, rem = 1, light = 2, deep = 3
        var label: String { ["AWAKE", "REM", "LIGHT", "DEEP"][rawValue] } }

    struct Epoch: Equatable { let start: Date; let stage: Stage }

    /// Main sleep for the night ending on `morning`'s date. Prefers the watch's own
    /// ASLEEP detection (Health Services activity state); otherwise falls back to
    /// the longest quiet stretch of low heart rate between 20:00 and 13:00.
    static func sleepWindow(morning: Date, events: [(Date, String)], hr: [Point], cal: Calendar = .current) -> SleepWindow? {
        let day = cal.startOfDay(for: morning)
        let from = day.addingTimeInterval(-4 * 3600)  // 20:00 the evening before
        let to = day.addingTimeInterval(13 * 3600)     // 13:00
        // 1) Watch-detected: ASLEEP → next non-ASLEEP. Join naps separated by < 45 min.
        var spans: [(Date, Date)] = []
        let ev = events.sorted { $0.0 < $1.0 }
        for (i, e) in ev.enumerated() where e.1.contains("ASLEEP") {
            let end = ev[(i + 1)...].first { !$0.1.contains("ASLEEP") }?.0 ?? min(to, .now)
            if end > from && e.0 < to { spans.append((max(e.0, from), min(end, to))) }
        }
        if let w = longest(join(spans, gap: 45 * 60)), w.1.timeIntervalSince(w.0) >= 2 * 3600 {
            return SleepWindow(start: w.0, end: w.1, fromWatch: true)
        }
        // 2) Heart-rate fallback: minutes whose 30-min median sits under resting × 1.12.
        let night = hr.filter { $0.t >= from && $0.t <= to }.sorted { $0.t < $1.t }
        guard let rest = restingHR(night), night.count >= 60 else { return nil }
        var quiet: [(Date, Date)] = []
        for (i, p) in night.enumerated() {
            let lo = night[max(0, i - 15)...min(night.count - 1, i + 15)].map(\.v).sorted()
            if lo[lo.count / 2] < rest * 1.12 { quiet.append((p.t, p.t.addingTimeInterval(60))) }
        }
        guard let w = longest(join(quiet, gap: 20 * 60)), w.1.timeIntervalSince(w.0) >= 3 * 3600 else { return nil }
        return SleepWindow(start: w.0, end: w.1, fromWatch: false)
    }

    private static func join(_ spans: [(Date, Date)], gap: TimeInterval) -> [(Date, Date)] {
        var out: [(Date, Date)] = []
        for s in spans.sorted(by: { $0.0 < $1.0 }) {
            if let last = out.last, s.0.timeIntervalSince(last.1) <= gap { out[out.count - 1].1 = max(last.1, s.1) }
            else { out.append(s) }
        }
        return out
    }

    private static func longest(_ spans: [(Date, Date)]) -> (Date, Date)? {
        spans.max { $0.1.timeIntervalSince($0.0) < $1.1.timeIntervalSince($1.0) }
    }

    /// Sleep stages in 5-minute epochs, from heart rate and HRV (RMSSD). Rules follow
    /// the physiology used by consumer wearables (deep = lowest, steadiest HR with high
    /// HRV; REM = higher, irregular HR with low HRV, mostly later in the night; awake =
    /// HR jumps well above the night's level). A rough estimate: it can't see brain waves.
    static func stages(window w: SleepWindow, hr: [Point], rmssd: [Point]) -> [Epoch] {
        let epoch: TimeInterval = 300
        let n = Int(w.duration / epoch)
        guard n > 0 else { return [] }
        var hrE = [Double?](repeating: nil, count: n)
        var hrvE = [Double?](repeating: nil, count: n)
        func bucket(_ pts: [Point], into arr: inout [Double?]) {
            var sums = [Double](repeating: 0, count: n), counts = [Int](repeating: 0, count: n)
            for p in pts {
                let i = Int(p.t.timeIntervalSince(w.start) / epoch)
                if i >= 0 && i < n { sums[i] += p.v; counts[i] += 1 }
            }
            for i in 0..<n where counts[i] > 0 { arr[i] = sums[i] / Double(counts[i]) }
        }
        bucket(hr, into: &hrE)
        bucket(rmssd, into: &hrvE)
        let hrs = hrE.compactMap { $0 }.sorted()
        let hrvs = hrvE.compactMap { $0 }.sorted()
        guard hrs.count >= 6 else { return (0..<n).map { Epoch(start: w.start.addingTimeInterval(Double($0) * epoch), stage: .light) } }
        let hrQ1 = hrs[hrs.count / 4], hrMed = hrs[hrs.count / 2]
        let hrvMed = hrvs.isEmpty ? nil : hrvs[hrvs.count / 2]
        let hrvLow = hrvs.isEmpty ? nil : hrvs[hrvs.count * 2 / 5]
        var out: [Stage] = []
        for i in 0..<n {
            guard let h = hrE[i] else { out.append(out.last ?? .light); continue }
            let v = hrvE[i]
            let late = Double(i) * epoch > 90 * 60
            if h > hrMed * 1.15 { out.append(.awake) }
            else if h <= hrQ1, (v.map({ $0 >= (hrvMed ?? 0) }) ?? true), Double(i) * epoch < w.duration * 0.6 { out.append(.deep) }
            else if late, h >= hrMed, let v, let lo = hrvLow, v <= lo { out.append(.rem) }
            else { out.append(.light) }
        }
        // Smooth single-epoch blips (a lone 5-min "deep" inside light is noise).
        for i in 1..<max(1, n - 1) where out[i - 1] == out[i + 1] && out[i] != out[i - 1] && out[i] != .awake {
            out[i] = out[i - 1]
        }
        return out.enumerated().map { Epoch(start: w.start.addingTimeInterval(Double($0.offset) * epoch), stage: $0.element) }
    }

    struct SleepSummary: Equatable {
        let window: SleepWindow
        let epochs: [Epoch]
        var asleep: TimeInterval { Double(epochs.filter { $0.stage != .awake }.count) * 300 }
        func time(_ s: Stage) -> TimeInterval { Double(epochs.filter { $0.stage == s }.count) * 300 }
        var wakeUps: Int {
            var n = 0
            for i in 1..<max(1, epochs.count) where epochs[i].stage == .awake && epochs[i - 1].stage != .awake { n += 1 }
            return n
        }
        /// 0–100: duration (8 h = full marks) 50 %, deep+REM share 25 %, few wake-ups 25 %.
        var score: Int {
            let dur = min(1, asleep / (8 * 3600)) * 50
            let restorative = asleep > 0 ? min(1, (time(.deep) + time(.rem)) / asleep / 0.45) * 25 : 0
            let calm = max(0, 1 - Double(wakeUps) / 6) * 25
            return Int((dur + restorative + calm).rounded())
        }
    }

    // MARK: stress

    /// Stress 0–100 for each block (default 30 min), from heart rate relative to
    /// resting and HRV relative to the personal baseline: high HR + low HRV = stress.
    /// Blocks inside workouts are left out (exercise isn't stress).
    static func stress(hr: [Point], rmssd: [Point], restHR: Double, maxHR: Double, baselineRMSSD: Double,
                       from: Date, to: Date, block: TimeInterval = 1800, exclude: [(Date, Date)] = []) -> [Point] {
        var out: [Point] = []
        var t = from
        while t < to {
            let e = t.addingTimeInterval(block)
            let inWorkout = exclude.contains { $0.0 < e && $0.1 > t }
            let h = hr.filter { $0.t >= t && $0.t < e }.map(\.v)
            let r = rmssd.filter { $0.t >= t && $0.t < e }.map(\.v)
            if !inWorkout, !h.isEmpty {
                let hrPart = max(0, min(1, (mean(h) - restHR) / max(10, (maxHR - restHR) * 0.5)))
                let hrvPart: Double? = r.isEmpty || baselineRMSSD <= 0 ? nil : max(0, min(1, 1 - mean(r) / baselineRMSSD + 0.25))
                let s = hrvPart.map { 0.55 * $0 + 0.45 * hrPart } ?? hrPart
                out.append(Point(t: t, v: (s * 100).rounded()))
            }
            t = e
        }
        return out
    }

    static func stressLabel(_ v: Double) -> String { v < 26 ? "LOW" : v < 51 ? "MEDIUM" : v < 76 ? "HIGH" : "VERY HIGH" }

    /// Skin-conductance "responses": minutes where conductance jumps above the
    /// preceding 10-minute level by 25 %+ (a phasic EDA response, a sign of arousal).
    static func edaResponses(_ eda: [(Date, Double, Double)]) -> [Point] {
        let s = eda.sorted { $0.0 < $1.0 }
        var out: [Point] = []
        for i in 10..<max(10, s.count) {
            let base = mean(s[(i - 10)..<i].map(\.1))
            guard base > 0 else { continue }
            let rise = (s[i].2 - base) / base
            if rise >= 0.25, out.last.map({ s[i].0.timeIntervalSince($0.t) > 300 }) ?? true {
                out.append(Point(t: s[i].0, v: rise))
            }
        }
        return out
    }

    // MARK: recovery

    struct Recovery: Equatable { let score: Int; let label: String }

    /// 0–100 morning readiness: overnight HRV vs 14-day baseline (biggest weight),
    /// resting HR vs baseline, and sleep score. Same idea as Whoop/Oura readiness.
    static func recovery(nightRMSSD: Double?, baselineRMSSD: Double?, restHR: Double?, baselineRest: Double?, sleepScore: Int?) -> Recovery? {
        var score = 0.0, weight = 0.0
        if let n = nightRMSSD, let b = baselineRMSSD, b > 0 {
            score += 0.5 * max(0, min(100, 60 + (n / b - 1) * 150)); weight += 0.5
        }
        if let r = restHR, let b = baselineRest, b > 0 {
            score += 0.25 * max(0, min(100, 60 + (b - r) * 6)); weight += 0.25
        }
        if let s = sleepScore { score += 0.25 * Double(s); weight += 0.25 }
        guard weight >= 0.5 else { return nil }
        let v = Int((score / weight).rounded())
        return Recovery(score: v, label: v >= 67 ? "READY" : v >= 34 ? "STEADY" : "REST")
    }

    // MARK: zones, load, VO2

    /// Time in each heart-rate zone (Z1 50–60 % … Z5 90 %+ of max). Index 0 = Z1.
    static func zones(_ hr: [Point], maxHR: Double) -> [TimeInterval] {
        var z = [TimeInterval](repeating: 0, count: 5)
        let s = hr.sorted { $0.t < $1.t }
        for (i, p) in s.enumerated() {
            let dt = i + 1 < s.count ? min(300, s[i + 1].t.timeIntervalSince(p.t)) : 60
            let pct = p.v / maxHR
            guard pct >= 0.5 else { continue }
            z[min(4, Int((pct - 0.5) / 0.1))] += dt
        }
        return z
    }

    /// Banister TRIMP for a day: minutes × HR reserve × weighting (male 0.64·e^1.92x,
    /// female 0.86·e^1.67x). Only counts effort above 30 % HR reserve.
    static func trimp(_ hr: [Point], rest: Double, maxHR: Double, female: Bool) -> Double {
        let s = hr.sorted { $0.t < $1.t }
        var total = 0.0
        for (i, p) in s.enumerated() {
            let x = (p.v - rest) / max(1, maxHR - rest)
            guard x > 0.3 else { continue }
            let dtMin = (i + 1 < s.count ? min(300, s[i + 1].t.timeIntervalSince(p.t)) : 60) / 60
            total += dtMin * x * (female ? 0.86 * exp(1.67 * x) : 0.64 * exp(1.92 * x))
        }
        return total
    }

    /// Acute (7-day) vs chronic (28-day) load ratio and its usual reading.
    static func loadStatus(daily: [Double]) -> (ratio: Double?, label: String) {
        guard daily.count >= 7 else { return (nil, "LEARNING") }
        let acute = mean(Array(daily.suffix(7)))
        let chronic = mean(Array(daily.suffix(28)))
        guard chronic > 1 else { return (nil, "LOW") }
        let r = acute / chronic
        return (r, r < 0.8 ? "DETRAINING" : r <= 1.3 ? "OPTIMAL" : r <= 1.5 ? "HIGH" : "OVERREACHING")
    }

    /// VO2 max estimate (ml/kg/min).
    /// - From runs/walks (preferred): ACSM running/walking oxygen cost of the pace,
    ///   scaled by how much of the HR reserve it took (Swain's %HRR ≈ %VO2R).
    /// - Otherwise Uth et al. 2004: 15.3 × HRmax / HRrest.
    static func vo2max(runs: [(speedMps: Double, avgHR: Double, running: Bool)], rest: Double, maxHR: Double) -> (value: Double, fromRuns: Int)? {
        let est: [Double] = runs.compactMap { r in
            let m = r.speedMps * 60 // m/min
            let cost = r.running ? 3.5 + 0.2 * m : 3.5 + 0.1 * m
            let frac = (r.avgHR - rest) / max(1, maxHR - rest)
            guard frac > 0.4, frac < 1.05 else { return nil }
            return 3.5 + (cost - 3.5) / frac
        }
        if !est.isEmpty { return (mean(est.sorted().suffix(5).map { $0 }), est.count) }
        guard rest > 30 else { return nil }
        return (15.3 * maxHR / rest, 0)
    }

    /// ACSM-style fitness band for VO2 max by age and sex (rounded, simplified).
    static func vo2Band(_ v: Double, age: Int, female: Bool) -> Int {
        // Upper bounds of POOR, FAIR, GOOD, EXCELLENT for men 30–39; shifted by age/sex.
        let base: [Double] = [34, 38, 42, 48]
        let shift = Double(max(-2, min(4, (age - 35) / 10))) * -3 + (female ? -6 : 0)
        let b = base.map { $0 + shift }
        return b.firstIndex { v < $0 } ?? 4
    }

    static func mean(_ v: [Double]) -> Double { v.isEmpty ? 0 : v.reduce(0, +) / Double(v.count) }
}
