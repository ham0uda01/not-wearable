import Foundation

enum BudsEQ: UInt8, CaseIterable, Codable, Identifiable {
    case balanced = 0, bassBoost, smooth, dynamic, clear, trebleBoost, custom
    var id: Self { self }
    var title: String {
        switch self {
        case .balanced: "Balanced"
        case .bassBoost: "Bass Boost"
        case .smooth: "Smooth"
        case .dynamic: "Dynamic"
        case .clear: "Clear"
        case .trebleBoost: "Treble Boost"
        case .custom: "Custom"
        }
    }
}

enum BudsSwitch: String, Codable, Hashable {
    case voiceDetect, oneEarbud, ambientCalls, pauseWhenRemoved, callsToBuds, seamless
    case neckStretch, siren, extraClearCalls, adjustSoundToFit

    var message: UInt8 {
        switch self {
        case .voiceDetect: 0x7A
        case .oneEarbud: 0x6F
        case .ambientCalls: 0x8B
        case .pauseWhenRemoved: 0x6C
        case .callsToBuds: 0x6E
        case .seamless: 0xAF
        case .neckStretch: 0xC9
        case .extraClearCalls: 0x48
        case .siren: 0xDE
        // From another project’s reading of Samsung’s app. Untested on earbuds.
        case .adjustSoundToFit: 0xDA
        }
    }
}

struct BudsGestures: Codable, Equatable {
    var single = true
    var double = true
    var triple = true
    var hold = true
    var doubleInCalls = true
    var holdInCalls = true
    var swipe = true

    func mediaFlags(in model: BudsModel) -> [Bool] {
        let pinch = [single, double, triple]
        return model.gestureBytes >= 8 ? pinch + [swipe] : pinch
    }

    mutating func setMedia(_ on: Bool, in model: BudsModel) {
        single = on
        double = on
        triple = on
        if model.gestureBytes >= 8 { swipe = on }
    }
}

enum BudsHold: String, Codable, CaseIterable, Identifiable {
    case noise, volume
    var id: Self { self }
    var title: String { self == .noise ? "Switch noise controls" : "Volume" }
}

enum BudsConversationTime: UInt8, Codable, CaseIterable, Identifiable {
    case five = 0, ten, fifteen
    var id: Self { self }
    var seconds: Int { (Int(rawValue) + 1) * 5 }
}

struct BudsCustomAmbient: Codable, Equatable {
    var enabled = false
    var left = 2
    var right = 2
    var tone = 2
}

enum BudsCommand: Codable, Equatable {
    case noise(BudsNoise), ambientLevel(Int), ancLevel(Int), equalizer(BudsEQ), curve([Int]), balance(Int)
    case customAmbient(BudsCustomAmbient), conversationTime(BudsConversationTime)
    case setting(BudsSwitch, Bool), sound(voiceBoost: Bool, normalisation: Bool)
    case gestures(BudsGestures), hold(left: BudsHold, right: BudsHold)
    case holdModes(left: Set<BudsNoise>, right: Set<BudsNoise>)
    case find(Bool)

    var key: String {
        switch self {
        case .noise: "noise"
        case .ambientLevel: "ambient"
        case .ancLevel: "ancLevel"
        case .equalizer, .curve: "equalizer"
        case .balance: "balance"
        case .customAmbient: "customAmbient"
        case .conversationTime: "conversationTime"
        case let .setting(setting, _): setting.rawValue
        case .sound: "sound"
        case .gestures: "gestures"
        case .hold: "hold"
        case .holdModes: "holdModes"
        case .find: "find"
        }
    }

    func messages(for model: BudsModel) -> [BudsMessage] {
        func flag(_ on: Bool) -> UInt8 { on ? 1 : 0 }
        switch self {
        case let .noise(mode) where model.noiseModes.contains(mode):
            switch model {
            case .buds, .budsPlus: return [.init(0x80, [flag(mode == .ambient)])]
            case .budsLive: return [.init(0x98, [flag(mode == .anc)])]
            default: return [.init(0x78, [mode.rawValue])]
            }
        case let .ambientLevel(level) where model.ambientMax.map({ (0...$0).contains(level) }) == true:
            return [.init(0x84, [UInt8(level)])]
        case let .ancLevel(level) where model.ancMax.map({ (0...$0).contains(level) }) == true:
            return [.init(0x83, [UInt8(level)])]
        case let .equalizer(preset) where !model.hasLimitedProfile && preset != .custom:
            if model == .buds {
                let index = preset == .balanced ? 0 : preset.rawValue - 1
                return [.init(0x86, [flag(preset != .balanced), 5 + index])]
            }
            return [.init(0x86, [preset.rawValue])]
        case let .curve(bands) where model.customEQ && bands.count == 9 && bands.allSatisfy({ (-10...10).contains($0) }):
            let curve = BudsMessage(0x89, [9] + bands.map { UInt8(bitPattern: Int8($0)) })
            return [curve, BudsMessage(0x86, [7])]
        case let .balance(level) where model.hasBalance && (0...32).contains(level):
            return [.init(0x8F, [UInt8(level)])]
        case let .customAmbient(value) where model.hasCustomAmbient:
            let levels = [value.left, value.right, value.tone]
            guard levels.allSatisfy({ (0...4).contains($0) }) else { return [] }
            return [.init(0x82, [flag(value.enabled)] + levels.map(UInt8.init))]
        case let .conversationTime(time) where model.hasVoiceDetectTime:
            return [.init(0x7B, [time.rawValue])]
        case let .setting(setting, on) where model.switches.contains(setting):
            switch setting {
            case .callsToBuds: return [.init(setting.message, [flag(!on)])]
            case .seamless: return [.init(setting.message, [flag(!on)])]
            case .oneEarbud where model == .buds3Pro: return [.init(setting.message, [0, 0, flag(on)])]
            default: return [.init(setting.message, [flag(on)])]
            }
        case let .sound(voiceBoost, normalisation) where model.isBuds4:
            return [.init(0x6A, [flag(voiceBoost), flag(normalisation)])]
        case let .gestures(value) where model.gestureBytes > 0:
            let controls: [UInt8] = [1, flag(value.single), flag(value.double), flag(value.triple),
                                      flag(value.hold), flag(value.doubleInCalls), flag(value.holdInCalls)]
            let swipe = model.gestureBytes >= 8 ? [flag(value.swipe)] : []
            let suffix: [UInt8] = model.gestureBytes == 10 ? [1, 1] : []
            return [.init(0x90, controls + swipe + suffix)]
        case let .hold(left, right) where model.hasHold:
            func code(_ action: BudsHold) -> UInt8 { action == .noise ? 2 : (model == .buds4 ? 6 : 3) }
            let sides = [code(left), code(right)]
            return [.init(0x92, model == .buds4 ? sides + [0, 0] : sides)]
        case let .holdModes(left, right) where model.hasHoldModes:
            let supported = Set(model.noiseModes)
            guard left.count >= 2, right.count >= 2, left.isSubset(of: supported), right.isSubset(of: supported) else { return [] }
            if model.isBuds4 || model == .buds3Pro {
                return [.init(0x79, [left, right].map { $0.reduce(0) { $0 | $1.holdBit } })]
            }
            return [.init(0x79, [left, right].flatMap { modes in
                [.anc, .ambient, .off].map { flag(modes.contains($0)) }
            })]
        case let .find(on) where !model.hasLimitedProfile: return [.init(on ? 0xA0 : 0xA1)]
        default: return []
        }
    }
}

struct BudsMessage: Equatable {
    let id: UInt8
    let payload: [UInt8]

    init(_ id: UInt8, _ payload: [UInt8] = []) {
        self.id = id
        self.payload = payload
    }

    func frame(legacy: Bool = false) -> Data {
        let size = payload.count + 3
        precondition(size <= (legacy ? 0xFF : 0x3FF))
        let body = [id] + payload
        let crc = Self.crc(body)
        let header: [UInt8] = legacy
            ? [0xFE, 0, UInt8(size)]
            : [0xFD, UInt8(truncatingIfNeeded: size), UInt8(size >> 8)]
        return Data(header + body + [UInt8(truncatingIfNeeded: crc), UInt8(crc >> 8), legacy ? 0xEE : 0xDD])
    }

    static func crc(_ bytes: [UInt8]) -> UInt16 {
        var result: UInt16 = 0
        for byte in bytes {
            result ^= UInt16(byte) << 8
            for _ in 0..<8 {
                let highBit = result & 0x8000 != 0
                result <<= 1
                if highBit { result ^= 0x1021 }
            }
        }
        return result
    }
}

enum BudsModel: String, CaseIterable, Codable {
    case unknown = "", buds = "SM-R170", budsPlus = "SM-R175", budsLive = "SM-R180", budsPro = "SM-R190"
    case buds2 = "SM-R177", buds2Pro = "SM-R510", budsFE = "SM-R400", budsCore = "SM-R410"
    case buds3 = "SM-R530", buds3Pro = "SM-R630", buds3FE = "SM-R420"
    case buds4 = "SM-R540", buds4Pro = "SM-R640", budsOn = "SM-U600"

    var name: String {
        switch self {
        case .unknown, .buds: "Galaxy Buds"
        case .budsPlus: "Galaxy Buds+"
        case .budsLive: "Galaxy Buds Live"
        case .budsPro: "Galaxy Buds Pro"
        case .buds2: "Galaxy Buds2"
        case .buds2Pro: "Galaxy Buds2 Pro"
        case .budsFE: "Galaxy Buds FE"
        case .budsCore: "Galaxy Buds Core"
        case .buds3: "Galaxy Buds3"
        case .buds3Pro: "Galaxy Buds3 Pro"
        case .buds3FE: "Galaxy Buds3 FE"
        case .buds4: "Galaxy Buds4"
        case .buds4Pro: "Galaxy Buds4 Pro"
        case .budsOn: "Galaxy Buds On"
        }
    }

    var verification: String {
        switch self {
        case .buds4Pro: "Noise cancelling verified from a Galaxy Watch and Ambient Sound from a Mac, while an iPhone plays. Adaptive and the other settings are untested. Adjust sound to fit comes from another project’s reading of Samsung’s app and is untested."
        case .buds4: "Control from an iPhone is untested. Adjust sound to fit comes from another project’s reading of Samsung’s app and is untested."
        case .buds3Pro: "Control from an iPhone reported by Pinna."
        case .buds2Pro: "Mixed reports of control over Bluetooth LE."
        case .budsFE, .buds3FE: "Battery only in reports. These models have refused Bluetooth LE connections."
        default: "Control from an iPhone is untested."
        }
    }

    var isBuds4: Bool { self == .buds4 || self == .buds4Pro }
    var hasLimitedProfile: Bool { self == .unknown || self == .budsOn }
    var noiseModes: [BudsNoise] {
        switch self {
        case .unknown, .budsOn: []
        case .buds, .budsPlus: [.off, .ambient]
        case .budsLive: [.off, .anc]
        case .buds3Pro, .buds4, .buds4Pro: [.off, .ambient, .adaptive, .anc]
        default: [.off, .ambient, .anc]
        }
    }

    var ambientMax: Int? {
        switch self {
        case .buds, .buds3Pro, .buds4Pro: 4
        case .budsPro: 3
        case .budsPlus, .buds2, .buds2Pro, .budsFE, .budsCore, .buds3, .buds3FE: 2
        default: nil
        }
    }

    var ancMax: Int? {
        switch self {
        case .buds3Pro, .buds4Pro: 4
        case .budsPro, .budsFE, .budsCore, .buds3FE: 1
        default: nil
        }
    }

    var hasCustomAmbient: Bool { self == .buds4Pro }
    var hasVoiceDetectTime: Bool { self == .buds4Pro }
    var customEQ: Bool { [.buds3, .buds3Pro, .buds3FE].contains(self) }
    var hasBalance: Bool { !hasLimitedProfile && ![.buds, .budsPlus].contains(self) }
    var gestureBytes: Int {
        if self == .buds4Pro { return 8 }
        if self == .buds4 || self == .buds3Pro { return 10 }
        if [.buds2Pro, .budsFE, .budsCore, .buds3, .buds3FE].contains(self) { return 7 }
        return 0
    }
    var hasHold: Bool { !hasLimitedProfile && ![.buds, .budsPlus, .budsLive].contains(self) }
    var hasHoldModes: Bool { hasHold && self != .buds3 && self != .buds3FE }

    var switches: Set<BudsSwitch> {
        switch self {
        case .unknown, .budsOn: []
        case .buds: [.seamless]
        case .budsPlus: [.seamless, .ambientCalls, .callsToBuds]
        case .budsLive: [.seamless, .callsToBuds]
        case .budsPro, .buds2Pro: [.seamless, .callsToBuds, .ambientCalls, .oneEarbud, .voiceDetect]
        case .buds2, .budsFE, .budsCore, .buds3FE: [.seamless, .callsToBuds, .ambientCalls, .oneEarbud]
        case .buds3: [.seamless, .callsToBuds, .ambientCalls, .pauseWhenRemoved]
        case .buds3Pro: [.seamless, .callsToBuds, .ambientCalls, .pauseWhenRemoved, .oneEarbud,
                         .voiceDetect, .neckStretch, .siren]
        case .buds4: [.callsToBuds, .ambientCalls, .neckStretch, .adjustSoundToFit]
        case .buds4Pro: [.callsToBuds, .ambientCalls, .pauseWhenRemoved, .voiceDetect, .oneEarbud,
                         .neckStretch, .siren, .extraClearCalls, .adjustSoundToFit]
        }
    }

    // Samsung's model/colour codes, in order by model.
    private static let colors: [(Self, ClosedRange<Int>)] = [
        (.buds, 257...257), (.buds, 14336...14336), (.budsPlus, 258...266), (.budsLive, 278...285),
        (.budsPro, 298...301), (.buds2, 313...321), (.buds2, 14337...14337), (.budsCore, 322...323),
        (.buds2Pro, 325...328), (.budsFE, 330...331), (.buds3, 333...334), (.buds3Pro, 340...341),
        (.buds3FE, 347...348), (.buds4, 355...356), (.buds4Pro, 359...361), (.budsOn, 363...364)
    ]

    static func detect(number: String? = nil, color: Int? = nil, name: String? = nil) -> Self {
        if let number {
            let value = number.trimmingCharacters(in: .whitespacesAndNewlines).uppercased()
            let clean = value.range(of: #"^[RU][0-9]{3}[A-Z]?$"#, options: .regularExpression) == nil ? value : "SM-" + value
            if let model = allCases.dropFirst().first(where: { clean.hasPrefix($0.rawValue) }) { return model }
            if clean.hasPrefix("SM-") { return .unknown }
        }
        if let color, let model = colors.first(where: { $0.1.contains(color) })?.0 { return model }
        guard let name else { return .unknown }
        let clean = name.lowercased().filter { !$0.isWhitespace }
        let models = allCases.dropFirst().sorted { $0.name.count > $1.name.count }
        return models.first {
            let shortName = $0.name.lowercased().dropFirst("galaxy ".count).filter { !$0.isWhitespace }
            if $0 == .buds {
                return clean == "galaxybuds" || name.lowercased().hasPrefix("galaxy buds (")
            }
            // A renamed pair keeps the model at the end, as in "Sam's Buds4 Pro".
            let spaced = shortName.map { NSRegularExpression.escapedPattern(for: String($0)) }.joined(separator: #"\s*"#)
            return name.range(of: #"(^|[^\p{L}\p{N}])(galaxy\s*)?"# + spaced, options: [.regularExpression, .caseInsensitive]) != nil
        } ?? .unknown
    }
}

enum BudsBatteryRole: String, CaseIterable, Codable {
    case left = "Left", right = "Right", caseLevel = "Case"

    init?(descriptor: Data) {
        let bytes = [UInt8](descriptor)
        guard bytes.count == 7, bytes[4] == 1 else { return nil }
        switch UInt16(bytes[5]) | UInt16(bytes[6]) << 8 {
        case 0x010D: self = .left
        case 0x010E: self = .right
        case 0x0110: self = .caseLevel
        default: return nil
        }
    }
}

/// The Samsung Easy Setup format observed by Pinna. Shorter broadcasts can identify a model.
struct BudsAdvertisement {
    let color: Int
    let pairKey: Data?
    let battery: [BudsBatteryRole: Int]

    init?(_ data: Data) {
        let bytes = [UInt8](data)
        guard bytes.count >= 16, bytes.starts(with: [0x75, 0x00, 0x42, 0x09, 0x81, 0x02, 0x14, 0x15]),
              // 03 was seen on Buds3 Pro, 06 on Buds4 Pro.
              [0x03, 0x06].contains(bytes[8]), bytes[9] == 0x21, bytes[10] == 0x01 else { return nil }
        color = Int(bytes[14]) << 8 | Int(bytes[15])
        if bytes.count == 39, bytes[36] == 0, bytes[27..<33].contains(where: { $0 != 0 && $0 != 0xFF }) {
            pairKey = Data(bytes[27..<33])
            var levels: [BudsBatteryRole: Int] = bytes[33] <= 100 ? [.caseLevel: Int(bytes[33])] : [:]
            // On Buds4 Pro the two earbuds follow. Which is left isn’t known, so both show the lower one.
            // A connection names the sides and then replaces these.
            if bytes[8] == 0x06, let lower = bytes[34...35].filter({ (1...100).contains($0) }).min() {
                levels[.left] = Int(lower)
                levels[.right] = Int(lower)
            }
            battery = levels
        } else {
            pairKey = nil
            battery = [:]
        }
    }
}

struct BudsRetry {
    private(set) var failures = 0
    private(set) var next = Date.distantPast
    var exhausted: Bool { failures >= 3 }

    mutating func failed(at date: Date) {
        guard !exhausted else { return }
        let delays: [TimeInterval] = [2, 6, 35]
        next = date.addingTimeInterval(delays[failures])
        failures += 1
    }

    func allows(at date: Date) -> Bool { !exhausted && date >= next }
}
