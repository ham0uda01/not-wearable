import HealthKit
import XCTest
@testable import NotWearable

/// The messages are the same as in WellnessTest.kt.
final class WellnessTests: XCTestCase {
    private var dubai: Calendar {
        var calendar = Calendar(identifier: .gregorian)
        calendar.timeZone = TimeZone(identifier: "Asia/Dubai")!
        return calendar
    }

    private func date(_ day: Int, _ hour: Int, _ minute: Int = 0) -> Date {
        dubai.date(from: DateComponents(year: 2025, month: 3, day: day, hour: hour, minute: minute))!
    }

    private func read(_ text: String) throws -> WellBatch {
        let json = try XCTUnwrap(JSONSerialization.jsonObject(with: Data(text.utf8)) as? [String: Any])
        return try XCTUnwrap(WellBatch(json))
    }

    private let message = """
    {"t":"well","add":[[11,"w",1000,250,""],[12,"f",1010,520,"d"],[13,"b",1020,60,""]],"del":[],"goal":{"w":2500,"f":1800}}
    """

    func testReadsWhatTheWatchSends() throws {
        let batch = try read(message)
        XCTAssertEqual(batch.adds.map(\.id), [11, 12, 13])
        XCTAssertEqual(batch.adds.map(\.kind), [.water, .food, .breath])
        XCTAssertEqual(batch.adds[1].value, 520)
        XCTAssertEqual(batch.adds[1].mealName, "Dinner")
        XCTAssertNil(batch.adds[0].mealName)
        XCTAssertEqual(batch.adds[2].date, Date(timeIntervalSince1970: 1020))
        XCTAssertEqual(batch.waterGoal, 2500)
        XCTAssertEqual(batch.foodGoal, 1800)
        XCTAssertNil(WellBatch(["t": "weather"]))
    }

    func testAMessageWithOnlyTargetsAndRemovals() throws {
        let batch = try read(#"{"t":"well","add":[],"del":[5,6],"goal":{"w":2000,"f":2200}}"#)
        XCTAssertTrue(batch.adds.isEmpty)
        XCTAssertEqual(batch.removals, [5, 6])
        // An older watch app sends no targets
        XCTAssertNil(try self.read(#"{"t":"well","add":[],"del":[]}"#).waterGoal)
    }

    func testUnreadableEntriesAreConfirmedButNotKept() throws {
        let batch = try read(#"{"t":"well","add":[[1,"x",5,5,""],[2,"w",5,-5,""],[3,"w",5],[4,"w",5,250,""]],"del":[]}"#)
        var log = WellnessLog()
        let answer = log.receive(batch, now: Date(timeIntervalSince1970: 2000))
        XCTAssertEqual(log.entries.map(\.id), [4])
        XCTAssertEqual(Set(answer.added), [1, 2, 3, 4])
    }

    func testEveryEntryIsConfirmedAndKeptOnce() throws {
        let now = Date(timeIntervalSince1970: 2000)
        var log = WellnessLog()
        let first = log.receive(try read(message), now: now)
        XCTAssertEqual(first, WellnessLog.Answer(added: [11, 12, 13], removed: []))
        // The confirmation got lost: the watch sends them all again
        let again = log.receive(try read(message), now: now)
        XCTAssertEqual(again.added, [11, 12, 13])
        XCTAssertEqual(log.entries.count, 3)
        XCTAssertEqual(log.waterGoal, 2500)
    }

    func testAnEntryUndoneBeforeItArrivesNeverComesBack() throws {
        let now = Date(timeIntervalSince1970: 2000)
        var log = WellnessLog()
        let answer = log.receive(try read(#"{"t":"well","add":[],"del":[11]}"#), now: now)
        XCTAssertEqual(answer.removed, [11])
        // A copy that was already on its way
        let late = log.receive(try read(message), now: now)
        XCTAssertEqual(late.added, [11, 12, 13])
        XCTAssertEqual(log.entries.map(\.id), [12, 13])
        XCTAssertTrue(log.pendingRemovals.isEmpty)
    }

    func testUndoDuringReplayStillRemovesPreviouslySavedEntry() throws {
        let now = Date(timeIntervalSince1970: 2000)
        var log = WellnessLog()
        _ = log.receive(try read(message), now: now)
        log.markSaved(11)
        log.entries[0].needsHealthReplay = true
        XCTAssertTrue(log.unsaved.contains { $0.id == 11 })
        _ = log.receive(try read(#"{"t":"well","add":[],"del":[11]}"#), now: now)
        XCTAssertEqual(log.pendingRemovals, [11])
    }

    func testUndoAfterSavingToHealthMarksItForRemoval() throws {
        let now = Date(timeIntervalSince1970: 2000)
        var log = WellnessLog()
        _ = log.receive(try read(message), now: now)
        log.markSaved(11)
        XCTAssertEqual(log.unsaved.map(\.id), [12, 13])
        let answer = log.receive(try read(#"{"t":"well","add":[],"del":[11,12]}"#), now: now)
        XCTAssertEqual(answer.removed, [11, 12])
        XCTAssertEqual(log.entries.map(\.id), [13])
        // 12 was never in Health: nothing to take out
        XCTAssertEqual(log.pendingRemovals, [11])
        // Told twice: still once
        _ = log.receive(try read(#"{"t":"well","add":[],"del":[11,12]}"#), now: now)
        XCTAssertEqual(log.pendingRemovals, [11])
        log.finishedRemoving([11])
        XCTAssertTrue(log.pendingRemovals.isEmpty)
    }

    func testUndoWhileItWasBeingSavedStillTakesItOut() throws {
        let now = Date(timeIntervalSince1970: 2000)
        var log = WellnessLog()
        _ = log.receive(try read(message), now: now)
        // Undone while Health was busy saving 11
        _ = log.receive(try read(#"{"t":"well","add":[],"del":[11]}"#), now: now)
        XCTAssertTrue(log.pendingRemovals.isEmpty)
        // Then the save finishes
        log.markSaved(11)
        XCTAssertEqual(log.pendingRemovals, [11])
    }

    func testTotalsFollowTheLocalDay() throws {
        let now = date(10, 12)
        func entry(_ id: Int, _ kind: WellEntry.Kind, _ at: Date, _ value: Int) -> WellEntry {
            WellEntry(id: id, kind: kind, at: Int(at.timeIntervalSince1970), value: value)
        }
        var log = WellnessLog()
        log.entries = [
            entry(1, .water, date(10, 0), 250), entry(2, .water, date(10, 23, 59), 330),
            entry(3, .water, date(9, 23, 59), 500), entry(4, .water, date(11, 0), 700),
            entry(5, .food, date(10, 8), 400), entry(6, .breath, date(10, 9), 60)
        ]
        XCTAssertEqual(log.total(.water, on: now, calendar: dubai), 580)
        XCTAssertEqual(log.total(.food, on: now, calendar: dubai), 400)
        XCTAssertEqual(log.total(.breath, on: now, calendar: dubai), 60)
        XCTAssertEqual(log.total(.water, on: date(11, 8), calendar: dubai), 700)
    }

    func testOldEntriesAreLetGoOf() throws {
        let now = Date(timeIntervalSince1970: 100 * 86_400)
        var log = WellnessLog()
        let old = Int(now.timeIntervalSince1970) - 61 * 86_400
        let batch = try self.read(#"{"t":"well","add":[[1,"w",\#(old),250,""],[2,"w",\#(Int(now.timeIntervalSince1970)),250,""]],"del":[]}"#)
        let answer = log.receive(batch, now: now)
        XCTAssertEqual(answer.added, [1, 2])
        XCTAssertEqual(log.entries.map(\.id), [2])
    }

    func testTheAnswerTheWatchReads() throws {
        let data = Message.wellAck(WellnessLog.Answer(added: [1, 2], removed: [3]))
        let json = try XCTUnwrap(JSONSerialization.jsonObject(with: data) as? [String: Any])
        XCTAssertEqual(json["t"] as? String, "wellack")
        XCTAssertEqual(json["add"] as? [Int], [1, 2])
        XCTAssertEqual(json["del"] as? [Int], [3])
    }

    func testTheLogIsKeptAsWritten() throws {
        var log = WellnessLog()
        _ = log.receive(try read(message), now: Date(timeIntervalSince1970: 2000))
        log.markSaved(12)
        let decoded = try JSONDecoder().decode(WellnessLog.self, from: JSONEncoder().encode(log))
        XCTAssertEqual(decoded, log)
    }

    @MainActor
    func testTheServiceKeepsWhatItConfirmsAndNothingElse() throws {
        let file = FileManager.default.temporaryDirectory.appending(path: "wellness-\(UUID().uuidString).json")
        defer { try? FileManager.default.removeItem(at: file) }
        // Entries from 1970 would be old enough to let go of
        let now = Int(Date.now.timeIntervalSince1970)
        let text = #"{"t":"well","add":[[11,"w",\#(now),250,""],[12,"f",\#(now),520,"d"],[13,"b",\#(now),60,""]],"del":[]}"#
        let json = try XCTUnwrap(JSONSerialization.jsonObject(with: Data(text.utf8)) as? [String: Any])
        XCTAssertNotNil(WellnessService(file: file).receive(json))
        // A new start of the app has them
        XCTAssertEqual(WellnessService(file: file).log.entries.map(\.id), [11, 12, 13])
        // Not a message about this
        XCTAssertNil(WellnessService(file: nil).receive(["t": "find"]))
        // A file that can't be written: no confirmation, so the watch sends again
        let nowhere = URL(fileURLWithPath: "/dev/null/wellness.json")
        XCTAssertNil(WellnessService(file: nowhere).receive(json))
    }

    func testAmountsAreWrittenForTheRegion() {
        XCTAssertEqual(WellFormat.water(1250, ounces: false), "1,250 ml")
        XCTAssertEqual(WellFormat.water(237, ounces: true), "8 fl oz")
        XCTAssertEqual(WellFormat.water(251, ounces: true), "8.5 fl oz")
        XCTAssertEqual(WellFormat.calories(2000), "2,000 kcal")
        XCTAssertEqual(WellFormat.minutes(45), "45 s")
        XCTAssertEqual(WellFormat.minutes(60), "1 min")
        XCTAssertEqual(WellFormat.minutes(130), "2 min")
    }

    func testWhatHealthIsGiven() throws {
        let water = WellEntry(id: 11, kind: .water, at: 1000, value: 250)
        let sample = try XCTUnwrap(water.sample(device: nil) as? HKQuantitySample)
        XCTAssertEqual(sample.quantityType, HKQuantityType(.dietaryWater))
        XCTAssertEqual(sample.quantity.doubleValue(for: .literUnit(with: .milli)), 250, accuracy: 0.001)
        // The same for every save of the entry, which is what keeps it from being there twice
        XCTAssertEqual(sample.metadata?[HKMetadataKeySyncIdentifier] as? String, "notwearable-well-11")
        XCTAssertEqual(water.sample(device: nil)?.metadata?[HKMetadataKeySyncIdentifier] as? String, "notwearable-well-11")
        XCTAssertEqual(WellEntry.syncIdentifier(11), water.syncIdentifier)

        let food = WellEntry(id: 12, kind: .food, at: 1010, value: 520, meal: "d")
        let eaten = try XCTUnwrap(food.sample(device: nil) as? HKQuantitySample)
        XCTAssertEqual(eaten.quantityType, HKQuantityType(.dietaryEnergyConsumed))
        XCTAssertEqual(eaten.quantity.doubleValue(for: .kilocalorie()), 520, accuracy: 0.001)
        XCTAssertEqual(eaten.metadata?[HKMetadataKeyFoodType] as? String, "Dinner")

        let breath = WellEntry(id: 13, kind: .breath, at: 1020, value: 60)
        let mindful = try XCTUnwrap(breath.sample(device: nil) as? HKCategorySample)
        XCTAssertEqual(mindful.categoryType, HKCategoryType(.mindfulSession))
        XCTAssertEqual(mindful.endDate.timeIntervalSince(mindful.startDate), 60)
    }
}
