import LocalAuthentication
import SwiftUI

/// What an app's notifications do on the watch. The codes are sent: see AppMode in AppAlerts.kt.
enum AppMode: String, CaseIterable, Identifiable {
    case buzz, silent, off

    var id: Self { self }
    var title: LocalizedStringKey {
        switch self {
        case .buzz: "Buzz"
        case .silent: "Silent"
        case .off: "Off"
        }
    }
}

/// How notifications buzz the watch. The codes are sent: see VibrationPattern in VibrationPattern.kt.
enum VibrationPattern: String, CaseIterable, Identifiable {
    case classic, short, long, triple, heartbeat

    var id: Self { self }
    var title: LocalizedStringKey {
        switch self {
        case .classic: "Classic"
        case .short: "Short"
        case .long: "Long"
        case .triple: "Triple"
        case .heartbeat: "Heartbeat"
        }
    }
}

/// The watch's choice of which apps reach the wrist. It's kept there; this is a copy to change.
struct AlertRules: Equatable {
    struct App: Equatable, Identifiable {
        var id: String, name: String, mode: AppMode
    }

    var apps: [App]
    var newApps: AppMode
    var isQuietWhileUnlocked: Bool
    /// The three below are missing from an older watch: it behaves as if they were at their defaults.
    var popsUp = true
    var showsFullText = true
    var hidesDetails = false
    /// Nil from a watch that doesn't have the choice yet, or has more of them than this app knows.
    var pattern: VibrationPattern?
}

extension AlertRules {
    init?(_ json: [String: Any]) {
        guard let apps = json["apps"] as? [[String]], let new = (json["new"] as? String).flatMap(AppMode.init) else { return nil }
        self.init(
            apps: apps.compactMap { entry in
                guard entry.count == 3, let mode = AppMode(rawValue: entry[2]) else { return nil }
                return App(id: entry[0], name: entry[1], mode: mode)
            },
            newApps: new,
            isQuietWhileUnlocked: json["unlocked"] as? Bool ?? false,
            popsUp: json["screen"] as? Bool ?? true,
            showsFullText: json["full"] as? Bool ?? true,
            hidesDetails: json["hide"] as? Bool ?? false,
            pattern: (json["pattern"] as? String).flatMap(VibrationPattern.init)
        )
    }
}

/// Changes go to the watch one by one; it answers with everything as it is now.
@MainActor
final class WatchNotifications: ObservableObject {
    /// Nil until the watch has said so.
    @Published private(set) var rules: AlertRules?
    var send: ((Data) -> Void)?

    init(rules: AlertRules? = nil) {
        self.rules = rules
    }

    func ask() { send?(Message.json("alerts?")) }

    func receive(_ json: [String: Any]) {
        if let new = AlertRules(json) { rules = new }
    }

    func set(_ mode: AppMode, for app: String) {
        guard let index = rules?.apps.firstIndex(where: { $0.id == app }) else { return }
        rules?.apps[index].mode = mode
        send?(Message.json("alert", ["app": app, "mode": mode.rawValue]))
    }

    func setNewApps(_ mode: AppMode) {
        rules?.newApps = mode
        send?(Message.json("alert", ["new": mode.rawValue]))
    }

    func setQuietWhileUnlocked(_ on: Bool) {
        rules?.isQuietWhileUnlocked = on
        send?(Message.json("alert", ["unlocked": on]))
    }

    func setPopsUp(_ on: Bool) {
        rules?.popsUp = on
        send?(Message.json("alert", ["screen": on]))
    }

    func setShowsFullText(_ on: Bool) {
        rules?.showsFullText = on
        send?(Message.json("alert", ["full": on]))
    }

    func setHidesDetails(_ on: Bool) {
        rules?.hidesDetails = on
        send?(Message.json("alert", ["hide": on]))
    }

    func setPattern(_ pattern: VibrationPattern) {
        rules?.pattern = pattern
        send?(Message.json("alert", ["pattern": pattern.rawValue]))
    }

    /// iOS doesn't tell apps whether the screen is on, but it does lock their files with the iPhone,
    /// some seconds after it. Without a passcode they're never locked: then this is always false.
    static var isPhoneUnlocked: Bool {
        hasPasscode && UIApplication.shared.isProtectedDataAvailable
    }

    static var hasPasscode: Bool {
        LAContext().canEvaluatePolicy(.deviceOwnerAuthentication, error: nil)
    }
}

/// Which apps buzz the watch.
struct WatchNotificationsView: View {
    @ObservedObject var notifications: WatchNotifications
    @ObservedObject var options: WatchOptionsModel
    @EnvironmentObject private var link: WatchLink

    var body: some View {
        ThemedList {
            if let rules = notifications.rules {
                sections(rules).disabled(!link.canTalk)
            } else {
                Text(link.canTalk
                    ? "Asking your watch… If nothing shows up, update Not Wearable on it."
                    : "Your watch isn't connected right now.")
                    .foregroundStyle(.secondary)
            }
        }
        .navigationTitle("Notifications")
        .navigationBarTitleDisplayMode(.inline)
        // Again when the watch comes back
        .task(id: link.canTalk) {
            if link.canTalk {
                notifications.ask()
                options.ask()
            }
        }
    }

    @ViewBuilder
    private func sections(_ rules: AlertRules) -> some View {
        Section {
            NavigationLink {
                ThemedList {
                    ForEach(notifications.rules?.apps ?? []) { app in
                        picker(app.name, mode: app.mode) { notifications.set($0, for: app.id) }
                            .disabled(!link.canTalk)
                    }
                }
                .navigationTitle("App Notifications")
                .overlay {
                    if notifications.rules?.apps.isEmpty == true {
                        ContentUnavailableView("No Apps Yet", systemImage: "bell",
                                               description: Text("An app appears after its first notification."))
                    }
                }
            } label: {
                IconLabel("App Notifications", detail: "Buzz, silent or off for each app", symbol: "bell.badge.fill", color: .red)
            }
        }
        Section {
            Toggle(isOn: Binding(get: { rules.isQuietWhileUnlocked }, set: { notifications.setQuietWhileUnlocked($0) })) {
                IconLabel("Quiet While iPhone Is Unlocked", symbol: "lock.open.fill", color: .blue)
            }
        } footer: {
            Text(WatchNotifications.hasPasscode
                ? "Notifications still show without buzzing while you use your iPhone. Pause briefly after locking for the watch to buzz again. Keep Not Wearable available in the app switcher."
                : "Set an iPhone passcode to use this setting.")
        }
        Section("Advanced Notification Settings") {
            if options.state != nil {
                NavigationLink {
                    WatchSpeechView(options: options, notifications: notifications)
                } label: {
                    IconLabel("Read Notifications Aloud", symbol: "speaker.wave.2.fill", color: .purple)
                }
            }
            Toggle(isOn: Binding(get: { rules.showsFullText }, set: { notifications.setShowsFullText($0) })) {
                IconLabel("Show Full Text", symbol: "text.alignleft", color: .indigo)
            }
            Toggle(isOn: Binding(get: { rules.hidesDetails }, set: { notifications.setHidesDetails($0) })) {
                IconLabel("Hide Details", detail: "Show the app name until you tap the notification", symbol: "eye.slash.fill", color: .gray)
            }
            Toggle(isOn: Binding(get: { rules.popsUp }, set: { notifications.setPopsUp($0) })) {
                IconLabel("Pop Up on Screen", symbol: "rectangle.on.rectangle", color: .green)
            }
            picker("New Apps", mode: rules.newApps) { notifications.setNewApps($0) }
        }
    }

    private func picker(_ title: String, mode: AppMode, set: @escaping (AppMode) -> Void) -> some View {
        Picker(title, selection: Binding(get: { mode }, set: set)) {
            ForEach(AppMode.allCases) { Text($0.title).tag($0) }
        }
    }
}


private struct WatchSpeechView: View {
    @ObservedObject var options: WatchOptionsModel
    @ObservedObject var notifications: WatchNotifications
    @EnvironmentObject private var link: WatchLink

    var body: some View {
        ThemedList {
            if let speech = options.state?.speech {
                Section {
                    Toggle("Read Notifications Aloud", isOn: options.binding(\.speech.on, fallback: speech.on, group: .speech, field: "on"))
                    Toggle("Headphones Only", isOn: options.binding(\.speech.headphones, fallback: speech.headphones, group: .speech, field: "headphones"))
                } footer: {
                    Text("Speech pauses in Do Not Disturb, during calls, and when Hide Details is on. Headphones must connect directly to the watch.")
                }
                Section {
                    Picker("Language", selection: options.binding(\.speech.language, fallback: speech.language, group: .speech, field: "language")) {
                        Text("Watch Language").tag("")
                        ForEach(languages(including: speech.language), id: \.self) { code in
                            Text(Locale.current.localizedString(forIdentifier: code) ?? code).tag(code)
                        }
                    }
                    .pickerStyle(.navigationLink)
                    Picker("Speed", selection: options.binding(\.speech.speed, fallback: speech.speed, group: .speech, field: "speed")) {
                        ForEach(Set([50, 75, 100, 125, 150, 175, 200, speech.speed]).sorted(), id: \.self) {
                            Text("\($0)%").tag($0)
                        }
                    }
                } footer: {
                    Text("Install an offline voice for the selected language in the watch’s text-to-speech settings.")
                }
                Section {
                    ForEach(notifications.rules?.apps ?? []) { app in
                        Toggle(app.name, isOn: Binding(
                            get: { options.state?.speech.apps.contains(app.id) == true },
                            set: { options.read(app.id, on: $0) }
                        )).disabled(app.mode != .buzz)
                    }
                } header: {
                    Text("Read Aloud for Apps")
                } footer: {
                    Text("Choose from apps that have sent a notification. The app must be set to Buzz.")
                }
            } else {
                WatchOptionsStatus()
            }
        }
        .disabled(!link.canTalk)
        .navigationTitle("Read Aloud")
        .task(id: link.canTalk) { if link.canTalk { options.ask(); notifications.ask() } }
    }

    private func languages(including selected: String) -> [String] {
        let locale = Locale.current
        let codes = Locale.LanguageCode.isoLanguageCodes.map(\.identifier).filter { $0.count == 2 }
        return Set(codes + [selected]).filter { !$0.isEmpty }.sorted {
            (locale.localizedString(forIdentifier: $0) ?? $0)
                .localizedStandardCompare(locale.localizedString(forIdentifier: $1) ?? $1) == .orderedAscending
        }
    }
}
