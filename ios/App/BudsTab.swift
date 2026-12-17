import SwiftUI

struct BudsTab: View {
    @ObservedObject var buds: BudsLink
    @Environment(\.scenePhase) private var scenePhase
    @State private var choosing = false

    var body: some View {
        NavigationStack {
            BudsPage {
                BudsHero { choosing = true }
                if !buds.model.hasLimitedProfile {
                    BudsNoiseCard()
                    Text("Settings show what this iPhone last sent.")
                        .font(.footnote)
                        .foregroundStyle(.secondary)
                        .frame(maxWidth: .infinity, alignment: .leading)
                        .padding(.horizontal, 14)
                    if buds.model.gestureBytes > 0 { media }
                    if buds.model.hasHold || buds.model.gestureBytes > 0 { hold }
                    if buds.model.gestureBytes > 0 { calls }
                    sound
                    if !buds.model.switches.isDisjoint(with: [.pauseWhenRemoved, .callsToBuds, .neckStretch,
                                                             .extraClearCalls, .ambientCalls, .seamless]) {
                        advanced
                    }
                    if buds.model.hasBalance || buds.model.switches.contains(.oneEarbud) || buds.model.hasCustomAmbient {
                        BudsCard {
                            BudsLinkRow("Accessibility", symbol: "accessibility") { BudsAccessibilityPage() }
                        }
                    }
                    BudsCard {
                        BudsLinkRow("Find my earbuds", symbol: "bell.and.waves.left.and.right") { BudsFind() }
                    }
                }
                BudsCard {
                    BudsLinkRow("Presets", symbol: "slider.horizontal.3") { BudsPresetsPage(buds: buds, tools: buds.tools) }
                    BudsDivider()
                    BudsLinkRow("Battery & Live Activity", symbol: "battery.75percent") {
                        BudsBatteryPage(buds: buds, tools: buds.tools)
                    }
                    BudsDivider()
                    BudsLinkRow("Last seen", symbol: "location") { BudsPlacePage(buds: buds, keeper: buds.place) }
                    BudsDivider()
                    BudsLinkRow("About earbuds", symbol: "info.circle") { BudsAbout() }
                }
                BudsNotice(showConnection: false)
            }
            .navigationTitle("Buds")
            .navigationBarTitleDisplayMode(.inline)
            .refreshable { buds.refresh() }
            .sheet(isPresented: $choosing) { BudsPicker() }
        }
        .environmentObject(buds)
        .onAppear { if scenePhase == .active { buds.open() } }
        .onChange(of: scenePhase) { _, phase in
            if phase == .active { buds.open() }
        }
        .sensoryFeedback(.impact(weight: .light), trigger: buds.wasSentNoise) { old, mode in
            old != mode && mode != nil
        }
    }

    private var media: some View {
        BudsCard {
            HStack(spacing: 0) {
                BudsLinkRow("Media controls",
                            detail: buds.model.gestureBytes >= 8 ? "Pinch • Swipe up and down" : "Pinch") {
                    BudsMediaPage()
                }
                Rectangle().fill(Color.secondary.opacity(0.25)).frame(width: 1, height: 28).accessibilityHidden(true)
                BudsGestureSwitch("Media controls", .media).padding(.horizontal, 14)
            }
        }
    }

    private var hold: some View {
        BudsCard("Pinch and hold controls") {
            if buds.model.gestureBytes > 0 {
                BudsSwitchRow("Pinch and hold", detail: "Both earbuds") {
                    BudsGestureSwitch("Pinch and hold for both earbuds", .hold)
                }
            }
            if buds.model.hasHold {
                if buds.model.gestureBytes > 0 { BudsDivider() }
                BudsLinkRow("Left", detail: buds.holdAction(for: .left)?.title, showsValue: true) {
                    BudsHoldPage(side: .left)
                }
                BudsDivider()
                BudsLinkRow("Right", detail: buds.holdAction(for: .right)?.title, showsValue: true) {
                    BudsHoldPage(side: .right)
                }
            }
        }
    }

    private var calls: some View {
        BudsCard("Call controls") {
            BudsSwitchRow("Answer call or end call", detail: "Pinch") {
                BudsGestureSwitch("Answer call or end call", .answer, detail: "Pinch")
            }
            BudsDivider()
            BudsSwitchRow("Decline call", detail: "Pinch and hold") {
                BudsGestureSwitch("Decline call", .decline, detail: "Pinch and hold")
            }
        }
    }

    private var sound: some View {
        BudsCard("Sound quality and effects") {
            BudsLinkRow("Equalizer", detail: buds.equalizerPreset?.title, showsValue: true) { BudsEqualizerPage() }
            if buds.model.isBuds4 {
                BudsDivider()
                BudsSoundRow("Loudness normalisation", isVoiceBoost: false)
                BudsDivider()
                BudsSoundRow("Voice boost", isVoiceBoost: true)
            }
            if buds.model.switches.contains(.adjustSoundToFit) {
                BudsDivider()
                BudsSettingRow("Adjust sound to fit", .adjustSoundToFit)
            }
        }
    }

    private var advanced: some View {
        BudsCard("Advanced features") {
            let inEar = !buds.model.switches.isDisjoint(with: [.pauseWhenRemoved, .callsToBuds])
            if inEar {
                BudsLinkRow("In-ear detection") { BudsInEarPage() }
            }
            ForEach(advancedSettings.indices, id: \.self) { index in
                if inEar || index > 0 { BudsDivider() }
                let (title, setting) = advancedSettings[index]
                BudsSettingRow(title, setting)
            }
        }
    }

    private var advancedSettings: [(String, BudsSwitch)] {
        [("Neck stretch reminders", .neckStretch), ("Extra clear calls", .extraClearCalls),
         ("Ambient sound during calls", .ambientCalls), ("Seamless connection", .seamless)]
            .filter { buds.model.switches.contains($0.1) }
    }
}

struct BudsPage<Content: View>: View {
    @Environment(\.colorScheme) private var scheme
    @ViewBuilder let content: Content

    var body: some View {
        ScrollView {
            VStack(spacing: 14) { content }
                .frame(maxWidth: 580)
                .padding(.horizontal, 16)
                .padding(.top, 10)
                .padding(.bottom, 24)
                .frame(maxWidth: .infinity)
        }
        .background(BudsPalette.page(scheme).ignoresSafeArea())
        .toolbarBackground(BudsPalette.page(scheme), for: .navigationBar)
        .toolbarBackground(.visible, for: .navigationBar)
        .tint(BudsPalette.accent(scheme))
    }
}

enum BudsPalette {
    static func page(_ scheme: ColorScheme) -> Color { Theme.page }
    static func card(_ scheme: ColorScheme) -> Color { Theme.card }
    static func accent(_ scheme: ColorScheme) -> Color { Theme.accent }
}

struct BudsCard<Content: View>: View {
    @Environment(\.colorScheme) private var scheme
    var title: String?
    @ViewBuilder let content: Content

    init(_ title: String? = nil, @ViewBuilder content: () -> Content) {
        self.title = title
        self.content = content()
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            if let title {
                Text(title)
                    .font(.headline)
                    .accessibilityAddTraits(.isHeader)
                    .padding(.horizontal, 16)
                    .padding(.top, 16)
                    .padding(.bottom, 4)
            }
            content
        }
        .padding(.vertical, 4)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(BudsPalette.card(scheme), in: RoundedRectangle(cornerRadius: 26, style: .continuous))
        .cardMotion()
    }
}

struct BudsDivider: View {
    var body: some View {
        Divider().padding(.horizontal, 16).accessibilityHidden(true)
    }
}

struct BudsRowText: View {
    @Environment(\.colorScheme) private var scheme
    let title: String
    var detail: String?
    var isValue = false

    var body: some View {
        VStack(alignment: .leading, spacing: 3) {
            Text(title).font(.body).foregroundStyle(.primary)
            if let detail {
                Text(detail)
                    .font(.subheadline)
                    .foregroundStyle(isValue ? BudsPalette.accent(scheme) : .secondary)
            }
        }
        .multilineTextAlignment(.leading)
        .fixedSize(horizontal: false, vertical: true)
        .accessibilityElement(children: .combine)
    }
}

struct BudsLinkRow<Destination: View>: View {
    let title: String
    var detail: String?
    var showsValue: Bool
    var symbol: String?
    @ViewBuilder let destination: () -> Destination

    init(_ title: String, detail: String? = nil, showsValue: Bool = false, symbol: String? = nil,
         @ViewBuilder destination: @escaping () -> Destination) {
        self.title = title
        self.detail = detail
        self.showsValue = showsValue
        self.symbol = symbol
        self.destination = destination
    }

    var body: some View {
        NavigationLink(destination: destination) {
            HStack(spacing: 12) {
                if let symbol {
                    Image(systemName: symbol).foregroundStyle(.secondary).frame(width: 26).accessibilityHidden(true)
                }
                BudsRowText(title: title, detail: detail ?? (showsValue ? "Not set" : nil), isValue: showsValue && detail != nil)
                Spacer(minLength: 0)
                Image(systemName: "chevron.right")
                    .font(.footnote.weight(.semibold))
                    .foregroundStyle(.secondary)
                    .accessibilityHidden(true)
            }
            .padding(.horizontal, 16)
            .padding(.vertical, 12)
            .frame(minHeight: 52)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
    }
}

private struct BudsHero: View {
    @EnvironmentObject private var buds: BudsLink
    @Environment(\.colorScheme) private var scheme
    @Environment(\.dynamicTypeSize) private var typeSize
    let choose: () -> Void

    var body: some View {
        VStack(spacing: 12) {
            Text(buds.name)
                .font(.title.bold())
                .multilineTextAlignment(.center)
                .accessibilityAddTraits(.isHeader)
            BudsArtwork()
                .frame(maxWidth: 304)
                .frame(height: 158)
                .accessibilityHidden(true)

            let gaugeLayout = typeSize.isAccessibilitySize
                ? AnyLayout(VStackLayout(spacing: 16))
                : AnyLayout(HStackLayout(alignment: .top, spacing: 18))
            let left = buds.battery[.left]
            let right = buds.battery[.right]
            gaugeLayout {
                if left == right {
                    BudsBatteryGauge(title: "Left·Right", accessibilityTitle: "Left and right", level: left)
                } else {
                    BudsBatteryGauge(title: "Left", level: left)
                    BudsBatteryGauge(title: "Right", level: right)
                }
                BudsBatteryGauge(title: "Case", level: buds.battery[.caseLevel])
            }

            Label(buds.status, systemImage: buds.canControl ? "checkmark.circle" : "dot.radiowaves.left.and.right")
                .font(.subheadline.weight(.medium))
                .foregroundStyle(.secondary)
                .multilineTextAlignment(.center)
            if let detail {
                Text(detail)
                    .font(.footnote)
                    .foregroundStyle(.secondary)
                    .multilineTextAlignment(.center)
            }
            Button(buds.hasPair || buds.link == .demo ? "Manage Earbuds" : "Choose Earbuds", action: choose)
                .font(.subheadline.weight(.semibold))
                .padding(.horizontal, 16)
                .frame(minHeight: 44)
                .background(BudsPalette.card(scheme), in: Capsule())
                .buttonStyle(.plain)
                .foregroundStyle(BudsPalette.accent(scheme))

            if buds.link == .connected, let volume = buds.volume {
                BudsCard {
                    VStack(alignment: .leading, spacing: 6) {
                        if buds.canSetVolume {
                            BudsLevel("Earbud volume", level: volume.percent, in: 0...100,
                                      format: { "\($0)%" }, send: buds.setVolume)
                        } else {
                            LabeledContent("Earbud volume", value: "\(volume.percent)%")
                        }
                        LabeledContent("Mute", value: volume.muted ? "On" : "Off")
                    }
                    .padding(16)
                }
            }
        }
        .padding(.top, 8)
        .padding(.bottom, 4)
        .frame(maxWidth: .infinity)
    }

    private var detail: String? {
        if buds.usesWatch { return "Keep your watch near the earbuds, and the earbuds out of their case." }
        if buds.needsBroadcast { return "Open the earbuds’ case near this iPhone once. Then your watch can recognise them." }
        return switch buds.link {
        case .bluetoothOff: "Turn on Bluetooth in Settings."
        case .notAllowed: "Allow Not Wearable under Settings → Privacy & Security → Bluetooth."
        case .batteryOnly where buds.needsConnection:
            "This iPhone can’t reach the controls right now. Connect your Galaxy Watch in Not Wearable, and they go through it."
        case .batteryOnly: "These earbuds don’t offer their controls to this iPhone. Battery levels appear as they’re received."
        case .disconnected: "Open the case near this iPhone. Pull down to try again."
        case .searching where !buds.hasPair: "Open the case near this iPhone, then choose your earbuds."
        case .connected where buds.model.hasLimitedProfile: "Settings for this model are unavailable."
        default: nil
        }
    }
}

private struct BudsArtwork: View {
    @Environment(\.colorScheme) private var scheme

    var body: some View {
        ZStack {
            Ellipse()
                .fill(.radialGradient(colors: [Theme.accent.opacity(scheme == .dark ? 0.42 : 0.26),
                                               Theme.steel.opacity(0.14), .clear],
                                      center: .center, startRadius: 10, endRadius: 148))
                .scaleEffect(x: 1, y: 0.89)
            VStack(spacing: -16) {
                HStack(spacing: 25) {
                    BudsEarbudDrawing().scaleEffect(x: -1).rotationEffect(.degrees(17))
                    BudsEarbudDrawing().rotationEffect(.degrees(-17))
                }
                BudsCaseDrawing()
            }
        }
    }
}

private struct BudsBatteryGauge: View {
    @Environment(\.colorScheme) private var scheme
    let title: String
    var accessibilityTitle: String?
    let level: Int?

    private var reading: String { level.map { "\($0)%" } ?? "Unknown" }

    var body: some View {
        VStack(spacing: 4) {
            ZStack {
                arc(0.75, color: Color.secondary.opacity(0.26))
                if let level, level > 0 {
                    Filling(value: Double(level) / 100) { arc(0.75 * $0, color: BudsPalette.accent(scheme)) }
                }
                Image(systemName: level == nil ? "questionmark" : "bolt.fill")
                    .font(.system(size: 12, weight: .semibold))
                    .foregroundStyle(.secondary)
            }
            .frame(width: 44, height: 40)
            Text(title).font(.caption).foregroundStyle(.secondary)
            Text(reading).font(.subheadline.weight(.semibold)).monospacedDigit()
        }
        .frame(maxWidth: 100)
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(accessibilityTitle ?? title)
        .accessibilityValue(reading)
    }

    private func arc(_ end: CGFloat, color: Color) -> some View {
        Circle()
            .trim(from: 0, to: end)
            .stroke(color, style: StrokeStyle(lineWidth: 3, lineCap: .round))
            .rotationEffect(.degrees(135))
    }
}

private struct BudsNoiseCard: View {
    @EnvironmentObject private var buds: BudsLink

    private var autoSettings: [BudsSwitch] {
        [.voiceDetect, .siren].filter { buds.model.switches.contains($0) }
    }

    private var autoValue: String? {
        let enabled = autoSettings.filter { buds.switchValue($0) == true }
        if !enabled.isEmpty { return enabled.map { $0 == .voiceDetect ? "Voice Detect" : "Siren Detection" }.joined(separator: " • ") }
        return autoSettings.allSatisfy { buds.switchValue($0) == false } ? "Off" : nil
    }

    var body: some View {
        BudsCard("Noise controls") {
            BudsNoisePicker(modes: buds.model.noiseModes, selected: buds.wasSentNoise) { buds.submit(.noise($0)) }
                .padding(16)
                .disabled(!buds.canControl)
            if buds.wasSentNoise == .ambient {
                if let max = buds.model.ambientMax {
                    BudsDivider()
                    let level: Int? = if case let .ambientLevel(value) = buds.sent["ambient"] { value } else { nil }
                    BudsSteps("Ambient level", level: level, maximum: max) { buds.submit(.ambientLevel($0)) }
                        .padding(16)
                        .disabled(!buds.canControl)
                }
                if buds.model.hasCustomAmbient {
                    BudsDivider()
                    BudsLinkRow("Customise") { BudsAmbientEditor() }
                }
            }
            if buds.wasSentNoise == .anc, let max = buds.model.ancMax {
                BudsDivider()
                let level: Int? = if case let .ancLevel(value) = buds.sent["ancLevel"] { value } else { nil }
                BudsSteps("Strength", level: level, maximum: max) { buds.submit(.ancLevel($0)) }
                    .padding(16)
                    .disabled(!buds.canControl)
            }
            if !autoSettings.isEmpty {
                BudsDivider()
                BudsLinkRow("Auto switch to ambient sound", detail: autoValue, showsValue: true) { BudsAutoAmbientPage() }
            }
        }
    }
}

private struct BudsNoisePicker: View {
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @Environment(\.dynamicTypeSize) private var typeSize
    @Environment(\.colorScheme) private var scheme
    @Namespace private var indicator
    let modes: [BudsNoise]
    let selected: BudsNoise?
    let select: (BudsNoise) -> Void

    private var vertical: Bool { typeSize >= .xxxLarge }
    private var selection: BudsNoise? { modes.first { $0 == selected } }

    var body: some View {
        let layout = vertical ? AnyLayout(VStackLayout(alignment: .leading, spacing: 4)) : AnyLayout(HStackLayout(alignment: .top, spacing: 0))
        VStack(alignment: .leading, spacing: 8) {
            if selection == nil {
                Text("Not set").font(.subheadline).foregroundStyle(.secondary)
            }
            layout {
                ForEach(modes) { mode in
                    Button { select(mode) } label: {
                        if vertical {
                            HStack(spacing: 12) { stop(mode); title(mode); Spacer(minLength: 0) }
                                .frame(minHeight: 48)
                                .contentShape(Rectangle())
                        } else {
                            VStack(spacing: 8) { stop(mode); title(mode) }
                                .frame(minWidth: 0, maxWidth: .infinity)
                                .contentShape(Rectangle())
                        }
                    }
                    .buttonStyle(.plain)
                    .accessibilityAddTraits(selection == mode ? .isSelected : [])
                }
            }
            .background(alignment: .topLeading) {
                if vertical {
                    Rectangle()
                        .fill(Color.secondary.opacity(0.30))
                        .frame(width: 1)
                        .padding(.vertical, 24)
                        .padding(.leading, 21.5)
                } else {
                    GeometryReader { proxy in
                        let inset = proxy.size.width / (2 * CGFloat(modes.count))
                        Rectangle()
                            .fill(Color.secondary.opacity(0.30))
                            .frame(height: 1)
                            .padding(.horizontal, inset)
                            .padding(.top, 21.5)
                    }
                }
            }
            .animation(reduceMotion ? nil : .easeInOut(duration: 0.24), value: selection)
        }
    }

    private func title(_ mode: BudsNoise) -> some View {
        Text(mode.title)
            .font(vertical ? .body : .caption)
            .multilineTextAlignment(vertical ? .leading : .center)
            .fixedSize(horizontal: false, vertical: true)
            .foregroundStyle(selection == mode ? BudsPalette.accent(scheme) : .secondary)
    }

    private func stop(_ mode: BudsNoise) -> some View {
        ZStack {
            Circle().fill(BudsPalette.card(scheme))
            Circle().strokeBorder(Color.secondary.opacity(0.45), lineWidth: 1)
            if selection == mode {
                Circle().fill(BudsPalette.accent(scheme)).matchedGeometryEffect(id: "selectedNoise", in: indicator)
            }
            Image(systemName: mode.symbol)
                .font(.system(size: 17, weight: .semibold))
                .foregroundStyle(selection == mode ? .white : .primary)
        }
        .frame(width: 44, height: 44)
        .accessibilityHidden(true)
    }
}

private extension BudsNoise {
    var symbol: String {
        switch self {
        case .off: "waveform.slash"
        case .ambient: "ear"
        case .adaptive: "waveform"
        case .anc: "waveform.path"
        }
    }
}

private struct BudsSteps: View {
    @Environment(\.colorScheme) private var scheme
    let title: String
    let level: Int?
    let maximum: Int
    let send: (Int) -> Void

    init(_ title: String, level: Int?, maximum: Int, send: @escaping (Int) -> Void) {
        self.title = title
        self.level = level
        self.maximum = maximum
        self.send = send
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            BudsRowText(title: title, detail: level.map { "\($0 + 1)" } ?? "Not set", isValue: level != nil)
            HStack(spacing: 4) {
                ForEach(0...maximum, id: \.self) { step in
                    Button { send(step) } label: {
                        Text("\(step + 1)")
                            .font(.subheadline.weight(.semibold).monospacedDigit())
                            .foregroundStyle(level == step ? .white : .primary)
                            .frame(maxWidth: .infinity, minHeight: 44)
                            .padding(.vertical, 2)
                            .background(level == step ? BudsPalette.accent(scheme) : Color.secondary.opacity(0.10), in: Capsule())
                    }
                    .buttonStyle(.plain)
                    .accessibilityLabel("\(title) \(step + 1) of \(maximum + 1)")
                    .accessibilityAddTraits(level == step ? .isSelected : [])
                }
            }
        }
    }
}

/// Commit a drag on release. VoiceOver adjustments use the same integer steps.
struct BudsLevel: View {
    let title: String
    let level: Int?
    let range: ClosedRange<Int>
    let format: (Int) -> String
    let send: (Int) -> Void
    @State private var draft: Int?

    init(_ title: String, level: Int?, in range: ClosedRange<Int>, format: @escaping (Int) -> String = { "\($0)" },
         send: @escaping (Int) -> Void) {
        self.title = title
        self.level = level
        self.range = range
        self.format = format
        self.send = send
    }

    private var value: Int { draft ?? level ?? (range.lowerBound + range.upperBound) / 2 }
    private var reading: String { draft == nil && level == nil ? "Not set" : format(value) }

    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            BudsRowText(title: title, detail: reading, isValue: draft != nil || level != nil)
            Slider(value: Binding(get: { Double(value) }, set: { draft = Int($0.rounded()) }),
                   in: Double(range.lowerBound)...Double(range.upperBound), step: 1) {
                Text(title)
            } onEditingChanged: { editing in
                if !editing, let draft {
                    send(draft)
                    self.draft = nil
                }
            }
            .opacity(draft == nil && level == nil ? 0.65 : 1)
            .accessibilityHidden(true)
        }
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(title)
        .accessibilityValue(reading)
        .accessibilityAdjustableAction { direction in
            switch direction {
            case .increment: send(min(range.upperBound, value + 1))
            case .decrement: send(max(range.lowerBound, value - 1))
            @unknown default: break
            }
        }
    }
}
