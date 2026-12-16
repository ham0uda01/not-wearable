import Charts
import Combine
import MapKit
import SwiftUI

struct BudsPresetsPage: View {
    @ObservedObject var buds: BudsLink
    @ObservedObject var tools: BudsTools
    @State private var editing: BudsPreset?
    @State private var applying = false
    @State private var message: String?

    var body: some View {
        ThemedList {
            Section {
                if tools.presetList.presets.isEmpty {
                    Text("Add a preset to save a noise mode, level and EQ together.")
                        .foregroundStyle(.secondary)
                }
                ForEach(tools.presetList.presets) { preset in
                    HStack {
                        Button {
                            apply(preset)
                        } label: {
                            VStack(alignment: .leading, spacing: 4) {
                                Text(preset.name).foregroundStyle(.primary)
                                Text(detail(for: preset)).font(.caption).foregroundStyle(.secondary)
                            }
                            .frame(maxWidth: .infinity, alignment: .leading)
                            .contentShape(Rectangle())
                        }
                        .buttonStyle(.borderless)
                        .disabled(applying)
                        Button { editing = preset } label: {
                            Image(systemName: "pencil")
                        }
                        .buttonStyle(.borderless)
                        .accessibilityLabel("Edit \(preset.name)")
                    }
                }
                .onDelete(perform: tools.deletePresets)
                .onMove(perform: tools.movePresets)
            } footer: {
                Text("Tap a preset to apply it to connected earbuds. Use Apply Buds Preset in Shortcuts, or add the Galaxy Buds filter in Settings → Focus.")
            }
            if let message { Section { Text(message).foregroundStyle(.secondary) } }
        }
        .navigationTitle("Presets")
        .toolbar {
            ToolbarItem(placement: .topBarTrailing) { EditButton() }
            ToolbarItem(placement: .topBarTrailing) {
                Button("Add Preset", systemImage: "plus") { editing = newPreset() }
            }
        }
        .sheet(item: $editing) { preset in
            BudsPresetEditor(preset: preset, model: buds.model.hasLimitedProfile ? .buds4Pro : buds.model) {
                tools.savePreset($0)
            }
        }
    }

    private func newPreset() -> BudsPreset {
        let noise = buds.wasSentNoise ?? buds.model.noiseModes.first ?? .off
        let level: Int?
        switch buds.sent[noise == .anc ? "ancLevel" : "ambient"] {
        case let .ancLevel(value), let .ambientLevel(value): level = value
        default: level = nil
        }
        let curve: [Int]?
        if case let .curve(bands) = buds.sent["equalizer"] { curve = bands } else { curve = nil }
        let model = buds.model.hasLimitedProfile ? BudsModel.buds4Pro : buds.model
        let strength = BudsPreset.maximumLevel(for: noise, on: model).map { min(level ?? 0, $0) }
        return BudsPreset(name: "", noise: noise, level: strength, equalizer: buds.equalizerPreset ?? .balanced, curve: curve)
    }

    private func detail(for preset: BudsPreset) -> String {
        let noise = preset.level.map { "\(preset.noise.title) \($0 + 1)" } ?? preset.noise.title
        return "\(noise) · \(preset.equalizer.title)"
    }

    private func apply(_ preset: BudsPreset) {
        applying = true
        message = nil
        Task {
            defer { applying = false }
            do {
                try await buds.applyPreset(preset)
                message = "\(preset.name) commands sent."
            } catch {
                message = error.localizedDescription
            }
        }
    }
}

private struct BudsPresetEditor: View {
    @Environment(\.dismiss) private var dismiss
    @State var preset: BudsPreset
    let model: BudsModel
    let save: (BudsPreset) -> Void

    private var cleanName: String { preset.name.trimmingCharacters(in: .whitespacesAndNewlines) }
    private static let bands = ["63 Hz", "125 Hz", "250 Hz", "500 Hz", "1 kHz", "2 kHz", "4 kHz", "8 kHz", "16 kHz"]

    var body: some View {
        NavigationStack {
            ThemedForm {
                TextField("Name", text: $preset.name, prompt: Text("Gym or Flight"))
                Picker("Noise mode", selection: $preset.noise) {
                    ForEach(BudsNoise.allCases.filter { model.noiseModes.contains($0) || $0 == preset.noise }) {
                        Text($0.title).tag($0)
                    }
                }
                if let max = BudsPreset.maximumLevel(for: preset.noise, on: model) {
                    Picker("Level", selection: $preset.level) {
                        if let level = preset.level, !(0...max).contains(level) {
                            Text("\(level + 1) (saved)").tag(Optional(level))
                        } else if preset.level == nil {
                            Text("Unspecified").tag(nil as Int?)
                        }
                        ForEach(0...max, id: \.self) { Text("\($0 + 1)").tag(Optional($0)) }
                    }
                }
                Picker("Equalizer", selection: $preset.equalizer) {
                    ForEach(BudsEQ.allCases.filter { $0 != .custom || model.customEQ || preset.equalizer == .custom }) {
                        Text($0.title).tag($0)
                    }
                }
                if preset.equalizer == .custom {
                    Section("Custom EQ") {
                        ForEach(Self.bands.indices, id: \.self) { index in
                            let gain = band(index).wrappedValue
                            Stepper("\(Self.bands[index]) · \(gain) dB", value: band(index), in: -10...10)
                        }
                    }
                }
            }
            .navigationTitle("Buds Preset")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("Cancel") { dismiss() } }
                ToolbarItem(placement: .confirmationAction) {
                    Button("Save") {
                        preset.name = cleanName
                        save(preset)
                        dismiss()
                    }
                    .disabled(cleanName.isEmpty)
                }
            }
            .onChange(of: preset.noise) { _, _ in
                preset.level = BudsPreset.maximumLevel(for: preset.noise, on: model).map {
                    min(max(preset.level ?? 0, 0), $0)
                }
            }
            .onChange(of: preset.equalizer, initial: true) { _, value in
                if value == .custom && preset.curve?.count != 9 { preset.curve = Array(repeating: 0, count: 9) }
            }
        }
    }

    private func band(_ index: Int) -> Binding<Int> {
        Binding {
            guard let curve = preset.curve, curve.indices.contains(index) else { return 0 }
            return curve[index]
        } set: { value in
            guard var curve = preset.curve, curve.indices.contains(index) else { return }
            curve[index] = value
            preset.curve = curve
        }
    }
}

struct BudsBatteryPage: View {
    @ObservedObject var buds: BudsLink
    @ObservedObject var tools: BudsTools
    @State private var requestingPermission = false
    @State private var showPermission = false

    var body: some View {
        ThemedList {
            Section {
                Picker("Show Buds Battery", selection: Binding(get: { tools.duration }, set: buds.setActivityDuration)) {
                    ForEach(BudsTools.ActivityDuration.allCases) { Text($0.title).tag($0) }
                }
                NavigationLink("Set Up Bluetooth Automation") { BudsAutomationPage() }
            } header: {
                Text("Live Activity")
            } footer: {
                Text("Not Wearable shows a Live Activity when your Buds connect while the app is open. Set up the Shortcuts automation for connections while Not Wearable is in the background.")
            }
            Section {
                Toggle("Low Battery Notifications", isOn: Binding(get: { tools.lowBatteryAlerts }, set: setAlerts))
                    .disabled(requestingPermission)
                if showPermission, let settings = URL(string: UIApplication.openSettingsURLString) {
                    Link("Allow Notifications in Settings", destination: settings)
                }
            } footer: {
                Text("Each earbud alerts once at 20% or less. Charging that earbud above 30% enables its next alert.")
            }
            Section {
                NavigationLink("Battery History") { BudsHistoryPage(tools: tools) }
            } footer: {
                Text("Seven days of battery readings are stored on this iPhone, outside backups.")
            }
        }
        .navigationTitle("Battery & Live Activity")
        .navigationBarTitleDisplayMode(.inline)
    }

    private func setAlerts(_ on: Bool) {
        requestingPermission = true
        Task {
            showPermission = !(await tools.setLowBatteryAlerts(on))
            requestingPermission = false
        }
    }
}

private struct BudsAutomationPage: View {
    var body: some View {
        ThemedList {
            Section {
                Text("iOS requires a Shortcuts automation to start the Buds Live Activity when Not Wearable is in the background.")
            }
            Section("In Shortcuts") {
                Text("1. Open Automation and tap +.")
                Text("2. Choose Bluetooth and select your Galaxy Buds.")
                Text("3. Select Run Immediately, then tap Next.")
                Text("4. Choose Show Buds Battery from Not Wearable and save the automation.")
            }
        }
        .navigationTitle("Bluetooth Automation")
        .navigationBarTitleDisplayMode(.inline)
    }
}

private struct BudsHistoryPage: View {
    @ObservedObject var tools: BudsTools

    var body: some View {
        let now = Date.now
        let samples = BudsBatterySample.recent(tools.history, at: now)
        ThemedList {
            Section("Last 7 Days") {
                if samples.isEmpty {
                    Text("Battery readings appear here as you use your Buds.")
                        .foregroundStyle(.secondary)
                } else {
                    Chart {
                        ForEach(BudsBatteryRole.allCases, id: \.self) { role in
                            ForEach(samples) { sample in
                                if let level = sample.levels[role] {
                                    LineMark(x: .value("Time", sample.date), y: .value("Battery (%)", level))
                                        .foregroundStyle(by: .value("Battery", role.rawValue))
                                        .symbol(by: .value("Battery", role.rawValue))
                                }
                            }
                        }
                    }
                    .chartXScale(domain: now.addingTimeInterval(-BudsBatterySample.retention)...now)
                    .chartYScale(domain: 0...100)
                    .chartYAxis { AxisMarks(values: [0, 25, 50, 75, 100]) }
                    .frame(height: 240)
                    .accessibilityLabel("Galaxy Buds battery history")
                }
            }
        }
        .navigationTitle("Battery History")
        .onAppear { tools.pruneHistory() }
    }
}

struct BudsPlacePage: View {
    @ObservedObject var buds: BudsLink
    @ObservedObject var keeper: WatchPlaceKeeper
    @State private var now = Date.now

    var body: some View {
        ThemedList {
            Section {
                Toggle("Remember the Last Place", isOn: Binding(get: { keeper.isOn }, set: buds.setLastPlace))
            } footer: {
                Text("Saves this iPhone’s location when your Buds connect or go away. Only the last place is saved, on this iPhone and outside backups. Turning this off deletes it.")
            }
            if keeper.isOn {
                if let place = keeper.place {
                    savedPlace(place)
                } else {
                    Section { Text("No place saved yet.").foregroundStyle(.secondary) }
                }
                locationAccess
            }
        }
        .navigationTitle("Last Seen")
        .navigationBarTitleDisplayMode(.inline)
        .onReceive(Timer.publish(every: 30, on: .main, in: .common).autoconnect()) { now = $0 }
    }

    private func savedPlace(_ place: WatchPlace) -> some View {
        let across = max(place.radius * 4, 400)
        let region = MKCoordinateRegion(center: place.coordinate, latitudinalMeters: across, longitudinalMeters: across)
        let outdated = place.isOutdated(by: keeper.lastConnected)
        return Section {
            Map(initialPosition: .region(region)) {
                MapCircle(center: place.coordinate, radius: place.radius)
                    .foregroundStyle(Color.blue.opacity(0.15))
                    .stroke(Color.blue, lineWidth: 1)
                if !outdated, place.showsPin(now: now) {
                    Marker("Galaxy Buds", systemImage: "earbuds", coordinate: place.coordinate)
                }
            }
            .id(place.date)
            .frame(height: 240)
            .listRowInsets(EdgeInsets())
            LabeledContent("Saved", value: place.ageText(now: now))
            LabeledContent("Accuracy", value: place.accuracyText())
        } footer: {
            if outdated {
                Text("Your Buds connected again after this place was saved.")
            } else if place.isOld(now: now) {
                Text("Your Buds may have moved since this place was saved.")
            } else if place.radius > 250 {
                Text("Look around the whole circle.")
            }
        }
    }

    @ViewBuilder private var locationAccess: some View {
        if keeper.isDenied || !keeper.isPrecise {
            Section {
                if let settings = URL(string: UIApplication.openSettingsURLString) {
                    Link("Open Location Settings", destination: settings)
                }
            } footer: {
                Text("Allow location and turn on Precise Location to save a place for your Buds.")
            }
        } else if keeper.access == .authorizedWhenInUse {
            Section {
                Button("Allow Location Always") { keeper.askForAlways() }
            } footer: {
                Text("Always lets Not Wearable ask for a single location when iOS wakes it for a Buds connection or disconnection.")
            }
        }
    }
}
