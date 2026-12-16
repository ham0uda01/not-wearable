import XCTest
@testable import NotWearable

final class BudsProtocolTests: XCTestCase {
    func testFramesHeardOnBuds4Pro() {
        let examples: [(BudsNoise, [UInt8])] = [
            (.anc, [0xFD, 0x04, 0, 0x78, 1, 0xD1, 0x91, 0xDD]),
            (.ambient, [0xFD, 0x04, 0, 0x78, 2, 0xB2, 0xA1, 0xDD]),
            (.off, [0xFD, 0x04, 0, 0x78, 0, 0xF0, 0x81, 0xDD])
        ]
        for (mode, bytes) in examples {
            XCTAssertEqual(BudsCommand.noise(mode).messages(for: .buds4Pro).map { $0.frame() }, [Data(bytes)])
        }
    }

    func testCRCAndHeaders() {
        XCTAssertEqual(BudsMessage.crc(Array("123456789".utf8)), 0x31C3)
        XCTAssertEqual(Array(BudsMessage(0x80, [1]).frame(legacy: true).prefix(4)), [0xFE, 0, 4, 0x80])
        XCTAssertEqual(BudsMessage(0x80, [1]).frame(legacy: true).last, 0xEE)
        XCTAssertEqual(Array(BudsMessage(0x89, Array(repeating: 0, count: 254)).frame().prefix(3)), [0xFD, 1, 1])
    }

    func testBuds4ProNoiseAndSoundPayloads() {
        check(.noise(.adaptive), 0x78, [3])
        for level in 0...4 {
            check(.ancLevel(level), 0x83, [UInt8(level)])
            check(.ambientLevel(level), 0x84, [UInt8(level)])
        }
        XCTAssertTrue(BudsCommand.ancLevel(5).messages(for: .buds4Pro).isEmpty)
        XCTAssertTrue(BudsCommand.ambientLevel(-1).messages(for: .buds4Pro).isEmpty)
        check(.customAmbient(.init(enabled: true, left: 0, right: 4, tone: 2)), 0x82, [1, 0, 4, 2])
        check(.customAmbient(.init(enabled: false, left: 4, right: 0, tone: 4)), 0x82, [0, 4, 0, 4])
        XCTAssertTrue(BudsCommand.customAmbient(.init(enabled: true, left: 5)).messages(for: .buds4Pro).isEmpty)
        for (index, time) in BudsConversationTime.allCases.enumerated() {
            check(.conversationTime(time), 0x7B, [UInt8(index)])
            XCTAssertEqual(time.seconds, (index + 1) * 5)
        }
        for (index, eq) in BudsEQ.allCases.dropLast().enumerated() {
            check(.equalizer(eq), 0x86, [UInt8(index)])
        }
        check(.balance(16), 0x8F, [16])
        check(.balance(32), 0x8F, [32])
        check(.sound(voiceBoost: true, normalisation: false), 0x6A, [1, 0])
        check(.sound(voiceBoost: false, normalisation: true), 0x6A, [0, 1])
        check(.find(true), 0xA0, [])
        check(.find(false), 0xA1, [])
    }

    func testSwitchPolarityAndModelSupport() {
        let switches: [(BudsSwitch, UInt8)] = [
            (.voiceDetect, 0x7A), (.oneEarbud, 0x6F), (.ambientCalls, 0x8B), (.pauseWhenRemoved, 0x6C),
            (.extraClearCalls, 0x48), (.neckStretch, 0xC9), (.siren, 0xDE)
        ]
        for (setting, id) in switches {
            check(.setting(setting, true), id, [1])
            check(.setting(setting, false), id, [0])
        }
        for model in BudsModel.allCases {
            for (setting, id) in [(BudsSwitch.callsToBuds, UInt8(0x6E)), (.seamless, UInt8(0xAF))] {
                for on in [true, false] {
                    let expected: [BudsMessage] = model.switches.contains(setting) ? [.init(id, [on ? 0 : 1])] : []
                    XCTAssertEqual(BudsCommand.setting(setting, on).messages(for: model), expected, model.name)
                }
            }
        }
        XCTAssertFalse(BudsModel.buds4Pro.switches.contains(.seamless))
        XCTAssertEqual(BudsCommand.setting(.oneEarbud, true).messages(for: .buds3Pro), [.init(0x6F, [0, 0, 1])])
        XCTAssertTrue(BudsCommand.customAmbient(.init()).messages(for: .buds4).isEmpty)
        XCTAssertTrue(BudsCommand.ambientLevel(2).messages(for: .buds4).isEmpty)
    }

    func testAdjustSoundToFitPayloadAndModelSupport() {
        for model in BudsModel.allCases {
            let on = BudsCommand.setting(.adjustSoundToFit, true).messages(for: model)
            let off = BudsCommand.setting(.adjustSoundToFit, false).messages(for: model)
            if model == .buds4 || model == .buds4Pro {
                XCTAssertEqual(on, [.init(0xDA, [1])], model.name)
                XCTAssertEqual(off, [.init(0xDA, [0])], model.name)
            } else {
                XCTAssertEqual(on, [], model.name)
                XCTAssertEqual(off, [], model.name)
            }
        }
    }

    func testMediaSwitchPreservesHoldAndCallFlags() {
        for hold in [false, true] {
            var gestures = BudsGestures(hold: hold, doubleInCalls: !hold, holdInCalls: hold)
            let holdByte: UInt8 = hold ? 1 : 0
            let callByte: UInt8 = hold ? 0 : 1
            gestures.setMedia(false, in: .buds4Pro)
            check(.gestures(gestures), 0x90, [1, 0, 0, 0, holdByte, callByte, holdByte, 0])
            gestures.setMedia(true, in: .buds4Pro)
            check(.gestures(gestures), 0x90, [1, 1, 1, 1, holdByte, callByte, holdByte, 1])
        }
    }

    func testCorrectedGesturesAndHoldPayloads() {
        let choices = BudsGestures(single: true, double: false, triple: true, hold: false,
                                   doubleInCalls: true, holdInCalls: false, swipe: true)
        check(.gestures(choices), 0x90, [1, 1, 0, 1, 0, 1, 0, 1])
        let disabled = BudsGestures(single: false, double: false, triple: false, hold: false,
                                    doubleInCalls: false, holdInCalls: false, swipe: false)
        for model in BudsModel.allCases where model.gestureBytes > 0 {
            let frame = BudsCommand.gestures(disabled).messages(for: model).first
            XCTAssertEqual(frame?.payload.count, model.gestureBytes)
            XCTAssertEqual(frame?.payload.first, 1)
        }
        check(.gestures(disabled), 0x90, [1, 0, 0, 0, 0, 0, 0, 0])
        check(.hold(left: .noise, right: .volume), 0x92, [2, 3])
        check(.hold(left: .volume, right: .noise), 0x92, [3, 2])
        check(.holdModes(left: [.ambient, .adaptive], right: [.off, .anc]), 0x79, [3, 12])
        XCTAssertTrue(BudsCommand.holdModes(left: [.anc], right: [.off, .ambient]).messages(for: .buds4Pro).isEmpty)
        XCTAssertEqual(BudsCommand.hold(left: .noise, right: .volume).messages(for: .buds4), [.init(0x92, [2, 6, 0, 0])])
    }

    func testCustomCurveIsDisabledForBuds4Family() {
        let bands = [-10, -3, -1, 0, 1, 2, 3, 4, 10]
        for model: BudsModel in [.buds4, .buds4Pro] {
            XCTAssertTrue(BudsCommand.curve(bands).messages(for: model).isEmpty)
            XCTAssertTrue(BudsCommand.equalizer(.custom).messages(for: model).isEmpty)
        }
        XCTAssertEqual(BudsCommand.curve(bands).messages(for: .buds3Pro),
                       [.init(0x89, [9, 246, 253, 255, 0, 1, 2, 3, 4, 10]), .init(0x86, [7])])
        XCTAssertTrue(BudsCommand.curve([0]).messages(for: .buds3Pro).isEmpty)
    }

    func testDetectionAndBatteryRoles() {
        XCTAssertEqual(BudsModel.detect(number: "sm-r640", name: "Galaxy Buds4"), .buds4Pro)
        XCTAssertEqual(BudsModel.detect(number: "SM-R400N"), .budsFE)
        XCTAssertEqual(BudsModel.detect(number: "SM-R999", name: "Galaxy Buds4 Pro"), .unknown)
        XCTAssertEqual(BudsModel.detect(name: "Galaxy Buds4 Pro (black)"), .buds4Pro)
        XCTAssertEqual(BudsModel.detect(name: "Galaxy Buds3 FE"), .buds3FE)
        XCTAssertEqual(BudsModel.detect(name: "Buds +"), .budsPlus)
        XCTAssertEqual(BudsModel.detect(name: "Galaxy Buds9"), .unknown)
        XCTAssertEqual(BudsModel.detect(name: "Sam's Buds4 Pro"), .buds4Pro)
        XCTAssertEqual(BudsModel.detect(name: "GalaxyBuds2"), .buds2)
        XCTAssertEqual(BudsModel.detect(name: "SoundBuds2 Pro"), .unknown)
        XCTAssertEqual(BudsModel.detect(color: 0x0154, name: "Renamed"), .buds3Pro)
        XCTAssertEqual(BudsModel.detect(color: 361), .buds4Pro)
        XCTAssertEqual(BudsBatteryRole(descriptor: Data([4, 0, 0xAD, 0x27, 1, 0x0D, 1])), .left)
        XCTAssertEqual(BudsBatteryRole(descriptor: Data([4, 0, 0xAD, 0x27, 1, 0x0E, 1])), .right)
        XCTAssertEqual(BudsBatteryRole(descriptor: Data([4, 0, 0xAD, 0x27, 1, 0x10, 1])), .caseLevel)
        XCTAssertNil(BudsBatteryRole(descriptor: Data([4, 0, 0xAD, 0x27, 1, 0, 0])))
        XCTAssertNil(BudsBatteryRole(descriptor: Data([0x0D, 1])))
    }

    func testAdvertisementHeardFromBuds4Pro() {
        let heard: [UInt8] = [0x75, 0x00, 0x42, 0x09, 0x81, 0x02, 0x14, 0x15, 0x06, 0x21, 0x01, 0x49, 0x31, 0x0C, 0x01, 0x67, 0x05, 0xBC]
        let ad = BudsAdvertisement(Data(heard))
        XCTAssertEqual(ad.map { BudsModel.detect(color: $0.color) }, .buds4Pro)
        XCTAssertNil(ad?.pairKey)
        var buds3 = heard, other = heard
        buds3[8] = 0x03
        other[8] = 0x07
        XCTAssertNotNil(BudsAdvertisement(Data(buds3)))
        XCTAssertNil(BudsAdvertisement(Data(other)))
    }

    func testRetryStopsAfterThreeFailures() {
        let now = Date(timeIntervalSince1970: 100)
        var retry = BudsRetry()
        XCTAssertTrue(retry.allows(at: now))
        retry.failed(at: now)
        XCTAssertFalse(retry.allows(at: now.addingTimeInterval(1)))
        let second = now.addingTimeInterval(2)
        XCTAssertTrue(retry.allows(at: second))
        retry.failed(at: second)
        XCTAssertFalse(retry.allows(at: second.addingTimeInterval(5)))
        let third = second.addingTimeInterval(6)
        XCTAssertTrue(retry.allows(at: third))
        retry.failed(at: third)
        XCTAssertTrue(retry.exhausted)
        XCTAssertFalse(retry.allows(at: third.addingTimeInterval(1000)))
        retry.failed(at: third)
        XCTAssertEqual(retry.failures, 3)
    }

    private func check(_ command: BudsCommand, _ id: UInt8, _ payload: [UInt8],
                       file: StaticString = #filePath, line: UInt = #line) {
        XCTAssertEqual(command.messages(for: .buds4Pro), [.init(id, payload)], file: file, line: line)
    }
}
