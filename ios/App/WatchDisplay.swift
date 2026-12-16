import Charts
import SwiftUI

struct WatchSettingsView: View {
    let page: WatchSettingsGroup
    @ObservedObject var settings: WatchSettingsModel
    @EnvironmentObject private var companion: Companion
    @EnvironmentObject private var link: WatchLink
    @Environment(\.scenePhase) private var scenePhase
    @State private var manualPath: String?
    @State private var askedToOpen = false

    var body: some View {
        ThemedList {
            switch page {
            case .display: displaySections
            case .battery: batterySections
            case .buttons: buttonSections
            }
            status
        }
        .navigationTitle(title)
        .navigationBarTitleDisplayMode(.inline)
        .task(id: isWatching) {
            if isWatching { settings.open(page) }
            else { settings.close(page) }
        }
        .onDisappear { settings.close(page) }
        .refreshable { if isWatching { settings.open(page) } }
        .alert("Open on the watch", isPresented: Binding(
            get: { manualPath != nil },
            set: { if !$0 { manualPath = nil } }
        )) {
            Button("OK", role: .cancel) { manualPath = nil }
        } message: {
            if let manualPath { Text("On your watch, open \(manualPath).") }
        }
    }

    private var title: String {
        switch page {
        case .display: "Display"
        case .battery: "Battery"
        case .buttons: "Buttons and Gestures"
        }
    }

    private var isWatching: Bool { link.canTalk && scenePhase == .active }
    private var state: WatchSettingsState? { settings.state?.page == page ? settings.state : nil }
    private var isEditing: Bool { settings.pending != nil }

    @ViewBuilder private var displaySections: some View {
        Section {
            if let value = state?.editableValue(.brightness) {
                WatchBrightnessSlider(level: value) { settings.set(.brightness, to: $0) }
                    .disabled(!isWatching || isEditing || state?.values[.adaptive] == 1)
                if state?.values[.adaptive] == 1 {
                    Text("Turn off Adaptive brightness to adjust brightness.")
                        .font(.footnote).foregroundStyle(.secondary)
                }
            } else {
                openRow("Brightness", .display)
            }
            toggle("Adaptive brightness", .adaptive, .display)
        }
        Section {
            toggle("Always On Display", .alwaysOn, .alwaysOn)
        }
        Section("Wake screen") {
            toggle("Raise wrist to wake", .wrist, .raiseToWake)
            toggle("Touch screen to wake", .touch, .display)
            if state?.hasBezel == true {
                toggle("Turn bezel to wake", .bezel, .display)
            }
        }
        Section {
            picker("Screen timeout", .timeout, .display, [
                (15000, "15 seconds"), (30000, "30 seconds"), (60000, "1 minute")
            ])
            picker("Show last app", .lastApp, .display, [(0, "Off"), (5, "Within 5 seconds")])
            openRow("Font size", .display)
            openRow("Touch sensitivity", .display)
            openRow("Show charging info", .display)
        }
    }

    @ViewBuilder private var batterySections: some View {
        let battery = state?.battery
        let percent = battery?.percent ?? (link.canTalk ? link.watch?.battery : nil)
        Section {
            VStack(alignment: .leading, spacing: 10) {
                if let percent {
                    Text("\(percent)%")
                        .font(.system(.largeTitle, design: .rounded, weight: .bold))
                        .monospacedDigit()
                    ProgressView(value: Double(percent), total: 100)
                        .tint(.green).accessibilityLabel("Watch charge")
                    Text(batteryDescription(battery)).foregroundStyle(.secondary)
                } else {
                    Text("Battery level unavailable").foregroundStyle(.secondary)
                }
            }
            .padding(.vertical, 8)
        }
        Section("7-day history") {
            if let battery, !battery.history.isEmpty {
                WatchBatteryChart(history: battery.history)
            } else {
                Text("Waiting for battery readings from the watch.").foregroundStyle(.secondary)
            }
        }
        Section {
            openRow("Power saving", .power)
            toggle("Battery protection", .protection, .battery)
            toggle("Auto power on", .autoPower, .battery)
        } footer: {
            Text("Power saving can limit health tracking and may affect the link to your iPhone.")
        }
    }

    @ViewBuilder private var buttonSections: some View {
        Section("Quick button") {
            openRow("Action", .buttons)
            picker("Start action with", .quickStart, .buttons, [(0, "Short press"), (1, "Double press")])
        }
        Section("Home button") {
            openRow("Double press", .buttons)
            openRow("Long press", .buttons)
        }
        Section("Back button") {
            picker("Short press", .backPress, .buttons, [(1, "Previous screen"), (0, "Recent apps")])
        }
        Section("Gestures") {
            openRow("Double pinch", .buttons)
            openRow("Shake to dismiss", .buttons)
            toggle("Knock knock", .knock, .buttons)
        }
    }

    private var status: some View {
        Section {
            if isEditing { ProgressView("Waiting for the watch…") }
            if let say = settings.say { Text(say) }
            if askedToOpen, let answer = companion.displayAnswer {
                Text(answer)
            }
            if !isWatching {
                Text("Your watch isn't connected right now.")
            } else if let state {
                if page == .display && !state.systemAccess {
                    Text("Not Wearable is missing Modify system settings access on the watch.")
                }
                if !state.secureAccess {
                    Text("Not Wearable is missing Write secure settings access on the watch.")
                }
                if (page == .display && !state.systemAccess) || !state.secureAccess {
                    Text("Use the watch settings, or grant access with the installer.")
                }
            } else if settings.isUnanswered {
                Text("The watch didn't send its settings. Update Not Wearable on your watch to use these controls.")
            } else {
                ProgressView("Reading watch settings…")
            }
        }
        .font(.footnote)
        .foregroundStyle(.secondary)
    }

    @ViewBuilder private func toggle(_ title: String, _ code: WatchSettingCode, _ destination: DisplaySetting) -> some View {
        if state?.editableValue(code) != nil {
            Toggle(title, isOn: Binding(
                get: { state?.editableValue(code) == 1 },
                set: { settings.set(code, to: $0 ? 1 : 0) }
            ))
            .disabled(!isWatching || isEditing)
        } else {
            openRow(title, destination)
        }
    }

    @ViewBuilder private func picker(
        _ title: String, _ code: WatchSettingCode, _ destination: DisplaySetting, _ choices: [(Int, String)]
    ) -> some View {
        if let value = state?.editableValue(code) {
            Picker(title, selection: Binding(
                get: { state?.editableValue(code) ?? value },
                set: { settings.set(code, to: $0) }
            )) {
                ForEach(choices, id: \.0) { option in
                    Text(option.1).tag(option.0)
                }
            }
            .pickerStyle(.menu)
            .disabled(!isWatching || isEditing)
        } else {
            openRow(title, destination)
        }
    }

    private func openRow(_ title: String, _ destination: DisplaySetting) -> some View {
        Button {
            if isWatching && (destination.isLegacy || state != nil) {
                manualPath = nil
                askedToOpen = true
                companion.openOnWatch(destination)
            } else {
                manualPath = destination.path
            }
        } label: {
            LabeledContent(title, value: "Set on the watch")
        }
    }

    private func batteryDescription(_ battery: WatchBatteryState?) -> String {
        if battery?.charging == true || (battery == nil && link.watch?.isCharging == true) { return "Charging" }
        guard let minutes = battery?.minutes else {
            return battery == nil && settings.isUnanswered ? "Time estimate unavailable" : "Learning your usage"
        }
        if minutes < 1 { return "Less than 1 minute left (estimate)" }
        let format = DateComponentsFormatter()
        format.allowedUnits = [.hour, .minute]
        format.unitsStyle = .abbreviated
        format.zeroFormattingBehavior = .dropAll
        let duration = format.string(from: TimeInterval(minutes) * 60) ?? "\(minutes) min"
        return "About \(duration) left"
    }
}

private struct WatchBrightnessSlider: View {
    let level: Int
    let set: (Int) -> Void
    @State private var editing = false
    @State private var draft: Double?

    var body: some View {
        VStack(alignment: .leading) {
            LabeledContent("Brightness", value: "\(Int((Double(level) / 255 * 100).rounded()))%")
            Slider(value: Binding(get: { draft ?? Double(level) }, set: { value in
                if editing { draft = value }
                else { set(Int(value)) }
            }), in: 1...255, step: 1) { Text("Brightness") } onEditingChanged: { editing in
                self.editing = editing
                if !editing, let draft {
                    self.draft = nil
                    set(Int(draft))
                }
            }
        }
    }
}

private struct WatchBatteryChart: View {
    let history: [WatchBatteryState.Point]

    var body: some View {
        let now = Date.now
        Chart(history) { point in
            LineMark(x: .value("Time", point.date), y: .value("Charge", point.percent),
                     series: .value("Segment", String(point.segment)))
                .foregroundStyle(.green)
            PointMark(x: .value("Time", point.date), y: .value("Charge", point.percent))
                .foregroundStyle(.green).symbolSize(10)
                .accessibilityValue(point.charging ? "\(point.percent) percent, charging" : "\(point.percent) percent")
        }
        .chartYScale(domain: 0...100)
        .chartXScale(domain: now.addingTimeInterval(-7 * 86_400)...now)
        .frame(height: 155)
        .accessibilityLabel("Watch battery percentage over the last seven days")
    }
}
