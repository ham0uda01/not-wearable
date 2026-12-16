import XCTest
@testable import NotWearable

final class WatchSettingsTests: XCTestCase {
    private func json(_ data: Data) throws -> [String: Any] {
        try XCTUnwrap(JSONSerialization.jsonObject(with: data) as? [String: Any])
    }

    func testWritesPageSubscriptionAndOnlyShortSettingCodes() throws {
        XCTAssertEqual(String(decoding: WatchSettingsMessage.ask(.display, session: 17, on: true), as: UTF8.self),
                       #"{"on":true,"page":"display","session":17,"t":"watch-settings?"}"#)
        let close = try json(WatchSettingsMessage.ask(.display, session: 17, on: false))
        XCTAssertEqual(close["on"] as? Bool, false)
        let edit = try XCTUnwrap(WatchSettingsMessage.edit(.alwaysOn, value: 1, session: 17, id: 4))
        XCTAssertEqual(String(decoding: edit, as: UTF8.self),
                       #"{"id":4,"session":17,"setting":"aod","t":"watch-setting","value":1}"#)
        XCTAssertNil(WatchSettingsMessage.edit(.alwaysOn, value: 2, session: 17, id: 4))
        XCTAssertNil(WatchSettingsMessage.edit(.brightness, value: 0, session: 17, id: 4))
        XCTAssertNil(WatchSettingsMessage.edit(.timeout, value: 10000, session: 17, id: 4))
        XCTAssertNil(WatchSettingsMessage.edit(.lastApp, value: 7, session: 17, id: 4))
        XCTAssertNil(WatchSettingsMessage.edit(.alwaysOn, value: 1, session: 0, id: 4))
    }

    func testReadsWatchRefusalAndPermissionFallback() throws {
        let response = #"{"bezel":false,"id":4,"page":"display","say":"The watch didn't confirm the requested change.","secure":true,"session":17,"system":false,"t":"watch-settings","values":{"aod":0,"bri":8}}"#
        let state = try XCTUnwrap(WatchSettingsState(json(Data(response.utf8))))
        XCTAssertEqual(state.session, 17)
        XCTAssertEqual(state.id, 4)
        XCTAssertEqual(state.editableValue(.alwaysOn), 0)
        XCTAssertEqual(state.values[.brightness], 8)
        XCTAssertNil(state.editableValue(.brightness))
        XCTAssertFalse(state.hasBezel)
        XCTAssertEqual(state.say, "The watch didn't confirm the requested change.")
    }

    func testDropsUnknownValuesWrongPageAndNonBezel() throws {
        let response = #"{"t":"watch-settings","session":17,"page":"display","system":true,"secure":true,"bezel":false,"values":{"aod":true,"bri":"8","time":120000,"last":5,"bezel":1,"boot":1,"sos_enabled":1}}"#
        let json = try json(Data(response.utf8))
        let state = try XCTUnwrap(WatchSettingsState(json))
        XCTAssertEqual(state.values, [.lastApp: 5])
        var wrongType = json
        wrongType["t"] = "sounds"
        XCTAssertNil(WatchSettingsState(wrongType))
        wrongType = json
        wrongType["secure"] = 1
        XCTAssertNil(WatchSettingsState(wrongType))
    }

    func testReadsBatteryHistoryWithoutInventingAnEstimate() throws {
        let response = #"{"t":"watch-settings","session":17,"page":"battery","system":false,"secure":false,"bezel":true,"values":{"protect":1},"battery":{"percent":84,"charging":false,"history":[[1800000000,87,false],[1800003600,84,false],[1800003600,70,false],[1800021600,101,true],[1800021700,60,false]]}}"#
        let state = try XCTUnwrap(WatchSettingsState(json(Data(response.utf8))))
        let battery = try XCTUnwrap(state.battery)
        XCTAssertEqual(battery.percent, 84)
        XCTAssertNil(battery.minutes)
        XCTAssertEqual(battery.history.map(\.percent), [87, 84, 60])
        XCTAssertEqual(battery.history.map(\.segment), [0, 0, 1])
        XCTAssertNil(state.editableValue(.protection))
    }

    @MainActor func testDoesNotChangeValueBeforeConfirmationAndKeepsWatchReadBackOnRefusal() throws {
        let model = WatchSettingsModel()
        var sent: [[String: Any]] = []
        model.send = { data in
            guard let message = try? self.json(data) else { return false }
            sent.append(message)
            return true
        }
        model.open(.display)
        let session = try XCTUnwrap(sent.last?["session"] as? Int)
        var reply: [String: Any] = [
            "t": "watch-settings", "session": session, "page": "display",
            "secure": true, "system": true, "bezel": true, "values": ["aod": 0]
        ]
        model.receive(reply)
        model.set(.alwaysOn, to: 1)
        XCTAssertEqual(model.pending, .alwaysOn)
        XCTAssertEqual(model.state?.editableValue(.alwaysOn), 0)

        model.receive(reply)
        XCTAssertEqual(model.pending, .alwaysOn)
        reply["id"] = sent.last?["id"]
        reply["say"] = "The watch didn't confirm the requested change."
        model.receive(reply)
        XCTAssertNil(model.pending)
        XCTAssertEqual(model.state?.editableValue(.alwaysOn), 0)
        XCTAssertEqual(model.say, reply["say"] as? String)

        model.close(.display)
        model.open(.display)
        model.receive(reply)
        XCTAssertNil(model.state)
        model.close(.display)
    }
}
