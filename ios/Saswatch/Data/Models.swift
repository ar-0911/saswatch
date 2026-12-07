import Foundation
import SwiftData

// The app's local database (SwiftData = SQLite underneath). One table per kind of
// reading, keyed by time so re-delivered batches don't create duplicates (the watch
// may resend a batch if our "got it" was lost, like at-least-once delivery).

@Model final class HRSample {
    @Attribute(.unique) var ts: Date
    var bpm: Double
    init(ts: Date, bpm: Double) { self.ts = ts; self.bpm = bpm }
}

/// One minute of beat-to-beat data from the Samsung sensor: average HR and RMSSD (HRV).
@Model final class IBIMinute {
    @Attribute(.unique) var ts: Date
    var end: Date
    var hr: Double?
    var rmssd: Double?
    var beats: Int
    init(ts: Date, end: Date, hr: Double?, rmssd: Double?, beats: Int) {
        self.ts = ts; self.end = end; self.hr = hr; self.rmssd = rmssd; self.beats = beats
    }
}

/// One minute of skin conductance (EDA), a stress/arousal signal. Microsiemens.
@Model final class EDAMinute {
    @Attribute(.unique) var ts: Date
    var mean: Double
    var low: Double
    var high: Double
    init(ts: Date, mean: Double, low: Double, high: Double) { self.ts = ts; self.mean = mean; self.low = low; self.high = high }
}

@Model final class SkinTemp {
    @Attribute(.unique) var ts: Date
    var celsius: Double
    init(ts: Date, celsius: Double) { self.ts = ts; self.celsius = celsius }
}

/// Running daily totals from the watch (steps, calories). The watch reports
/// "so far today"; we keep the latest value per day, plus what we already wrote
/// to Apple Health, so only the difference gets written next time.
@Model final class DailyTotal {
    @Attribute(.unique) var key: String // "steps|2026-12-05"
    var kind: String
    var day: Date
    var value: Double
    var updated: Date
    var writtenToHealth: Double
    init(kind: String, day: Date, value: Double, updated: Date) {
        self.key = DailyTotal.key(kind, day); self.kind = kind; self.day = day
        self.value = value; self.updated = updated; self.writtenToHealth = 0
    }
    static func key(_ kind: String, _ day: Date) -> String {
        "\(kind)|\(day.formatted(.iso8601.year().month().day()))"
    }
}

/// Exercise start/stop events from the watch, plus full workouts recorded by our
/// own workout mode (route, pace, heart rate).
@Model final class Workout {
    @Attribute(.unique) var start: Date
    var end: Date
    var type: String
    var distanceM: Double?
    var kcal: Double?
    var avgHR: Double?
    var maxHR: Double?
    var elevGainM: Double?
    /// JSON [[ts, lat, lon, alt], ...]
    var route: Data?
    /// JSON [[ts, bpm], ...]
    var hrSeries: Data?
    var savedToHealth: Bool
    init(start: Date, end: Date, type: String) {
        self.start = start; self.end = end; self.type = type; self.savedToHealth = false
    }
}

/// "User is now exercising / passive / asleep" transitions from Health Services.
/// ASLEEP is the watch's own sleep detection, our main sleep signal.
@Model final class ActivityEvent {
    @Attribute(.unique) var ts: Date
    var state: String
    var exercise: String?
    init(ts: Date, state: String, exercise: String?) { self.ts = ts; self.state = state; self.exercise = exercise }
}

/// On-demand measurements started on the watch: SpO2, body composition (BIA).
@Model final class SpotCheck {
    @Attribute(.unique) var key: String // kind|ts
    var kind: String
    var ts: Date
    var json: Data
    init(kind: String, ts: Date, json: Data) {
        self.key = "\(kind)|\(ts.timeIntervalSince1970)"; self.kind = kind; self.ts = ts; self.json = json
    }
}

enum DBSchema {
    static let models: [any PersistentModel.Type] = [
        HRSample.self, IBIMinute.self, EDAMinute.self, SkinTemp.self, DailyTotal.self, Workout.self, SpotCheck.self, ActivityEvent.self,
    ]
}
