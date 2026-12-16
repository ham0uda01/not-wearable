import AppIntents
import Foundation

/// Registered at app launch. LiveActivityIntent runs in the app process, including from controls.
@MainActor
enum BudsActions {
    static var showBattery: (() async throws -> Void)?
    static var setNoise: ((BudsNoise?) async throws -> Void)?
}

enum BudsActionError: LocalizedError, CustomLocalizedStringResourceConvertible {
    case noPair, disconnected, noBattery, unavailable, couldNotStart, missingPreset

    var errorDescription: String? { String(localized: localizedStringResource) }

    var localizedStringResource: LocalizedStringResource {
        switch self {
        case .noPair: "Choose your Galaxy Buds in Not Wearable first."
        case .disconnected: "Your Galaxy Buds aren’t connected right now."
        case .noBattery: "No battery reading arrived from your Galaxy Buds within 10 seconds."
        case .unavailable: "Allow Live Activities for Not Wearable in Settings to show your Buds battery."
        case .couldNotStart: "iOS couldn’t start the Buds Live Activity."
        case .missingPreset: "This Buds preset has been deleted."
        }
    }
}

struct ShowBudsBatteryIntent: LiveActivityIntent {
    static let title: LocalizedStringResource = "Show Buds Battery"
    static let description = IntentDescription("Connects to your saved Galaxy Buds and shows their battery in a Live Activity.")

    @MainActor
    func perform() async throws -> some IntentResult {
        guard let showBattery = BudsActions.showBattery else { throw BudsActionError.disconnected }
        try await showBattery()
        return .result()
    }
}

struct BudsNoiseCancellingIntent: LiveActivityIntent {
    static let title: LocalizedStringResource = "Buds Noise Cancelling"

    @MainActor
    func perform() async throws -> some IntentResult {
        guard let setNoise = BudsActions.setNoise else { throw BudsActionError.disconnected }
        try await setNoise(.anc)
        return .result()
    }
}

struct BudsAmbientIntent: LiveActivityIntent {
    static let title: LocalizedStringResource = "Buds Ambient Sound"

    @MainActor
    func perform() async throws -> some IntentResult {
        guard let setNoise = BudsActions.setNoise else { throw BudsActionError.disconnected }
        try await setNoise(.ambient)
        return .result()
    }
}

struct BudsSwitchNoiseIntent: LiveActivityIntent {
    static let title: LocalizedStringResource = "Buds Switch Noise Control"

    @MainActor
    func perform() async throws -> some IntentResult {
        guard let setNoise = BudsActions.setNoise else { throw BudsActionError.disconnected }
        try await setNoise(nil)
        return .result()
    }
}
