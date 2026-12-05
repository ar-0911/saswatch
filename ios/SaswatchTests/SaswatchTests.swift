import XCTest
@testable import Saswatch

final class SealedBoxTests: XCTestCase {
    func testRoundTrip() throws {
        let key = Data((0..<32).map { UInt8($0) })
        let text = #"{"t":"hr","ts":1733390000000,"v":72.0}"# + "\n" + #"{"t":"skin_temp","ts":1733390060000,"end":1733390120000,"v":35.8}"#
        let sealed = try SealedBox.seal(text, key: key)
        XCTAssertTrue(sealed.hasPrefix("v1:"))
        XCTAssertEqual(try SealedBox.open(sealed, key: key), text)
    }

    func testWrongKeyFails() throws {
        let sealed = try SealedBox.seal("hello", key: Data(repeating: 1, count: 32))
        XCTAssertThrowsError(try SealedBox.open(sealed, key: Data(repeating: 2, count: 32)))
    }

    /// Standard CRC-32 check value, so our gzip trailer matches what Java's GZIP expects.
    func testGzipCrc() {
        XCTAssertEqual(SealedBox.crc32(Data("123456789".utf8)), 0xCBF43926)
    }
}

final class RecordTests: XCTestCase {
    func testParsesKnownKinds() {
        XCTAssertEqual(Record.parse(line: #"{"t":"hr","ts":1000,"v":61}"#), .hr(ts: Date(timeIntervalSince1970: 1), bpm: 61))
        if case let .ibi(_, _, hr, rmssd, beats)? = Record.parse(line: #"{"t":"ibi_min","ts":0,"end":60000,"hr":58,"rmssd":44.5,"n":60,"ibi":[1000,-2,990]}"#) {
            XCTAssertEqual(hr, 58); XCTAssertEqual(rmssd, 44.5); XCTAssertEqual(beats, 60)
        } else { XCTFail("ibi_min not parsed") }
        XCTAssertNil(Record.parse(line: #"{"t":"future_thing","ts":0}"#))
        XCTAssertNil(Record.parse(line: "not json"))
    }
}

final class AnalyticsTests: XCTestCase {
    private func series(_ start: Date, minutes: Int, _ f: (Int) -> Double) -> [Analytics.Point] {
        (0..<minutes).map { Analytics.Point(t: start.addingTimeInterval(Double($0) * 60), v: f($0)) }
    }

    func testRestingHRIsLowPercentile() {
        let pts = series(.now, minutes: 200) { $0 < 10 ? 50 : 80 }
        XCTAssertEqual(Analytics.restingHR(pts), 50)
    }

    func testSleepFromWatchEvents() {
        let day = Calendar.current.startOfDay(for: .now)
        let ev = [(day.addingTimeInterval(-3600), "USER_ACTIVITY_ASLEEP"), (day.addingTimeInterval(6 * 3600), "USER_ACTIVITY_PASSIVE")]
        let w = Analytics.sleepWindow(morning: day, events: ev, hr: [])
        XCTAssertEqual(w?.duration, 7 * 3600)
        XCTAssertEqual(w?.fromWatch, true)
    }

    func testZonesAndTrimp() {
        let pts = series(.now, minutes: 30) { _ in 160 }
        let z = Analytics.zones(pts, maxHR: 190) // 84 % = Z4
        XCTAssertGreaterThan(z[3], 25 * 60)
        XCTAssertGreaterThan(Analytics.trimp(pts, rest: 60, maxHR: 190, female: false), 30)
    }

    func testVO2FromRun() {
        // 5 km in 25 min (3.33 m/s) at avg HR 160, rest 55, max 190 → ~50 ml/kg/min.
        let v = Analytics.vo2max(runs: [(3.33, 160, true)], rest: 55, maxHR: 190)
        XCTAssertNotNil(v)
        XCTAssertEqual(v!.value, 54, accuracy: 6)
    }

    func testRecoveryNeedsEnoughInputs() {
        XCTAssertNil(Analytics.recovery(nightRMSSD: nil, baselineRMSSD: nil, restHR: 55, baselineRest: 56, sleepScore: nil))
        let r = Analytics.recovery(nightRMSSD: 50, baselineRMSSD: 45, restHR: 55, baselineRest: 57, sleepScore: 80)
        XCTAssertEqual(r?.label, "READY")
    }
}
