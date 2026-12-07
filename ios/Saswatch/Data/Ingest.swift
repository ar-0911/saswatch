import Foundation
import SwiftData

/// One reading from the watch, decoded from a JSON line. The "t" field says which
/// kind it is (see the watch's PassiveDataService / SamsungSensors / WorkoutSession).
/// Unknown kinds are skipped, so a newer watch app never breaks an older phone app.
enum Record: Equatable {
    case hr(ts: Date, bpm: Double)
    case daily(kind: String, day: Date, end: Date, value: Double)
    case activity(ts: Date, state: String, exercise: String?)
    case ibi(ts: Date, end: Date, hr: Double?, rmssd: Double?, beats: Int)
    case eda(ts: Date, mean: Double, low: Double, high: Double)
    case skin(ts: Date, celsius: Double)
    case workout(start: Date, end: Date, type: String, distanceM: Double?, kcal: Double?,
                 avgHR: Double?, maxHR: Double?, elevGainM: Double?, route: Data?, hr: Data?)
    case spot(kind: String, ts: Date, json: Data)

    static func parse(line: String) -> Record? {
        guard let data = line.data(using: .utf8),
              let o = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
              let t = o["t"] as? String else { return nil }
        func date(_ k: String) -> Date? { (o[k] as? NSNumber).map { Date(timeIntervalSince1970: $0.doubleValue / 1000) } }
        func num(_ k: String) -> Double? { (o[k] as? NSNumber)?.doubleValue }
        func json(_ k: String) -> Data? { o[k].flatMap { try? JSONSerialization.data(withJSONObject: $0) } }
        switch t {
        case "hr":
            guard let ts = date("ts"), let v = num("v"), v > 0 else { return nil }
            return .hr(ts: ts, bpm: v)
        case "steps_daily", "kcal_daily":
            guard date("start") != nil, let end = date("end"), let v = num("v") else { return nil }
            return .daily(kind: t == "steps_daily" ? "steps" : "kcal", day: Calendar.current.startOfDay(for: end), end: end, value: v)
        case "activity":
            guard let ts = date("ts"), let st = o["state"] as? String else { return nil }
            return .activity(ts: ts, state: st, exercise: o["exercise"] as? String)
        case "ibi_min":
            guard let ts = date("ts"), let end = date("end") else { return nil }
            return .ibi(ts: ts, end: end, hr: num("hr"), rmssd: num("rmssd"), beats: (o["n"] as? NSNumber)?.intValue ?? 0)
        case "eda_min":
            guard let ts = date("ts"), let m = num("mean") else { return nil }
            return .eda(ts: ts, mean: m, low: num("min") ?? m, high: num("max") ?? m)
        case "skin_temp":
            guard let ts = date("ts"), let v = num("v") else { return nil }
            return .skin(ts: ts, celsius: v)
        case "workout":
            guard let s = date("start"), let e = date("end") else { return nil }
            return .workout(start: s, end: e, type: o["type"] as? String ?? "OTHER", distanceM: num("dist_m"),
                            kcal: num("kcal"), avgHR: num("avg_hr"), maxHR: num("max_hr"),
                            elevGainM: num("elev_m"), route: json("route"), hr: json("hr_series"))
        case "spo2", "bia":
            guard let ts = date("ts"), let d = try? JSONSerialization.data(withJSONObject: o) else { return nil }
            return .spot(kind: t, ts: ts, json: d)
        default:
            return nil
        }
    }
}

/// Writes decoded records into the database. Re-delivered records overwrite
/// themselves (unique keys), so ingesting the same batch twice is harmless.
@MainActor
enum Ingest {
    struct Result { var records = 0; var skipped = 0; var newest: Date? }

    static func apply(text: String, into ctx: ModelContext) -> Result {
        var r = Result()
        for line in text.split(whereSeparator: \.isNewline) {
            guard let rec = Record.parse(line: String(line)) else { r.skipped += 1; continue }
            r.records += 1
            switch rec {
            case let .hr(ts, bpm):
                ctx.insert(HRSample(ts: ts, bpm: bpm)); r.newest = max(r.newest ?? ts, ts)
            case let .daily(kind, day, end, value):
                let key = DailyTotal.key(kind, day)
                let existing = try? ctx.fetch(FetchDescriptor<DailyTotal>(predicate: #Predicate { $0.key == key })).first
                if let e = existing {
                    if end >= e.updated { e.value = value; e.updated = end }
                } else {
                    ctx.insert(DailyTotal(kind: kind, day: day, value: value, updated: end))
                }
            case let .activity(ts, state, exercise):
                ctx.insert(ActivityEvent(ts: ts, state: state, exercise: exercise))
                // A bare "exercise started/ended" pair from another app (e.g. Samsung Health).
                // Stored as a short workout placeholder; the next non-exercise event closes it.
                if state.contains("EXERCISE"), let ex = exercise {
                    ctx.insert(Workout(start: ts, end: ts, type: ex))
                } else if let open = try? ctx.fetch(openWorkouts()).first {
                    open.end = ts
                }
            case let .ibi(ts, end, hr, rmssd, beats):
                ctx.insert(IBIMinute(ts: ts, end: end, hr: hr, rmssd: rmssd, beats: beats))
                if let hr { ctx.insert(HRSample(ts: ts.addingTimeInterval(30), bpm: hr)) }
            case let .eda(ts, mean, low, high):
                ctx.insert(EDAMinute(ts: ts, mean: mean, low: low, high: high))
            case let .skin(ts, c):
                ctx.insert(SkinTemp(ts: ts, celsius: c))
            case let .workout(start, end, type, dist, kcal, avg, mx, elev, route, hr):
                let w = Workout(start: start, end: end, type: type)
                w.distanceM = dist; w.kcal = kcal; w.avgHR = avg; w.maxHR = mx; w.elevGainM = elev
                w.route = route; w.hrSeries = hr
                ctx.insert(w)
            case let .spot(kind, ts, json):
                ctx.insert(SpotCheck(kind: kind, ts: ts, json: json))
            }
        }
        try? ctx.save()
        return r
    }

    private static func openWorkouts() -> FetchDescriptor<Workout> {
        var d = FetchDescriptor<Workout>(predicate: #Predicate { $0.start == $0.end }, sortBy: [SortDescriptor(\.start, order: .reverse)])
        d.fetchLimit = 1
        return d
    }
}
