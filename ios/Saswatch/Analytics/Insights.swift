import Foundation
import Observation
import SwiftData

/// Turns raw rows into what the screens show. Recomputed after each sync and when
/// the app opens. Finished days are cached (like materialized views), so trends over
/// 90 days don't re-scan every heart-rate sample each time.
@MainActor
@Observable
final class Insights {
    typealias P = Analytics.Point

    struct DayStats: Codable, Equatable {
        var day: Date
        var restHR: Double?
        var nightRMSSD: Double?
        var sleepSec: Double?
        var sleepScore: Int?
        var steps: Double?
        var stressAvg: Double?
        var trimp: Double
        var skinNight: Double?
        var recovery: Int?
        var zones: [Double]
    }

    // Today
    private(set) var hrLatest: P?
    private(set) var hrToday: [P] = []
    private(set) var steps: Double = 0
    private(set) var restHR: Double?
    private(set) var sleep: Analytics.SleepSummary?
    private(set) var stressToday: [P] = []
    private(set) var edaToday: [P] = []
    private(set) var recovery: Analytics.Recovery?
    private(set) var recoveryDelta: Int?
    // Body
    private(set) var nightRMSSD: Double?
    private(set) var baselineRMSSD: Double?
    private(set) var skinDelta: Double?
    private(set) var spo2Night: (avg: Double, low: Double, at: Date)?
    /// Most recent SpO2 reading of any kind (tap-to-measure or overnight).
    private(set) var spo2Last: (value: Double, at: Date)?
    private(set) var bia: [String: Double]?
    private(set) var biaDate: Date?
    // History (oldest first, up to 90 days, today last)
    private(set) var days: [DayStats] = []
    // Fitness
    private(set) var vo2: (value: Double, fromRuns: Int)?
    private(set) var vo2History: [P] = []
    private(set) var zones7d: [TimeInterval] = Array(repeating: 0, count: 5)
    private(set) var load: (ratio: Double?, label: String) = (nil, "LEARNING")
    private(set) var lastWorkout: Workout?
    private(set) var updated: Date?

    private var cache: [String: DayStats] = [:]
    private let cacheKey = "insights.days.v1"
    private let cal = Calendar.current

    init() {
        if let d = UserDefaults.standard.data(forKey: cacheKey),
           let c = try? JSONDecoder().decode([String: DayStats].self, from: d) { cache = c }
    }

    func refresh(_ ctx: ModelContext, profile: Profile) {
        let now = Date.now
        let today = cal.startOfDay(for: now)
        let maxHR = profile.maxHR

        // ---- history: finished days from cache, recompute today + yesterday
        var out: [DayStats] = []
        for back in stride(from: 89, through: 0, by: -1) {
            let day = cal.date(byAdding: .day, value: -back, to: today)!
            let k = key(day)
            if back >= 2, let c = cache[k] { out.append(c); continue }
            guard let s = dayStats(day, ctx: ctx, profile: profile, history: out) else { continue }
            if back >= 2 { cache[k] = s }
            out.append(s)
        }
        days = out
        if let d = try? JSONEncoder().encode(cache) { UserDefaults.standard.set(d, forKey: cacheKey) }

        // ---- baselines (previous 14 days, excluding today)
        let prior = out.filter { $0.day < today }.suffix(14)
        baselineRMSSD = avg(prior.compactMap(\.nightRMSSD))
        let baseRest = avg(prior.compactMap(\.restHR))

        // ---- today
        hrToday = hr(ctx, from: today, to: now)
        hrLatest = hrToday.last
        let t = out.last { $0.day == today }
        restHR = t?.restHR ?? Analytics.restingHR(hrToday)
        steps = t?.steps ?? 0
        sleep = sleepSummary(ending: today, ctx: ctx)
        nightRMSSD = t?.nightRMSSD
        let rest = restHR ?? baseRest ?? 60
        stressToday = Analytics.stress(hr: hrToday, rmssd: rmssd(ctx, from: today, to: now), restHR: rest, maxHR: maxHR,
                                       baselineRMSSD: baselineRMSSD ?? 40, from: today, to: now,
                                       exclude: workouts(ctx, from: today, to: now).map { ($0.start, $0.end) })
        edaToday = Analytics.edaResponses(eda(ctx, from: today, to: now))
        recovery = Analytics.recovery(nightRMSSD: nightRMSSD, baselineRMSSD: baselineRMSSD, restHR: t?.restHR,
                                      baselineRest: baseRest, sleepScore: sleep?.score)
        let prevRec = prior.suffix(7).compactMap(\.recovery)
        recoveryDelta = recovery.flatMap { r in prevRec.isEmpty ? nil : r.score - Int(Analytics.mean(prevRec.map(Double.init)).rounded()) }

        // ---- body
        let skinPrior = avg(prior.compactMap(\.skinNight))
        skinDelta = zip2(t?.skinNight, skinPrior).map { $0 - $1 }
        let spots = (try? ctx.fetch(FetchDescriptor<SpotCheck>(sortBy: [SortDescriptor(\.ts, order: .reverse)]))) ?? []
        let night = today.addingTimeInterval(-6 * 3600)
        let spo2s = spots.filter { $0.kind == "spo2" }.compactMap { s -> (Date, Double, Bool)? in
            guard let o = try? JSONSerialization.jsonObject(with: s.json) as? [String: Any],
                  let v = (o["v"] as? NSNumber)?.doubleValue else { return nil }
            return (s.ts, v, (o["auto"] as? Bool) ?? false)
        }
        spo2Last = spo2s.first.map { ($0.1, $0.0) }
        // Night = the watch's automatic readings while you slept (not daytime spot checks).
        let sp = spo2s.filter { $0.2 && $0.0 >= night }.map { ($0.0, $0.1) }
        if let low = sp.min(by: { $0.1 < $1.1 }) { spo2Night = (Analytics.mean(sp.map(\.1)), low.1, low.0) } else { spo2Night = nil }
        if let b = spots.first(where: { $0.kind == "bia" }), let o = try? JSONSerialization.jsonObject(with: b.json) as? [String: Any] {
            bia = o.compactMapValues { ($0 as? NSNumber)?.doubleValue }; biaDate = b.ts
        }

        // ---- fitness
        let ws = workouts(ctx, from: today.addingTimeInterval(-90 * 86400), to: now)
        lastWorkout = ws.last { $0.end.timeIntervalSince($0.start) >= 300 }
        let runs = ws.compactMap { w -> (Double, Double, Bool, Date)? in
            let k = WorkoutKind(w.type)
            guard k.isRunOrWalk, let d = w.distanceM, let hr = w.avgHR, d > 500 else { return nil }
            let secs = w.end.timeIntervalSince(w.start)
            return secs > 300 ? (d / secs, hr, k.raw.hasPrefix("RUNNING"), w.start) : nil
        }
        let restBase = baseRest ?? rest
        vo2 = Analytics.vo2max(runs: runs.map { ($0.0, $0.1, $0.2) }, rest: restBase, maxHR: maxHR)
        vo2History = stride(from: 12, through: 0, by: -1).compactMap { wk -> P? in
            let end = cal.date(byAdding: .day, value: -7 * wk, to: now)!
            let r = runs.filter { $0.3 <= end && $0.3 > end.addingTimeInterval(-42 * 86400) }
            let restW = avg(out.filter { $0.day <= end }.suffix(14).compactMap(\.restHR)) ?? restBase
            return Analytics.vo2max(runs: r.map { ($0.0, $0.1, $0.2) }, rest: restW, maxHR: maxHR).map { P(t: end, v: $0.value) }
        }
        zones7d = out.suffix(7).reduce(into: Array(repeating: 0, count: 5)) { acc, d in
            for i in 0..<5 where i < d.zones.count { acc[i] += d.zones[i] }
        }
        load = Analytics.loadStatus(daily: out.map(\.trimp))
        updated = now
    }

    // MARK: per-day stats

    private func dayStats(_ day: Date, ctx: ModelContext, profile: Profile, history: [DayStats]) -> DayStats? {
        let end = min(day.addingTimeInterval(86400), .now)
        let h = hr(ctx, from: day, to: end)
        let stepRow = try? ctx.fetch(FetchDescriptor<DailyTotal>(predicate: #Predicate { $0.kind == "steps" && $0.day == day })).first
        let s = sleepSummary(ending: day, ctx: ctx)
        guard !h.isEmpty || stepRow != nil || s != nil else { return nil }
        let rest = Analytics.restingHR(s.map { w in h.filter { $0.t >= w.window.start && $0.t <= w.window.end } } ?? h)
            ?? Analytics.restingHR(h)
        let nightR: Double? = s.flatMap { w in avg(rmssd(ctx, from: w.window.start, to: w.window.end).map(\.v)) }
        let skin: Double? = s.flatMap { w in avg(skinTemps(ctx, from: w.window.start, to: w.window.end)) }
        let maxHR = profile.maxHR
        let base = avg(history.suffix(14).compactMap(\.nightRMSSD))
        let stress = Analytics.stress(hr: h, rmssd: rmssd(ctx, from: day, to: end), restHR: rest ?? 60, maxHR: maxHR,
                                      baselineRMSSD: base ?? 40, from: day, to: end,
                                      exclude: workouts(ctx, from: day, to: end).map { ($0.start, $0.end) })
        let rec = Analytics.recovery(nightRMSSD: nightR, baselineRMSSD: base, restHR: rest,
                                     baselineRest: avg(history.suffix(14).compactMap(\.restHR)), sleepScore: s?.score)
        return DayStats(day: day, restHR: rest, nightRMSSD: nightR, sleepSec: s?.asleep, sleepScore: s?.score,
                        steps: stepRow?.value, stressAvg: stress.isEmpty ? nil : Analytics.mean(stress.map(\.v)),
                        trimp: Analytics.trimp(h, rest: rest ?? 60, maxHR: maxHR, female: profile.female),
                        skinNight: skin, recovery: rec?.score, zones: Analytics.zones(h, maxHR: maxHR))
    }

    func sleepSummary(ending day: Date, ctx: ModelContext) -> Analytics.SleepSummary? {
        let from = day.addingTimeInterval(-6 * 3600), to = day.addingTimeInterval(14 * 3600)
        let evs = (try? ctx.fetch(FetchDescriptor<ActivityEvent>(predicate: #Predicate { $0.ts >= from && $0.ts <= to },
                                                                  sortBy: [SortDescriptor(\.ts)]))) ?? []
        let h = hr(ctx, from: from, to: to)
        guard let w = Analytics.sleepWindow(morning: day, events: evs.map { ($0.ts, $0.state) }, hr: h) else { return nil }
        let ep = Analytics.stages(window: w, hr: h.filter { $0.t >= w.start && $0.t <= w.end },
                                  rmssd: rmssd(ctx, from: w.start, to: w.end))
        return Analytics.SleepSummary(window: w, epochs: ep)
    }

    // MARK: queries (public ones are used by the detail screens)

    func hr(_ ctx: ModelContext, from: Date, to: Date) -> [P] {
        let rows = (try? ctx.fetch(FetchDescriptor<HRSample>(predicate: #Predicate { $0.ts >= from && $0.ts < to },
                                                              sortBy: [SortDescriptor(\.ts)]))) ?? []
        return rows.map { P(t: $0.ts, v: $0.bpm) }
    }

    func rmssd(_ ctx: ModelContext, from: Date, to: Date) -> [P] {
        let rows = (try? ctx.fetch(FetchDescriptor<IBIMinute>(predicate: #Predicate { $0.ts >= from && $0.ts < to },
                                                               sortBy: [SortDescriptor(\.ts)]))) ?? []
        return rows.compactMap { r in r.rmssd.map { P(t: r.ts, v: $0) } }
    }

    func eda(_ ctx: ModelContext, from: Date, to: Date) -> [(Date, Double, Double)] {
        let rows = (try? ctx.fetch(FetchDescriptor<EDAMinute>(predicate: #Predicate { $0.ts >= from && $0.ts < to },
                                                               sortBy: [SortDescriptor(\.ts)]))) ?? []
        return rows.map { ($0.ts, $0.mean, $0.high) }
    }

    func skinTemps(_ ctx: ModelContext, from: Date, to: Date) -> [Double] {
        let rows = (try? ctx.fetch(FetchDescriptor<SkinTemp>(predicate: #Predicate { $0.ts >= from && $0.ts < to }))) ?? []
        return rows.map(\.celsius).filter { $0 > 25 && $0 < 42 }
    }

    func workouts(_ ctx: ModelContext, from: Date, to: Date) -> [Workout] {
        (try? ctx.fetch(FetchDescriptor<Workout>(predicate: #Predicate { $0.start >= from && $0.start < to },
                                                  sortBy: [SortDescriptor(\.start)]))) ?? []
    }

    func stressFor(day: Date, ctx: ModelContext, profile: Profile) -> [P] {
        let end = min(day.addingTimeInterval(86400), .now)
        let h = hr(ctx, from: day, to: end)
        return Analytics.stress(hr: h, rmssd: rmssd(ctx, from: day, to: end),
                                restHR: days.first { $0.day == day }?.restHR ?? restHR ?? 60,
                                maxHR: profile.maxHR, baselineRMSSD: baselineRMSSD ?? 40, from: day, to: end,
                                exclude: workouts(ctx, from: day, to: end).map { ($0.start, $0.end) })
    }

    private func key(_ d: Date) -> String { d.formatted(.iso8601.year().month().day()) }
    private func avg(_ v: [Double]) -> Double? { v.isEmpty ? nil : Analytics.mean(v) }
    private func zip2(_ a: Double?, _ b: Double?) -> (Double, Double)? { if let a, let b { return (a, b) }; return nil }
}
