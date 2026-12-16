import XCTest
@testable import NotWearable

/// The messages and stretches are the same as in MoodTest.kt and DailyGoalsTest.kt.
final class MoodGoalsTests: XCTestCase {
    private var dubai: Calendar {
        var calendar = Calendar(identifier: .gregorian)
        calendar.timeZone = TimeZone(identifier: "Asia/Dubai")!
        calendar.firstWeekday = 2
        return calendar
    }

    private func date(_ day: Int, _ hour: Int = 12) -> Date {
        dubai.date(from: DateComponents(year: 2025, month: 3, day: day, hour: hour))!
    }

    private func read(_ text: String) throws -> WellBatch {
        let json = try XCTUnwrap(JSONSerialization.jsonObject(with: Data(text.utf8)) as? [String: Any])
        return try XCTUnwrap(WellBatch(json))
    }

    private let message = """
    {"t":"well","add":[[11,"m",1000,4,"friends"],[12,"m",1010,2,""]],"del":[],"goal":{"w":2000,"f":2200,"e":2400,"a":45}}
    """

    func testReadsMoodsAndGoals() throws {
        let batch = try read(message)
        XCTAssertEqual(batch.adds.map(\.kind), [.mood, .mood])
        XCTAssertEqual(batch.adds[0].moodTitle, "Good")
        XCTAssertEqual(batch.adds[0].moodReason, "Friends")
        XCTAssertEqual(batch.adds[0].valence, 0.5)
        XCTAssertNil(batch.adds[1].moodReason)
        XCTAssertEqual(batch.burnGoal, 2400)
        XCTAssertEqual(batch.activeGoal, 45)
        // An older watch app sends neither goal
        XCTAssertNil(try read(#"{"t":"well","add":[],"del":[],"goal":{"w":2000,"f":2200}}"#).burnGoal)
    }

    func testAMoodOutOfRangeIsConfirmedButNotKept() throws {
        let batch = try read(#"{"t":"well","add":[[1,"m",5,6,""],[2,"m",5,0,""]],"del":[]}"#)
        XCTAssertTrue(batch.adds.isEmpty)
        XCTAssertEqual(batch.unreadable, [1, 2])
    }

    func testMoodsAreKeptLongerAndCanBeUndone() throws {
        var log = WellnessLog()
        _ = log.receive(try read(message), now: Date(timeIntervalSince1970: 100 * 86_400))
        XCTAssertEqual(log.moods.map(\.id), [12, 11])
        XCTAssertEqual(log.burnGoal, 2400)
        _ = log.receive(try read(#"{"t":"well","add":[],"del":[12]}"#), now: Date(timeIntervalSince1970: 100 * 86_400))
        XCTAssertEqual(log.moods.map(\.id), [11])
        _ = log.receive(try read(#"{"t":"well","add":[],"del":[]}"#), now: Date(timeIntervalSince1970: 400 * 86_400))
        XCTAssertTrue(log.moods.isEmpty)
    }

    func testActiveMinutes() {
        func steps(_ start: UInt32, _ duration: UInt16, _ count: Float) -> HealthRecord {
            HealthRecord(id: 0, type: .steps, start: start, duration: duration, value: count)
        }
        let records = [steps(0, 120, 200), steps(300, 180, 390), steps(600, 300, 200), steps(900, 0, 50)]
        XCTAssertEqual(ActiveMinutes.count(records), 5)
        XCTAssertEqual(ActiveMinutes.count([steps(0, 30, 60), steps(300, 30, 60), steps(600, 30, 60)]), 1)
        XCTAssertEqual(ActiveMinutes.count([steps(0, 3600, 100_000)]), 10)
        XCTAssertEqual(ActiveMinutes.count([HealthRecord(id: 0, type: .calories, start: 0, duration: 300, value: 5000)]), 0)
    }

    func testThisWeekAndLast() {
        func workout(_ day: Int) -> Workout {
            let start = UInt32(date(day).timeIntervalSince1970)
            return Workout(
                sport: .run, start: start, end: start + 600, active: 600, distance: 1000, calories: 100,
                ascent: 0, points: []
            )
        }
        let weeks = Training.weeks([2, 3, 9, 10, 12].map(workout), count: 2, now: date(13), calendar: dubai)
        XCTAssertEqual(weeks.map(\.count), [2, 2])
        XCTAssertEqual(weeks[1].calories, 200)
    }
}
