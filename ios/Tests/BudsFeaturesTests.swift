import XCTest
@testable import NotWearable

final class BudsFeaturesTests: XCTestCase {
    func testSnapshotRoundTripPreservesUnknownsAndTimestamp() throws {
        let folder = FileManager.default.temporaryDirectory.appending(path: UUID().uuidString)
        let file = folder.appending(path: "buds.json")
        defer { try? FileManager.default.removeItem(at: folder) }

        XCTAssertNil(BudsSnapshot.load(from: file))
        let snapshot = BudsSnapshot(name: "Sam's Buds", left: 0, caseLevel: 76, noise: .ambient,
                                    updatedAt: Date(timeIntervalSinceReferenceDate: 42))
        try snapshot.save(to: file)
        let loaded = try XCTUnwrap(BudsSnapshot.load(from: file))
        XCTAssertEqual(loaded, snapshot)
        XCTAssertNil(loaded.right)
        XCTAssertEqual(loaded.lowerEarbud, 0)
        XCTAssertEqual(BudsSnapshot(left: 90, right: 45).lowerEarbud, 45)
        XCTAssertNil(BudsSnapshot(caseLevel: 80).lowerEarbud)
        XCTAssertFalse(BudsSnapshot().hasBattery)
    }

    func testLowBatteryThresholdsAndIndependentRearming() throws {
        var rule = BudsLowBatteryRule()
        XCTAssertEqual(rule.observe([.left: 21, .right: 20, .caseLevel: 18], alertsOn: true), [.right])
        XCTAssertEqual(rule.observe([.left: 0, .right: 15], alertsOn: true), [.left])
        XCTAssertEqual(rule.observe([.left: 30, .right: 31], alertsOn: false), [])

        let encoded = try JSONEncoder().encode(rule)
        rule = try JSONDecoder().decode(BudsLowBatteryRule.self, from: encoded)
        XCTAssertEqual(rule.observe([.left: 20, .right: 20], alertsOn: false), [])
        XCTAssertEqual(rule.observe([.left: 20, .right: 20], alertsOn: true), [.right])
        XCTAssertEqual(rule.observe([:], alertsOn: true), [])
        XCTAssertEqual(rule.observe([.left: 31], alertsOn: true), [])
        XCTAssertEqual(rule.observe([.left: 20, .right: 20], alertsOn: true), [.left])
    }

    func testPresetSelectionUsesStableIDsAcrossRenameReorderAndReload() throws {
        var list = BudsPresetList()
        var gym = BudsPreset(name: " Gym ", noise: .ambient, level: 2, equalizer: .bassBoost)
        let flight = BudsPreset(name: "Flight", noise: .anc, level: 4, equalizer: .balanced)
        list.save(gym)
        list.save(flight)
        XCTAssertEqual(list.presets.map(\.name), ["Gym", "Flight"])

        gym.name = "Training"
        list.save(gym)
        list.move(from: IndexSet(integer: 1), to: 0)
        XCTAssertEqual(list.presets.map(\.id), [flight.id, gym.id])
        XCTAssertEqual(list.presets.map(\.name), ["Flight", "Training"])
        list.move(from: IndexSet(integer: 0), to: 2)
        XCTAssertEqual(list.presets.map(\.id), [gym.id, flight.id])
        list.delete(at: IndexSet(integer: 1))
        let saved = try JSONEncoder().encode(list)
        XCTAssertEqual(try JSONDecoder().decode(BudsPresetList.self, from: saved).presets, [gym])
    }

    func testPresetCommandsValidateWholeCombinationAgainstModel() throws {
        let flight = BudsPreset(name: "Flight", noise: .anc, level: 4, equalizer: .balanced)
        XCTAssertEqual(try flight.commands(for: .buds4Pro), [.noise(.anc), .ancLevel(4), .equalizer(.balanced)])
        XCTAssertThrowsError(try flight.commands(for: .buds4))
        XCTAssertThrowsError(try flight.commands(for: .buds))

        let curve = Array(repeating: 2, count: 9)
        let gym = BudsPreset(name: "Gym", noise: .ambient, level: 1, equalizer: .custom, curve: curve)
        XCTAssertEqual(try gym.commands(for: .buds3Pro), [.noise(.ambient), .ambientLevel(1), .curve(curve)])
        XCTAssertThrowsError(try gym.commands(for: .buds4Pro))
    }
}
