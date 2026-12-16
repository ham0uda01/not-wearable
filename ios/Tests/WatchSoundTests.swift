import XCTest
@testable import NotWearable

/// The JSON is what WatchSoundTest.kt checks that the watch sends: change both.
@MainActor
final class WatchSoundTests: XCTestCase {
    private func json(_ text: String) -> [String: Any] {
        (try? JSONSerialization.jsonObject(with: Data(text.utf8))) as? [String: Any] ?? [:]
    }

    private let report = #"{"t":"sounds","mode":"vibrate","allowed":true,"streams":[["media",5,0,15],["alarm",3,1,7]]}"#

    func testReadsTheWatchsReport() {
        XCTAssertEqual(WatchSoundState(json(report)), WatchSoundState(
            mode: .vibrate, isMuteAllowed: true,
            volumes: [
                WatchVolume(stream: .media, level: 5, min: 0, max: 15),
                WatchVolume(stream: .alarm, level: 3, min: 1, max: 7)
            ]
        ))
    }

    func testLeavesOutWhatMakesNoSense() {
        let state = WatchSoundState(json(
            #"{"mode":"sound","streams":[["media",16,0,15],["ring",0,0,0],["tv",1,0,5],["alarm",2,0,7],["alarm",4,0,7],["call",1]]}"#
        ))
        XCTAssertEqual(state?.volumes, [WatchVolume(stream: .alarm, level: 2, min: 0, max: 7)])
        XCTAssertEqual(state?.isMuteAllowed, false)
        XCTAssertNil(WatchSoundState(json(#"{"mode":"loud","streams":[]}"#)))
        XCTAssertNil(WatchSoundState(json(#"{"mode":"sound"}"#)))
    }

    func testSlidingSendsAFewTimesAndAlwaysTheLast() throws {
        let model = WatchSoundModel()
        var sent: [Int] = []
        model.send = { data in
            let message = try? JSONSerialization.jsonObject(with: data) as? [String: Any]
            if let level = message?["level"] as? Int { sent.append(level) }
            return true
        }
        model.receive(json(report))
        let media = try XCTUnwrap(model.state?.volumes.first)
        let start = Date.now
        model.slide(media, to: 6, now: start)
        model.slide(media, to: 7, now: start.addingTimeInterval(0.1))
        model.slide(media, to: 8, now: start.addingTimeInterval(0.2))
        model.release(media)
        XCTAssertEqual(sent, [6, 8])
        // An older answer doesn't pull the slider back
        model.receive(json(report))
        XCTAssertEqual(model.level(of: media), 8)
    }

    func testARefusalShowsTheWatchsValue() {
        let model = WatchSoundModel()
        model.send = { _ in true }
        model.receive(json(report))
        model.setMode(.mute)
        XCTAssertEqual(model.mode, .mute)
        model.receive(json(#"{"mode":"vibrate","streams":[],"say":"Not allowed."}"#))
        XCTAssertEqual(model.mode, .vibrate)
        XCTAssertEqual(model.refusal, "Not allowed.")
    }
}
