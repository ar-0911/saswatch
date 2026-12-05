import CoreLocation
import Foundation
import HealthKit
import SwiftData

/// Copies watch readings into Apple Health. Only what Apple Health has a correct
/// home for: heart rate, steps, SpO2, body fat / lean mass, workouts with routes.
/// HRV is NOT written: the watch measures RMSSD, Apple Health only stores SDNN, and
/// writing one as the other would be wrong. It stays in our app.
@MainActor
final class HealthKitWriter {
    let store = HKHealthStore()
    private var available: Bool { HKHealthStore.isHealthDataAvailable() }
    private let defaults = UserDefaults.standard

    private var writeTypes: Set<HKSampleType> {
        [HKQuantityType(.heartRate), HKQuantityType(.stepCount), HKQuantityType(.oxygenSaturation),
         HKQuantityType(.bodyFatPercentage), HKQuantityType(.leanBodyMass), HKWorkoutType.workoutType(),
         HKSeriesType.workoutRoute()]
    }

    var enabled: Bool {
        get { defaults.bool(forKey: "health.enabled") }
        set { defaults.set(newValue, forKey: "health.enabled") }
    }

    func requestAccess() async -> Bool {
        guard available else { return false }
        do {
            try await store.requestAuthorization(toShare: writeTypes, read: [HKQuantityType(.heartRate)])
            enabled = true
            return true
        } catch {
            return false
        }
    }

    /// Write everything new since the last run. Safe to call often.
    func export(_ ctx: ModelContext) async {
        guard available, enabled else { return }
        await exportHeartRate(ctx)
        await exportSteps(ctx)
        await exportSpotChecks(ctx)
        await exportWorkouts(ctx)
        try? ctx.save()
    }

    private func exportHeartRate(_ ctx: ModelContext) async {
        let since = defaults.object(forKey: "health.hr.until") as? Date ?? .distantPast
        var d = FetchDescriptor<HRSample>(predicate: #Predicate { $0.ts > since }, sortBy: [SortDescriptor(\.ts)])
        d.fetchLimit = 5000
        guard let rows = try? ctx.fetch(d), let last = rows.last else { return }
        let unit = HKUnit.count().unitDivided(by: .minute())
        let samples = rows.map {
            HKQuantitySample(type: HKQuantityType(.heartRate), quantity: HKQuantity(unit: unit, doubleValue: $0.bpm),
                             start: $0.ts, end: $0.ts, metadata: [HKMetadataKeyWasUserEntered: false])
        }
        if (try? await store.save(samples)) != nil { defaults.set(last.ts, forKey: "health.hr.until") }
    }

    private func exportSteps(_ ctx: ModelContext) async {
        let rows = (try? ctx.fetch(FetchDescriptor<DailyTotal>(predicate: #Predicate { $0.kind == "steps" }))) ?? []
        for r in rows where r.value > r.writtenToHealth {
            // Write the steps added since our last write, as one sample ending at the latest reading.
            let delta = r.value - r.writtenToHealth
            let start = max(r.day, (defaults.object(forKey: "health.steps.\(r.key)") as? Date) ?? r.day)
            let end = max(start, r.updated)
            let s = HKQuantitySample(type: HKQuantityType(.stepCount), quantity: HKQuantity(unit: .count(), doubleValue: delta),
                                     start: start, end: end)
            if (try? await store.save(s)) != nil {
                r.writtenToHealth = r.value
                defaults.set(end, forKey: "health.steps.\(r.key)")
            }
        }
    }

    private func exportSpotChecks(_ ctx: ModelContext) async {
        let since = defaults.object(forKey: "health.spot.until") as? Date ?? .distantPast
        let rows = (try? ctx.fetch(FetchDescriptor<SpotCheck>(predicate: #Predicate { $0.ts > since }, sortBy: [SortDescriptor(\.ts)]))) ?? []
        guard let last = rows.last else { return }
        var out: [HKSample] = []
        for r in rows {
            guard let o = try? JSONSerialization.jsonObject(with: r.json) as? [String: Any] else { continue }
            if r.kind == "spo2", let v = (o["v"] as? NSNumber)?.doubleValue, v > 50 {
                out.append(HKQuantitySample(type: HKQuantityType(.oxygenSaturation),
                                            quantity: HKQuantity(unit: .percent(), doubleValue: v / 100), start: r.ts, end: r.ts))
            }
            if r.kind == "bia" {
                if let fat = (o["fat_pct"] as? NSNumber)?.doubleValue {
                    out.append(HKQuantitySample(type: HKQuantityType(.bodyFatPercentage),
                                                quantity: HKQuantity(unit: .percent(), doubleValue: fat / 100), start: r.ts, end: r.ts))
                }
                if let lean = (o["ffm_kg"] as? NSNumber)?.doubleValue {
                    out.append(HKQuantitySample(type: HKQuantityType(.leanBodyMass),
                                                quantity: HKQuantity(unit: .gramUnit(with: .kilo), doubleValue: lean), start: r.ts, end: r.ts))
                }
            }
        }
        var saved = out.isEmpty
        if !saved { saved = (try? await store.save(out)) != nil }
        if saved { defaults.set(last.ts, forKey: "health.spot.until") }
    }

    private func exportWorkouts(_ ctx: ModelContext) async {
        let rows = (try? ctx.fetch(FetchDescriptor<Workout>(predicate: #Predicate { !$0.savedToHealth }))) ?? []
        for w in rows where w.end.timeIntervalSince(w.start) >= 60 {
            let config = HKWorkoutConfiguration()
            config.activityType = WorkoutKind(w.type).hkType
            config.locationType = w.route == nil ? .unknown : .outdoor
            let builder = HKWorkoutBuilder(healthStore: store, configuration: config, device: .local())
            do {
                try await builder.beginCollection(at: w.start)
                var samples: [HKSample] = []
                if let km = w.distanceM, km > 0 {
                    samples.append(HKQuantitySample(type: WorkoutKind(w.type).distanceType,
                                                    quantity: HKQuantity(unit: .meter(), doubleValue: km), start: w.start, end: w.end))
                }
                if let kcal = w.kcal, kcal > 0 {
                    samples.append(HKQuantitySample(type: HKQuantityType(.activeEnergyBurned),
                                                    quantity: HKQuantity(unit: .kilocalorie(), doubleValue: kcal), start: w.start, end: w.end))
                }
                if !samples.isEmpty { try await builder.addSamples(samples) }
                try await builder.endCollection(at: w.end)
                guard let workout = try await builder.finishWorkout() else { continue }
                if let route = w.route, let pts = try? JSONSerialization.jsonObject(with: route) as? [[Double]], !pts.isEmpty {
                    let rb = HKWorkoutRouteBuilder(healthStore: store, device: .local())
                    let locs = pts.compactMap { p -> CLLocation? in
                        guard p.count >= 3 else { return nil }
                        return CLLocation(coordinate: CLLocationCoordinate2D(latitude: p[1], longitude: p[2]),
                                          altitude: p.count > 3 ? p[3] : 0, horizontalAccuracy: 10, verticalAccuracy: 10,
                                          timestamp: Date(timeIntervalSince1970: p[0] / 1000))
                    }
                    try await rb.insertRouteData(locs)
                    _ = try await rb.finishRoute(with: workout, metadata: nil)
                }
                w.savedToHealth = true
            } catch {
                // Leave it unsaved; next export tries again.
            }
        }
    }
}

/// Maps the watch's exercise type names (Health Services ExerciseType) to Apple's.
struct WorkoutKind {
    let raw: String
    init(_ raw: String) { self.raw = raw.uppercased() }
    var hkType: HKWorkoutActivityType {
        switch raw {
        case "RUNNING", "RUNNING_TREADMILL": return .running
        case "WALKING": return .walking
        case "HIKING": return .hiking
        case "BIKING", "BIKING_STATIONARY": return .cycling
        case "SWIMMING_POOL", "SWIMMING_OPEN_WATER": return .swimming
        case "WEIGHTLIFTING", "STRENGTH_TRAINING": return .traditionalStrengthTraining
        case "YOGA": return .yoga
        case "HIGH_INTENSITY_INTERVAL_TRAINING": return .highIntensityIntervalTraining
        default: return .other
        }
    }
    var distanceType: HKQuantityType {
        switch hkType {
        case .cycling: return HKQuantityType(.distanceCycling)
        case .swimming: return HKQuantityType(.distanceSwimming)
        default: return HKQuantityType(.distanceWalkingRunning)
        }
    }
    var title: String {
        switch raw {
        case "RUNNING": return "Outdoor run"
        case "RUNNING_TREADMILL": return "Treadmill run"
        case "WALKING": return "Walk"
        case "HIKING": return "Hike"
        case "BIKING": return "Ride"
        default: return raw.replacingOccurrences(of: "_", with: " ").capitalized
        }
    }
    var isRunOrWalk: Bool { ["RUNNING", "WALKING", "HIKING", "RUNNING_TREADMILL"].contains(raw) }
}
