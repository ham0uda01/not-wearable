import AppIntents
import Foundation

struct SetWatchDoNotDisturbIntent: AppIntent {
    static let title: LocalizedStringResource = "Set Watch Do Not Disturb"
    static let description = IntentDescription("Turns Do Not Disturb on your Galaxy Watch on or off.")
    static var parameterSummary: some ParameterSummary { Summary("Turn Do Not Disturb on the watch \(\.$isOn)") }

    @Parameter(title: "On", default: true) var isOn: Bool

    @MainActor
    func perform() async throws -> some IntentResult {
        WatchActions.setDoNotDisturb?(isOn)
        return .result()
    }
}

enum FocusWatchSound: String, AppEnum {
    case unchanged, sound, vibrate, mute

    static let typeDisplayRepresentation: TypeDisplayRepresentation = "Watch Sound Mode"
    static let caseDisplayRepresentations: [Self: DisplayRepresentation] = [
        .unchanged: "Leave as Set", .sound: "Sound", .vibrate: "Vibrate", .mute: "Mute"
    ]
}

/// Settings > Focus > a Focus > Add Filter. iOS allows one filter per app, so it serves the watch and the Buds.
struct DeviceFocusFilter: SetFocusFilterIntent {
    static let title: LocalizedStringResource = "Watch and Buds"
    static let description = IntentDescription("Sets your watch’s sound mode or Do Not Disturb, and applies a Buds preset, for this Focus. Your watch can’t start an iPhone Focus.")

    // iOS runs the filter with its defaults when a Focus ends.
    @Parameter(title: "Do Not Disturb on Watch", default: false) var isQuiet: Bool
    @Parameter(title: "Watch Sound Mode", default: .unchanged) var soundMode: FocusWatchSound
    @Parameter(title: "Buds Preset") var preset: BudsPresetEntity?

    var displayRepresentation: DisplayRepresentation {
        var parts: [String] = []
        if isQuiet { parts.append("Do Not Disturb on Watch") }
        switch soundMode {
        case .unchanged: break
        case .sound: parts.append("Watch: Sound")
        case .vibrate: parts.append("Watch: Vibrate")
        case .mute: parts.append("Watch: Mute")
        }
        if let preset { parts.append("Buds: \(preset.name)") }
        return DisplayRepresentation(title: "Watch and Buds", subtitle: "\(parts.isEmpty ? "Leave as Set" : parts.joined(separator: ", "))")
    }

    @MainActor
    func perform() async throws -> some IntentResult {
        // The watch first: Buds that are away must not stop it
        Companion.shared.setFocus(soundMode: soundMode == .unchanged ? nil : soundMode.rawValue, quiet: isQuiet)
        if let preset { try await BudsLink.shared.applyPresetIntent(preset.id) }
        return .result()
    }
}

struct WatchBatteryIntent: AppIntent {
    static let title: LocalizedStringResource = "Get Watch Battery"
    static let description = IntentDescription("How much charge your Galaxy Watch has left, in percent.")

    @MainActor
    func perform() async throws -> some IntentResult & ReturnsValue<Int> & ProvidesDialog {
        guard let battery = WatchLink.shared.watch?.battery else { throw WatchNotNear() }
        return .result(value: battery, dialog: "Your watch has \(battery) percent left.")
    }
}

struct StepsIntent: AppIntent {
    static let title: LocalizedStringResource = "Get Today's Steps"
    static let description = IntentDescription("Today's steps, counted by your Galaxy Watch and your iPhone together.")

    @MainActor
    func perform() async throws -> some IntentResult & ReturnsValue<Int> & ProvidesDialog {
        await WatchLink.shared.refreshCounts()
        let steps = Int(WatchLink.shared.today(.steps) ?? 0)
        return .result(value: steps, dialog: "You've taken \(steps) steps today.")
    }
}

struct WatchShortcuts: AppShortcutsProvider {
    static var appShortcuts: [AppShortcut] {
        AppShortcut(
            intent: FindWatchIntent(),
            phrases: ["Find my watch with \(.applicationName)", "Ring my watch with \(.applicationName)"],
            shortTitle: "Find My Watch", systemImageName: "applewatch.radiowaves.left.and.right"
        )
        AppShortcut(
            intent: WatchBatteryIntent(),
            phrases: ["Watch battery in \(.applicationName)", "How much battery does my watch have in \(.applicationName)"],
            shortTitle: "Watch Battery", systemImageName: "battery.75percent"
        )
        AppShortcut(
            intent: StepsIntent(),
            phrases: ["My steps in \(.applicationName)", "How many steps today in \(.applicationName)"],
            shortTitle: "Today's Steps", systemImageName: "figure.walk"
        )
        AppShortcut(
            intent: SetBudsNoiseIntent(),
            phrases: ["Set Buds noise control in \(.applicationName)"],
            shortTitle: "Set Buds Noise Control", systemImageName: "earbuds"
        )
        AppShortcut(
            intent: ShowBudsBatteryIntent(),
            phrases: ["Show Buds battery in \(.applicationName)"],
            shortTitle: "Show Buds Battery", systemImageName: "battery.75percent"
        )
        AppShortcut(
            intent: ToggleBudsNoiseIntent(),
            phrases: ["Switch Buds noise control in \(.applicationName)"],
            shortTitle: "Switch Buds Noise Control", systemImageName: "waveform"
        )
    }
}

/// With Get Clipboard before it, this puts the iPhone's clipboard on the watch.
struct SendTextToWatchIntent: AppIntent {
    static let title: LocalizedStringResource = "Send Text to Watch"
    static let description = IntentDescription("Puts text on your Galaxy Watch's clipboard, ready to paste.")
    static var parameterSummary: some ParameterSummary { Summary("Send \(\.$text) to the watch") }

    @Parameter(title: "Text") var text: String

    @MainActor
    func perform() async throws -> some IntentResult {
        await Sharing.waitForWatch()
        try Sharing.send(text: text)
        return .result()
    }
}

/// Photos land in the watch's Gallery; other files in its Downloads.
struct SendFileToWatchIntent: AppIntent {
    static let title: LocalizedStringResource = "Send File to Watch"
    static let description = IntentDescription("Sends a photo or file to your Galaxy Watch over Bluetooth. Photos are made smaller first.")
    static var parameterSummary: some ParameterSummary { Summary("Send \(\.$file) to the watch") }

    @Parameter(title: "File") var file: IntentFile

    @MainActor
    func perform() async throws -> some IntentResult {
        await Sharing.waitForWatch()
        try Sharing.send(file: file.data, name: file.filename, type: file.type)
        return .result()
    }
}

enum BudsNoiseOption: String, AppEnum {
    case off, anc, ambient, adaptive

    static let typeDisplayRepresentation = TypeDisplayRepresentation(name: "Buds Noise Mode")
    static let caseDisplayRepresentations: [Self: DisplayRepresentation] = [
        .off: "Off", .anc: "Noise Cancelling", .ambient: "Ambient Sound", .adaptive: "Adaptive"
    ]

    var mode: BudsNoise {
        switch self {
        case .off: .off
        case .anc: .anc
        case .ambient: .ambient
        case .adaptive: .adaptive
        }
    }
}

struct SetBudsNoiseIntent: AppIntent {
    static let title: LocalizedStringResource = "Set Buds Noise Control"
    static let description = IntentDescription("Sends a noise control setting to your connected Galaxy Buds.")
    static var parameterSummary: some ParameterSummary { Summary("Set Buds noise control to \(\.$mode)") }

    @Parameter(title: "Mode") var mode: BudsNoiseOption

    @MainActor
    func perform() async throws -> some IntentResult & ProvidesDialog {
        try await BudsLink.shared.runNoiseIntent(mode.mode)
        return .result(dialog: "Noise control command sent.")
    }
}

struct ToggleBudsNoiseIntent: AppIntent {
    static let title: LocalizedStringResource = "Switch Buds Noise Control"
    static let description = IntentDescription("Switches between noise cancelling and ambient sound using the last setting sent from this iPhone.")

    @MainActor
    func perform() async throws -> some IntentResult & ProvidesDialog {
        try await BudsLink.shared.runNoiseIntent(nil)
        return .result(dialog: "Noise control command sent.")
    }
}

struct BudsPresetEntity: AppEntity {
    static let typeDisplayRepresentation = TypeDisplayRepresentation(name: "Buds Preset")
    static let defaultQuery = BudsPresetQuery()

    let id: UUID
    let name: String
    var displayRepresentation: DisplayRepresentation { DisplayRepresentation(title: "\(name)") }

    init(_ preset: BudsPreset) {
        id = preset.id
        name = preset.name
    }
}

struct BudsPresetQuery: EntityQuery {
    @MainActor
    func entities(for identifiers: [UUID]) async throws -> [BudsPresetEntity] {
        let presets = BudsLink.shared.tools.presetList.presets
        return identifiers.compactMap { id in presets.first(where: { $0.id == id }).map(BudsPresetEntity.init) }
    }

    @MainActor
    func suggestedEntities() async throws -> [BudsPresetEntity] {
        BudsLink.shared.tools.presetList.presets.map(BudsPresetEntity.init)
    }
}

struct ApplyBudsPresetIntent: AppIntent {
    static let title: LocalizedStringResource = "Apply Buds Preset"
    static let description = IntentDescription("Sends the noise mode, level and equalizer from a saved Galaxy Buds preset.")
    static var parameterSummary: some ParameterSummary { Summary("Apply Buds preset \(\.$preset)") }

    @Parameter(title: "Preset") var preset: BudsPresetEntity

    @MainActor
    func perform() async throws -> some IntentResult & ProvidesDialog {
        try await BudsLink.shared.applyPresetIntent(preset.id)
        return .result(dialog: "Buds preset commands sent.")
    }
}
