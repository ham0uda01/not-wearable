import XCTest
@testable import NotWearable

final class WatchPlaceTests: XCTestCase {
    private let now = Date(timeIntervalSince1970: 1_800_000_000)

    /// `north` is in thousandths of a degree: about 111 m each.
    private func place(north: Double = 0, accuracy: Double = 20, ago: TimeInterval = 0) -> WatchPlace {
        WatchPlace(
            latitude: 51 + north / 1000, longitude: 0, accuracy: accuracy, date: now.addingTimeInterval(-ago)
        )
    }

    private func keep(_ current: WatchPlace?, _ candidate: WatchPlace) -> WatchPlace? {
        WatchPlace.keeping(current, offering: candidate, now: now)
    }

    func testFirstPlace() {
        XCTAssertEqual(keep(nil, place()), place())
        XCTAssertNil(keep(nil, place(accuracy: -1)))
        XCTAssertNil(keep(nil, place(accuracy: 3000)))
        XCTAssertNil(keep(nil, place(ago: 600)))
    }

    func testStaleOrRoughNeverReplaces() {
        let old = place(ago: 3600)
        XCTAssertEqual(keep(old, place(north: 50, ago: 600)), old)
        XCTAssertEqual(keep(old, place(north: 50, accuracy: 5000)), old)
        // Older than the kept one
        let recent = place(ago: 10)
        XCTAssertEqual(keep(recent, place(north: 50, ago: 30)), recent)
    }

    func testNewerPlaceElsewhereReplaces() {
        let new = place(north: 20, accuracy: 200)
        XCTAssertEqual(keep(place(ago: 300), new), new)
    }

    func testRougherFixAtTheSamePlaceOnlyMovesTheTime() {
        let kept = keep(place(ago: 300), place(north: 0.2, accuracy: 100))
        XCTAssertEqual(kept, place())
    }

    func testBetterFixReplaces() {
        let new = place(north: 0.2, accuracy: 5)
        XCTAssertEqual(keep(place(accuracy: 60, ago: 300), new), new)
    }

    func testLaterConnectionWithoutAPlace() {
        let saved = place(ago: 3600)
        XCTAssertTrue(saved.isOutdated(by: now))
        XCTAssertFalse(saved.isOutdated(by: saved.date.addingTimeInterval(60)))
        XCTAssertFalse(saved.isOutdated(by: nil))
    }

    func testAge() {
        XCTAssertEqual(place(ago: 30).ageText(now: now), "Just now")
        XCTAssertEqual(place(ago: -30).ageText(now: now), "Just now")
        XCTAssertEqual(place(ago: 5 * 60).ageText(now: now), "5 min ago")
        XCTAssertEqual(place(ago: 3600).ageText(now: now), "1 hour ago")
        XCTAssertEqual(place(ago: 5 * 3600).ageText(now: now), "5 hours ago")
        XCTAssertEqual(place(ago: 86400).ageText(now: now), "1 day ago")
        XCTAssertEqual(place(ago: 3 * 86400).ageText(now: now), "3 days ago")
    }

    func testAccuracy() {
        XCTAssertEqual(place(accuracy: 5).accuracyText(), "Within 50 m")
        XCTAssertEqual(place(accuracy: 65).accuracyText(), "Within 100 m")
        XCTAssertEqual(place(accuracy: 400).accuracyText(), "Within 500 m")
        XCTAssertEqual(place(accuracy: 1000).accuracyText(), "Within 2 km")
    }

    func testOldOrRoughIsNeverShownAsExact() {
        XCTAssertTrue(place().showsPin(now: now))
        XCTAssertNil(place().caution(now: now))
        XCTAssertFalse(place(ago: 7200).showsPin(now: now))
        XCTAssertNotNil(place(ago: 7200).caution(now: now))
        XCTAssertFalse(place(accuracy: 400).showsPin(now: now))
        XCTAssertNotNil(place(accuracy: 400).caution(now: now))
    }

    func testStoreKeepsOnePlaceOutOfBackups() throws {
        let file = URL.temporaryDirectory.appending(path: UUID().uuidString).appending(path: "place.json")
        let store = WatchPlaceStore(file: file)
        store.save(place(north: 1))
        store.save(place(north: 2))
        XCTAssertEqual(store.load(), place(north: 2))
        let values = try URL(fileURLWithPath: file.path).resourceValues(forKeys: [.isExcludedFromBackupKey])
        XCTAssertEqual(values.isExcludedFromBackup, true)
        store.delete()
        XCTAssertNil(store.load())
    }
}
