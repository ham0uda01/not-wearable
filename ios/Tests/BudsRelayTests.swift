import XCTest
@testable import NotWearable

final class BudsRelayTests: XCTestCase {
    private let pair = Data([0x0A, 0x1B, 0x2C, 0x3D, 0x4E, 0x5F])

    /// Recorded from Buds4 Pro in use, with the pair's own numbers replaced by made-up ones.
    /// The case is away, and the earbuds have 91% and 92%.
    func testFullBroadcast() {
        let heard: [UInt8] = [
            0x75, 0x00, 0x42, 0x09, 0x81, 0x02, 0x14, 0x15, 0x06, 0x21, 0x01, 0x11, 0x22, 0x33, 0x01, 0x67, 0x05, 0x44, 0x55, 0x66,
            0x00, 0x00, 0x00, 0x00, 0x77, 0x00, 0x00, 0x0A, 0x1B, 0x2C, 0x3D, 0x4E, 0x5F, 0x65, 0x5B, 0x5C, 0x00, 0x05, 0x05
        ]
        let ad = BudsAdvertisement(Data(heard))
        XCTAssertEqual(ad?.pairKey, pair)
        XCTAssertEqual(ad?.color, 359)
        XCTAssertEqual(ad?.battery, [.left: 91, .right: 91])
        var unknown = heard
        unknown[34] = 0x65
        unknown[35] = 0x65
        XCTAssertEqual(BudsAdvertisement(Data(unknown))?.battery, [:])
        unknown[35] = 0x32
        XCTAssertEqual(BudsAdvertisement(Data(unknown))?.battery, [.left: 50, .right: 50])
    }

    /// These frames changed the sound on real earbuds. BudsTargetTest.kt has the same ones.
    func testFrames() {
        XCTAssertEqual(BudsRelay.frames(.noise(.anc), for: .buds4Pro), ["FD04007801D191DD"])
        XCTAssertEqual(BudsRelay.frames(.noise(.ambient), for: .buds4Pro), ["FD04007802B2A1DD"])
        XCTAssertEqual(BudsRelay.frames(.noise(.off), for: .buds4Pro), ["FD04007800F081DD"])
        XCTAssertEqual(BudsRelay.frames(.noise(.adaptive), for: .buds2), [])
    }

    /// The same text is in BudsTargetTest.kt.
    func testTargetMatchesTheWatch() throws {
        let target = BudsWatchTarget(pair: "0A1B2C3D4E5F", color: 359, controls: [
            .init(id: "noise", title: "Noise control", options: [
                .init(title: "Off", frames: ["FD04007800F081DD"]), .init(title: "Noise cancelling", frames: ["FD04007801D191DD"])
            ], on: 1)
        ])
        let json = #"{"color":359,"controls":[{"id":"noise","on":1,"options":[{"frames":["FD04007800F081DD"],"title":"Off"},{"frames":["FD04007801D191DD"],"title":"Noise cancelling"}],"title":"Noise control"}],"pair":"0A1B2C3D4E5F"}"#
        XCTAssertEqual(text(BudsRelay.message(target)), #"{"t":"buds-direct","target":"# + json + "}")
        XCTAssertEqual(text(BudsRelay.message(nil)), #"{"t":"buds-direct"}"#)
        // Only what is on has changed
        var other = target
        other.controls[0].on = 0
        XCTAssertEqual(text(BudsRelay.message(other, told: target)), #"{"on":{"noise":0},"t":"buds-direct"}"#)
        other.controls[0].on = nil
        XCTAssertEqual(text(BudsRelay.message(other, told: target)), #"{"on":{},"t":"buds-direct"}"#)
        XCTAssertEqual(text(BudsRelay.message(nil, told: target)), #"{"t":"buds-direct"}"#)
    }

    func testRequest() {
        XCTAssertEqual(
            text(BudsRelay.request(id: "r1", pair: pair, color: 359, slot: "noise", frames: ["FD04007801D191DD"])),
            #"{"color":359,"frames":["FD04007801D191DD"],"id":"r1","pair":"0A1B2C3D4E5F","slot":"noise","t":"buds-relay"}"#
        )
    }

    /// The watch answers with the place of an option, so it must lead back to the same command.
    func testEveryControlLeadsBackToItsCommand() throws {
        for model in BudsModel.allCases {
            let controls = BudsWatchControl.all(for: model)
            XCTAssertEqual(controls.isEmpty, model.hasLimitedProfile)
            for control in controls {
                for (index, option) in control.options.enumerated() {
                    XCTAssertEqual(BudsWatchControl.command(id: control.id, option: index, for: model), option.command)
                }
                XCTAssertNil(BudsWatchControl.command(id: control.id, option: control.options.count, for: model))
                XCTAssertNil(BudsWatchControl.command(id: control.id, option: -1, for: model))
            }
        }
        let sent: [String: BudsCommand] = ["noise": .noise(.ambient), "equalizer": .equalizer(.clear), "siren": .setting(.siren, true)]
        let target = try XCTUnwrap(BudsRelay.target(pair: pair, color: 359, model: .buds4Pro, sent: sent))
        XCTAssertEqual(target.selection, ["noise": 1, "equalizer": 4, "siren": 1])
        XCTAssertEqual(target.controls.first?.options.map(\.title), BudsModel.buds4Pro.noiseModes.map(\.title))
        XCTAssertLessThan(BudsRelay.message(target).count, 4_000)
        XCTAssertNil(BudsRelay.target(pair: pair, color: 1, model: .unknown, sent: [:]))
    }

    private func text(_ data: Data) -> String { String(decoding: data, as: UTF8.self) }
}
