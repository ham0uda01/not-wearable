import XCTest
@testable import NotWearable

/// The same rules as in MusicSyncTest.kt.
final class MusicRulesTests: XCTestCase {
    private func item(_ id: String, _ state: MusicItem.State = .waiting, size: Int = 5_000_000) -> MusicItem {
        MusicItem(id: id, name: "\(id).mp3", size: size, state: state)
    }

    private func ready(_ change: (inout MusicRules.Conditions) -> Void = { _ in }) -> MusicRules.Conditions {
        var now = MusicRules.Conditions(canTalk: true, watchAnswered: true, listIsFresh: true, battery: 80, freeBytes: 10_000_000_000)
        change(&now)
        return now
    }

    func testSkipsWhatCannotBeSent() {
        XCTAssertNil(MusicRules.skipReason(name: "a.mp3", size: 1000))
        XCTAssertNil(MusicRules.skipReason(name: "A.M4A", size: Sharing.largestFile))
        XCTAssertEqual(MusicRules.skipReason(name: "a.mp3", size: Sharing.largestFile + 1), "Over 16 MB: too large to send over Bluetooth.")
        XCTAssertEqual(MusicRules.skipReason(name: "a.mp3", size: 0), "The file is empty.")
        XCTAssertEqual(MusicRules.skipReason(name: "a.aiff", size: 1000), "The watch can't play this kind of file.")
        XCTAssertEqual(MusicRules.skipReason(name: "cover.jpg", size: 1000), "The watch can't play this kind of file.")
    }

    func testIdsFollowTheFile() {
        let id = MusicRules.trackID(path: "A/b.mp3", size: 10, modified: 5)
        XCTAssertEqual(id, MusicRules.trackID(path: "A/b.mp3", size: 10, modified: 5))
        XCTAssertNotEqual(id, MusicRules.trackID(path: "A/b.mp3", size: 11, modified: 5))
        XCTAssertNotEqual(id, MusicRules.trackID(path: "A/b.mp3", size: 10, modified: 6))
        XCTAssertNotEqual(id, MusicRules.trackID(path: "B/b.mp3", size: 10, modified: 5))
        // What the watch accepts as an id
        XCTAssertEqual(id.count, 32)
        XCTAssertTrue(id.allSatisfy { $0.isHexDigit })
    }

    func testSendsInOrderOneAtATime() {
        let queue = [item("a"), item("b")]
        XCTAssertEqual(MusicRules.next(queue, onWatch: [], ready()), .send("a"))
        XCTAssertEqual(MusicRules.next(queue, onWatch: [], ready { $0.isSending = true }), .stop(.busy))
        XCTAssertEqual(MusicRules.next([item("a", .onWatch), item("b")], onWatch: ["a"], ready()), .send("b"))
        XCTAssertEqual(MusicRules.next([item("a", .onWatch), item("b", .skipped)], onWatch: [], ready()), .nothing)
        XCTAssertEqual(MusicRules.next([], onWatch: [], ready()), .nothing)
    }

    func testNeverSendsWhatTheWatchHas() {
        XCTAssertEqual(MusicRules.next([item("a")], onWatch: ["a"], ready()), .nothing)
        XCTAssertEqual(MusicRules.next([item("a"), item("b")], onWatch: ["a"], ready()), .send("b"))
        // Sent but not confirmed: wait for the watch's list
        XCTAssertEqual(MusicRules.next([item("a")], onWatch: [], ready { $0.listIsFresh = false }), .stop(.busy))
    }

    func testWaitsForTheWatch() {
        let queue = [item("a")]
        XCTAssertEqual(MusicRules.next(queue, onWatch: [], ready { $0.canTalk = false }), .stop(.notConnected))
        // An older Not Wearable never answers
        XCTAssertEqual(MusicRules.next(queue, onWatch: [], ready { $0.watchAnswered = false }), .stop(.noAnswer))
    }

    func testRestsBetweenTracks() {
        let queue = [item("a")]
        XCTAssertEqual(MusicRules.next(queue, onWatch: [], ready { $0.sinceLastSaved = 1 }), .stop(.resting))
        XCTAssertEqual(MusicRules.next(queue, onWatch: [], ready { $0.sinceLastSaved = MusicRules.rest }), .send("a"))
    }

    func testStopsAtFifteenPercentUnlessCharging() {
        let queue = [item("a")]
        XCTAssertEqual(MusicRules.next(queue, onWatch: [], ready { $0.battery = 15 }), .stop(.lowBattery(15)))
        XCTAssertEqual(MusicRules.next(queue, onWatch: [], ready { $0.battery = 16 }), .send("a"))
        XCTAssertEqual(MusicRules.next(queue, onWatch: [], ready { $0.battery = 10; $0.isCharging = true }), .send("a"))
        XCTAssertEqual(MusicRules.next(queue, onWatch: [], ready { $0.battery = nil }), .send("a"))
    }

    func testStopsWhenStorageIsLow() {
        let queue = [item("a", size: 5_000_000)]
        let reserve = MusicRules.storageReserve
        XCTAssertEqual(MusicRules.next(queue, onWatch: [], ready { $0.freeBytes = reserve + 4_999_999 }), .stop(.lowStorage))
        XCTAssertEqual(MusicRules.next(queue, onWatch: [], ready { $0.freeBytes = reserve + 5_000_000 }), .send("a"))
        XCTAssertEqual(MusicRules.next(queue, onWatch: [], ready { $0.freeBytes = nil }), .send("a"))
    }

    func testStaysStoppedAfterARefusal() {
        XCTAssertEqual(MusicRules.next([item("a")], onWatch: [], ready { $0.refused = .lowStorage }), .stop(.lowStorage))
    }

    func testReconcilesWithTheWatchsList() {
        let queue = [item("a"), item("b", .onWatch), item("c", .onWatch), item("d", .skipped)]
        let done = MusicRules.reconcile(queue, onWatch: ["a", "c"])
        XCTAssertEqual(done.map(\.state), [.onWatch, .removed, .onWatch, .skipped])
    }

    func testKnownTracksAreNotAddedAgain() {
        let queue = [item("a", .onWatch), item("b", .removed), item("c", .skipped), item("d")]
        let added = MusicRules.adding([item("a"), item("b"), item("c"), item("d"), item("e")], to: queue, byHand: false)
        XCTAssertEqual(added.map(\.id), ["a", "b", "c", "d", "e"])
        XCTAssertEqual(added.map(\.state), [.onWatch, .removed, .skipped, .waiting, .waiting])
        // By hand, a removed or failed track is sent again, one on the watch is not
        let byHand = MusicRules.adding([item("a"), item("b"), item("c")], to: queue, byHand: true)
        XCTAssertEqual(byHand.map(\.state), [.onWatch, .waiting, .waiting, .waiting])
    }

    func testAutoSyncOnlyTakesNewFiles() {
        let found = [item("a"), item("b"), item("c"), item("d")]
        let new = MusicRules.newFiles(found, known: [item("a", .onWatch), item("b", .removed)], baseline: ["c"])
        XCTAssertEqual(new.map(\.id), ["d"])
    }

    func testReadsTheWatchsAnswers() {
        let list: [String: Any] = [
            "t": "music", "s": "list", "v": 1, "free": 5_000_000_000, "bat": 42, "chg": true,
            "tracks": [["a1", "One.mp3", 123], ["b2", "Two.m4a", 456], ["bad"]]
        ]
        XCTAssertEqual(MusicRules.parse(list), .list(
            [.init(id: "a1", name: "One.mp3", size: 123), .init(id: "b2", name: "Two.m4a", size: 456)],
            .init(free: 5_000_000_000, battery: 42, isCharging: true)
        ))
        XCTAssertEqual(
            MusicRules.parse(["t": "music", "s": "saved", "id": "a1", "bat": -1, "free": 7]),
            .saved("a1", .init(free: 7, battery: nil, isCharging: false))
        )
        XCTAssertEqual(
            MusicRules.parse(["t": "music", "s": "refused", "id": "a1", "why": "storage"]),
            .refused("a1", .storage, .init())
        )
        // Not known: failed
        XCTAssertEqual(MusicRules.parse(["t": "music", "s": "refused", "id": "a1", "why": "?"]), .refused("a1", .failed, .init()))
        XCTAssertNil(MusicRules.parse(["t": "music", "s": "saved"]))
        XCTAssertNil(MusicRules.parse(["t": "music", "s": "other"]))
        XCTAssertNil(MusicRules.parse(["t": "weather", "s": "list"]))
    }

    func testFileMessageHasTheTrackId() throws {
        let message = MusicRules.message(id: "a1", name: "One.flac", data: Data([1, 2, 3]))
        let bytes = [UInt8](message)
        XCTAssertEqual(bytes[0], UInt8(ascii: "F"))
        let size = Int(bytes[1]) | Int(bytes[2]) << 8
        let header = try XCTUnwrap(JSONSerialization.jsonObject(with: Data(bytes[3..<3 + size])) as? [String: String])
        XCTAssertEqual(header, ["name": "One.flac", "type": "audio/flac", "music": "a1"])
        XCTAssertEqual(Array(bytes[(3 + size)...]), [1, 2, 3])
        // The same way as a file from the share sheet
        XCTAssertEqual(Sharing.parseFile(message)?.name, "One.flac")
    }
}
