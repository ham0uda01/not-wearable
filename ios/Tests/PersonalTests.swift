import XCTest
@testable import NotWearable

private func object(_ data: Data) -> [String: Any] {
    (try? JSONSerialization.jsonObject(with: data) as? [String: Any]) ?? [:]
}

private func day(_ text: String) -> Day { Day(text)! }

private func starts(_ days: String...) -> [CycleEntry] {
    days.enumerated().map { CycleEntry(id: "s\($0)", day: day($1), kind: .start, time: $0) }
}

private func temporaryFile<Value: Codable>(_ type: Value.Type) -> PersonalFile<Value> {
    PersonalFile(url: FileManager.default.temporaryDirectory.appendingPathComponent("\(UUID().uuidString).json"))
}

final class DayTests: XCTestCase {
    func testCountsFromTheEpoch() {
        XCTAssertEqual(day("1970-01-01").number, 0)
        // The same numbers as java.time's epoch days, which the watch uses
        XCTAssertEqual(day("2026-03-10").number, 20_522)
        XCTAssertEqual(day("2026-02-27").number, 20_511)
        XCTAssertEqual(day("2024-02-29").text, "2024-02-29")
        XCTAssertEqual(day("2026-12-31").adding(1).text, "2027-01-01")
        XCTAssertEqual(day("2026-03-10") - day("2026-02-27"), 11)
    }

    func testOnlyRealDays() {
        XCTAssertNil(Day("2026-02-30"))
        XCTAssertNil(Day("2026-13-01"))
        XCTAssertNil(Day("2026-1-01"))
        XCTAssertNil(Day("tomorrow"))
        XCTAssertNil(Day("2025-02-29"))
        XCTAssertNotNil(Day("2024-02-29"))
    }

    func testSurvivesBeingSaved() throws {
        let data = try JSONEncoder().encode([day("2026-03-10")])
        XCTAssertEqual(String(decoding: data, as: UTF8.self), "[\"2026-03-10\"]")
        XCTAssertEqual(try JSONDecoder().decode([Day].self, from: data), [day("2026-03-10")])
    }
}

/// The same examples as in CycleMathTest.kt.
final class CycleMathTests: XCTestCase {
    func testPeriodsLoggedTwiceWithinAFortnightAreOne() {
        XCTAssertEqual(
            CycleMath.starts(starts("2026-01-01", "2026-01-04", "2026-01-01", "2026-01-29")),
            [day("2026-01-01"), day("2026-01-29")]
        )
        XCTAssertEqual(CycleMath.starts(starts("2026-01-01", "2026-01-16")).count, 2)
        XCTAssertEqual(CycleMath.starts(starts("2026-01-01", "2026-01-15")).count, 1)
    }

    func testLengthsLeaveOutGapsThatAreTooLong() {
        let all = ["2026-01-01", "2026-01-29", "2026-06-01", "2026-06-30"].map(day)
        XCTAssertEqual(CycleMath.lengths(all), [28, 29])
    }

    func testDayOfTheCycle() {
        let entries = starts("2026-01-01", "2026-01-29", "2026-02-27")
        XCTAssertEqual(CycleMath.dayOfCycle(entries, today: day("2026-03-10")), 12)
        XCTAssertEqual(CycleMath.dayOfCycle(entries, today: day("2026-02-27")), 1)
        XCTAssertNil(CycleMath.dayOfCycle(entries, today: day("2025-12-31")))
        XCTAssertEqual(CycleMath.dayOfCycle(entries, today: day("2026-05-27")), 90)
        XCTAssertNil(CycleMath.dayOfCycle(entries, today: day("2026-05-28")))
        XCTAssertNil(CycleMath.dayOfCycle([], today: day("2026-03-10")))
    }

    func testNoEstimateBeforeTwoPastCycles() {
        XCTAssertNil(CycleMath.estimate([], today: day("2026-03-10")))
        XCTAssertNil(CycleMath.estimate(starts("2026-01-01"), today: day("2026-03-10")))
        XCTAssertNil(CycleMath.estimate(starts("2026-01-01", "2026-01-29"), today: day("2026-03-10")))
    }

    func testTheEstimateIsTheLastStartPlusTheAverageRounded() {
        let estimate = CycleMath.estimate(starts("2026-01-01", "2026-01-29", "2026-02-27"), today: day("2026-03-10"))
        XCTAssertEqual(estimate, CycleEstimate(nextStart: day("2026-03-28"), averageLength: 29, cycles: 2))
    }

    func testTheEstimateUsesTheLastSixCycles() {
        var date = day("2025-01-01")
        var all = [date]
        for length in [40] + Array(repeating: 28, count: 6) {
            date = date.adding(length)
            all.append(date)
        }
        let entries = all.enumerated().map { CycleEntry(id: "s\($0)", day: $1, kind: .start, time: $0) }
        let estimate = CycleMath.estimate(entries, today: date.adding(1))
        XCTAssertEqual(estimate, CycleEstimate(nextStart: date.adding(28), averageLength: 28, cycles: 6))
    }

    func testStartsInTheFutureAreNotUsed() {
        let entries = starts("2026-01-01", "2026-01-29", "2026-02-27", "2026-03-28")
        XCTAssertEqual(CycleMath.estimate(entries, today: day("2026-03-10"))?.nextStart, day("2026-03-28"))
        XCTAssertNil(CycleMath.estimate(Array(entries.prefix(3)), today: day("2026-02-01")))
    }

    func testPeriodsPairEachStartWithItsEndNewestFirst() {
        let entries = starts("2026-01-01", "2026-01-29") + [
            CycleEntry(id: "e1", day: day("2026-01-05"), kind: .end), CycleEntry(id: "e2", day: day("2026-02-03"), kind: .end),
            CycleEntry(id: "e3", day: day("2026-02-20"), kind: .end)
        ]
        XCTAssertEqual(CycleMath.periods(entries), [
            CyclePeriod(start: day("2026-01-29"), end: day("2026-02-03")),
            CyclePeriod(start: day("2026-01-01"), end: day("2026-01-05"))
        ])
        XCTAssertEqual(CycleMath.periods(starts("2026-01-01")), [CyclePeriod(start: day("2026-01-01"), end: nil)])
    }

    func testTheNewestFlowOfADayAndTheSymptoms() {
        let entries = [
            CycleEntry(id: "1", day: day("2026-01-02"), kind: .flow, value: "light", time: 10),
            CycleEntry(id: "2", day: day("2026-01-02"), kind: .flow, value: "heavy", time: 20),
            CycleEntry(id: "3", day: day("2026-01-03"), kind: .flow, value: "medium", time: 5),
            CycleEntry(id: "4", day: day("2026-01-02"), kind: .symptom, value: "cramps"),
            CycleEntry(id: "5", day: day("2026-01-02"), kind: .symptom, value: "tired")
        ]
        XCTAssertEqual(CycleMath.flow(entries, on: day("2026-01-02")), .heavy)
        XCTAssertNil(CycleMath.flow(entries, on: day("2026-01-04")))
        XCTAssertEqual(CycleMath.symptoms(entries, on: day("2026-01-02")), [.cramps, .tired])
    }
}

final class CycleEntryTests: XCTestCase {
    func testReadsWhatItWrites() {
        let flow = CycleEntry(id: "x", day: day("2026-01-02"), kind: .flow, value: "medium", time: 1_765_324_800)
        XCTAssertEqual(CycleEntry(json: flow.json), flow)
        let start = CycleEntry(id: "y", day: day("2026-01-02"), kind: .start, time: 7)
        XCTAssertEqual(CycleEntry(json: start.json), start)
    }

    func testLeavesOutWhatIsNotAnEntry() {
        let good: [String: Any] = ["id": "x", "d": "2026-01-02", "k": "flow", "v": "light"]
        XCTAssertNotNil(CycleEntry(json: good))
        XCTAssertNil(CycleEntry(json: good.merging(["v": "bucket"]) { $1 }))
        XCTAssertNil(CycleEntry(json: ["id": "x", "d": "2026-01-02", "k": "symptom", "v": "made up"]))
        XCTAssertNil(CycleEntry(json: ["id": "x", "d": "2026-13-02", "k": "start"]))
        XCTAssertNil(CycleEntry(json: ["id": "x", "d": "2026-01-02", "k": "other"]))
        XCTAssertNil(CycleEntry(json: ["d": "2026-01-02", "k": "start"]))
        XCTAssertNil(CycleEntry(json: ["id": "x", "d": "2026-01-02", "k": "start", "v": "light"])?.value)
    }
}

final class CycleHealthTests: XCTestCase {
    func testAStartWithoutFlowIsUnspecifiedAndStartsTheCycle() {
        let records = CycleHealth.records(starts("2026-01-01"))
        XCTAssertEqual(records, [FlowRecord(day: day("2026-01-01"), flow: nil, isCycleStart: true, version: 1)])
    }

    func testFlowOnTheStartDayIsOneRecordAndLaterDaysAreNotStarts() {
        let entries = starts("2026-01-01") + [
            CycleEntry(id: "f1", day: day("2026-01-01"), kind: .flow, value: "light", time: 100),
            CycleEntry(id: "f2", day: day("2026-01-02"), kind: .flow, value: "heavy", time: 200),
            CycleEntry(id: "s", day: day("2026-01-02"), kind: .symptom, value: "cramps", time: 300),
            CycleEntry(id: "e", day: day("2026-01-05"), kind: .end, time: 400)
        ]
        let records = CycleHealth.records(entries)
        XCTAssertEqual(records.map(\.day.text), ["2026-01-01", "2026-01-02"])
        XCTAssertEqual(records.map(\.flow), [.light, .heavy])
        XCTAssertEqual(records.map(\.isCycleStart), [true, false])
        XCTAssertEqual(records.map(\.version), [100, 200])
        XCTAssertEqual(records[0].syncIdentifier, "notwearable-cycle-2026-01-01")
    }

    func testAStartLoggedTwiceIsOnlyOneCycleStart() {
        // The second is the same period, so it isn't a start of its own
        let records = CycleHealth.records(starts("2026-01-01", "2026-01-03"))
        XCTAssertEqual(records.map(\.day.text), ["2026-01-01"])
        XCTAssertEqual(records.map(\.isCycleStart), [true])
    }

    func testLoggingADayAgainRaisesItsVersion() {
        let first = CycleEntry(id: "1", day: day("2026-01-02"), kind: .flow, value: "light", time: 100)
        let later = CycleEntry(id: "2", day: day("2026-01-02"), kind: .flow, value: "heavy", time: 500)
        let record = CycleHealth.records([first, later])[0]
        XCTAssertEqual(record.flow, .heavy)
        XCTAssertEqual(record.version, 500)
    }
}

@MainActor
final class CycleServiceTests: XCTestCase {
    private func service(on: Bool = true) -> (CycleService, PersonalFile<CycleData>) {
        let file = temporaryFile(CycleData.self)
        file.save(CycleData(isOn: on))
        return (CycleService(file: file), file)
    }

    private func entries(_ ids: String...) -> [String: Any] {
        ["entries": ids.map { ["id": $0, "d": "2026-01-02", "k": "start", "ts": 5] as [String: Any] }]
    }

    func testEntriesFromTheWatchAreSavedOnceAndAnsweredByTheirIds() throws {
        let (cycle, file) = service()
        let answer = object(try XCTUnwrap(cycle.receive(entries("a", "b"))))
        XCTAssertEqual(answer["t"] as? String, "cycleack")
        XCTAssertEqual(answer["ids"] as? [String], ["a", "b"])
        // Sent again: answered again, and not saved again
        XCTAssertNotNil(cycle.receive(entries("a", "b")))
        XCTAssertEqual(cycle.data.entries.map(\.id).sorted(), ["a", "b"])
        XCTAssertEqual(file.load()?.entries.count, 2)
    }

    func testWhatIsOffSavesNothingButIsAnswered() throws {
        let (cycle, file) = service(on: false)
        XCTAssertEqual(object(try XCTUnwrap(cycle.receive(entries("a"))))["ids"] as? [String], ["a"])
        XCTAssertTrue(cycle.data.entries.isEmpty)
        XCTAssertTrue(file.load()?.entries.isEmpty ?? true)
    }

    func testSomethingThatIsNotAnEntryIsAnsweredToo() throws {
        let (cycle, _) = service()
        let answer = object(try XCTUnwrap(cycle.receive(["entries": [["id": "x", "d": "nope", "k": "start"]]])))
        XCTAssertEqual(answer["ids"] as? [String], ["x"])
        XCTAssertTrue(cycle.data.entries.isEmpty)
        XCTAssertNil(cycle.receive(["entries": [[String: Any]]()]))
    }

    func testTheWatchIsToldOffOrTheWholeLog() {
        let today = day("2026-03-10")
        XCTAssertEqual(object(CycleService.message(CycleData(), today: today))["on"] as? Bool, false)
        XCTAssertNil(object(CycleService.message(CycleData(), today: today))["entries"])

        let old = CycleEntry(id: "old", day: day("2024-01-01"), kind: .start)
        let recent = CycleEntry(id: "new", day: day("2026-03-01"), kind: .start)
        let on = object(CycleService.message(CycleData(isOn: true, entries: [old, recent]), today: today))
        XCTAssertEqual(on["t"] as? String, "cyclecfg")
        XCTAssertEqual((on["entries"] as? [[String: Any]])?.compactMap { $0["id"] as? String }, ["new"])
        XCTAssertNil(on["clear"])
        XCTAssertEqual(object(CycleService.message(CycleData(isOn: true), today: today, clear: true))["clear"] as? Bool, true)
    }

    func testLoggingOnTheiPhoneTellsTheWatch() {
        let (cycle, _) = service()
        var sent: [[String: Any]] = []
        cycle.send = { sent.append(object($0)) }
        cycle.log(.start, on: day("2026-01-02"))
        cycle.log(.start, on: day("2026-01-02"))
        XCTAssertEqual(cycle.data.entries.count, 1)
        XCTAssertEqual(sent.count, 1)
        cycle.log(.symptom, "cramps", on: day("2026-01-02"))
        cycle.log(.symptom, "cramps", on: day("2026-01-02"))
        XCTAssertEqual(cycle.data.entries.count, 2)
    }

    func testDeletingTheHistoryTellsTheWatchToDropWhatWasWaiting() {
        let (cycle, file) = service()
        cycle.log(.start, on: day("2026-01-02"))
        var sent: [String: Any] = [:]
        cycle.send = { sent = object($0) }
        cycle.deleteHistory()
        XCTAssertTrue(cycle.data.entries.isEmpty)
        XCTAssertEqual(file.load()?.entries.count, 0)
        XCTAssertEqual(sent["clear"] as? Bool, true)
        XCTAssertEqual((sent["entries"] as? [Any])?.count, 0)
        // The setup stays
        XCTAssertTrue(cycle.isOn)
    }

    func testTurningItOffTellsTheWatchAndKeepsTheLog() {
        let (cycle, _) = service()
        cycle.log(.start, on: day("2026-01-02"))
        var sent: [String: Any] = [:]
        cycle.send = { sent = object($0) }
        cycle.setOn(false)
        XCTAssertEqual(sent["on"] as? Bool, false)
        XCTAssertEqual(cycle.data.entries.count, 1)
    }
}

@MainActor
final class MedicationServiceTests: XCTestCase {
    private func service(on: Bool = true) -> (MedicationService, PersonalFile<MedicationData>) {
        let file = temporaryFile(MedicationData.self)
        file.save(MedicationData(isOn: on, medicines: [Medicine(id: "m1", name: "Name", dose: "1 tablet", times: [1200, 480, 480])]))
        return (MedicationService(file: file), file)
    }

    private func event(_ id: String, _ status: String, at: Int = 1000, time: Int) -> [String: Any] {
        ["id": id, "m": "m1", "at": at, "s": status, "ts": time]
    }

    func testOffSaysOnlyThatItIsOff() {
        let message = object(MedicationService.message(MedicationData(isOn: false, showsNames: true, medicines: [Medicine()])))
        XCTAssertEqual(message["t"] as? String, "medcfg")
        XCTAssertEqual(message["on"] as? Bool, false)
        XCTAssertNil(message["items"])
    }

    func testTheSetupForTheWatchHasNamesOffUnlessTurnedOn() {
        let (medication, _) = service()
        let message = object(medication.message)
        XCTAssertEqual(message["on"] as? Bool, true)
        XCTAssertEqual(message["names"] as? Bool, false)
        let item = (message["items"] as? [[Any]])?.first
        XCTAssertEqual(item?[0] as? String, "m1")
        XCTAssertEqual(item?[1] as? String, "Name")
        XCTAssertEqual(item?[2] as? String, "1 tablet")
        XCTAssertEqual(item?[3] as? [Int], [480, 1200])
    }

    func testAMedicineWithoutTimesIsNotSent() {
        let data = MedicationData(isOn: true, medicines: [Medicine(id: "a", name: "A", dose: "", times: [])])
        XCTAssertEqual((object(MedicationService.message(data))["items"] as? [Any])?.count, 0)
    }

    func testAChangeGoesToTheWatchAndAnUnchangedOneDoesNot() {
        let (medication, _) = service()
        var sent = 0
        medication.send = { _ in sent += 1 }
        medication.setShowsNames(true)
        medication.setShowsNames(true)
        XCTAssertEqual(sent, 1)
        medication.setOn(false)
        XCTAssertEqual(sent, 2)
    }

    func testDosesFromTheWatchAreInTheHistoryOnceAndAnsweredByTheirIds() throws {
        let (medication, file) = service()
        let rows = [event("e1", "taken", time: 2000)]
        let answer = object(try XCTUnwrap(medication.receive(["events": rows])))
        XCTAssertEqual(answer["t"] as? String, "medack")
        XCTAssertEqual(answer["ids"] as? [String], ["e1"])
        XCTAssertNotNil(medication.receive(["events": rows]))
        XCTAssertEqual(medication.data.history.count, 1)
        XCTAssertEqual(medication.data.history[0].name, "Name")
        XCTAssertEqual(medication.data.history[0].status, .taken)
        XCTAssertEqual(file.load()?.history.count, 1)
    }

    func testTheLatestAnswerForADoseWins() {
        var data = MedicationData(isOn: true, medicines: [Medicine(id: "m1", name: "Name", dose: "", times: [480])])
        let missed = DoseEvent(event("e1", "missed", time: 100))!
        let taken = DoseEvent(event("e2", "taken", time: 200))!
        MedicationService.apply([taken, missed], to: &data)
        XCTAssertEqual(data.history.map(\.status), [.taken])
        MedicationService.apply([missed], to: &data)
        XCTAssertEqual(data.history.map(\.status), [.taken])
    }

    func testARemovedMedicineKeepsItsNameInTheHistory() {
        var data = MedicationData(isOn: true, medicines: [Medicine(id: "m1", name: "Name", dose: "", times: [480])])
        MedicationService.apply([DoseEvent(event("e1", "taken", time: 100))!], to: &data)
        data.medicines = []
        MedicationService.apply([DoseEvent(event("e2", "skipped", at: 2000, time: 300))!], to: &data)
        XCTAssertEqual(data.history.map(\.name), ["Removed medicine", "Name"])
    }

    func testWhatIsOffSavesNothingButIsAnswered() throws {
        let (medication, _) = service(on: false)
        let answer = object(try XCTUnwrap(medication.receive(["events": [event("e1", "taken", time: 100)]])))
        XCTAssertEqual(answer["ids"] as? [String], ["e1"])
        XCTAssertTrue(medication.data.history.isEmpty)
    }

    func testDeletingTheHistoryKeepsTheSetup() {
        let (medication, file) = service()
        _ = medication.receive(["events": [event("e1", "taken", time: 100)]])
        medication.deleteHistory()
        XCTAssertTrue(medication.data.history.isEmpty)
        XCTAssertEqual(file.load()?.medicines.count, 1)
    }

    func testEventsAreReadOnlyWhenTheyMakeSense() {
        XCTAssertNotNil(DoseEvent(event("e", "missed", time: 1)))
        XCTAssertNil(DoseEvent(event("e", "eaten", time: 1)))
        XCTAssertNil(DoseEvent(["m": "m1", "at": 1, "s": "taken", "ts": 1]))
        XCTAssertNil(DoseEvent(event("", "taken", time: 1)))
    }
}

final class PersonalFileTests: XCTestCase {
    @MainActor
    func testWhatCannotBeReadIsNotTakenForOff() throws {
        let file = temporaryFile(MedicationData.self)
        XCTAssertTrue(MedicationService(file: file).reload(), "No file yet: off is right")
        try Data("not it".utf8).write(to: file.url)
        let medication = MedicationService(file: file)
        XCTAssertFalse(medication.reload())
        XCTAssertNil(medication.receive(["events": [["id": "a"]]]), "The watch must keep it")
        file.save(MedicationData(isOn: true))
        XCTAssertTrue(medication.reload())
        XCTAssertTrue(medication.isOn)
    }

    func testSavesLoadsAndDeletes() {
        let file = temporaryFile(MedicationData.self)
        XCTAssertNil(file.load())
        file.save(MedicationData(isOn: true))
        XCTAssertEqual(file.load(), MedicationData(isOn: true))
        file.delete()
        XCTAssertNil(file.load())
    }
}
