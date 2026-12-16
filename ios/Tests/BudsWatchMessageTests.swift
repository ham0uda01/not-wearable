import Foundation
import XCTest
@testable import NotWearable

/// The UTF-8 fixtures match BudsMessageTest.kt.
final class BudsWatchMessageTests: XCTestCase {
    func testState() {
        check(.state(.init(
            session: "pair-1", name: "Galaxy Buds4 Pro", connected: true, controls: true,
            left: 94, right: 88, caseLevel: 76, modes: [.off, .ambient, .adaptive, .anc],
            mode: .ambient, level: 3, ambientMax: 5
        )), #"{"state":{"ambientMax":5,"caseLevel":76,"connected":true,"controls":true,"left":94,"level":3,"mode":2,"modes":[0,2,3,1],"name":"Galaxy Buds4 Pro","right":88,"session":"pair-1"},"t":"buds"}"#)
        check(.state(.init(
            session: "pair-2", name: "Galaxy Buds", connected: false, controls: false,
            left: nil, right: nil, caseLevel: nil, modes: [.off, .ambient],
            mode: nil, level: nil, ambientMax: 5
        )), #"{"state":{"ambientMax":5,"connected":false,"controls":false,"modes":[0,2],"name":"Galaxy Buds","session":"pair-2"},"t":"buds"}"#)
        check(.state(nil), #"{"t":"buds"}"#)
    }

    func testRequests() {
        check(.request(id: "r1", session: "pair-1", change: .mode(1)),
              #"{"id":"r1","mode":1,"session":"pair-1","t":"buds-set"}"#)
        check(.request(id: "r2", session: "pair-1", change: .level(5)),
              #"{"id":"r2","level":5,"session":"pair-1","t":"buds-set"}"#)
        check(.request(id: "r3", session: "pair-1", change: .mode(99)),
              #"{"id":"r3","mode":99,"session":"pair-1","t":"buds-set"}"#)
    }

    func testResults() {
        check(.result(id: "r1", result: .sent), #"{"id":"r1","result":"sent","t":"buds-result"}"#)
        check(.result(id: "r1", result: .notConnected), #"{"id":"r1","result":"notConnected","t":"buds-result"}"#)
        check(.result(id: "r1", result: .unsupported), #"{"id":"r1","result":"unsupported","t":"buds-result"}"#)
        check(.result(id: "r1", result: .unsupported, busy: true),
              #"{"busy":true,"id":"r1","result":"unsupported","t":"buds-result"}"#)
    }

    func testInvalidMessagesAreIgnored() {
        for json in [
            #"{"id":"r1","level":5,"mode":1,"session":"pair-1","t":"buds-set"}"#,
            #"{"id":"r1","mode":1,"t":"buds-set"}"#,
            #"{"id":"r1","level":"5","session":"pair-1","t":"buds-set"}"#,
            #"{"id":"r1","result":"done","t":"buds-result"}"#,
            #"{"t":"hello"}"#
        ] {
            XCTAssertNil(BudsWatchMessage(Data(json.utf8)), json)
        }
    }

    private func check(_ message: BudsWatchMessage, _ json: String, file: StaticString = #filePath, line: UInt = #line) {
        let bytes = Data(json.utf8)
        XCTAssertEqual(message.data, bytes, file: file, line: line)
        XCTAssertEqual(BudsWatchMessage(bytes), message, file: file, line: line)
    }
}
