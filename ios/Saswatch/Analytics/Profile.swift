import Foundation
import Observation

/// About you: needed for max heart rate, zones, training load and VO2 max.
/// Stored on the phone only (UserDefaults).
@Observable
final class Profile {
    private let d = UserDefaults.standard
    var age: Int { didSet { d.set(age, forKey: "p.age") } }
    var female: Bool { didSet { d.set(female, forKey: "p.female") } }
    var weightKg: Double { didSet { d.set(weightKg, forKey: "p.weight") } }
    var heightCm: Double { didSet { d.set(heightCm, forKey: "p.height") } }
    var stepGoal: Int { didSet { d.set(stepGoal, forKey: "p.steps") } }
    /// 0 = use the age formula.
    var maxHROverride: Int { didSet { d.set(maxHROverride, forKey: "p.maxhr") } }

    init() {
        age = d.object(forKey: "p.age") as? Int ?? 30
        female = d.bool(forKey: "p.female")
        weightKg = d.object(forKey: "p.weight") as? Double ?? 70
        heightCm = d.object(forKey: "p.height") as? Double ?? 172
        stepGoal = d.object(forKey: "p.steps") as? Int ?? 10_000
        maxHROverride = d.integer(forKey: "p.maxhr")
    }

    var maxHR: Double { Analytics.maxHR(age: age, override: maxHROverride == 0 ? nil : maxHROverride) }
}
