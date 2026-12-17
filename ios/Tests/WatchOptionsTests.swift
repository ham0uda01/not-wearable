import Foundation
import XCTest
@testable import NotWearable

final class WatchOptionsTests: XCTestCase {
    private func json(_ data: Data) throws -> [String: Any] {
        try XCTUnwrap(JSONSerialization.jsonObject(with: data) as? [String: Any])
    }

    func testWatchOwnedOptionsAndSparseEdits() throws {
        let data = Data("""
            {"t":"watchOptions","revision":2,"leftBehind":"both","vibration":true,
             "pattern":"short","callPattern":"classic","tone":"watch:Bell","tones":[["watch:Bell","Bell"]],
             "speech":{"on":false,"headphones":true,"language":"","speed":100,"apps":["chat"]},
             "health":{"heartRate":false,"high":120,"low":0,"move":true,"from":9,"to":18,"days":127,"workout":false}}
            """.utf8)
        let decoded = try XCTUnwrap(WatchOptions.decode(data))
        XCTAssertEqual(decoded.health.days, 127)
        XCTAssertNil(decoded.measurement)
        XCTAssertEqual(decoded.leftBehind, .both)
        XCTAssertEqual(decoded.tones.first?.id, decoded.tone)
        XCTAssertEqual(decoded.speech.apps, ["chat"])
        XCTAssertTrue(decoded.speech.headphones)
        XCTAssertNil(WatchOptions.decode(Data("{\"t\":\"sounds\",\"mode\":\"mute\"}".utf8)))

        let edit = try json(WatchOptions.edit(.health, "days", 31, id: 5))
        XCTAssertEqual(edit["t"] as? String, "watchOption")
        XCTAssertEqual(edit["group"] as? String, "health")
        XCTAssertEqual(edit["field"] as? String, "days")
        XCTAssertEqual(edit["id"] as? Int, 5)
        XCTAssertEqual(edit["value"] as? Int, 31)
        XCTAssertNil(edit["apps"])
        let app = try json(WatchOptions.edit(.speech, "app", true, id: 6, app: "chat"))
        XCTAssertEqual(app["app"] as? String, "chat")
        XCTAssertEqual(app["value"] as? Bool, true)
    }

    func testMeasurementParsesWatchConfirmationAndSendsSparseEdit() throws {
        let data = Data("""
            {"t":"watchOptions","revision":3,"leftBehind":"off","vibration":true,
             "pattern":"short","callPattern":"classic","tone":"watch:Bell","tones":[],
             "speech":{"on":false,"headphones":true,"language":"","speed":100,"apps":[]},
             "health":{"heartRate":false,"high":120,"low":0,"move":true,"from":9,"to":18,"days":127,"workout":false},
             "measurement":{"mode":"30","heartRate":true,"stepsDistance":true,"floors":false,"sleep":false,
                            "status":"Paused in battery saver."}}
            """.utf8)
        let measurement = try XCTUnwrap(WatchOptions.decode(data)?.measurement)
        XCTAssertEqual(measurement.schedule, .thirty)
        XCTAssertTrue(measurement.stepsDistance)
        XCTAssertFalse(measurement.floors)
        XCTAssertTrue(measurement.heartRate)
        XCTAssertFalse(measurement.sleep)
        XCTAssertEqual(measurement.status, "Paused in battery saver.")

        let edit = try json(WatchOptions.edit(.measurement, "mode", WatchOptions.HeartRateMode.five.rawValue, id: 8))
        XCTAssertEqual(edit["group"] as? String, "measurement")
        XCTAssertEqual(edit["field"] as? String, "mode")
        XCTAssertEqual(edit["value"] as? String, "5")
        XCTAssertEqual(edit["id"] as? Int, 8)
        XCTAssertNil(edit["sleep"])

        let future = String(decoding: data, as: UTF8.self).replacingOccurrences(of: #""30""#, with: #""future""#)
        XCTAssertNil(WatchOptions.decode(Data(future.utf8))?.measurement?.schedule)
        XCTAssertEqual(WatchOptions.decode(Data(future.utf8))?.measurement?.stepsDistance, true)
    }

    func testFocusMessageAndAcknowledgement() throws {
        let set = try json(FocusSoundUpdate.message(mode: "vibrate", id: "focus"))
        XCTAssertEqual(set["t"] as? String, "focusSound")
        XCTAssertEqual(set["mode"] as? String, "vibrate")
        XCTAssertEqual(try json(FocusSoundUpdate.message(mode: nil, id: "focus"))["mode"] as? String, "end")
        XCTAssertTrue(FocusSoundUpdate.accepted(["id": "focus", "ok": true], id: "focus"))
        XCTAssertFalse(FocusSoundUpdate.accepted(["id": "old", "ok": true], id: "focus"))
        XCTAssertFalse(FocusSoundUpdate.accepted(["id": "focus", "ok": false], id: "focus"))
    }

    func testMedicalMessageDropsBlankFieldsAndOffContainsNoCard() throws {
        var card = MedicalCard()
        card[.name] = " Example "
        card[.allergies] = "  "
        card[.contacts] = String(repeating: "🩺", count: 150)
        let sent = try json(MedicalCard.message(card, id: "card"))
        XCTAssertEqual(sent["t"] as? String, "medicalCard")
        XCTAssertEqual(sent["on"] as? Bool, true)
        let fields = try XCTUnwrap(sent["card"] as? [String: String])
        XCTAssertEqual(fields["name"], "Example")
        XCTAssertNil(fields["allergies"])
        XCTAssertEqual(fields["contacts"]?.count, 120)
        let off = try json(MedicalCard.message(nil, id: "remove"))
        XCTAssertEqual(off["on"] as? Bool, false)
        XCTAssertNil(off["card"])
    }
}
