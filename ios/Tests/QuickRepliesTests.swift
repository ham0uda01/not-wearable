import XCTest
@testable import NotWearable

/// The same rules as in QuickRepliesTest.kt.
final class QuickReplyRulesTests: XCTestCase {
    func testBlanksAndRepeatsAreDropped() {
        XCTAssertEqual(QuickReplyRules.clean(["  OK ", "", "   ", "ok", "Yes", "OK"]), ["OK", "Yes"])
    }

    func testLimits() {
        XCTAssertEqual(QuickReplyRules.clean((1...30).map { "reply \($0)" }).count, QuickReplyRules.maxCount)
        XCTAssertEqual(
            QuickReplyRules.clean([String(repeating: "a", count: 5000)]).first?.count, QuickReplyRules.maxLength
        )
        XCTAssertEqual(QuickReplyRules.clean(["a\nb\r"]), ["a b"])
    }

    func testEmojiAndRightToLeftStayWhole() {
        let start = String(repeating: "a", count: 99)
        let family = "👨‍👩‍👧‍👦"
        XCTAssertEqual(QuickReplyRules.clean([start + family + "b"]), [start + family])
        XCTAssertEqual(QuickReplyRules.clean([" شكراً جزيلاً "]), ["شكراً جزيلاً"])
    }

    func testParsing() {
        XCTAssertEqual(QuickReplyRules.parse(["OK", " ", 5, "Later"] as [Any]), ["OK", "Later"])
        XCTAssertEqual(QuickReplyRules.parse([Any]()), [])
        XCTAssertNil(QuickReplyRules.parse("OK"))
        XCTAssertNil(QuickReplyRules.parse(nil))
    }
}

@MainActor
final class QuickRepliesTests: XCTestCase {
    private let suite = "QuickRepliesTests"
    private var store: UserDefaults!

    override func setUp() async throws {
        store = UserDefaults(suiteName: suite)
        store.removePersistentDomain(forName: suite)
    }

    private func sent(_ replies: QuickReplies) -> [String: Any]? {
        replies.message.flatMap { try? JSONSerialization.jsonObject(with: $0) as? [String: Any] }
    }

    func testNeverSavedAsksTheWatchAndAdoptsItsList() {
        let replies = QuickReplies(store: store)
        XCTAssertEqual(replies.replies, QuickReplyRules.defaults)
        XCTAssertEqual(sent(replies)?["t"] as? String, "replies?")
        replies.adopt(["Mine"])
        XCTAssertEqual(replies.replies, ["Mine"])
        XCTAssertEqual(sent(replies)?["t"] as? String, "replies")
    }

    func testASavedListIsNotReplacedByTheWatchs() {
        QuickReplies(store: store).add("New")
        let replies = QuickReplies(store: store)
        replies.adopt(["Old"])
        XCTAssertEqual(replies.replies, QuickReplyRules.defaults + ["New"])
    }

    func testAnEmptyListStaysEmpty() {
        let replies = QuickReplies(store: store)
        replies.remove(atOffsets: IndexSet(replies.replies.indices))
        let again = QuickReplies(store: store)
        XCTAssertEqual(again.replies, [])
        XCTAssertEqual(sent(again)?["list"] as? [String], [])
    }

    func testAnUnreadableListSendsNothingAndAdoptsNothing() {
        store.set("damaged", forKey: "quickReplies")
        let replies = QuickReplies(store: store)
        XCTAssertNil(replies.message)
        replies.adopt(["Old"])
        XCTAssertEqual(replies.replies, QuickReplyRules.defaults)
        XCTAssertEqual(store.string(forKey: "quickReplies"), "damaged")
    }

    func testEditing() {
        let replies = QuickReplies(store: store)
        XCTAssertFalse(replies.add("ok"))
        XCTAssertFalse(replies.replace("OK", with: "  "))
        XCTAssertFalse(replies.replace("OK", with: "Thanks!"))
        XCTAssertTrue(replies.replace("OK", with: "Okay"))
        XCTAssertEqual(replies.replies.first, "Okay")
        replies.reset()
        XCTAssertEqual(replies.replies, QuickReplyRules.defaults)
    }
}
