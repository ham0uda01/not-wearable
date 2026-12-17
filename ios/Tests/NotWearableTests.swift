import HealthKit
import XCTest
@testable import NotWearable

private func bytes(_ hex: String) -> Data {
    var data = Data()
    var rest = Substring(hex)
    while !rest.isEmpty {
        data.append(UInt8(rest.prefix(2), radix: 16)!)
        rest = rest.dropFirst(2)
    }
    return data
}

/// The hex strings are shared with HealthProtocolTest.kt: change them on both sides only.
final class SyncProtocolTests: XCTestCase {
    private let first = "07000000" + "01" + "00b83869" + "2c01" + "0000ce43"
    private let second = "02010000" + "04" + "68b93869" + "0000" + "00008f42"
    private let records = [
        HealthRecord(id: 7, type: .steps, start: 1_765_324_800, duration: 300, value: 412),
        HealthRecord(id: 258, type: .heartRate, start: 1_765_325_160, duration: 0, value: 71.5)
    ]

    func testRecordsFrame() {
        let frame = bytes("0102" + first + second)
        XCTAssertEqual(SyncProtocol.parseFrame(frame), .records(records))
        XCTAssertEqual(SyncProtocol.encode(records), bytes(first + second))
        XCTAssertNil(SyncProtocol.parseFrame(frame.dropLast()))
        XCTAssertNil(SyncProtocol.parseFrame(Data()))
    }

    func testUnknownKindsAreSkipped() {
        let newer = "07000000" + "63" + "00b83869" + "2c01" + "0000ce43"
        XCTAssertEqual(SyncProtocol.parseFrame(bytes("0102" + newer + second)), .records([records[1]]))
    }

    func testStressAndMeasuredVariabilityRecords() {
        let payload = bytes("0103" + "0a0000000700b838693c0000004842" +
                            "0b0000000800b838693c000000a041" + "0c0000000900b838693c0000002042")
        guard case .records(let values)? = SyncProtocol.parseFrame(payload) else { return XCTFail("Expected records") }
        XCTAssertEqual(values.map(\.type), [.stress, .hrvSDNN, .hrvRMSSD])
        XCTAssertEqual(values.map(\.value), [50, 20, 40])
        XCTAssertEqual(values.map(\.duration), [60, 60, 60])
        XCTAssertEqual(values.map(\.id), [10, 11, 12])
        let unknown = "0a0000006300b838693c0000004842"
        XCTAssertEqual(SyncProtocol.parseFrame(bytes("0102" + unknown + second)), .records([records[1]]))
        XCTAssertEqual(SyncProtocol.parseFrame(bytes("0202010000")), .end(258))
    }

    func testStatus() {
        XCTAssertEqual(
            SyncProtocol.parseStatus(bytes("01" + "0807060504030201" + "02010000" + "07000000" + "55" + "17")),
            SyncProtocol.Status(
                storeId: 0x0102030405060708, newestId: 258, ackedId: 7, battery: 85, isCharging: true,
                isOnWrist: true, isBatterySaverOn: false, isRecording: true
            )
        )
        let unknown = SyncProtocol.parseStatus(bytes("01" + "0100000000000000" + "0000000000000000" + "ff00"))
        XCTAssertNotNil(unknown)
        XCTAssertEqual(unknown?.supportsHealthSync, false)
        let newer = SyncProtocol.parseStatus(bytes("01" + "0100000000000000" + "0000000000000000" + "ff30"))
        XCTAssertEqual(newer?.supportsHealthSync, true)
        XCTAssertEqual(newer?.isRecording, true)
        XCTAssertNil(unknown?.battery)
        XCTAssertNil(unknown?.isOnWrist)
        XCTAssertNil(SyncProtocol.parseStatus(bytes("02" + String(repeating: "00", count: 18))))
    }

    func testEndAndCommands() {
        XCTAssertEqual(SyncProtocol.parseFrame(bytes("0202010000")), .end(258))
        XCTAssertEqual(SyncProtocol.readAfter(258), bytes("0102010000"))
        XCTAssertEqual(SyncProtocol.acknowledge(.max), bytes("02ffffffff"))
    }

    func testPageWireFormat() {
        let store: UInt64 = 0x0102030405060708
        XCTAssertEqual(SyncProtocol.readPage(after: 258, storeId: store, token: 0x1234),
                       bytes("030201000008070605040302013412"))
        XCTAssertEqual(SyncProtocol.acknowledge(258, storeId: store), bytes("04020100000807060504030201"))
        let frame = bytes("03341201" + first)
        XCTAssertEqual(SyncProtocol.parseFrame(frame), .pageRecords(token: 0x1234, count: 1, records: [records[0]]))
        XCTAssertEqual(SyncProtocol.parseFrame(bytes("043412020100000100")), .pageEnd(token: 0x1234, id: 258, count: 1))
        XCTAssertNil(SyncProtocol.parseFrame(frame.dropLast()))
        XCTAssertNil(SyncProtocol.parseFrame(bytes("04341202010000")))
    }

    func testOldWatchKeepsUsingLegacyRecordsAndCommands() throws {
        let old = try XCTUnwrap(SyncProtocol.parseStatus(bytes("0101000000000000000201000000000000ff10")))
        XCTAssertFalse(old.supportsHealthSync)
        XCTAssertTrue(old.isRecording)
        var transfer = HealthTransfer(storeId: old.storeId, after: 0, token: nil)
        XCTAssertEqual(transfer.request, SyncProtocol.readAfter(0))
        XCTAssertEqual(transfer.receive(.records(records), storeId: old.storeId), .receiving)
        XCTAssertEqual(transfer.receive(.end(258), storeId: old.storeId), .finished(258, records))
    }

    func testStalledTransferRestartsFromLastSavedPage() {
        var first = HealthTransfer(storeId: 42, after: 7, token: 1)
        XCTAssertEqual(first.receive(.pageRecords(token: 1, count: 1, records: [records[1]]), storeId: 42), .receiving)
        // A timeout discards the unfinished request. The archive still has only records up to 7.
        var retry = HealthTransfer(storeId: 42, after: 7, token: 2)
        XCTAssertEqual(retry.request, SyncProtocol.readPage(after: 7, storeId: 42, token: 2))
        XCTAssertEqual(retry.receive(.pageEnd(token: 1, id: 258, count: 1), storeId: 42), .ignored)
        XCTAssertEqual(retry.receive(.pageEnd(token: 2, id: 258, count: 1), storeId: 42), .incomplete)
        XCTAssertEqual(retry.receive(.pageRecords(token: 2, count: 1, records: [records[1]]), storeId: 42), .receiving)
        XCTAssertEqual(retry.receive(.pageEnd(token: 2, id: 258, count: 1), storeId: 42), .finished(258, [records[1]]))
    }

    func testBacklogContinuesAfterEachFullPage() {
        let page = (1...240).map { id in
            HealthRecord(id: UInt32(id), type: .steps, start: records[0].start, duration: 60, value: 10)
        }
        var transfer = HealthTransfer(storeId: 52, after: 0, token: 8)
        var archive = HealthArchive(file: nil)
        archive.use(storeId: 52)
        for start in stride(from: 0, to: page.count, by: 30) {
            let batch = Array(page[start..<start + 30])
            XCTAssertEqual(transfer.receive(.pageRecords(token: 8, count: batch.count, records: batch), storeId: 52),
                           .receiving)
        }
        let end = transfer.receive(.pageEnd(token: 8, id: 240, count: 240), storeId: 52)
        guard case .finished(let id, let saved) = end else { return XCTFail("Expected a complete page") }
        XCTAssertTrue(archive.add(saved, upTo: id, now: records[0].endDate))
        let next = HealthTransfer(storeId: 52, after: archive.lastId, token: 9)
        XCTAssertEqual(next.request, SyncProtocol.readPage(after: 240, storeId: 52, token: 9))
        XCTAssertEqual(archive.records.count, 240)
    }

    func testOldStoreFramesCannotFinishTheNewStoreTransfer() {
        var transfer = HealthTransfer(storeId: 52, after: 0, token: 9)
        XCTAssertEqual(transfer.receive(.pageEnd(token: 9, id: 258, count: 0), storeId: 42), .ignored)
        XCTAssertEqual(transfer.request, SyncProtocol.readPage(after: 0, storeId: 52, token: 9))
        XCTAssertEqual(transfer.receive(.pageRecords(token: 9, count: 1, records: [records[0]]), storeId: 52), .receiving)
        XCTAssertEqual(transfer.receive(.pageEnd(token: 9, id: 7, count: 1), storeId: 52), .finished(7, [records[0]]))
    }

    func testHealthSyncMessages() throws {
        XCTAssertEqual(
            String(data: HealthSyncStatus.request(id: 4), encoding: .utf8),
            #"{"id":4,"t":"health-sync?"}"#
        )
        XCTAssertEqual(
            String(data: HealthSyncStatus.request(id: 5, turnOn: true), encoding: .utf8),
            #"{"id":5,"on":true,"t":"health-sync?"}"#
        )
        let json = """
            {"t":"health-sync","id":5,"store":1234567890123456789,"recording":false,
             "missing":["android.permission.BODY_SENSORS_BACKGROUND"],"waiting":0,
             "latest":{"1":1765325100},"synced":1765325200,"finish":"Finish on the watch."}
            """
        let status = try XCTUnwrap(HealthSyncStatus(Data(json.utf8)))
        XCTAssertEqual(status.store, 1_234_567_890_123_456_789)
        XCTAssertFalse(status.recording)
        XCTAssertEqual(status.waiting, 0)
        XCTAssertEqual(status.missing, ["android.permission.BODY_SENSORS_BACKGROUND"])
        XCTAssertEqual(status.latestDate(for: .steps), Date(timeIntervalSince1970: 1_765_325_100))
        XCTAssertNil(status.latestDate(for: .heartRate))
        XCTAssertEqual(status.lastSync, Date(timeIntervalSince1970: 1_765_325_200))
        XCTAssertEqual(status.finish, "Finish on the watch.")
        XCTAssertNil(status.stress)
        let sdkMissing = Data(#"{"t":"health-sync","id":6,"store":1,"recording":true,"missing":[],"stress":{"available":false,"status":"SDK missing"}}"#.utf8)
        XCTAssertEqual(HealthSyncStatus(sdkMissing)?.stress?.available, false)
        XCTAssertEqual(HealthSyncStatus(sdkMissing)?.stress?.status, "SDK missing")
        XCTAssertNil(HealthSyncStatus(Data(#"{"t":"health-sync","id":5}"#.utf8)))
        XCTAssertNil(HealthSyncStatus(Data(#"{"t":"state","recording":false}"#.utf8)))
    }
}

final class HealthArchiveTests: XCTestCase {
    private let now = Date(timeIntervalSince1970: 1_765_330_000)
    private let file = FileManager.default.temporaryDirectory.appending(path: "\(UUID()).bin")

    override func tearDown() { try? FileManager.default.removeItem(at: file) }

    private func record(
        _ id: UInt32, _ type: HealthType = .steps, at offset: Double, duration: UInt16 = 60, value: Float = 10
    ) -> HealthRecord {
        HealthRecord(
            id: id, type: type, start: UInt32(now.timeIntervalSince1970 + offset), duration: duration, value: value
        )
    }

    func testSurvivesARestartWithoutDuplicates() {
        var archive = HealthArchive(file: file)
        archive.use(storeId: .max)
        XCTAssertTrue(archive.add([record(1, at: -600), record(2, at: -300)], upTo: 2, now: now))
        // The acknowledgement got lost: the watch sends the second one again
        XCTAssertTrue(archive.add([record(2, at: -300), record(3, at: -60)], upTo: 3, now: now))
        let restored = HealthArchive(file: file)
        XCTAssertEqual(restored.records.map(\.id), [1, 2, 3])
        XCTAssertEqual(restored.lastId, 3)
        XCTAssertEqual(restored.storeId, .max)
    }

    func testChangedStoreAcceptsLowerIdsAndReplacesTheOldArchive() {
        var archive = HealthArchive(file: file)
        archive.use(storeId: 42)
        XCTAssertTrue(archive.add([record(258, at: -300)], upTo: 258, now: now))
        archive.use(storeId: 52)
        XCTAssertTrue(archive.add([], upTo: 0, now: now))
        let empty = HealthArchive(file: file)
        XCTAssertEqual(empty.storeId, 52)
        XCTAssertEqual(empty.lastId, 0)
        XCTAssertTrue(empty.records.isEmpty)
        XCTAssertTrue(archive.add([record(1, .heartRate, at: -60)], upTo: 1, now: now))
        let restored = HealthArchive(file: file)
        XCTAssertEqual(restored.records.map(\.id), [1])
        XCTAssertEqual(restored.records.map(\.type), [.heartRate])
    }

    func testReplacedWatchHistoryStaysAvailableForHealthExport() {
        defer { try? FileManager.default.removeItem(at: file.deletingPathExtension().appendingPathExtension("retained")) }
        var archive = HealthArchive(file: file)
        archive.use(storeId: 42)
        XCTAssertTrue(archive.add([record(258, at: -300)], upTo: 258, now: now))
        XCTAssertTrue(archive.retainForHealth())
        archive.use(storeId: 52)
        XCTAssertTrue(archive.add([record(1, .heartRate, at: -60)], upTo: 1, now: now))
        let restored = HealthArchive(file: file)
        XCTAssertEqual(restored.storeId, 52)
        let retired = restored.retainedForHealth(now: now)
        XCTAssertEqual(retired.map(\.storeId), [42])
        XCTAssertEqual(retired.first?.records.map(\.id), [258])
        XCTAssertTrue(restored.retainedForHealth(now: now.addingTimeInterval(31 * 86_400)).isEmpty)
    }

    func testAnInterruptedSaveIsIgnored() throws {
        var archive = HealthArchive(file: file)
        archive.use(storeId: 1)
        XCTAssertTrue(archive.add([record(1, at: -600)], upTo: 1, now: now))
        // The records were written, but not yet that they are complete
        let handle = try FileHandle(forUpdating: file)
        try handle.seekToEnd()
        try handle.write(contentsOf: SyncProtocol.encode([record(2, at: -300)]) + Data([1, 2, 3]))
        try handle.close()
        var restored = HealthArchive(file: file)
        XCTAssertEqual(restored.records.map(\.id), [1])
        XCTAssertTrue(restored.add([record(2, at: -300), record(3, .sleep, at: -200)], upTo: 3, now: now))
        XCTAssertTrue(restored.add([record(4, at: -100)], upTo: 4, now: now))
        let again = HealthArchive(file: file)
        XCTAssertEqual(again.records.map(\.id), [1, 2, 3, 4])
        XCTAssertEqual(again.byType[.steps]?.map(\.id), [1, 2, 4])
    }

    func testOldRecordsLeaveTheFile() {
        var archive = HealthArchive(file: file)
        XCTAssertTrue(archive.add([record(1, at: -60), record(2, at: -30)], upTo: 2, now: now))
        let later = now.addingTimeInterval(32 * 86_400)
        XCTAssertTrue(archive.add([record(3, at: 32 * 86_400 - 60)], upTo: 3, now: later))
        XCTAssertEqual(archive.records.map(\.id), [3])
        XCTAssertEqual(HealthArchive(file: file).records.map(\.id), [3])
    }

    func testTrends() throws {
        var calendar = Calendar(identifier: .gregorian)
        calendar.timeZone = TimeZone(identifier: "UTC")!
        let midnight = calendar.startOfDay(for: now).timeIntervalSince(now)
        var records: [HealthRecord] = []
        func add(_ type: HealthType, _ offset: Double, _ value: Float) {
            records.append(record(UInt32(records.count + 1), type, at: offset, duration: 0, value: value))
        }
        for day in (1...14).reversed() {
            let noon = midnight - Double(day) * 86_400 + 43_200
            add(.steps, noon, day <= 7 ? 9000 : 6000)
            // Readings of 50, 51, … 69 BPM
            for index in 0..<20 { add(.heartRate, noon + Double(index) * 60, 50 + Float(index)) }
        }
        var archive = HealthArchive(file: nil)
        XCTAssertTrue(archive.add(records, upTo: UInt32(records.count), now: now))
        XCTAssertEqual(archive.weeklyAverage(.steps, ago: 1, now: now, calendar: calendar), 9000)
        XCTAssertEqual(archive.weeklyAverage(.steps, ago: 8, now: now, calendar: calendar), 6000)
        XCTAssertNil(archive.weeklyAverage(.floors, ago: 1, now: now, calendar: calendar))
        // The lowest tenth of twenty is 50 and 51
        XCTAssertEqual(try XCTUnwrap(archive.restingHeartRate(days: 7, now: now, calendar: calendar)), 50.5, accuracy: 0.01)
        XCTAssertNil(archive.restingHeartRate(days: 1, now: now, calendar: calendar))
    }

    func testForgetsAfterThirtyDaysAndWithANewDatabase() {
        var archive = HealthArchive(file: nil)
        archive.use(storeId: 1)
        XCTAssertTrue(archive.add([record(1, at: -31 * 86_400), record(2, at: -60)], upTo: 2, now: now))
        XCTAssertEqual(archive.records.map(\.id), [2])
        archive.use(storeId: 2)
        XCTAssertEqual(archive.lastId, 0)
        XCTAssertTrue(archive.records.isEmpty)
    }

    func testDaysAndNights() {
        var calendar = Calendar(identifier: .gregorian)
        calendar.timeZone = TimeZone(identifier: "UTC")!
        let midnight = calendar.startOfDay(for: now).timeIntervalSince(now)
        var archive = HealthArchive(file: nil)
        let records = [
            record(1, at: midnight - 60, value: 100),
            record(2, at: midnight + 60, value: 5),
            record(3, .sleep, at: midnight - 3600, duration: 7 * 3600, value: 1),
            record(4, .heartRate, at: midnight + 120, value: 60),
            record(5, .heartRate, at: midnight + 240, value: 90)
        ]
        XCTAssertTrue(archive.add(records, upTo: 5, now: now))
        XCTAssertEqual(archive.today(.steps, now: now, calendar: calendar), 5)
        XCTAssertEqual(archive.today(.sleep, now: now, calendar: calendar), 7)
        XCTAssertEqual(archive.today(.heartRate, now: now, calendar: calendar), 90)
        XCTAssertNil(archive.today(.floors, now: now, calendar: calendar))
        XCTAssertEqual(archive.daily(.steps, days: 7, now: now, calendar: calendar).map(\.high), [100, 5])
        let hours = archive.hourly(.heartRate, on: now, calendar: calendar)
        XCTAssertEqual(hours.map(\.low), [60])
        XCTAssertEqual(hours.map(\.high), [90])
    }
}

final class HealthExportProgressTests: XCTestCase {
    private let steps = HealthRecord(id: 19, type: .steps, start: 1_765_324_800, duration: 60, value: 12)
    private let heart = HealthRecord(id: 8, type: .heartRate, start: 1_765_324_805, duration: 0, value: 75)

    func testPermissionGrantedLaterPicksUpEarlierRecords() {
        var progress = HealthExportProgress()
        let savedAt = Date(timeIntervalSince1970: 1_765_325_000)
        progress.complete(.steps, store: 42, through: steps.id, savedAt: savedAt)
        XCTAssertEqual(progress.pending([steps], kind: .steps, store: 42, canWrite: true, locked: false), [])
        XCTAssertEqual(progress.pending([heart], kind: .heartRate, store: 42, canWrite: false, locked: false), [])
        XCTAssertEqual(progress.cursor(for: .heartRate, store: 42), 0)
        XCTAssertNil(progress.lastSaved[.heartRate])
        XCTAssertEqual(progress.pending([heart], kind: .heartRate, store: 42, canWrite: true, locked: false), [heart])
        XCTAssertEqual(progress.lastSaved[.steps], savedAt)
    }

    func testLockedPhoneLeavesPendingDataAcrossARestart() throws {
        var progress = HealthExportProgress()
        progress.complete(.heartRate, store: 42, through: 7, savedAt: .now)
        XCTAssertEqual(progress.pending([heart], kind: .heartRate, store: 42, canWrite: true, locked: true), [])
        let stored = try JSONEncoder().encode(progress)
        let restored = try JSONDecoder().decode(HealthExportProgress.self, from: stored)
        XCTAssertEqual(restored.cursor(for: .heartRate, store: 42), 7)
        XCTAssertEqual(restored.pending([heart], kind: .heartRate, store: 42, canWrite: true, locked: false), [heart])
    }

    func testReinstalledWatchHasAnIndependentCursor() {
        var progress = HealthExportProgress()
        progress.complete(.heartRate, store: 42, through: 800, savedAt: .now)
        XCTAssertEqual(progress.pending([heart], kind: .heartRate, store: 52, canWrite: true, locked: false), [heart])
        progress.complete(.heartRate, store: 52, through: heart.id, savedAt: .now)
        XCTAssertEqual(progress.cursor(for: .heartRate, store: 42), 800)
        XCTAssertEqual(progress.cursor(for: .heartRate, store: 52), heart.id)
    }

    func testReplayResetsProgressButKeepsLastSaveDate() {
        var progress = HealthExportProgress()
        let date = Date(timeIntervalSince1970: 1_765_325_000)
        progress.complete(.steps, store: 42, through: steps.id, savedAt: date)
        progress.workouts[19] = [.workouts, .routes]
        progress.reset()
        XCTAssertEqual(progress.pending([steps], kind: .steps, store: 42, canWrite: true, locked: false), [steps])
        XCTAssertTrue(progress.workouts.isEmpty)
        XCTAssertEqual(progress.lastSaved[.steps], date)
    }
}

@MainActor
final class HealthExporterTests: XCTestCase {
    private func sample(_ type: HealthType, _ value: Float) -> HKSample? {
        HealthExporter.sample(
            HealthRecord(id: 9, type: type, start: 1_765_324_800, duration: 300, value: value),
            storeId: 4, device: nil
        )
    }

    func testExportsMeasuredSdnnOnlyAndUsesAStableIdentifier() throws {
        var record = HealthRecord(id: 11, type: .hrvSDNN, start: 1_765_324_800, duration: 60, value: 20)
        let sdnn = try XCTUnwrap(HealthExporter.sample(record, storeId: 52, device: nil) as? HKQuantitySample)
        XCTAssertEqual(sdnn.quantityType.identifier, HKQuantityTypeIdentifier.heartRateVariabilitySDNN.rawValue)
        XCTAssertEqual(sdnn.quantity.doubleValue(for: .secondUnit(with: .milli)), 20, accuracy: 0.001)
        XCTAssertEqual(sdnn.metadata?[HKMetadataKeySyncIdentifier] as? String, "notwearable-52-11")
        record.type = .stress
        XCTAssertNil(HealthExporter.sample(record, storeId: 52, device: nil))
        record.type = .hrvRMSSD
        XCTAssertNil(HealthExporter.sample(record, storeId: 52, device: nil))
    }

    func testReplayUsesTheSameSyncIdAndVersionAcrossPermissionChanges() throws {
        let record = HealthRecord(id: 19, type: .steps, start: 1_765_324_800, duration: 60, value: 12)
        let first = try XCTUnwrap(HealthExporter.sample(record, storeId: 42, device: nil))
        let replay = try XCTUnwrap(HealthExporter.sample(record, storeId: 42, device: nil))
        let reinstalled = try XCTUnwrap(HealthExporter.sample(record, storeId: 52, device: nil))
        XCTAssertEqual(first.metadata?[HKMetadataKeySyncIdentifier] as? String,
                       replay.metadata?[HKMetadataKeySyncIdentifier] as? String)
        XCTAssertEqual(first.metadata?[HKMetadataKeySyncVersion] as? Int, replay.metadata?[HKMetadataKeySyncVersion] as? Int)
        XCTAssertNotEqual(first.metadata?[HKMetadataKeySyncIdentifier] as? String,
                          reinstalled.metadata?[HKMetadataKeySyncIdentifier] as? String)
    }

    func testDailyEnergySkipsEveryIntervalOverlappingWorkoutEnergy() throws {
        let record = HealthRecord(id: 19, type: .calories, start: 1_765_324_800, duration: 600, value: 30)
        let active = try XCTUnwrap(HealthExporter.estimatedActiveEnergy(record, weight: 60, workouts: []))
        XCTAssertEqual(active, 20, accuracy: 0.001)
        let overlapsStart = DateInterval(start: record.startDate.addingTimeInterval(-60), duration: 120)
        let overlapsEnd = DateInterval(start: record.endDate.addingTimeInterval(-60), duration: 120)
        let contained = DateInterval(start: record.startDate.addingTimeInterval(60), duration: 60)
        for workout in [overlapsStart, overlapsEnd, contained] {
            XCTAssertNil(HealthExporter.estimatedActiveEnergy(record, weight: 60, workouts: [workout]))
        }
        let adjacent = DateInterval(start: record.endDate, duration: 120)
        XCTAssertEqual(HealthExporter.estimatedActiveEnergy(record, weight: 60, workouts: [adjacent]), active)
        let resting = HealthRecord(id: 20, type: .calories, start: record.start, duration: 600, value: 8)
        XCTAssertNil(HealthExporter.estimatedActiveEnergy(resting, weight: 60, workouts: []))
        XCTAssertNil(HealthExporter.sample(record, storeId: 42, device: nil))
    }

    func testSamples() throws {
        let steps = try XCTUnwrap(sample(.steps, 412) as? HKQuantitySample)
        XCTAssertEqual(steps.quantity.doubleValue(for: .count()), 412)
        XCTAssertEqual(steps.endDate.timeIntervalSince(steps.startDate), 300)
        XCTAssertEqual(steps.metadata?[HKMetadataKeySyncIdentifier] as? String, "notwearable-4-9")
        let heart = try XCTUnwrap(sample(.heartRate, 72) as? HKQuantitySample)
        XCTAssertEqual(heart.quantity.doubleValue(for: HKUnit(from: "count/min")), 72)
        XCTAssertTrue(sample(.sleep, 1) is HKCategorySample)
        XCTAssertNil(sample(.calories, 100))
    }
}

final class SigningTests: XCTestCase {
    func testAppAndWidgetPickTheSameGroup() {
        let shared = "group.com.notwearable.app.TEAM"
        let app = ["group.com.notwearable.app.TEAM.TEAM", shared]
        let widget = ["group.com.notwearable.app.TEAM.widget.TEAM", shared]
        XCTAssertEqual(Signing.candidates(app).first, shared)
        XCTAssertEqual(Signing.candidates(widget).first, shared)
        XCTAssertEqual(Signing.candidates([]), [Signing.declaredGroup])
    }

    func testReadsEntitlementsFromAProfile() {
        let plist = """
        <?xml version="1.0" encoding="UTF-8"?><plist version="1.0"><dict><key>Entitlements</key><dict>
        <key>com.apple.security.application-groups</key><array><string>group.x</string></array></dict></dict></plist>
        """
        let profile = bytes("3082ff00") + Data(plist.utf8) + bytes("00ff")
        let entitlements = Signing.entitlements(inProfile: profile)
        XCTAssertEqual(entitlements?["com.apple.security.application-groups"] as? [String], ["group.x"])
        XCTAssertNil(Signing.entitlements(inProfile: bytes("3082ff00")))
    }
}

/// The same bytes as SharingTest.kt.
final class SharingTests: XCTestCase {
    func testFileMessageRoundTrip() {
        let message = Sharing.fileMessage(name: "a.txt", type: "text/plain", data: Data("hi".utf8))
        XCTAssertEqual(message.first, UInt8(ascii: "F"))
        let file = Sharing.parseFile(message)
        XCTAssertEqual(file?.name, "a.txt")
        XCTAssertEqual(file?.type, "text/plain")
        XCTAssertEqual(file?.data, Data("hi".utf8))
    }

    func testReadsTheWatchsFormat() {
        // "F", header length 33 little-endian, {"name":"b.jpg","type":"image/jpeg"}, then 0xFF 0xD8
        let header = Data(#"{"name":"b.jpg","type":"image/jpeg"}"#.utf8)
        var message = Data("F".utf8)
        message.append(UInt8(header.count))
        message.append(0)
        message += header + Data([0xFF, 0xD8])
        let file = Sharing.parseFile(message)
        XCTAssertEqual(file?.name, "b.jpg")
        XCTAssertEqual(file?.data, Data([0xFF, 0xD8]))
    }
}

final class SpokenReminderTests: XCTestCase {
    func testWithoutADate() {
        let (title, due) = AgendaService.reminder(from: "remind me to buy milk")
        XCTAssertEqual(title, "Buy milk")
        XCTAssertNil(due)
    }

    func testWithADate() {
        let (title, due) = AgendaService.reminder(from: "Remind me to call Omar tomorrow at 5 pm")
        XCTAssertEqual(title, "Call Omar")
        let date = try! XCTUnwrap(due)
        XCTAssertTrue(Calendar.current.isDateInTomorrow(date))
        XCTAssertEqual(Calendar.current.component(.hour, from: date), 17)
    }
}

final class ShortcutRunnerTests: XCTestCase {
    func testLinkKeepsTheNameWhole() throws {
        let url = try XCTUnwrap(ShortcutRunner.url(for: "Lights & Fan 50%"))
        let items = URLComponents(url: url, resolvingAgainstBaseURL: false)?.queryItems
        XCTAssertEqual(url.scheme, "shortcuts")
        XCTAssertEqual(url.host, "run-shortcut")
        XCTAssertEqual(items?.first { $0.name == "name" }?.value, "Lights & Fan 50%")
    }
}
