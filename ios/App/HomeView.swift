import SwiftUI
import PhotosUI
import UniformTypeIdentifiers

struct HomeView: View {
    @EnvironmentObject private var link: WatchLink
    @EnvironmentObject private var companion: Companion

    private let showWorkoutsOnLaunch: Bool
    private enum SectionAnchor: Hashable { case workouts }

    init(showWorkoutsOnLaunch: Bool = false) {
        self.showWorkoutsOnLaunch = showWorkoutsOnLaunch
    }

    var body: some View {
        NavigationStack {
            ScrollViewReader { scroll in
                ScrollView {
                    LazyVStack(alignment: .leading, spacing: 16) {
                        if link.link == .bluetoothOff || link.link == .notAllowed || link.watch == nil {
                            ConnectCard()
                        }
                        if link.recording == false || link.healthSetupMessage != nil {
                            RecordingCard()
                        }
                        NavigationLink {
                            HealthSyncView(health: link.health)
                        } label: {
                            HStack {
                                IconLabel("Health Sync", symbol: "arrow.triangle.2.circlepath", color: .pink)
                                Spacer()
                                Image(systemName: "chevron.right").font(.caption.weight(.semibold)).foregroundStyle(.tertiary)
                            }
                            .card()
                        }
                        .buttonStyle(PressStyle())
                        Text("Today")
                            .font(.title2.bold())
                            .padding(.top, 8)
                        ActivityCard()
                        GoalsCard()
                        WeekCard()
                        RecentWorkoutsSection(library: companion.library)
                            .id(SectionAnchor.workouts)
                        LazyVGrid(columns: [GridItem(.flexible(), spacing: 12), GridItem(.flexible())], spacing: 12) {
                            NavigationLink(value: Metric.heartRate) { MetricCard(metric: .heartRate) }
                            NavigationLink(value: Metric.heartRate) { RestingCard() }
                            NavigationLink(value: Metric.sleep) { MetricCard(metric: .sleep) }
                            NavigationLink(value: Metric.energy) { MetricCard(metric: .energy) }
                        }
                        .buttonStyle(PressStyle())
                        NavigationLink { StressView(health: link.health) } label: { StressCard() }
                            .buttonStyle(PressStyle())
                        HealthCard(health: link.health)
                        WellnessCard()
                        MoodCard()
                    }
                    .padding(.horizontal)
                    .padding(.bottom, 24)
                }
                .task {
                    guard showWorkoutsOnLaunch else { return }
                    await Task.yield()
                    guard !Task.isCancelled else { return }
                    scroll.scrollTo(SectionAnchor.workouts, anchor: .top)
                }
                .background(Theme.page)
                .navigationTitle("Summary")
                .navigationDestination(for: Metric.self) { MetricView(metric: $0) }
                .task(id: link.supportsHealthSync) { link.refreshHealthStatus() }
                .onChange(of: link.canTalk) { _, ready in if ready { link.refreshHealthStatus() } }
                .refreshable {
                    link.refresh()
                    link.refreshHealthStatus()
                    await companion.countTogether()
                }
            }
        }
    }
}

extension View {
    /// The rounded card used throughout.
    func card() -> some View {
        padding(16)
            .frame(maxWidth: .infinity, alignment: .leading)
            .background(
                Theme.card,
                in: RoundedRectangle(cornerRadius: 26, style: .continuous)
            )
            .cardMotion()
    }
}

extension WatchLink {
    /// What the watch is doing, in a few words.
    var caption: String {
        guard let watch else { return link.text }
        guard link == .connected else {
            return "Last seen \(watch.updatedAt.formatted(.relative(presentation: .named)))"
        }
        if isSyncing { return "Updating…" }
        if watch.isCharging { return "Charging" }
        switch watch.isOnWrist {
        case true?: return "On your wrist"
        case false?: return "Not being worn"
        case nil: return "Connected"
        }
    }
}

extension WatchLink.Link {
    var text: String {
        switch self {
        case .bluetoothOff: "Bluetooth is off"
        case .notAllowed: "Bluetooth isn't allowed"
        case .searching: "Looking for your watch…"
        case .connecting: "Connecting…"
        case .connected: "Connected"
        }
    }
}

/// What to do when there's no watch to show.
struct ConnectCard: View {
    @EnvironmentObject private var link: WatchLink

    var body: some View {
        VStack(alignment: .leading, spacing: 10) {
            Text(title).font(.headline)
            Text(message).font(.subheadline).foregroundStyle(.secondary)
            if link.link == .notAllowed, let settings = URL(string: UIApplication.openSettingsURLString) {
                Link("Open Settings", destination: settings)
                    .font(.headline)
                    .padding(.top, 4)
            }
        }
        .card()
    }

    private var title: String {
        switch link.link {
        case .bluetoothOff: "Turn On Bluetooth"
        case .notAllowed: "Allow Bluetooth"
        default: "Connect Your Watch"
        }
    }

    private var message: String {
        switch link.link {
        case .bluetoothOff: "Not Wearable uses Bluetooth to reach your watch."
        case .notAllowed: "Not Wearable needs Bluetooth to read your watch's battery and health data."
        default: "Open Not Wearable on your watch and pair it with this iPhone. It then shows up here by itself."
        }
    }
}

/// Today's movement: the ring closes when the step goal is reached.
private struct ActivityCard: View {
    @EnvironmentObject private var link: WatchLink
    @EnvironmentObject private var companion: Companion

    var body: some View {
        let steps = link.today(.steps) ?? 0
        let progress = steps / Double(max(companion.stepGoal, 1))
        HStack(spacing: 20) {
            Filling(value: progress) { shown in
                ProgressRing(progress: shown, lineWidth: 13) {
                    Image(systemName: "figure.walk").font(.title2.weight(.semibold)).foregroundStyle(Color.move)
                }
            }
            .frame(width: 112, height: 112)
            VStack(alignment: .leading, spacing: 10) {
                row(.steps, detail: "/\(companion.stepGoal.formatted())")
                row(.distance, detail: Metric.distance.unit)
                row(.floors, detail: nil)
            }
            Spacer(minLength: 0)
        }
        .card()
    }

    private func row(_ metric: Metric, detail: String?) -> some View {
        NavigationLink(value: metric) {
            HStack {
                VStack(alignment: .leading, spacing: 0) {
                    Text(metric.title).font(.caption).foregroundStyle(.secondary)
                    HStack(alignment: .firstTextBaseline, spacing: 2) {
                        Text(link.today(metric).map(metric.text) ?? "--")
                            .font(.system(.title3, design: .rounded, weight: .semibold))
                            .foregroundStyle(metric == .steps ? Color.move : .primary)
                            .contentTransition(.numericText())
                        if let detail {
                            Text(detail).font(.system(.footnote, design: .rounded, weight: .medium))
                                .foregroundStyle(.secondary)
                        }
                    }
                    .lineLimit(1)
                }
                Spacer(minLength: 0)
                Image(systemName: "chevron.right").font(.caption.weight(.semibold)).foregroundStyle(.tertiary)
            }
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityElement(children: .combine)
    }
}

private struct MetricCard: View {
    @EnvironmentObject private var link: WatchLink
    let metric: Metric

    var body: some View {
        let value = link.archive.today(metric)
        ValueCard(
            title: metric.title, symbol: metric.symbol, color: metric.color,
            value: value.map(metric.text), unit: metric.unit, caption: caption
        )
    }

    private var caption: String {
        guard let latest = link.archive.latest(metric) else { return "No data yet" }
        return switch metric {
        case .heartRate: latest.startDate.formatted(.relative(presentation: .named))
        case .sleep: "Last night"
        default: "Today"
        }
    }
}

private struct RestingCard: View {
    @EnvironmentObject private var link: WatchLink

    var body: some View {
        let rate = link.archive.restingHeartRate(days: 7)
        ValueCard(
            title: "Resting Rate", symbol: "heart", color: .pink, value: rate.map(Metric.heartRate.text),
            unit: "BPM", caption: rate == nil ? "Needs a day of data" : "Estimate, 7 days"
        )
    }
}

private struct ValueCard: View {
    let title: String, symbol: String, color: Color
    let value: String?, unit: String, caption: String

    var body: some View {
        VStack(alignment: .leading, spacing: 6) {
            Label(title, systemImage: symbol)
                .font(.subheadline.weight(.semibold))
                .foregroundStyle(color)
                .lineLimit(1)
                .minimumScaleFactor(0.8)
            Spacer(minLength: 10)
            HStack(alignment: .firstTextBaseline, spacing: 3) {
                Text(value ?? "--")
                    .font(.system(.title, design: .rounded, weight: .semibold))
                    .contentTransition(.numericText())
                Text(unit)
                    .font(.subheadline.weight(.medium))
                    .foregroundStyle(.secondary)
            }
            .lineLimit(1)
            .minimumScaleFactor(0.7)
            Text(caption)
                .font(.caption)
                .foregroundStyle(.secondary)
                .lineLimit(1)
        }
        .frame(minHeight: 92)
        .card()
        .accessibilityElement(children: .combine)
    }
}

private struct RecordingCard: View {
    @EnvironmentObject private var link: WatchLink

    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            Text(link.recording == false ? "Health Recording Is Off" : "Finish Health Setup").font(.headline)
            if let message = link.healthSetupMessage ?? link.healthStatusIssue {
                Text(message).font(.subheadline).foregroundStyle(.secondary)
            }
            if link.supportsHealthSync == false {
                Text("Turn on Record Health in Health on your watch.")
                    .font(.subheadline).foregroundStyle(.secondary)
            } else if link.recording == false {
                Button(link.turningOnRecording ? "Turning On…" : "Turn On") { link.turnOnRecording() }
                    .buttonStyle(.borderedProminent)
                    .disabled(!link.canTalk || link.turningOnRecording)
            }
        }
        .card()
    }
}

private struct HealthSyncView: View {
    @EnvironmentObject private var link: WatchLink
    @Environment(\.scenePhase) private var scenePhase
    @ObservedObject var health: HealthExporter

    var body: some View {
        ThemedList {
            Section("Watch") {
                LabeledContent("Health Recording", value: link.recording.map { $0 ? "On" : "Off" } ?? unavailable)
                LabeledContent("Missing Permissions", value: permissions)
                if let problem = link.healthStatus?.problem {
                    Text(problem).foregroundStyle(.secondary)
                }
                if let message = link.healthSetupMessage {
                    Text(message).foregroundStyle(.secondary)
                }
                if link.recording == false, link.supportsHealthSync == true {
                    Button(link.turningOnRecording ? "Turning On…" : "Turn On") { link.turnOnRecording() }
                        .disabled(!link.canTalk || link.turningOnRecording)
                } else if link.recording == false, link.supportsHealthSync == false {
                    Text("Turn on Record Health in Health on your watch.").foregroundStyle(.secondary)
                }
            }
            Section {
                LabeledContent("Records Waiting", value: link.healthStatus?.waiting?.formatted() ?? unavailable)
                LabeledContent("Last Sync", value: link.healthStatus.map { status in
                    status.waiting == nil ? unavailable : status.lastSync.map(date) ?? "Never"
                } ?? unavailable)
                if let issue = link.healthSyncIssue {
                    Text(issue).foregroundStyle(.secondary)
                }
                if link.healthUpdatesMissing {
                    Text("Automatic health updates stopped. Try Sync Now.").foregroundStyle(.secondary)
                }
                if let issue = link.healthStatusIssue, issue != link.healthSyncIssue {
                    Text(issue).foregroundStyle(.secondary)
                }
                if let problem = link.healthStatus?.storeProblem {
                    Text(problem).foregroundStyle(.secondary)
                }
                Button { link.syncHealthNow() } label: {
                    IconLabel("Sync Now", symbol: "arrow.clockwise", color: Theme.accent)
                }
                .disabled(link.isSyncing)
            } header: {
                Text("Transfer")
            } footer: {
                if link.isSyncing {
                    Text("Receiving records…")
                } else if link.supportsHealthSync == false {
                    Text("Update the watch app for health sync details.")
                }
            }
            Section {
                ForEach(Metric.allCases) { metric in
                    LabeledContent(metric.title, value: lastRecord(metric.type))
                }
                if link.healthStatus?.stress != nil {
                    LabeledContent("Stress estimate", value: lastRecord(.stress))
                    LabeledContent("HRV SDNN", value: lastRecord(.hrvSDNN))
                    LabeledContent("HRV RMSSD", value: lastRecord(.hrvRMSSD))
                }
            } header: {
                Text("Last Record on Watch")
            } footer: {
                if link.healthStatus?.latest?.isEmpty == true, link.recording == true {
                    Text("Wear the watch and move around. Health readings arrive in batches.")
                }
            }
            Section("Apple Health") {
                LabeledContent("Export", value: appleHealthState)
                if case .failed(let reason) = health.state {
                    Text(reason).foregroundStyle(.secondary)
                }
                if !health.missingWriteAccess.isEmpty {
                    let missing = Metric.allCases.filter { health.missingWriteAccess.contains($0.type) }
                    LabeledContent("Write Access Needed", value: missing.map(\.title).joined(separator: ", "))
                }
            }
            Section("Samsung Health") {
                LabeledContent("ECG", value: "Not available")
                LabeledContent("Blood Pressure", value: "Not available")
                LabeledContent("Sleep Stages", value: "Not available")
            }
        }
        .navigationTitle("Health Sync")
        .navigationBarTitleDisplayMode(.inline)
        .refreshable { link.syncHealthNow() }
        .task(id: scenePhase) {
            guard scenePhase == .active else { return }
            link.refresh()
            while !Task.isCancelled {
                link.refreshHealthStatus()
                try? await Task.sleep(for: .seconds(10))
            }
        }
        .onChange(of: link.canTalk) { _, ready in
            if ready { link.refreshHealthStatus() }
        }
        .onChange(of: link.supportsHealthSync) { _, supported in
            if supported == true { link.refreshHealthStatus() }
        }
    }

    private var unavailable: String {
        if link.link != .connected { return link.link.text }
        if link.supportsHealthSync == false { return "Watch app too old" }
        if link.healthStatusIssue != nil || link.healthStatus?.storeProblem != nil || link.healthSyncIssue != nil {
            return "Unavailable"
        }
        if !link.canTalk { return "Waiting for watch messages" }
        return "Waiting for watch…"
    }

    private var permissions: String {
        guard let missing = link.healthStatus?.missing else { return unavailable }
        if missing.isEmpty { return "None" }
        return missing.map { permission in
            switch permission {
            case "android.permission.ACTIVITY_RECOGNITION": "Physical activity"
            case "android.permission.BODY_SENSORS": "Heart rate"
            case "android.permission.BODY_SENSORS_BACKGROUND": "Heart rate in background"
            default: permission
            }
        }.joined(separator: ", ")
    }

    private var appleHealthState: String {
        switch health.state {
        case .off: "Off"
        case .on: health.missingWriteAccess.isEmpty ? "On" : "Limited"
        case .unavailable: "Unavailable"
        case .failed: "Needs attention"
        }
    }

    private func lastRecord(_ type: HealthType) -> String {
        guard let status = link.healthStatus, status.latest != nil else { return unavailable }
        return status.latestDate(for: type).map(date) ?? "No record yet"
    }

    private func date(_ date: Date) -> String { date.formatted(date: .abbreviated, time: .shortened) }
}

/// Opens the export settings and shows when Health needs attention.
private struct HealthCard: View {
    @ObservedObject var health: HealthExporter

    var body: some View {
        NavigationLink { AppleHealthPage(health: health) } label: {
            VStack(alignment: .leading, spacing: 7) {
                HStack {
                    IconLabel("Apple Health", symbol: "heart.fill", color: .pink)
                    Spacer(minLength: 0)
                    Image(systemName: "chevron.right").font(.caption.weight(.semibold)).foregroundStyle(.tertiary)
                }
                Text(message).font(.subheadline).foregroundStyle(.secondary)
            }
            .card()
        }
        .buttonStyle(PressStyle())
        .padding(.top, 8)
    }

    private var message: String {
        switch health.state {
        case .off: "Choose what to save to Apple Health."
        case .on:
            if health.waitingForUnlock { "Waiting for your iPhone to unlock." }
            else if !health.issues.isEmpty { "Some data needs attention." }
            else { "Saving allowed watch data." }
        case .unavailable: "Apple Health is unavailable in this install."
        case .failed(let reason): reason
        }
    }
}

private struct AppleHealthPage: View {
    @EnvironmentObject private var link: WatchLink
    @EnvironmentObject private var companion: Companion
    @Environment(\.scenePhase) private var scenePhase
    @ObservedObject var health: HealthExporter

    var body: some View {
        ThemedList {
            Section {
                if health.state != .unavailable {
                    Toggle("Save to Apple Health", isOn: Binding(
                        get: { health.isOn },
                        set: { on in Task { if on { await link.turnOnHealth() } else { await link.turnOffHealth() } } }
                    ))
                    Button("Save Past Data Again") { Task { await companion.syncAppleHealth(replay: true) } }
                        .disabled(!health.isOn || companion.savingAppleHealth)
                } else {
                    Text("This install of Not Wearable can't use Apple Health.")
                }
                if companion.savingAppleHealth {
                    LabeledContent("Export", value: "Saving…")
                } else if health.waitingForUnlock {
                    Text("Unlock this iPhone to finish saving. Your data is queued.")
                }
                if case .failed(let error) = health.state {
                    Text(error).foregroundStyle(.secondary)
                }
                if let error = companion.healthReplayIssue {
                    Text(error).foregroundStyle(.secondary)
                }
            } footer: {
                Text("To allow a type, open Health, tap your profile, then Apps and Services → Not Wearable.")
            }
            Section {
                Toggle("Estimate Daily Active Energy", isOn: Binding(
                    get: { health.estimatesActiveEnergy },
                    set: { on in Task { await health.setEstimatedEnergy(on) } }
                ))
                Toggle("Save Measured HRV", isOn: Binding(
                    get: { health.exportsHRV },
                    set: { on in Task { await health.setHRVExport(on) } }
                ))
                if #available(iOS 18.0, *) {
                    Toggle("Save Mood Check-ins", isOn: Binding(
                        get: { health.exportsMood },
                        set: { on in Task { await health.saveMood(on) } }
                    ))
                }
            } footer: {
                Text("Daily active energy is estimated from watch calories outside workouts after subtracting resting energy.")
            }
            .disabled(!health.isOn)
            Section("Write Access") {
                ForEach(HealthExportProgress.Kind.allCases) { kind in
                    VStack(alignment: .leading, spacing: 4) {
                        LabeledContent(kind.title, value: access(kind))
                        if let saved = health.lastSaved(kind) {
                            Text("Last saved \(saved.formatted(date: .abbreviated, time: .shortened))")
                                .font(.caption).foregroundStyle(.secondary)
                        } else {
                            Text("No save recorded").font(.caption).foregroundStyle(.secondary)
                        }
                        if let issue = issue(kind) {
                            Text(issue).font(.caption).foregroundStyle(.secondary)
                        }
                    }
                }
            }
            Section("Steps and Distance") {
                Text("Health combines overlapping counts using your source order. To prefer watch data, put Not Wearable first in the type’s Data Sources & Access.")
                    .foregroundStyle(.secondary)
            }
        }
        .navigationTitle("Apple Health")
        .navigationBarTitleDisplayMode(.inline)
        .task(id: scenePhase) {
            if scenePhase == .active { health.refreshAccess() }
        }
        .refreshable { await companion.syncAppleHealth() }
    }

    private func access(_ kind: HealthExportProgress.Kind) -> String {
        if health.state == .unavailable { return "Unavailable" }
        if kind == .mood {
            if #unavailable(iOS 18.0) { return "Needs iOS 18" }
        }
        if !health.allowed.contains(kind) { return "Not allowed" }
        if health.switchIsOff(kind) { return "Off in Not Wearable" }
        return "Allowed"
    }

    private func issue(_ kind: HealthExportProgress.Kind) -> String? {
        if let issue = health.issues[kind] { return issue }
        return kind == .hrv ? health.hrvIssue : nil
    }
}

/// Sends the clipboard or a photo to the watch.
struct ShareCard: View {
    @EnvironmentObject private var link: WatchLink
    @State private var photo: PhotosPickerItem?
    @State private var picksFile = false
    @State private var status: String?

    var body: some View {
        VStack(alignment: .leading, spacing: 12) {
            HStack(spacing: 10) {
                Button {
                    guard let text = UIPasteboard.general.string, !text.isEmpty else {
                        status = "The clipboard is empty."
                        return
                    }
                    report { try Sharing.send(text: text) } done: { "Copied to the watch's clipboard." }
                } label: {
                    Label("Clipboard", systemImage: "doc.on.clipboard").frame(maxWidth: .infinity)
                }
                PhotosPicker(selection: $photo, matching: .images) {
                    Label("Photo", systemImage: "photo").frame(maxWidth: .infinity)
                }
                Button {
                    picksFile = true
                } label: {
                    Label("File", systemImage: "doc").frame(maxWidth: .infinity)
                }
            }
            .buttonStyle(.bordered)
            .disabled(link.link != .connected)
            Text(status ?? "Text you copy on the watch comes to this iPhone's clipboard. Send a Wear OS app or watch face as a file, and the watch offers to install it.")
                .font(.footnote)
                .foregroundStyle(.secondary)
        }
        .card()
        .fileImporter(isPresented: $picksFile, allowedContentTypes: [.item]) { result in
            guard case .success(let url) = result else { return }
            let opened = url.startAccessingSecurityScopedResource()
            defer { if opened { url.stopAccessingSecurityScopedResource() } }
            guard let data = try? Data(contentsOf: url) else {
                status = "Couldn't open that file."
                return
            }
            let isApp = url.pathExtension.lowercased() == "apk"
            status = "Sending…"
            report { try Sharing.send(file: data, name: url.lastPathComponent, type: UTType(filenameExtension: url.pathExtension)) } done: {
                isApp ? "On its way. The watch asks before it installs it." : "On its way. It's in the watch's Downloads, Music or Gallery."
            }
        }
        .onChange(of: photo) { _, item in
            guard let item else { return }
            photo = nil
            status = "Sending…"
            Task {
                guard let data = try? await item.loadTransferable(type: Data.self) else {
                    status = "Couldn't open that photo."
                    return
                }
                report { try Sharing.send(file: data, name: "Photo.jpg", type: .image) } done: {
                    "On its way. It shows up in the watch's Gallery."
                }
            }
        }
    }

    private func report(_ send: () throws -> Void, done: () -> String) {
        do {
            try send()
            status = done()
        } catch let failure as Sharing.Failure {
            status = String(localized: failure.localizedStringResource)
        } catch {
            status = error.localizedDescription
        }
    }
}
