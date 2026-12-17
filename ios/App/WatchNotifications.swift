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
        var artwork: URL? = nil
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
    var canManageApps = false
}

extension AlertRules {
    init?(_ json: [String: Any]) {
        guard let apps = json["apps"] as? [[String]], let new = (json["new"] as? String).flatMap(AppMode.init) else { return nil }
        let icons = json["icons"] as? [String: String] ?? [:]
        self.init(
            apps: apps.compactMap { entry in
                guard entry.count == 3, let mode = AppMode(rawValue: entry[2]) else { return nil }
                return App(id: entry[0], name: entry[1], mode: mode, artwork: NotificationApp.appleArtwork(icons[entry[0]]))
            },
            newApps: new,
            isQuietWhileUnlocked: json["unlocked"] as? Bool ?? false,
            popsUp: json["screen"] as? Bool ?? true,
            showsFullText: json["full"] as? Bool ?? true,
            hidesDetails: json["hide"] as? Bool ?? false,
            pattern: (json["pattern"] as? String).flatMap(VibrationPattern.init),
            canManageApps: json["manageApps"] as? Bool == true
        )
    }
}

/// Changes go to the watch one by one; it answers with everything as it is now.
@MainActor
final class WatchNotifications: ObservableObject {
    /// Nil until the watch has said so.
    @Published private(set) var rules: AlertRules?
    @Published private(set) var savingApp = false
    @Published private(set) var appEditError: String?
    var send: ((Data) -> Bool)?
    private var nextEdit = 0
    private var revision: Int?
    private var pendingEdit: Int?
    private var editTimeout: Task<Void, Never>?

    init(rules: AlertRules? = nil) {
        self.rules = rules
    }

    func ask() { send?(Message.json("alerts?")) }

    func receive(_ json: [String: Any]) {
        guard let new = AlertRules(json) else { return }
        let incomingRevision = json["revision"] as? Int
        // The watch can send a refresh and an edit reply at the same time.
        if revision == nil || (incomingRevision ?? -1) > (revision ?? -1) {
            rules = new
            revision = incomingRevision
        }
        if let pendingEdit, json["edit"] as? Int == pendingEdit {
            finishEdit(json["ok"] as? Bool == true ? nil : "The watch couldn't save that change.")
        }
    }

    func newConnection() {
        revision = nil
        if savingApp { finishEdit("The watch disconnected. Check the list and try again.") }
        guard rules != nil else { return }
        rules?.canManageApps = false
        ask()
    }

    @discardableResult
    func add(_ app: NotificationApp, mode: AppMode) -> Bool {
        var fields = ["action": "add", "app": app.id, "name": app.name, "mode": mode.rawValue]
        if let artwork = app.artwork { fields["icon"] = artwork.absoluteString }
        return edit(fields)
    }

    func remove(_ app: String) {
        edit(["action": "remove", "app": app])
    }

    @discardableResult
    private func edit(_ fields: [String: String]) -> Bool {
        guard rules?.canManageApps == true, !savingApp else { return false }
        nextEdit += 1
        let id = nextEdit
        var message: [String: Any] = fields
        message["edit"] = id
        pendingEdit = id
        savingApp = true
        appEditError = nil
        guard send?(Message.json("alert", message)) == true else {
            finishEdit("Connect to your watch and try again.")
            return false
        }
        if pendingEdit == id {
            editTimeout = Task { [weak self] in
                try? await Task.sleep(for: .seconds(8))
                guard !Task.isCancelled, let self, self.pendingEdit == id else { return }
                self.finishEdit("The watch didn't confirm the change. Check the list and try again.")
                self.ask()
            }
        }
        return true
    }

    private func finishEdit(_ error: String?) {
        editTimeout?.cancel()
        editTimeout = nil
        pendingEdit = nil
        savingApp = false
        appEditError = error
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
                AppNotificationsView(notifications: notifications)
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
        }
    }
}

struct NotificationApp: Identifiable, Decodable {
    let id: String, name: String
    var artwork: URL? = nil

    init(id: String, name: String, artwork: URL? = nil) {
        self.id = id
        self.name = name
        self.artwork = artwork
    }

    private enum CodingKeys: String, CodingKey {
        case id = "bundleId", name = "trackName", artwork = "artworkUrl100"
    }

    init(from decoder: Decoder) throws {
        let row = try decoder.container(keyedBy: CodingKeys.self)
        id = (try? row.decode(String.self, forKey: .id)) ?? ""
        name = (try? row.decode(String.self, forKey: .name)) ?? ""
        artwork = Self.appleArtwork(try? row.decode(String.self, forKey: .artwork))
    }

    static func appleArtwork(_ value: String?) -> URL? {
        guard let value, let url = URL(string: value), url.scheme == "https", url.user == nil,
              let host = url.host?.lowercased(),
              host == "mzstatic.com" || host.hasSuffix(".mzstatic.com") else { return nil }
        return url
    }

    // Apple's published iPhone and iPad bundle identifiers.
    static let builtIn: [(app: NotificationApp, symbol: String)] = [
        (.init(id: "com.apple.mobilecal", name: "Calendar"), "calendar"),
        (.init(id: "com.apple.mobiletimer", name: "Clock"), "clock.fill"),
        (.init(id: "com.apple.facetime", name: "FaceTime"), "video.fill"),
        (.init(id: "com.apple.mobilemail", name: "Mail"), "envelope.fill"),
        (.init(id: "com.apple.Maps", name: "Maps"), "map.fill"),
        (.init(id: "com.apple.MobileSMS", name: "Messages"), "message.fill"),
        (.init(id: "com.apple.mobilephone", name: "Phone"), "phone.fill"),
        (.init(id: "com.apple.reminders", name: "Reminders"), "list.bullet"),
        (.init(id: "com.apple.Passbook", name: "Wallet"), "wallet.bifold.fill")
    ]

    private struct SearchResults: Decodable { let results: [NotificationApp] }

    static func searchURL(_ text: String) -> URL? {
        let query = text.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !query.isEmpty else { return nil }
        var url = URLComponents()
        url.scheme = "https"
        url.host = "itunes.apple.com"
        url.path = "/search"
        url.queryItems = [
            URLQueryItem(name: "term", value: query),
            URLQueryItem(name: "entity", value: "software"),
            URLQueryItem(name: "limit", value: "25")
        ]
        url.percentEncodedQuery = url.percentEncodedQuery?.replacingOccurrences(of: "+", with: "%2B")
        return url.url
    }

    static func search(_ text: String) async throws -> [NotificationApp] {
        guard let url = searchURL(text) else { return [] }
        let config = URLSessionConfiguration.ephemeral
        config.timeoutIntervalForRequest = 10
        let session = URLSession(configuration: config)
        defer { session.finishTasksAndInvalidate() }
        let (data, response) = try await session.data(from: url)
        guard let http = response as? HTTPURLResponse, (200..<300).contains(http.statusCode) else {
            throw URLError(.badServerResponse)
        }
        var seen = Set<String>()
        return try JSONDecoder().decode(SearchResults.self, from: data).results.filter {
            !$0.id.isEmpty && !$0.name.isEmpty && seen.insert($0.id.lowercased()).inserted
        }
    }
}

private struct NotificationAppIcon: View {
    let id: String
    let artwork: URL?

    var body: some View {
        AsyncImage(url: artwork) { image in
            image.resizable().scaledToFit()
        } placeholder: {
            Image(systemName: NotificationApp.builtIn.first { $0.app.id.caseInsensitiveCompare(id) == .orderedSame }?.symbol
                  ?? "app.fill")
                .foregroundStyle(Theme.accent)
                .frame(maxWidth: .infinity, maxHeight: .infinity)
                .background(Theme.accent.opacity(0.12))
        }
        .frame(width: 32, height: 32)
        .clipShape(.rect(cornerRadius: 7))
        .accessibilityHidden(true)
    }
}

private struct AppNotificationsView: View {
    @ObservedObject var notifications: WatchNotifications
    @EnvironmentObject private var link: WatchLink
    @State private var filter = ""
    @State private var adding = false
    @State private var removing: AlertRules.App?
    @State private var showRemoval = false

    private var canEdit: Bool { link.canTalk && !notifications.savingApp }

    var body: some View {
        ThemedList {
            if let rules = notifications.rules {
                Section {
                    Button { adding = true } label: {
                        IconLabel("Add App", symbol: "plus.circle.fill", color: Theme.accent)
                    }
                    .disabled(!canEdit || !rules.canManageApps)
                    if notifications.savingApp {
                        ProgressView("Saving on watch…")
                    }
                    if let error = notifications.appEditError {
                        Text(error).foregroundStyle(.secondary)
                    }
                } footer: {
                    Text(rules.canManageApps
                         ? "Apps with notifications turned off in iPhone Settings can't notify the watch. Live calls use separate call settings."
                         : "Update Not Wearable on the watch to add or forget apps. Apps with notifications turned off in iPhone Settings can't notify the watch.")
                }
                Section {
                    Picker("New Apps", selection: Binding(get: { rules.newApps }, set: notifications.setNewApps)) {
                        ForEach(AppMode.allCases) { Text($0.title).tag($0) }
                    }
                    .disabled(!canEdit)
                    Button("Only Apps I Choose") { notifications.setNewApps(.off) }
                        .disabled(!canEdit || rules.newApps == .off)
                } footer: {
                    Text("New apps start Off until you allow them.")
                }

                let apps = rules.apps.filter {
                    filter.isEmpty || $0.name.localizedCaseInsensitiveContains(filter) ||
                        $0.id.localizedCaseInsensitiveContains(filter)
                }
                if apps.isEmpty {
                    Text(rules.apps.isEmpty ? "Add an app or wait for its first notification." : "No matching apps.")
                        .foregroundStyle(.secondary)
                } else {
                    group("Allowed", apps: apps.filter { $0.mode != .off })
                    group("Blocked", apps: apps.filter { $0.mode == .off })
                }
            } else {
                Text(link.canTalk ? "Asking your watch…" : "Connect to your watch to see apps.")
                    .foregroundStyle(.secondary)
            }
        }
        .navigationTitle("App Notifications")
        .searchable(text: $filter, prompt: "Filter apps")
        .task(id: link.canTalk) { if link.canTalk { notifications.ask() } }
        .sheet(isPresented: $adding) {
            AddNotificationAppView(notifications: notifications)
        }
        .confirmationDialog("Remove App", isPresented: $showRemoval, titleVisibility: .visible, presenting: removing) { app in
            Button("Block on Watch") { notifications.set(.off, for: app.id) }
                .disabled(!canEdit || app.mode == .off)
            Button("Remove from List", role: .destructive) { notifications.remove(app.id) }
                .disabled(!canEdit || notifications.rules?.canManageApps != true)
            Button("Cancel", role: .cancel) {}
        } message: { app in
            Text("Remove \(app.name)? You can block its alerts or let its next notification use New Apps.")
        }
    }

    @ViewBuilder
    private func group(_ title: LocalizedStringKey, apps: [AlertRules.App]) -> some View {
        if !apps.isEmpty {
            Section(title) {
                ForEach(apps) { app in
                    Picker(selection: Binding(get: { app.mode }, set: { notifications.set($0, for: app.id) })) {
                        ForEach(AppMode.allCases) { Text($0.title).tag($0) }
                    } label: {
                        HStack {
                            NotificationAppIcon(id: app.id, artwork: app.artwork)
                            Text(app.name)
                        }
                    }
                    .disabled(!canEdit)
                    .swipeActions(allowsFullSwipe: false) {
                        Button("Remove", systemImage: "trash") { askToRemove(app) }
                            .tint(.red)
                            .disabled(!canEdit)
                    }
                    .accessibilityAction(named: Text("Remove App")) {
                        if canEdit { askToRemove(app) }
                    }
                }
            }
        }
    }

    private func askToRemove(_ app: AlertRules.App) {
        removing = app
        showRemoval = true
    }
}

private struct AddNotificationAppView: View {
    @ObservedObject var notifications: WatchNotifications
    @EnvironmentObject private var link: WatchLink
    @Environment(\.dismiss) private var dismiss
    @State private var query = ""
    @State private var completedTerm = ""
    @State private var matches: [NotificationApp]?
    @State private var selected: NotificationApp?
    @State private var chooseMode = false

    private var term: String { query.trimmingCharacters(in: .whitespacesAndNewlines) }
    private var existing: Set<String> { Set(notifications.rules?.apps.map { $0.id.lowercased() } ?? []) }

    var body: some View {
        NavigationStack {
            ThemedList {
                if !link.canTalk {
                    Text("Connect to your watch to add apps.").foregroundStyle(.secondary)
                }
                let appleApps = NotificationApp.builtIn.map { $0.app }.filter {
                    !existing.contains($0.id.lowercased()) &&
                        (term.isEmpty || $0.name.localizedCaseInsensitiveContains(term) || $0.id.localizedCaseInsensitiveContains(term))
                }
                if !appleApps.isEmpty {
                    Section("Apple Apps") { ForEach(appleApps, content: row) }
                }
                if !term.isEmpty {
                    Section("App Store") {
                        if completedTerm != term {
                            ProgressView()
                        } else if let matches {
                            let apps = matches.filter { !existing.contains($0.id.lowercased()) }
                            if apps.isEmpty {
                                Text("No apps found.").foregroundStyle(.secondary)
                            } else {
                                ForEach(apps, content: row)
                            }
                        } else {
                            Text("Couldn't search the App Store. Edit your search to try again.")
                                .foregroundStyle(.secondary)
                        }
                    }
                }
            }
            .navigationTitle("Add App")
            .navigationBarTitleDisplayMode(.inline)
            .searchable(text: $query, placement: .navigationBarDrawer(displayMode: .always), prompt: "Search the App Store")
            .toolbar { ToolbarItem(placement: .cancellationAction) { Button("Cancel") { dismiss() } } }
            .confirmationDialog("Choose an Alert", isPresented: $chooseMode, titleVisibility: .visible, presenting: selected) { app in
                ForEach(AppMode.allCases) { mode in
                    Button { if notifications.add(app, mode: mode) { dismiss() } } label: { Text(mode.title) }
                        .disabled(!link.canTalk)
                }
            } message: { app in Text(app.name) }
            .task(id: term) { await search(term) }
        }
    }

    private func row(_ app: NotificationApp) -> some View {
        Button {
            selected = app
            chooseMode = true
        } label: {
            HStack {
                NotificationAppIcon(id: app.id, artwork: app.artwork)
                VStack(alignment: .leading) {
                    Text(app.name).foregroundStyle(.primary)
                    Text(app.id).font(.caption).foregroundStyle(.secondary)
                }
            }
        }
        .disabled(!link.canTalk || notifications.rules?.canManageApps != true)
    }

    private func search(_ text: String) async {
        completedTerm = ""
        guard !text.isEmpty else { return }
        let found: [NotificationApp]?
        do {
            try await Task.sleep(for: .milliseconds(400))
            let builtIn = Set(NotificationApp.builtIn.map { $0.app.id.lowercased() })
            found = try await NotificationApp.search(text).filter { !builtIn.contains($0.id.lowercased()) }
        } catch {
            found = nil
        }
        guard !Task.isCancelled, term == text else { return }
        matches = found
        completedTerm = text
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
                    Text("Choose apps set to Buzz.")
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
