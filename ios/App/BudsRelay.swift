import Foundation

/// What the watch app needs to change the earbuds' settings by itself. Must match BudsTarget.kt.
/// The iPhone writes the earbuds' own messages, so only it has to know the models.
struct BudsWatchTarget: Codable, Equatable {
    struct Option: Codable, Equatable {
        let title: String
        let frames: [String]
    }

    struct Control: Codable, Equatable {
        let id: String
        let title: String
        let options: [Option]
        var on: Int?
    }

    let pair: String
    let color: Int
    var controls: [Control]

    /// The same, but for which options are on: that changes often, and the rest is long.
    var layout: Self {
        var copy = self
        for index in copy.controls.indices { copy.controls[index].on = nil }
        return copy
    }

    var selection: [String: Int] {
        Dictionary(controls.compactMap { control in control.on.map { (control.id, $0) } }, uniquingKeysWith: { $1 })
    }
}

/// The settings the watch shows, in its order.
struct BudsWatchControl {
    let id: String
    let title: String
    let options: [(title: String, command: BudsCommand)]

    static func all(for model: BudsModel) -> [Self] {
        guard !model.hasLimitedProfile else { return [] }
        func levels(_ maximum: Int?, _ command: (Int) -> BudsCommand) -> [(title: String, command: BudsCommand)] {
            maximum.map { (0...$0).map { ("\($0 + 1)", command($0)) } } ?? []
        }
        func toggle(_ setting: BudsSwitch, _ title: String) -> Self {
            .init(id: setting.rawValue, title: title, options: [("Off", .setting(setting, false)), ("On", .setting(setting, true))])
        }
        let controls: [Self] = [
            .init(id: "noise", title: "Noise control", options: model.noiseModes.map { ($0.title, .noise($0)) }),
            .init(id: "ambient", title: "Ambient level", options: levels(model.ambientMax) { .ambientLevel($0) }),
            .init(id: "ancLevel", title: "Noise cancelling strength", options: levels(model.ancMax) { .ancLevel($0) }),
            .init(id: "equalizer", title: "Equalizer",
                  options: BudsEQ.allCases.filter { $0 != .custom }.map { ($0.title, .equalizer($0)) }),
            toggle(.voiceDetect, "Voice Detect"),
            toggle(.siren, "Siren Detection"),
            toggle(.pauseWhenRemoved, "Pause when removed"),
            toggle(.oneEarbud, "Noise control with one earbud"),
            toggle(.ambientCalls, "Ambient sound in calls"),
            toggle(.extraClearCalls, "Extra-clear calls"),
            .init(id: "find", title: "Find my earbuds", options: [("Ring", .find(true)), ("Stop", .find(false))])
        ]
        return controls.filter { control in
            !control.options.isEmpty && control.options.allSatisfy { !$0.command.messages(for: model).isEmpty }
        }
    }

    static func command(id: String, option: Int, for model: BudsModel) -> BudsCommand? {
        guard let options = all(for: model).first(where: { $0.id == id })?.options, options.indices.contains(option) else { return nil }
        return options[option].command
    }
}

/// Messages between the apps about settings the watch sends to the earbuds.
enum BudsRelay {
    enum Result: String {
        case sent, replaced, notFound, unclear, noLink, refused, bluetooth

        var message: String {
            switch self {
            case .sent, .replaced: "Sent through your watch"
            case .notFound: "Your watch couldn’t find your earbuds. Keep it near them, and take them out of the case."
            case .unclear: "Another pair like yours is near. Move away from it and try again."
            case .noLink: "Your earbuds didn’t answer the watch. Try again."
            case .refused: "Your earbuds didn’t accept this setting."
            case .bluetooth: "Bluetooth is off on your watch."
            }
        }

        /// The earbuds can't have got the message.
        var neverArrived: Bool { [.notFound, .unclear, .refused, .bluetooth].contains(self) }
    }

    static func frames(_ command: BudsCommand, for model: BudsModel) -> [String] {
        command.messages(for: model).map { hex($0.frame(legacy: model == .buds)) }
    }

    static func hex(_ data: Data) -> String { data.map { String(format: "%02X", $0) }.joined() }

    static func target(pair: Data, color: Int, model: BudsModel, sent: [String: BudsCommand]) -> BudsWatchTarget? {
        let controls = BudsWatchControl.all(for: model)
        guard !controls.isEmpty else { return nil }
        return BudsWatchTarget(pair: hex(pair), color: color, controls: controls.map { control in
            .init(id: control.id, title: control.title,
                  options: control.options.map { .init(title: $0.title, frames: frames($0.command, for: model)) },
                  on: control.options.firstIndex { sent[$0.command.key] == $0.command })
        })
    }

    private struct TargetMessage: Encodable {
        let t = "buds-direct"
        var target: BudsWatchTarget?
        var on: [String: Int]?
    }

    private struct Request: Encodable {
        let t = "buds-relay"
        let id: String
        let pair: String
        let color: Int
        let slot: String
        let frames: [String]
    }

    /// The whole target, or only what is on when `told` already has the rest.
    static func message(_ target: BudsWatchTarget?, told: BudsWatchTarget? = nil) -> Data {
        if let target, let told, told.layout == target.layout { return encode(TargetMessage(on: target.selection)) }
        return encode(TargetMessage(target: target))
    }

    static func request(id: String, pair: Data, color: Int, slot: String, frames: [String]) -> Data {
        encode(Request(id: id, pair: hex(pair), color: color, slot: slot, frames: frames))
    }

    private static func encode(_ message: some Encodable) -> Data {
        let encoder = JSONEncoder()
        encoder.outputFormatting = [.sortedKeys, .withoutEscapingSlashes]
        return (try? encoder.encode(message)) ?? Data()
    }
}
