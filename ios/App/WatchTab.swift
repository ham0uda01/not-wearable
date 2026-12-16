import SwiftUI

struct ControlsView: View {
    @EnvironmentObject private var companion: Companion
    @EnvironmentObject private var link: WatchLink
    @Environment(\.dynamicTypeSize) private var typeSize

    var body: some View {
        NavigationStack {
            BudsPage {
                WatchHeader()
                shortcuts
                if link.link == .bluetoothOff || link.link == .notAllowed || link.watch == nil {
                    ConnectCard()
                }
                settings
                controls
                healthAndApps
                BudsCard("General") {
                    BudsLinkRow("iPhone Alerts", detail: "Watch battery and step goal", symbol: "bell.and.waves.left.and.right.fill") {
                        PhoneAlertsPage()
                    }
                    BudsDivider()
                    BudsLinkRow("Export Data", detail: "Workouts and health data", symbol: "tray.and.arrow.down.fill") {
                        ThemedList { ExportSection() }.navigationTitle("Export Data")
                    }
                    BudsDivider()
                    BudsLinkRow("About Watch", detail: "Battery, storage and versions", symbol: "info.circle") {
                        WatchDetailsView()
                    }
                }
            }
            .navigationTitle("Watch")
            .navigationBarTitleDisplayMode(.inline)
            .refreshable { link.refresh() }
        }
    }

    private var shortcuts: some View {
        let columns = typeSize.isAccessibilitySize ? 1 : typeSize >= .xLarge ? 2 : 4
        return BudsCard {
            LazyVGrid(columns: Array(repeating: GridItem(.flexible(), spacing: 4), count: columns), spacing: 8) {
                shortcut("Notifications", symbol: "bell.badge.fill", color: .pink) { notifications }
                shortcut("Sound", symbol: "speaker.wave.2.fill", color: .purple) { sound }
                shortcut("Display", symbol: "sun.max.fill", color: .orange) { watchSettings(.display) }
                shortcut("Find", symbol: "location.fill", color: .blue) { FindWatchView(keeper: companion.watchPlace) }
                    .accessibilityLabel("Find My Watch")
            }
            .padding(8)
        }
    }

    private func shortcut<Destination: View>(_ title: String, symbol: String, color: Color,
                                               @ViewBuilder destination: () -> Destination) -> some View {
        NavigationLink {
            destination()
        } label: {
            VStack(spacing: 5) {
                Image(systemName: symbol)
                    .font(.headline)
                    .foregroundStyle(color)
                    .frame(width: 36, height: 36)
                    .background(color.opacity(0.12), in: Circle())
                    .accessibilityHidden(true)
                Text(title).font(.caption.weight(.semibold)).foregroundStyle(.primary)
                    .multilineTextAlignment(.center)
                    .fixedSize(horizontal: false, vertical: true)
            }
            .frame(maxWidth: .infinity, minHeight: 60)
            .contentShape(Rectangle())
        }
        .buttonStyle(PressStyle())
    }

    private var notifications: some View {
        WatchNotificationsView(notifications: companion.notifications, options: companion.watchOptions)
    }

    private var sound: some View {
        WatchSoundView(sound: companion.sound, options: companion.watchOptions, notifications: companion.notifications)
    }

    private func watchSettings(_ page: WatchSettingsGroup) -> some View {
        WatchSettingsView(page: page, settings: companion.watchSettings)
    }

    private var settings: some View {
        BudsCard("Watch Settings") {
            BudsLinkRow("Notifications", detail: "Apps, spoken alerts and details", symbol: "bell.badge.fill") { notifications }
            BudsDivider()
            BudsLinkRow("Sounds and Vibration", detail: "Sound mode, patterns and volume", symbol: "speaker.wave.2.fill") { sound }
            BudsDivider()
            BudsLinkRow("Display", detail: "Brightness, Always On Display and wake controls", symbol: "sun.max.fill") {
                watchSettings(.display)
            }
            BudsDivider()
            BudsLinkRow("Battery", detail: "Charge, time left and history", symbol: "battery.75percent") {
                watchSettings(.battery)
            }
            BudsDivider()
            BudsLinkRow("Buttons and Gestures", detail: "Button actions and hand gestures", symbol: "hand.tap.fill") {
                watchSettings(.buttons)
            }
            BudsDivider()
            BudsLinkRow("Modes", detail: "Follow iPhone Focus settings", symbol: "moon.circle.fill") { WatchModesView() }
            BudsDivider()
            BudsLinkRow("Quick Replies", detail: "What the watch offers as an answer", symbol: "text.bubble.fill") {
                QuickRepliesEditor(quickReplies: companion.quickReplies)
            }
            BudsDivider()
            BudsLinkRow("Mobile Plan", detail: "LTE on your watch", symbol: "antenna.radiowaves.left.and.right") {
                MobilePlanView(model: companion.mobilePlan)
            }
            BudsDivider()
            BudsLinkRow("Advanced", detail: "iPhone left-behind alert", symbol: "gearshape.fill") {
                WatchAdvancedView(options: companion.watchOptions)
            }
        }
    }

    private var controls: some View {
        BudsCard {
            Toggle("Do Not Disturb", isOn: Binding(
                get: { companion.watchDoNotDisturb ?? false },
                set: { companion.setDoNotDisturb($0) }
            ))
            .disabled(!link.canTalk || !companion.canSetDoNotDisturb)
            .padding(.horizontal, 16)
            .padding(.vertical, 12)
            if link.canTalk && !companion.canSetDoNotDisturb {
                Text("Allow Not Wearable under Do Not Disturb access on your watch.")
                    .font(.footnote).foregroundStyle(.secondary).padding(.horizontal, 16).padding(.bottom, 8)
            }
            BudsDivider()
            BudsLinkRow("Find My Watch", detail: "Ring it, or see its last place", symbol: "location.fill") {
                FindWatchView(keeper: companion.watchPlace)
            }
            BudsDivider()
            Button { companion.showsCamera = true } label: {
                HStack(spacing: 12) {
                    Image(systemName: "camera.fill").foregroundStyle(.secondary).frame(width: 26).accessibilityHidden(true)
                    BudsRowText(title: "Camera Controller", detail: "Take photos from your wrist")
                    Spacer(minLength: 0)
                }
                .padding(.horizontal, 16)
                .padding(.vertical, 12)
                .frame(minHeight: 52)
                .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .disabled(!link.canTalk)
            BudsDivider()
            BudsLinkRow("Share with Watch", detail: "Clipboard, photos, files and apps", symbol: "square.and.arrow.up.fill") {
                SharePage()
            }
        }
    }

    private var healthAndApps: some View {
        BudsCard("Health and Apps") {
            BudsLinkRow("Health", detail: "Alerts, goals, medication and cycle tracking", symbol: "heart.fill") {
                HealthSettingsPage()
            }
            BudsDivider()
            BudsLinkRow("Medical Info", detail: "A card for your watch", symbol: "cross.case.fill") {
                MedicalCardEditor(medical: companion.medicalCard)
            }
            BudsDivider()
            BudsLinkRow("Weather and Calendar", detail: "Cities, events and reminders", symbol: "cloud.sun.fill") {
                GlancesPage(weather: companion.weather, agenda: companion.agenda)
            }
            BudsDivider()
            BudsLinkRow("Music", detail: "Send songs to your watch", symbol: "music.note") { MusicView(music: companion.music) }
            BudsDivider()
            BudsLinkRow("Shortcuts", detail: "Run them from your watch", symbol: "bolt.fill") {
                ShortcutsEditor(shortcuts: companion.shortcuts)
            }
            BudsDivider()
            BudsLinkRow("Islamic", detail: "Verse of the day, prayer times", symbol: "moon.stars.fill") {
                ThemedList { FaithSection(faith: companion.faith) }.navigationTitle("Islamic")
            }
        }
    }
}

private struct WatchHeader: View {
    @EnvironmentObject private var link: WatchLink

    var body: some View {
        VStack(spacing: 8) {
            Text(link.watch?.name ?? "Galaxy Watch")
                .font(.largeTitle.bold())
                .multilineTextAlignment(.center)
                .accessibilityAddTraits(.isHeader)
            if let watch = link.watch, let battery = watch.battery {
                Label(battery.formatted(.percent.scale(1)),
                      systemImage: watch.isCharging ? "battery.100percent.bolt" : "battery.100percent")
                    .font(.subheadline.weight(.semibold))
                    .accessibilityLabel("Battery")
                    .accessibilityValue(watch.isCharging ? "\(battery) percent, charging" : "\(battery) percent")
            }
            Text(link.caption)
                .font(.subheadline)
                .foregroundStyle(.secondary)
                .multilineTextAlignment(.center)
            WatchIllustration()
                .background { SearchingRings(isOn: link.link == .searching || link.link == .connecting) }
                .frame(height: 208)
                .frame(maxWidth: .infinity)
                .background {
                    RoundedRectangle(cornerRadius: 26, style: .continuous).fill(
                        RadialGradient(colors: [Color(hex: 0x34507A),
                                                Theme.navy],
                                       center: .center, startRadius: 12, endRadius: 220)
                    )
                }
                .clipShape(RoundedRectangle(cornerRadius: 26, style: .continuous))
                .accessibilityHidden(true)
        }
        .padding(.top, 8)
        .frame(maxWidth: .infinity)
    }
}

/// A fixed clock illustration. It doesn't use time or data from the watch.
private struct WatchIllustration: View {
    var body: some View {
        ZStack {
            RoundedRectangle(cornerRadius: 20)
                .fill(LinearGradient(colors: [Color(white: 0.23), Color(white: 0.075), Color(white: 0.19)],
                                     startPoint: .leading, endPoint: .trailing))
                .frame(width: 75, height: 184)
                .shadow(color: .black.opacity(0.6), radius: 12, y: 8)
            Capsule().fill(Color(white: 0.43)).frame(width: 9, height: 17).offset(x: 65, y: -23)
            Capsule().fill(Color(white: 0.28)).frame(width: 8, height: 14).offset(x: 65, y: 14)
            Circle()
                .fill(LinearGradient(colors: [Color(white: 0.69), Color(white: 0.27), Color(white: 0.10), Color(white: 0.44)],
                                     startPoint: .topLeading, endPoint: .bottomTrailing))
                .frame(width: 132, height: 132)
                .shadow(color: .black.opacity(0.65), radius: 10, y: 5)
            Circle().fill(Color(white: 0.055)).frame(width: 117, height: 117)
                .overlay { Circle().strokeBorder(Color(white: 0.27), lineWidth: 1) }
            Canvas { context, size in
                let center = CGPoint(x: size.width / 2, y: size.height / 2)
                func point(_ radius: Double, _ degrees: Double) -> CGPoint {
                    let angle = (degrees - 90) * .pi / 180
                    return CGPoint(x: center.x + radius * cos(angle), y: center.y + radius * sin(angle))
                }
                for hour in 0..<12 {
                    let angle = Double(hour * 30)
                    var tick = Path()
                    tick.move(to: point(hour % 3 == 0 ? 43 : 46, angle))
                    tick.addLine(to: point(49, angle))
                    context.stroke(tick, with: .color(.white.opacity(0.75)), lineWidth: hour % 3 == 0 ? 2 : 1)
                }
                for (angle, length, width) in [(305.0, 27.0, 4.0), (58.0, 40.0, 2.5)] {
                    var hand = Path()
                    hand.move(to: center)
                    hand.addLine(to: point(length, angle))
                    context.stroke(hand, with: .color(.white), style: StrokeStyle(lineWidth: width, lineCap: .round))
                }
                context.fill(Path(ellipseIn: CGRect(x: center.x - 3, y: center.y - 3, width: 6, height: 6)),
                             with: .color(.white))
            }
            .frame(width: 110, height: 110)
        }
    }
}

/// What the watch and the iPhone do for your health, apart from the numbers on the Summary.
private struct HealthSettingsPage: View {
    @EnvironmentObject private var companion: Companion

    var body: some View {
        ThemedList {
            Section {
                NavigationLink { WatchHealthAlertsView(options: companion.watchOptions) } label: {
                    IconLabel("Health Alerts", symbol: "heart.text.square.fill", color: .pink)
                }
            }
            Section {
                Stepper(value: $companion.stepGoal, in: 1000...50_000, step: 500) {
                    LabeledContent("Daily Steps", value: companion.stepGoal.formatted())
                }
            } header: {
                Text("Goal")
            } footer: {
                Text("The goals for energy, active minutes, water and food are set on the watch.")
            }
            Section {
                NavigationLink { MedicationView(medication: companion.medication) } label: {
                    IconLabel("Medication", symbol: "pills.fill", color: .teal)
                }
                NavigationLink { CycleView(cycle: companion.cycle) } label: {
                    IconLabel("Cycle Tracking", symbol: "drop.fill", color: .pink)
                }
            } footer: {
                Text("Both are off until you turn them on. What you log stays on your iPhone and watch.")
            }
            Section {
                Stepper(value: $companion.maxHeartRate, in: 140...220) {
                    LabeledContent("Maximum Heart Rate", value: "\(companion.maxHeartRate) BPM")
                }
            } header: {
                Text("Heart Rate Zones")
            } footer: {
                Text("A common estimate is 220 minus your age.")
            }
        }
        .navigationTitle("Health")
    }
}

private struct GlancesPage: View {
    @ObservedObject var weather: WeatherService
    @ObservedObject var agenda: AgendaService

    var body: some View {
        ThemedList {
            Section {
                WeatherRow(weather: weather)
            } footer: {
                Text("Weather sends your approximate location to Open-Meteo.com. Cities are searched for by name, and their forecast asked for by the city's position, never yours.")
            }
            Section {
                AgendaRow(agenda: agenda)
            } footer: {
                Text("Calendar and Reminders only go to your watch.")
            }
        }
        .navigationTitle("Weather and Calendar")
    }
}

/// What the iPhone itself says about the watch.
private struct PhoneAlertsPage: View {
    @EnvironmentObject private var companion: Companion
    @State private var alertsAllowed = true

    var body: some View {
        ThemedList {
            Section {
                Toggle(isOn: $companion.batteryAlerts) {
                    IconLabel("Watch Battery", symbol: "battery.25percent", color: .green)
                }
                Toggle(isOn: $companion.goalAlerts) {
                    IconLabel("Step Goal", symbol: "figure.walk", color: .pink)
                }
                if !alertsAllowed {
                    Button("Allow Notifications") {
                        Task {
                            if await !Alerts.ask(), let url = URL(string: UIApplication.openNotificationSettingsURLString) {
                                await UIApplication.shared.open(url)
                            }
                            alertsAllowed = await Alerts.areAllowed()
                        }
                    }
                }
            } footer: {
                Text(alertsAllowed
                    ? "When the watch's battery is low or full, and when you reach your goal."
                    : "Notifications are off for Not Wearable. Find iPhone and the camera need them too.")
            }
        }
        .navigationTitle("iPhone Alerts")
        .task { alertsAllowed = await Alerts.areAllowed() }
    }
}

private struct ExportSection: View {
    var body: some View {
        Section { ExportRow() } footer: {
            Text("Workouts as GPX files, and the last 30 days of health data as a table.")
        }
    }
}

private struct SharePage: View {
    var body: some View {
        ScrollView { ShareCard().padding() }
            .background(Theme.page)
            .navigationTitle("Share with Watch")
            .navigationBarTitleDisplayMode(.inline)
    }
}

/// A row with a symbol on a colored square, as in Settings.
struct IconLabel: View {
    let title: String, detail: String?, symbol: String, color: Color

    init(_ title: String, detail: String? = nil, symbol: String, color: Color) {
        (self.title, self.detail, self.symbol, self.color) = (title, detail, symbol, color)
    }

    var body: some View {
        Label {
            VStack(alignment: .leading, spacing: 1) {
                Text(title).foregroundStyle(Color.primary)
                if let detail { Text(detail).font(.footnote).foregroundStyle(.secondary) }
            }
        } icon: {
            Image(systemName: symbol)
                .font(.system(size: 14, weight: .semibold))
                .foregroundStyle(.white)
                .frame(width: 29, height: 29)
                .background(color.gradient, in: RoundedRectangle(cornerRadius: 7, style: .continuous))
        }
    }
}

private struct WeatherRow: View {
    @EnvironmentObject private var companion: Companion
    @ObservedObject var weather: WeatherService

    var body: some View {
        Toggle(isOn: Binding(get: { weather.isOn }, set: { companion.setWeather($0) })) {
            IconLabel("Weather", symbol: "cloud.sun.fill", color: .blue)
            if let note { Text(note).font(.footnote).foregroundStyle(.secondary) }
        }
        if weather.isOn {
            NavigationLink { CitiesView(cities: weather.cities) } label: {
                IconLabel("Cities", symbol: "building.2.fill", color: .teal)
            }
        }
    }

    private var note: String? {
        switch weather.problem {
        case .notAllowed: "Allow location for Not Wearable in Settings."
        case .noLocation: "Your location isn't known yet."
        case .noConnection: "The forecast couldn't be loaded."
        case nil: nil
        }
    }
}

private struct AgendaRow: View {
    @EnvironmentObject private var companion: Companion
    @ObservedObject var agenda: AgendaService

    var body: some View {
        Toggle(isOn: Binding(get: { agenda.isOn }, set: { on in Task { await companion.setAgenda(on) } })) {
            IconLabel("Calendar and Reminders", symbol: "calendar", color: .red)
            if agenda.isDenied {
                Text("Allow calendars for Not Wearable in Settings.").font(.footnote).foregroundStyle(.secondary)
            }
        }
    }
}

/// Off unless someone turns it on: not everyone wants it.
private struct FaithSection: View {
    @ObservedObject var faith: FaithService

    var body: some View {
        Section {
            Toggle(isOn: Binding(get: { faith.settings.verseOn }, set: { faith.setVerse($0) })) {
                IconLabel("Verse of the Day", symbol: "book.closed.fill", color: .teal)
            }
            Toggle(isOn: Binding(get: { faith.settings.prayersOn }, set: { faith.setPrayers($0) })) {
                IconLabel("Prayer Times", symbol: "moon.stars.fill", color: .indigo)
                if faith.locationDenied {
                    Text("Allow location for Not Wearable in Settings.").font(.footnote).foregroundStyle(.secondary)
                }
            }
            if faith.settings.prayersOn {
                Picker("Method", selection: Binding(get: { faith.settings.method }, set: { faith.setMethod($0) })) {
                    ForEach(PrayerMethod.allCases) { Text($0.name).tag($0) }
                }
                Toggle("Later Asr (Hanafi)", isOn: Binding(get: { faith.settings.laterAsr }, set: { faith.setLaterAsr($0) }))
                if let day = PrayerDay(on: .now, settings: faith.settings) {
                    ForEach(day.times, id: \.self) { time in
                        LabeledContent(time.name.title, value: time.date.formatted(date: .omitted, time: .shortened))
                    }
                } else {
                    Text("Finding where you are…").foregroundStyle(.secondary)
                }
            }
        } footer: {
            Text(footer)
        }
    }

    private var footer: String {
        var text = "Off unless you turn them on. The verse, in Arabic and English, shows on your watch and in the Verse widget; it comes from AlQuran Cloud. "
        text += "Prayer times are worked out on this iPhone, for the Prayer Times widget"
        if !faith.settings.place.isEmpty { text += ", in \(faith.settings.place)" }
        return text + "."
    }
}

/// Which shortcuts the watch shows. iOS has no list of them for apps, so they're typed by name.
private struct ShortcutsEditor: View {
    @ObservedObject var shortcuts: ShortcutRunner
    @State private var name = ""

    var body: some View {
        ThemedList {
            Section {
                ForEach(shortcuts.names, id: \.self) { name in
                    Label(name, systemImage: "bolt.fill")
                }
                .onDelete { shortcuts.names.remove(atOffsets: $0) }
                .onMove { shortcuts.names.move(fromOffsets: $0, toOffset: $1) }
                HStack {
                    TextField("Shortcut Name", text: $name)
                        .submitLabel(.done)
                        .onSubmit(add)
                    Button("Add", action: add).disabled(name.trimmingCharacters(in: .whitespaces).isEmpty)
                }
            } footer: {
                Text("Type each name exactly as it is in the Shortcuts app. A shortcut runs straight away while Not Wearable is open; otherwise the iPhone shows a notification, and tapping it runs the shortcut.")
            }
        }
        .navigationTitle("Shortcuts")
        .toolbar { EditButton() }
    }

    private func add() {
        shortcuts.add(name)
        name = ""
    }
}
