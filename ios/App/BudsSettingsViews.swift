import SwiftUI

struct BudsPicker: View {
    @EnvironmentObject private var buds: BudsLink
    @Environment(\.dismiss) private var dismiss
    @State private var candidate: BudsLink.Nearby?
    @State private var confirming = false
    @State private var forgetting = false
    @State private var mismatchedPair = false

    var body: some View {
        NavigationStack {
            ThemedList {
                if buds.link == .demo {
                    LabeledContent("Earbuds", value: buds.name)
                    LabeledContent("Connection", value: buds.link.rawValue)
                } else {
                    Section {
                        if buds.nearby.isEmpty {
                            Text(buds.link.rawValue).foregroundStyle(.secondary)
                        }
                        ForEach(buds.nearby.sorted(by: deviceOrder)) { device in
                            Button {
                                if buds.hasPair && !buds.isSelected(device.id) {
                                    candidate = device
                                    confirming = true
                                } else {
                                    buds.choose(device)
                                    dismiss()
                                }
                            } label: {
                                VStack(alignment: .leading, spacing: 3) {
                                    Text(device.name).foregroundStyle(Color.primary)
                                    Text(description(device)).font(.footnote).foregroundStyle(.secondary)
                                }
                            }
                        }
                    } header: {
                        Text("Nearby")
                    } footer: {
                        Text("A pair can appear under more than one identity. Open only your case to tell it apart from other pairs with the same name.")
                    }
                    if buds.needsConnection || (!buds.hasPair && !buds.nearby.contains { $0.systemConnected || $0.connectable == true }) {
                        Section("If the Controls Stay Gray") {
                            Text("1. Open Not Wearable on your Galaxy Watch and wait until the watch is connected. The controls then go through it. iPhone 17 and newer need this.")
                            Text("2. Without a watch: disconnect the earbuds from other phones and computers. In Settings → Bluetooth on this iPhone, forget the earbuds. With them in the open case, hold the case’s pairing button for more than 3 seconds until its light flashes, then pair them again.")
                            Text("3. Play something so the sound comes from the earbuds, then come back here and tap Search Again.")
                        }
                        .font(.subheadline)
                    }
                    if buds.hasPair {
                        Button("Forget Earbuds", role: .destructive) { forgetting = true }
                    }
                    Button("Search Again") { buds.refresh() }
                }
            }
            .navigationTitle(buds.hasPair || buds.link == .demo ? "Manage Earbuds" : "Choose Earbuds")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar { ToolbarItem(placement: .confirmationAction) { Button("Done") { dismiss() } } }
            .confirmationDialog("Choose this Bluetooth identity?", isPresented: $confirming, presenting: candidate) { device in
                Button("Use as Another Identity for My Pair") {
                    buds.choose(device, additional: true)
                    if buds.isSelected(device.id) { dismiss() } else { mismatchedPair = true }
                }
                Button("Switch to This Pair") { buds.choose(device); dismiss() }
            } message: { device in
                Text("\(device.name) · \(device.label). Add it only if it belongs to the same physical pair.")
            }
            .confirmationDialog("Forget these earbuds?", isPresented: $forgetting, titleVisibility: .visible) {
                Button("Forget Earbuds", role: .destructive) { buds.forget() }
            } message: {
                if buds.findStopPending { Text("Not Wearable still has a ringing stop command waiting for this pair.") }
            }
            .alert("Different Pair", isPresented: $mismatchedPair) {
                Button("OK", role: .cancel) {}
            } message: { Text("That Bluetooth identity broadcasts a different pair identifier.") }
        }
    }

    private func deviceOrder(_ first: BudsLink.Nearby, _ second: BudsLink.Nearby) -> Bool {
        if buds.isSelected(first.id) != buds.isSelected(second.id) { return buds.isSelected(first.id) }
        if first.systemConnected != second.systemConnected { return first.systemConnected }
        if (first.connectable == false) != (second.connectable == false) { return second.connectable == false }
        return first.label.localizedStandardCompare(second.label) == .orderedAscending
    }

    private func description(_ device: BudsLink.Nearby) -> String {
        let state: String
        if buds.isSelected(device.id) { state = device.connectable == false && !device.systemConnected ? "Selected · Battery only" : "Selected" }
        else if device.systemConnected { state = "Connected to iPhone" }
        else if device.connectable == true { state = "Connectable" }
        else if device.connectable == false { state = "Battery only" }
        else { state = "Connectability unknown" }
        return "\(device.label) · \(state)"
    }
}

struct BudsAbout: View {
    @EnvironmentObject private var buds: BudsLink

    var body: some View {
        BudsPage {
            BudsCard {
                VStack(alignment: .leading, spacing: 12) {
                    LabeledContent("Name", value: buds.name)
                    LabeledContent("Model", value: buds.model.rawValue.isEmpty ? "Unknown" : buds.model.rawValue)
                    LabeledContent("Firmware", value: buds.firmware ?? "Unknown")
                    LabeledContent("Bluetooth", value: buds.status)
                }
                .padding(16)
                BudsDivider()
                BudsStatusText(buds.model.verification)
            }
            BudsCard {
                BudsLinkRow("Diagnostics", symbol: "stethoscope") { BudsDiagnostics() }
            }
        }
        .navigationTitle("About earbuds")
    }
}

struct BudsDiagnostics: View {
    @EnvironmentObject private var buds: BudsLink

    var body: some View {
        ThemedList {
            Section {
                ShareLink(item: buds.diagnostics, subject: Text("Not Wearable Buds Diagnostics")) {
                    Label("Share Diagnostics", systemImage: "square.and.arrow.up")
                }
            } footer: {
                Text("Identity numbers are labels for this session. The log leaves out Bluetooth addresses and serial numbers.")
            }
            Section("Bluetooth Activity") {
                if buds.log.isEmpty {
                    Text("No Bluetooth activity yet.").foregroundStyle(.secondary)
                } else {
                    Text(buds.log.joined(separator: "\n"))
                        .font(.system(.caption, design: .monospaced))
                        .textSelection(.enabled)
                }
            }
        }
        .navigationTitle("Diagnostics")
    }
}

extension BudsLink {
    func switchValue(_ setting: BudsSwitch) -> Bool? {
        if case let .setting(_, on) = sent[setting.rawValue] { return on }
        return nil
    }

    var equalizerPreset: BudsEQ? {
        switch sent["equalizer"] {
        case let .equalizer(preset): preset
        case .curve where model.customEQ: .custom
        default: nil
        }
    }

    func holdAction(for side: BudsEar) -> BudsHold? {
        guard case let .hold(left, right) = sent["hold"] else { return nil }
        return side == .left ? left : right
    }
}

enum BudsSwitchState: Equatable {
    case unset, mixed, on, off

    init(_ value: Bool?) {
        if let value { self = value ? .on : .off } else { self = .unset }
    }
}

struct BudsSwitchRow<Control: View>: View {
    let title: String
    let detail: String?
    @ViewBuilder let control: Control

    init(_ title: String, detail: String? = nil, @ViewBuilder control: () -> Control) {
        self.title = title
        self.detail = detail
        self.control = control()
    }

    var body: some View {
        HStack(spacing: 12) {
            BudsRowText(title: title, detail: detail)
                .accessibilityHidden(true)
            Spacer(minLength: 0)
            control
        }
        .frame(minHeight: 52)
        .padding(.horizontal, 16)
        .padding(.vertical, 4)
    }
}

private struct BudsToggle: View {
    @Environment(\.colorScheme) private var scheme
    let title: String
    var detail: String?
    let state: BudsSwitchState
    let change: (Bool) -> Void

    var body: some View {
        switch state {
        case .on, .off:
            Toggle(accessibilityTitle, isOn: Binding(get: { state == .on }, set: change))
                .labelsHidden()
                .fixedSize()
                .frame(minHeight: 44)
                .tint(BudsPalette.accent(scheme))
        case .unset, .mixed:
            Menu {
                Button("On") { change(true) }
                Button("Off") { change(false) }
            } label: {
                VStack(spacing: 3) {
                    Image(systemName: "minus")
                        .font(.caption.weight(.semibold))
                        .frame(width: 48, height: 24)
                        .background(Color.secondary.opacity(0.14), in: Capsule())
                    Text(state == .unset ? "Not set" : "Mixed")
                        .font(.caption2)
                }
                .foregroundStyle(.secondary)
                .padding(.vertical, 3)
                .frame(minHeight: 44)
                .contentShape(Rectangle())
            }
            .accessibilityLabel(accessibilityTitle)
            .accessibilityValue(state == .unset ? "Not set" : "Mixed")
        }
    }

    private var accessibilityTitle: String {
        if let detail { return "\(title), \(detail)" }
        return title
    }
}

struct BudsSettingRow: View {
    @EnvironmentObject private var buds: BudsLink
    let title: String
    let setting: BudsSwitch

    init(_ title: String, _ setting: BudsSwitch) {
        self.title = title
        self.setting = setting
    }

    var body: some View {
        if buds.model.switches.contains(setting) {
            BudsSwitchRow(title) {
                BudsToggle(title: title, state: .init(buds.switchValue(setting))) { on in
                    buds.submit(.setting(setting, on))
                }
                .disabled(!buds.canControl)
            }
        }
    }
}

private struct BudsWritePreview {
    let title: String
    let message: String
    let command: BudsCommand
}

private extension View {
    func budsWritePreview(_ preview: Binding<BudsWritePreview?>, send: @escaping (BudsCommand) -> Void) -> some View {
        alert(preview.wrappedValue?.title ?? "", isPresented: Binding(
            get: { preview.wrappedValue != nil },
            set: { if !$0 { preview.wrappedValue = nil } }
        ), presenting: preview.wrappedValue) { proposal in
            Button("Send") { send(proposal.command) }
            Button("Cancel", role: .cancel) {}
        } message: { proposal in
            Text(proposal.message)
        }
    }
}

enum BudsGestureControl {
    case media, single, double, triple, swipe, hold, answer, decline

    private var flag: WritableKeyPath<BudsGestures, Bool>? {
        switch self {
        case .media: nil
        case .single: \.single
        case .double: \.double
        case .triple: \.triple
        case .swipe: \.swipe
        case .hold: \.hold
        case .answer: \.doubleInCalls
        case .decline: \.holdInCalls
        }
    }

    func state(in value: BudsGestures?, model: BudsModel) -> BudsSwitchState {
        guard let value else { return .unset }
        if let flag { return .init(value[keyPath: flag]) }
        let flags = value.mediaFlags(in: model)
        if flags.allSatisfy({ $0 }) { return .on }
        if flags.allSatisfy({ !$0 }) { return .off }
        return .mixed
    }

    func set(_ on: Bool, in value: inout BudsGestures, model: BudsModel) {
        if let flag {
            value[keyPath: flag] = on
        } else {
            value.setMedia(on, in: model)
        }
    }
}

struct BudsGestureSwitch: View {
    @EnvironmentObject private var buds: BudsLink
    @State private var preview: BudsWritePreview?
    let title: String
    let control: BudsGestureControl
    var detail: String?

    init(_ title: String, _ control: BudsGestureControl, detail: String? = nil) {
        self.title = title
        self.control = control
        self.detail = detail
    }

    private var sent: BudsGestures? {
        if case let .gestures(value) = buds.sent["gestures"] { return value }
        return nil
    }

    var body: some View {
        BudsToggle(title: title, detail: detail, state: control.state(in: sent, model: buds.model), change: change)
            .disabled(!buds.canControl)
            .budsWritePreview($preview, send: buds.submit)
    }

    private func change(_ on: Bool) {
        var value = BudsGestures()
        if case let .gestures(pending) = buds.settingForEdit("gestures") { value = pending }
        control.set(on, in: &value, model: buds.model)
        let command = BudsCommand.gestures(value)
        if sent != nil {
            buds.submit(command)
        } else {
            var flags = [
                ("Single pinch", value.single), ("Double pinch", value.double), ("Triple pinch", value.triple)
            ]
            if buds.model.gestureBytes >= 8 { flags.append(("Swipe up and down", value.swipe)) }
            flags += [("Pinch and hold", value.hold), ("Answer or end call", value.doubleInCalls), ("Decline call", value.holdInCalls)]
            let summary = flags.map { "\($0.0) · \($0.1 ? "On" : "Off")" }.joined(separator: "\n")
            preview = BudsWritePreview(title: "Send gesture settings?",
                                       message: "The first gesture command also sets the other gestures.\n\n\(summary)",
                                       command: command)
        }
    }
}

struct BudsMediaPage: View {
    @EnvironmentObject private var buds: BudsLink

    var body: some View {
        BudsPage {
            BudsCard {
                row("Single pinch", .single)
                BudsDivider()
                row("Double pinch", .double)
                BudsDivider()
                row("Triple pinch", .triple)
                if buds.model.gestureBytes >= 8 {
                    BudsDivider()
                    row("Swipe up and down", .swipe)
                }
            }
            BudsNotice()
        }
        .navigationTitle("Media controls")
    }

    private func row(_ title: String, _ control: BudsGestureControl) -> some View {
        BudsSwitchRow(title) { BudsGestureSwitch(title, control) }
    }
}

enum BudsEar {
    case left, right

    var title: String { self == .left ? "Left" : "Right" }
}

struct BudsHoldPage: View {
    @EnvironmentObject private var buds: BudsLink
    @State private var preview: BudsWritePreview?
    @State private var draft: Set<BudsNoise>?
    let side: BudsEar

    private var sentModes: Set<BudsNoise>? {
        guard case let .holdModes(left, right) = buds.sent["holdModes"] else { return nil }
        return side == .left ? left : right
    }

    private var defaultModes: Set<BudsNoise> { [.ambient, .anc] }
    private var available: Set<BudsNoise> { Set(buds.model.noiseModes) }
    private var choices: Set<BudsNoise> { (draft ?? sentModes ?? []).intersection(available) }

    var body: some View {
        BudsPage {
            BudsCard("Action") {
                ForEach(BudsHold.allCases) { action in
                    if action != .noise { BudsDivider() }
                    BudsChoiceRow(action.title, selected: buds.holdAction(for: side) == action) { select(action) }
                        .disabled(!buds.canControl || !buds.model.hasHold)
                }
                if buds.holdAction(for: side) == nil { BudsStatusText("Not set") }
            }
            if buds.model.hasHoldModes {
                BudsCard("Noise controls to cycle through") {
                    if draft != nil {
                        BudsStatusText("Draft")
                    } else if sentModes == nil {
                        BudsStatusText("Not set")
                    }
                    ForEach(buds.model.noiseModes) { mode in
                        if mode != buds.model.noiseModes.first { BudsDivider() }
                        BudsChoiceRow(mode.title, selected: choices.contains(mode)) { editModes(mode) }
                            .disabled(!buds.canControl)
                    }
                    BudsDivider()
                    BudsStatusText("Choose at least two modes, then send your choices.")
                    BudsActionRow("Send noise cycle", action: sendModes)
                        .disabled(!buds.canControl || draft == nil || choices.count < 2)
                }
            }
            BudsNotice()
        }
        .navigationTitle("\(side.title) pinch and hold")
        .budsWritePreview($preview, send: submit)
    }

    private func select(_ action: BudsHold) {
        var left = BudsHold.noise
        var right = BudsHold.noise
        if case let .hold(previousLeft, previousRight) = buds.settingForEdit("hold") {
            (left, right) = (previousLeft, previousRight)
        }
        if side == .left { left = action } else { right = action }
        let command = BudsCommand.hold(left: left, right: right)
        if buds.holdAction(for: side) == nil {
            preview = BudsWritePreview(title: "Send hold actions?",
                                       message: "This command sends both actions.\n\nLeft · \(left.title)\nRight · \(right.title)",
                                       command: command)
        } else {
            buds.submit(command)
        }
    }

    private func editModes(_ mode: BudsNoise) {
        var updated = choices
        if updated.contains(mode) { updated.remove(mode) } else { updated.insert(mode) }
        draft = updated
    }

    private func sendModes() {
        var other = defaultModes
        if case let .holdModes(previousLeft, previousRight) = buds.settingForEdit("holdModes") {
            let saved = (side == .left ? previousRight : previousLeft).intersection(available)
            if saved.count >= 2 { other = saved }
        }
        let left = side == .left ? choices : other
        let right = side == .right ? choices : other
        let command = BudsCommand.holdModes(left: left, right: right)
        if sentModes == nil {
            preview = BudsWritePreview(title: "Send noise cycles?",
                                       message: "This command sends both noise cycles.\n\nLeft · \(modeNames(left))\nRight · \(modeNames(right))",
                                       command: command)
        } else {
            submit(command)
        }
    }

    private func submit(_ command: BudsCommand) {
        buds.submit(command)
        if case .holdModes = command { draft = nil }
    }

    private func modeNames(_ modes: Set<BudsNoise>) -> String {
        buds.model.noiseModes.filter { modes.contains($0) }.map(\.title).joined(separator: ", ")
    }
}

struct BudsSoundRow: View {
    @EnvironmentObject private var buds: BudsLink
    @State private var preview: BudsWritePreview?
    let title: String
    let isVoiceBoost: Bool

    init(_ title: String, isVoiceBoost: Bool) {
        self.title = title
        self.isVoiceBoost = isVoiceBoost
    }

    private var sent: Bool? {
        if case let .sound(voice, normalisation) = buds.sent["sound"] { return isVoiceBoost ? voice : normalisation }
        return nil
    }

    var body: some View {
        BudsSwitchRow(title) {
            BudsToggle(title: title, state: .init(sent), change: change)
                .disabled(!buds.canControl)
        }
        .budsWritePreview($preview, send: buds.submit)
    }

    private func change(_ on: Bool) {
        var voice = false
        var normalisation = false
        if case let .sound(lastVoice, lastNormalisation) = buds.settingForEdit("sound") {
            (voice, normalisation) = (lastVoice, lastNormalisation)
        }
        if isVoiceBoost { voice = on } else { normalisation = on }
        let command = BudsCommand.sound(voiceBoost: voice, normalisation: normalisation)
        if sent == nil {
            preview = BudsWritePreview(title: "Send sound settings?",
                                       message: "This command sets both sound effects.\n\nLoudness normalisation · \(normalisation ? "On" : "Off")\nVoice boost · \(voice ? "On" : "Off")",
                                       command: command)
        } else {
            buds.submit(command)
        }
    }
}

struct BudsAutoAmbientPage: View {
    @EnvironmentObject private var buds: BudsLink

    var body: some View {
        BudsPage {
            BudsCard {
                BudsSettingRow("Voice Detect", .voiceDetect)
                if buds.model.hasVoiceDetectTime {
                    BudsDivider()
                    let selected: BudsConversationTime? = if case let .conversationTime(time) = buds.sent["conversationTime"] { time } else { nil }
                    BudsRowText(title: "Voice Detect time", detail: selected.map { "\($0.seconds) s" } ?? "Not set", isValue: selected != nil)
                        .padding(.horizontal, 16)
                        .padding(.top, 12)
                    ForEach(BudsConversationTime.allCases) { time in
                        BudsChoiceRow("\(time.seconds) seconds", selected: selected == time) {
                            buds.submit(.conversationTime(time))
                        }
                        .disabled(!buds.canControl)
                    }
                }
                if buds.model.switches.contains(.siren) {
                    if buds.model.switches.contains(.voiceDetect) { BudsDivider() }
                    BudsSettingRow("Siren Detection", .siren)
                }
            }
            BudsNotice()
        }
        .navigationTitle("Auto switch to ambient sound")
    }
}

struct BudsEqualizerPage: View {
    @EnvironmentObject private var buds: BudsLink

    var body: some View {
        BudsPage {
            BudsCard {
                if buds.equalizerPreset == nil { BudsStatusText("Not set") }
                ForEach(BudsEQ.allCases.filter { $0 != .custom }) { preset in
                    if preset != .balanced { BudsDivider() }
                    BudsChoiceRow(preset.title, selected: buds.equalizerPreset == preset) {
                        buds.submit(.equalizer(preset))
                    }
                    .disabled(!buds.canControl)
                }
                if buds.model.customEQ {
                    BudsDivider()
                    BudsLinkRow("Custom curve", detail: buds.equalizerPreset == .custom ? "Custom" : nil,
                                showsValue: buds.equalizerPreset == .custom) { BudsCurveEditor() }
                }
            }
            BudsNotice()
        }
        .navigationTitle("Equalizer")
    }
}

struct BudsInEarPage: View {
    @EnvironmentObject private var buds: BudsLink

    var body: some View {
        BudsPage {
            BudsCard {
                BudsSettingRow("Pause when removed", .pauseWhenRemoved)
                if buds.model.switches.contains(.pauseWhenRemoved) && buds.model.switches.contains(.callsToBuds) { BudsDivider() }
                BudsSettingRow("Send calls to earbuds", .callsToBuds)
            }
            BudsNotice()
        }
        .navigationTitle("In-ear detection")
    }
}

struct BudsAccessibilityPage: View {
    @EnvironmentObject private var buds: BudsLink

    var body: some View {
        BudsPage {
            BudsCard {
                if buds.model.hasBalance {
                    let level: Int? = if case let .balance(value) = buds.sent["balance"] { value } else { nil }
                    BudsLevel("Left–right balance", level: level, in: 0...32, format: balanceLabel) {
                        buds.submit(.balance($0))
                    }
                    .padding(16)
                    .disabled(!buds.canControl)
                }
                if buds.model.switches.contains(.oneEarbud) {
                    if buds.model.hasBalance { BudsDivider() }
                    BudsSettingRow("Noise control with one earbud", .oneEarbud)
                }
                if buds.model.hasCustomAmbient {
                    BudsDivider()
                    let state: String? = if case let .customAmbient(value) = buds.sent["customAmbient"] {
                        value.enabled ? "On" : "Off"
                    } else { nil }
                    BudsLinkRow("Custom ambient sound per ear", detail: state, showsValue: true) { BudsAmbientEditor() }
                }
            }
            BudsNotice()
        }
        .navigationTitle("Accessibility")
    }

    private func balanceLabel(_ level: Int) -> String {
        switch level {
        case ..<16: "Left \(16 - level)"
        case 16: "Centre"
        default: "Right \(level - 16)"
        }
    }
}

struct BudsAmbientEditor: View {
    @EnvironmentObject private var buds: BudsLink
    @State private var draft: BudsCustomAmbient?

    private var value: BudsCustomAmbient? {
        if let draft { return draft }
        if case let .customAmbient(value) = buds.sent["customAmbient"] { return value }
        return nil
    }

    var body: some View {
        BudsPage {
            BudsCard(draft == nil ? nil : "Ambient sound draft") {
                BudsSwitchRow("Custom ambient sound") {
                    BudsToggle(title: "Custom ambient sound", state: .init(value?.enabled)) { edit(\.enabled, $0) }
                }
                BudsDivider()
                level("Left", \.left)
                BudsDivider()
                level("Right", \.right)
                BudsDivider()
                level("Tone", \.tone)
                BudsDivider()
                BudsActionRow("Send ambient settings") {
                    if let draft {
                        buds.submit(.customAmbient(draft))
                        self.draft = nil
                    }
                }
                .disabled(draft == nil)
            }
            .disabled(!buds.canControl || !buds.model.hasCustomAmbient)
            BudsNotice()
        }
        .navigationTitle("Customise ambient sound")
    }

    private func edit<Value>(_ keyPath: WritableKeyPath<BudsCustomAmbient, Value>, _ newValue: Value) {
        var updated = value ?? BudsCustomAmbient()
        updated[keyPath: keyPath] = newValue
        draft = updated
    }

    private func level(_ title: String, _ keyPath: WritableKeyPath<BudsCustomAmbient, Int>) -> some View {
        BudsLevel(title, level: value?[keyPath: keyPath], in: 0...4, format: { "\($0 + 1)" }) { edit(keyPath, $0) }
            .padding(16)
    }
}

struct BudsCurveEditor: View {
    @EnvironmentObject private var buds: BudsLink
    @State private var draft: [Int]?
    private let frequencies = ["63 Hz", "125 Hz", "250 Hz", "500 Hz", "1 kHz", "2 kHz", "4 kHz", "8 kHz", "16 kHz"]

    private var bands: [Int]? {
        if let draft { return draft }
        if case let .curve(previous) = buds.sent["equalizer"], previous.count == frequencies.count { return previous }
        return nil
    }

    var body: some View {
        BudsPage {
            BudsCard(draft == nil ? nil : "Equalizer draft") {
                ForEach(frequencies.indices, id: \.self) { index in
                    if index > 0 { BudsDivider() }
                    BudsLevel(frequencies[index], level: bands?[index], in: -10...10) {
                        var updated = bands ?? Array(repeating: 0, count: frequencies.count)
                        updated[index] = $0
                        draft = updated
                    }
                    .padding(16)
                }
                BudsDivider()
                BudsActionRow("Send custom curve") {
                    if let draft {
                        buds.submit(.curve(draft))
                        self.draft = nil
                    }
                }
                .disabled(draft == nil)
            }
            .disabled(!buds.canControl || !buds.model.customEQ)
            BudsNotice()
        }
        .navigationTitle("Custom curve")
    }
}

private struct BudsChoiceRow: View {
    @Environment(\.colorScheme) private var scheme
    let title: String
    let selected: Bool
    let choose: () -> Void

    init(_ title: String, selected: Bool, choose: @escaping () -> Void) {
        self.title = title
        self.selected = selected
        self.choose = choose
    }

    var body: some View {
        Button(action: choose) {
            HStack {
                Text(title).foregroundStyle(selected ? BudsPalette.accent(scheme) : .primary)
                Spacer(minLength: 0)
                if selected {
                    Image(systemName: "checkmark")
                        .font(.footnote.weight(.semibold))
                        .foregroundStyle(BudsPalette.accent(scheme))
                        .accessibilityHidden(true)
                }
            }
            .padding(.horizontal, 16)
            .padding(.vertical, 9)
            .frame(minHeight: 44)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityAddTraits(selected ? .isSelected : [])
    }
}

private struct BudsActionRow: View {
    @Environment(\.colorScheme) private var scheme
    let title: String
    let role: ButtonRole?
    let action: () -> Void

    init(_ title: String, role: ButtonRole? = nil, action: @escaping () -> Void) {
        self.title = title
        self.role = role
        self.action = action
    }

    var body: some View {
        Button(role: role, action: action) {
            Text(title)
                .fontWeight(.medium)
                .foregroundStyle(role == .destructive ? .red : BudsPalette.accent(scheme))
                .frame(maxWidth: .infinity, alignment: .leading)
                .padding(.horizontal, 16)
                .padding(.vertical, 9)
                .frame(minHeight: 44)
                .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
    }
}

private struct BudsStatusText: View {
    let text: String

    init(_ text: String) { self.text = text }

    var body: some View {
        Text(text).font(.footnote).foregroundStyle(.secondary).padding(.horizontal, 16).padding(.vertical, 8)
    }
}

struct BudsNotice: View {
    @EnvironmentObject private var buds: BudsLink
    var showConnection = true

    var body: some View {
        if let notice = notice {
            BudsStatusText(notice)
                .frame(maxWidth: .infinity, alignment: .leading)
        }
    }

    private var notice: String? {
        if let sentNotice = buds.sentNotice { return sentNotice }
        if showConnection && !buds.canControl { return buds.link.rawValue }
        return nil
    }
}
struct BudsFind: View {
    @EnvironmentObject private var buds: BudsLink
    @Environment(\.scenePhase) private var scenePhase
    @State private var confirming = false
    @State private var error: String?

    var body: some View {
        BudsPage {
            BudsCard {
                Label("The sound is loud. Take both earbuds out of your ears before ringing them.",
                      systemImage: "exclamationmark.triangle.fill")
                    .padding(16)
                BudsDivider()
                if buds.finding || buds.findStartPending {
                    BudsActionRow("Stop ringing", role: .destructive) { buds.stopFinding() }
                } else if buds.findStopPending {
                    BudsStatusText("Waiting to send Stop to your earbuds.")
                } else {
                    BudsActionRow("Ring earbuds") { confirming = true }.disabled(!buds.canControl)
                }
            }
            if let error { BudsStatusText(error) }
            BudsNotice()
        }
        .navigationTitle("Find my earbuds")
        .confirmationDialog("Are both earbuds out of your ears?", isPresented: $confirming, titleVisibility: .visible) {
            Button("Ring Earbuds") {
                do { try buds.startFinding() }
                catch { self.error = error.localizedDescription }
            }
        } message: {
            Text("Not Wearable sends a stop command after 10 seconds or when you leave this screen.")
        }
        .onDisappear { buds.stopFinding() }
        .onChange(of: scenePhase) { _, phase in if phase != .active { buds.stopFinding() } }
    }
}
