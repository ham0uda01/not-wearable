import HealthKit
import XCTest
@testable import NotWearable

@MainActor
final class HealthCountsTests: XCTestCase {
    private var calendar: Calendar = {
        var calendar = Calendar(identifier: .gregorian)
        calendar.timeZone = TimeZone(identifier: "UTC")!
        return calendar
    }()
    /// 10 December 2025, noon.
    private let now = Date(timeIntervalSince1970: 1_765_368_000)
    private var today: Date { calendar.startOfDay(for: now) }

    private func archive(_ steps: Float) -> HealthArchive {
        var archive = HealthArchive(file: nil)
        XCTAssertTrue(archive.add([HealthRecord(
            id: 1, type: .steps, start: UInt32(today.timeIntervalSince1970) + 3600, duration: 300, value: steps
        )], upTo: 1, now: now))
        return archive
    }

    private func steps(watch: Float, health: Double?) -> Double? {
        var counts = HealthCounts()
        if let health { counts.byDay[.steps] = [today: health] }
        return counts.today(.steps, with: archive(watch), now: now, calendar: calendar)
    }

    func testNeverAddsTheTwoUp() {
        // The iPhone saw 10,000 and the watch 11,000 of the same day
        XCTAssertEqual(steps(watch: 11_000, health: 10_000), 11_000)
        // Health found 800 that only the iPhone counted
        XCTAssertEqual(steps(watch: 11_000, health: 11_800), 11_800)
        // Health isn't used, or couldn't be read
        XCTAssertEqual(steps(watch: 11_000, health: nil), 11_000)
    }

    func testADayWithoutTheWatchCounts() {
        let yesterday = calendar.date(byAdding: .day, value: -1, to: today)!
        let old = calendar.date(byAdding: .day, value: -9, to: today)!
        let counts = HealthCounts(byDay: [.steps: [yesterday: 4000, old: 9000]])
        let days = counts.daily(.steps, days: 7, with: archive(500), now: now, calendar: calendar)
        XCTAssertEqual(days.map(\.high), [4000, 500])
        XCTAssertEqual(days.map(\.date), [yesterday, today])
    }

    func testWhatTheWatchIsTold() throws {
        XCTAssertEqual(PhoneShare.extra(total: 11_800, watch: 11_000), 800)
        XCTAssertEqual(PhoneShare.extra(total: 10_000, watch: 11_000), 0)
        // The same as in PhoneDayTest.kt: change both
        let message = PhoneShare(day: today, steps: 800, metres: 610, floors: 2).message(timeZone: calendar.timeZone)
        XCTAssertEqual(
            String(data: message, encoding: .utf8), #"{"day":"2025-12-10","floors":2,"m":610,"steps":800,"t":"day"}"#
        )
    }

    func testWorkoutEnergyLeavesOutRest() {
        let workout = Workout(
            sport: .run, start: 1_765_324_800, end: 1_765_328_400, active: 3600, distance: 10_000, calories: 700,
            ascent: 0, points: []
        )
        XCTAssertEqual(HealthExporter.activeEnergy(of: workout, weight: 80), 620, accuracy: 0.01)
        XCTAssertEqual(HealthExporter.activeEnergy(of: workout, weight: nil), 630, accuracy: 0.01)
        XCTAssertEqual(HealthExporter.activeEnergy(of: workout, weight: 900), 0)
    }
}
