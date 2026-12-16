import XCTest
@testable import NotWearable

/// The same messages as in MobilePlanTest.kt.
final class MobilePlanTests: XCTestCase {
    func testReadsTheWatchsAnswer() {
        let info = MobilePlanInfo(["t": "plan", "lte": true, "plan": "esim", "carrier": "Vodafone"])
        XCTAssertEqual(info?.lte, true)
        XCTAssertEqual(info?.plan, .esim)
        XCTAssertEqual(info?.carrier, "Vodafone")
    }

    func testMissingFields() {
        XCTAssertNil(MobilePlanInfo(["t": "plan"]))
        let info = MobilePlanInfo(["lte": false, "plan": "new kind", "carrier": " "])
        XCTAssertEqual(info?.plan, .unknown)
        XCTAssertNil(info?.carrier)
    }
}
