import XCTest
@testable import NotWearable

/// The codes are the same as in WatchDisplay.kt.
final class WatchDisplayTests: XCTestCase {
    func testCodes() {
        XCTAssertEqual(DisplaySetting.allCases.filter(\.isLegacy).map(\.rawValue), ["aod", "wake", "buttons"])
    }

    func testOpenMessage() {
        XCTAssertEqual(
            String(decoding: DisplaySetting.alwaysOn.openMessage, as: UTF8.self),
            #"{"open":"aod","t":"display"}"#
        )
    }

    func testNewPagesUseAnIndependentMessageKind() {
        XCTAssertEqual(
            String(decoding: DisplaySetting.power.openMessage, as: UTF8.self),
            #"{"open":"power","t":"watch-setting-open"}"#
        )
    }

    func testAnswer() {
        XCTAssertEqual(DisplaySetting.answer(["say": "Tap it."]), "Tap it.")
        XCTAssertNil(DisplaySetting.answer(["say": ""]))
        XCTAssertNil(DisplaySetting.answer([:]))
    }
}
