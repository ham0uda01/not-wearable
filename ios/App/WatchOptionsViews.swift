import SwiftUI

@MainActor
final class WatchOptionsModel: ObservableObject {
    @Published private(set) var state: WatchOptions?
    var send: ((Data) -> Bool)?
    private var latestEdit = 0
    private var pendingEdit: Int?
    private var readback: Task<Void, Never>?

    func reset() {
        state = nil
        pendingEdit = nil
        readback?.cancel()
    }

    func ask() { _ = send?(Message.json(WatchOptions.request)) }

    func receive(_ data: Data, id: Int?) {
        guard let new = WatchOptions.decode(data), new.revision > (state?.revision ?? -1),
              pendingEdit.map({ (id ?? -1) >= $0 }) ?? true else { return }
        pendingEdit = nil
        readback?.cancel()
        state = new
    }

    func set<Value>(_ path: WritableKeyPath<WatchOptions, Value>, to value: Value,
                    group: WatchOptions.Group, field: String, wireValue: Any? = nil) {
        edit(group: group, field: field, value: wireValue ?? value) {
            $0[keyPath: path] = value
        }
    }

    func read(_ app: String, on: Bool) {
        edit(group: .speech, field: "app", value: on, app: app) {
            if on { $0.speech.apps.insert(app) } else { $0.speech.apps.remove(app) }
        }
    }

    private func edit(group: WatchOptions.Group, field: String, value: Any, app: String? = nil,
                      update: (inout WatchOptions) -> Void) {
        guard var state else { return }
        latestEdit += 1
        guard send?(WatchOptions.edit(group, field, value, id: latestEdit, app: app)) == true else { return }
        pendingEdit = latestEdit
        update(&state)
        self.state = state
        readback?.cancel()
        readback = Task { [weak self] in
            try? await Task.sleep(for: .seconds(2))
            guard let self, !Task.isCancelled else { return }
            self.pendingEdit = nil
            self.ask()
        }
    }

    func binding<Value>(_ path: WritableKeyPath<WatchOptions, Value>, fallback: Value,
                        group: WatchOptions.Group, field: String) -> Binding<Value> {
        Binding(get: { self.state?[keyPath: path] ?? fallback },
                set: { self.set(path, to: $0, group: group, field: field) })
    }
}

struct WatchModesView: View {
    var body: some View {
        ThemedList {
            Section {
                Text("On your iPhone, go to Settings → Focus, choose a Focus, then add the Galaxy Watch filter. Choose a sound mode or turn on Do Not Disturb for that Focus.")
                Text("When the Focus ends, the watch restores its previous sound mode if you haven't changed it in the meantime.")
            } footer: {
                Text("The watch can follow an iPhone Focus. It can’t start one.")
            }
        }
        .navigationTitle("Modes")
    }
}

struct WatchAdvancedView: View {
    @ObservedObject var options: WatchOptionsModel
    @EnvironmentObject private var link: WatchLink

    var body: some View {
        ThemedList {
            if let state = options.state {
                Section {
                    Picker("iPhone Left Behind", selection: Binding(
                        get: { options.state?.leftBehind ?? state.leftBehind },
                        set: { options.set(\.leftBehind, to: $0, group: .advanced, field: "leftBehind", wireValue: $0.rawValue) }
                    )) {
                        ForEach(LeftBehindMode.allCases) { Text($0.title).tag($0) }
                    }
                    .disabled(!link.canTalk)
                } footer: {
                    Text("The watch alerts you when your iPhone has been out of reach for two minutes.")
                }
            } else {
                WatchOptionsStatus()
            }
        }
        .navigationTitle("Advanced")
        .task(id: link.canTalk) { if link.canTalk { options.ask() } }
    }
}

struct WatchHealthAlertsView: View {
    @ObservedObject var options: WatchOptionsModel
    @EnvironmentObject private var link: WatchLink

    var body: some View {
        ThemedList {
            if let state = options.state {
                sections(state.health).disabled(!link.canTalk)
            } else {
                WatchOptionsStatus()
            }
        }
        .navigationTitle("Health Alerts")
        .task(id: link.canTalk) { if link.canTalk { options.ask() } }
    }

    @ViewBuilder
    private func sections(_ health: WatchOptions.Health) -> some View {
        Section("Heart Rate") {
            Toggle("Resting Heart Rate", isOn: binding(\.health.heartRate, health.heartRate, "heartRate"))
            Picker("High Limit", selection: binding(\.health.high, health.high, "high")) {
                ForEach(WatchOptions.Health.highChoices, id: \.self) { Text("\($0) BPM").tag($0) }
            }
            Picker("Low Limit", selection: binding(\.health.low, health.low, "low")) {
                ForEach(WatchOptions.Health.lowChoices, id: \.self) { Text($0 == 0 ? "Off" : "\($0) BPM").tag($0) }
            }
        }
        Section {
            Toggle("Time to Move", isOn: binding(\.health.move, health.move, "move"))
            hour("From", binding(\.health.from, health.from, "from"))
            hour("Until", binding(\.health.to, health.to, "to"))
            NavigationLink("Days") { days(health.days) }
        } footer: {
            Text("Equal hours cover the whole day. Overnight hours belong to the day the schedule starts.")
        }
        Section {
            Toggle("Workout Detected", isOn: binding(\.health.workout, health.workout, "workout"))
        } footer: {
            Text("Not Wearable needs health recording and the relevant permissions on the watch. Set Samsung Health’s own measurements in Samsung Health.")
        }
    }

    private func binding<Value>(_ path: WritableKeyPath<WatchOptions, Value>, _ fallback: Value,
                                _ field: String) -> Binding<Value> {
        options.binding(path, fallback: fallback, group: .health, field: field)
    }

    private func hour(_ title: String, _ value: Binding<Int>) -> some View {
        Picker(title, selection: value) {
            ForEach(0..<24, id: \.self) { hour in
                let date = Calendar.current.date(bySettingHour: hour, minute: 0, second: 0, of: .now)
                Text(date?.formatted(date: .omitted, time: .shortened) ?? "\(hour):00").tag(hour)
            }
        }
    }

    private func days(_ fallback: Int) -> some View {
        let calendar = Calendar.current
        let weekdays = (0..<7).map { (calendar.firstWeekday - 1 + $0) % 7 }
        return List(weekdays, id: \.self) { day in
            let bit = 1 << ((day + 6) % 7)
            Toggle(calendar.standaloneWeekdaySymbols[day], isOn: Binding(
                get: { (options.state?.health.days ?? fallback) & bit != 0 },
                set: { on in
                    let current = options.state?.health.days ?? fallback
                    options.set(\.health.days, to: on ? current | bit : current & ~bit, group: .health, field: "days")
                }
            )).disabled(!link.canTalk)
        }.navigationTitle("Days")
    }
}

struct WatchOptionsStatus: View {
    @EnvironmentObject private var link: WatchLink

    var body: some View {
        Text(link.canTalk ? "Waiting for settings. Update Not Wearable on the watch if they don’t appear."
                         : "Your watch is out of reach.")
            .foregroundStyle(.secondary)
    }
}
