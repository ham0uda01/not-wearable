import XCTest
@testable import NotWearable

/// The JSON is what AgendaActionsTest (Kotlin) checks on the watch: change both.
final class AgendaActionsTests: XCTestCase {
    func testReadsATick() {
        let request = AgendaRequest(["t": "tick", "aid": "t1", "id": "a1", "due": 5000])
        XCTAssertEqual(request?.id, "t1")
        XCTAssertEqual(request?.change, .tick(reminder: "a1", due: 5000))
        XCTAssertNil(AgendaRequest(["t": "tick", "aid": "t1", "id": ""]))
        XCTAssertNil(AgendaRequest(["t": "tick", "id": "a1"]))
    }

    func testReadsAnEvent() {
        let json: [String: Any] = [
            "t": "event", "aid": "e1", "title": " Gym ", "start": 9000, "mins": 45, "tz": "Europe/London"
        ]
        XCTAssertEqual(AgendaRequest(json)?.change, .event(
            title: "Gym", start: Date(timeIntervalSince1970: 9000), minutes: 45,
            zone: TimeZone(identifier: "Europe/London")!
        ))
        XCTAssertNil(AgendaRequest(json.merging(["title": "  "]) { $1 }))
        XCTAssertNil(AgendaRequest(json.merging(["mins": 0]) { $1 }))
        XCTAssertNil(AgendaRequest(json.merging(["mins": 2000]) { $1 }))
    }

    func testAnswers() throws {
        let done = try XCTUnwrap(JSONSerialization.jsonObject(with: AgendaResult.done.message(for: "t1")) as? NSDictionary)
        XCTAssertEqual(done, ["t": "acted", "aid": "t1", "ok": true])
        let refused = try XCTUnwrap(JSONSerialization.jsonObject(with: AgendaResult.gone.message(for: "t1")) as? NSDictionary)
        XCTAssertEqual(refused, ["t": "acted", "aid": "t1", "ok": false, "why": "gone"])
    }

    func testDoneOnceAlsoAfterARestart() {
        let defaults = UserDefaults(suiteName: "AgendaActionsTests")!
        defaults.removePersistentDomain(forName: "AgendaActionsTests")
        var ledger = ActionLedger.load(from: defaults)
        XCTAssertNil(ledger.result(of: "a"))
        ledger.start("a")
        ledger.save(to: defaults)
        // Stopped while saving: not tried again
        XCTAssertEqual(ActionLedger.load(from: defaults).result(of: "a"), .unsure)
        ledger.finish("a", .done)
        ledger.save(to: defaults)
        XCTAssertEqual(ActionLedger.load(from: defaults).result(of: "a"), .done)
        for number in 0..<ActionLedger.most { ledger.finish("\(number)", .done) }
        XCTAssertNil(ledger.result(of: "a"))
    }

    func testARepeatingReminderSaysSo() throws {
        let message = Message.agenda([], [.init(id: "b", title: "Bins", due: nil, color: 255, repeats: true)])
        let json = try XCTUnwrap(JSONSerialization.jsonObject(with: message) as? [String: Any])
        XCTAssertEqual(json["todos"] as? NSArray, [["b", "Bins", 0, 255, 1] as [Any]])
    }
}
