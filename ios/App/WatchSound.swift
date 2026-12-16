import SwiftUI

/// The watch's sound mode. The codes are sent: see Mode in WatchSound.kt.
enum WatchSoundMode: String, CaseIterable, Identifiable {
    case sound, vibrate, mute

    var id: Self { self }
    var title: LocalizedStringKey {
        switch self {
        case .sound: "Sound"
        case .vibrate: "Vibrate"
        case .mute: "Mute"
        }
    }
}

/// One of the watch's volumes, in the steps of its own stream.
struct WatchVolume: Equatable, Identifiable {
    enum Stream: String {
        case media, ring, alarm, call

        var title: String {
            switch self {
            case .media: "Media"
            case .ring: "Ringtone and Notifications"
            case .alarm: "Alarm"
            case .call: "Calls"
            }
        }

        var symbol: String {
            switch self {
            case .media: "music.note"
            case .ring: "bell.fill"
            case .alarm: "alarm.fill"
            case .call: "phone.fill"
            }
        }
    }

    var stream: Stream
    var level: Int, min: Int, max: Int
    var id: Stream { stream }
}

/// What the watch reported last. See WatchSound.kt for the messages.
struct WatchSoundState: Equatable {
    var mode: WatchSoundMode
    /// Do Not Disturb access, which Mute needs.
    var isMuteAllowed: Bool
    var volumes: [WatchVolume]
    /// Why the watch didn't do what was asked.
    var say: String?
}

extension WatchSoundState {
    init?(_ json: [String: Any]) {
        guard let mode = (json["mode"] as? String).flatMap(WatchSoundMode.init),
              let streams = json["streams"] as? [[Any]] else { return nil }
        var volumes: [WatchVolume] = []
        for entry in streams {
            // Anything that doesn't make sense is left out
            guard entry.count == 4, let stream = (entry[0] as? String).flatMap(WatchVolume.Stream.init),
                  let level = entry[1] as? Int, let min = entry[2] as? Int, let max = entry[3] as? Int,
                  min >= 0, max > min, max <= 1000, (min...max).contains(level),
                  !volumes.contains(where: { $0.stream == stream }) else { continue }
            volumes.append(WatchVolume(stream: stream, level: level, min: min, max: max))
        }
        let say = json["say"] as? String
        self.init(
            mode: mode, isMuteAllowed: json["allowed"] as? Bool ?? false, volumes: volumes,
            say: say?.isEmpty == false ? say : nil
        )
    }
}

/// The watch owns its sound settings: this shows what it reports, and asks it for changes.
@MainActor
final class WatchSoundModel: ObservableObject {
    /// Nil until the watch has said so.
    @Published private(set) var state: WatchSoundState?
    /// Asked, and nothing came back: most likely an older watch app.
    @Published private(set) var isUnanswered = false
    /// The watch's last refusal, until the next change.
    @Published private(set) var refusal: String?
    /// Asked for and not yet confirmed: shown meanwhile, so controls don't jump back.
    @Published private var wantedMode: WatchSoundMode?
    @Published private var wanted: [WatchVolume.Stream: Int] = [:]
    var send: ((Data) -> Bool)?

    /// At most this often while a slider moves: Bluetooth is slow.
    static let slidingGap: TimeInterval = 0.3
    private var slidSentAt = Date.distantPast
    private var sliding: WatchVolume.Stream?
    private var answerWait: Task<Void, Never>?
    private var confirmWait: Task<Void, Never>?
    private var lateSend: Task<Void, Never>?

    /// The page is on screen: the watch sends its state now, and at every change.
    func open() {
        refusal = nil
        isUnanswered = false
        _ = send?(Message.json("sounds?", ["on": true]))
        answerWait?.cancel()
        answerWait = Task { [weak self] in
            try? await Task.sleep(for: .seconds(5))
            guard !Task.isCancelled, let self else { return }
            // What was shown may be long out of date
            self.state = nil
            self.isUnanswered = true
        }
    }

    func close() {
        answerWait?.cancel()
        forgetWanted()
        sliding = nil
        _ = send?(Message.json("sounds?", ["on": false]))
    }

    func receive(_ json: [String: Any]) {
        guard let new = WatchSoundState(json) else { return }
        answerWait?.cancel()
        isUnanswered = false
        state = new
        if let say = new.say {
            refusal = say
            forgetWanted()
            return
        }
        if wantedMode == new.mode { wantedMode = nil }
        for volume in new.volumes where wanted[volume.stream] == volume.level && sliding != volume.stream {
            wanted[volume.stream] = nil
        }
    }

    var mode: WatchSoundMode { wantedMode ?? state?.mode ?? .sound }

    func level(of volume: WatchVolume) -> Int { wanted[volume.stream] ?? volume.level }

    func setMode(_ mode: WatchSoundMode) {
        refusal = nil
        guard send?(Message.json("sound", ["mode": mode.rawValue])) == true else { return }
        wantedMode = mode
        awaitConfirmation()
    }

    /// The slider moved, and is still held.
    func slide(_ volume: WatchVolume, to level: Int, now: Date = .now) {
        sliding = volume.stream
        guard level != self.level(of: volume) else { return }
        wanted[volume.stream] = level
        refusal = nil
        lateSend?.cancel()
        guard now.timeIntervalSince(slidSentAt) >= Self.slidingGap else {
            // Too soon: goes in a moment, also if the slider rests here without being let go
            lateSend = Task { [weak self] in
                try? await Task.sleep(for: .seconds(Self.slidingGap))
                guard !Task.isCancelled, let self, let level = self.wanted[volume.stream] else { return }
                self.slidSentAt = .now
                self.sendLevel(level, of: volume.stream)
            }
            return
        }
        slidSentAt = now
        sendLevel(level, of: volume.stream)
    }

    /// The slider was let go: the last value always goes.
    func release(_ volume: WatchVolume) {
        sliding = nil
        lateSend?.cancel()
        guard let level = wanted[volume.stream] else { return }
        sendLevel(level, of: volume.stream)
        awaitConfirmation()
    }

    private func sendLevel(_ level: Int, of stream: WatchVolume.Stream) {
        if send?(Message.json("sound", ["stream": stream.rawValue, "level": level])) != true {
            wanted[stream] = nil
        }
    }

    /// If the watch ends up somewhere else, show that after a moment.
    private func awaitConfirmation() {
        confirmWait?.cancel()
        confirmWait = Task { [weak self] in
            try? await Task.sleep(for: .seconds(3))
            guard !Task.isCancelled, let self, self.sliding == nil else { return }
            self.forgetWanted()
        }
    }

    private func forgetWanted() {
        confirmWait?.cancel()
        lateSend?.cancel()
        wantedMode = nil
        wanted = [:]
    }
}

/// The watch's sound mode and volumes.
struct WatchSoundView: View {
    @ObservedObject var sound: WatchSoundModel
    @ObservedObject var options: WatchOptionsModel
    @ObservedObject var notifications: WatchNotifications
    @Environment(\.dynamicTypeSize) private var typeSize
    @EnvironmentObject private var link: WatchLink
    @Environment(\.scenePhase) private var scenePhase

    var body: some View {
        ThemedList {
            if let state = sound.state {
                sections(state).disabled(!link.canTalk)
            } else {
                Text(note).foregroundStyle(.secondary)
            }
        }
        .navigationTitle("Sounds and Vibration")
        .navigationBarTitleDisplayMode(.inline)
        // Again when the watch or the app comes back
        .task(id: isWatching) {
            if isWatching {
                sound.open()
                options.ask()
                notifications.ask()
            } else { sound.close() }
        }
        .onDisappear { sound.close() }
    }

    private var isWatching: Bool { link.canTalk && scenePhase == .active }

    private var note: String {
        if !link.canTalk { return "Your watch isn't connected right now." }
        return sound.isUnanswered
            ? "Your watch didn't answer. Update Not Wearable on it to change its sound from here."
            : "Asking your watch…"
    }

    @ViewBuilder
    private func sections(_ state: WatchSoundState) -> some View {
        Section {
            let selection = Binding(get: { sound.mode }, set: { sound.setMode($0) })
            if typeSize.isAccessibilitySize {
                Picker("Sound Mode", selection: selection) {
                    ForEach(WatchSoundMode.allCases) { Text($0.title).tag($0) }
                }.pickerStyle(.inline)
            } else {
                Picker("Sound Mode", selection: selection) {
                    ForEach(WatchSoundMode.allCases) { Text($0.title).tag($0) }
                }.pickerStyle(.segmented)
            }
            if let refusal = sound.refusal {
                Text(refusal).font(.footnote).foregroundStyle(.red)
            }
        } header: {
            Text("Sound Mode")
        } footer: {
            if !state.isMuteAllowed {
                Text("For Mute, run install-watch.ps1 again, or allow Not Wearable under Do Not Disturb access on the watch.")
            }
        }
        if let settings = options.state {
            Section {
                Toggle("Vibrate for Notifications", isOn: options.binding(\.vibration, fallback: settings.vibration, group: .sound, field: "vibration"))
                patternPicker("Call Vibration", selection: options.binding(\.callPattern, fallback: settings.callPattern, group: .sound, field: "callPattern"))
                patternPicker("Notification Vibration", selection: options.binding(\.pattern, fallback: settings.pattern, group: .sound, field: "pattern"))
                    .disabled(!settings.vibration)
            } header: {
                Text("Vibration")
            } footer: {
                Text("Calls keep their own vibration pattern. Your watch previews a pattern when you choose it.")
            }
        } else if let pattern = notifications.rules?.pattern {
            Section("Vibration") {
                patternPicker("Notification Vibration", selection: Binding(
                    get: { notifications.rules?.pattern?.rawValue ?? pattern.rawValue },
                    set: { if let value = VibrationPattern(rawValue: $0) { notifications.setPattern(value) } }
                ))
            }
        }
        if !state.volumes.isEmpty {
            Section {
                ForEach(state.volumes) { volume in
                    VStack(alignment: .leading) {
                        Label(volume.stream.title, systemImage: volume.stream.symbol)
                        Slider(
                            value: Binding(
                                get: { Double(sound.level(of: volume)) },
                                set: { sound.slide(volume, to: Int($0.rounded())) }
                            ),
                            in: Double(volume.min)...Double(volume.max), step: 1
                        ) {
                            Text(volume.stream.title)
                        } onEditingChanged: { isHeld in
                            if !isHeld { sound.release(volume) }
                        }
                    }
                }
            } header: {
                Text("Volume")
            }
        }
        if let settings = options.state {
            Section {
                Picker("Notification Sound", selection: options.binding(\.tone, fallback: settings.tone, group: .sound, field: "tone")) {
                    if !settings.tones.contains(where: { $0.id == settings.tone }) {
                        Text("Unavailable on This Watch").tag(settings.tone)
                    }
                    ForEach(settings.tones) { Text($0.title).tag($0.id) }
                }
                .pickerStyle(.navigationLink)
            } footer: {
                Text("Choose from sounds on your watch for Not Wearable alerts.")
            }
        }
    }

    private func patternPicker(_ title: String, selection: Binding<String>) -> some View {
        Picker(title, selection: selection) {
            ForEach(VibrationPattern.allCases) { Text($0.title).tag($0.rawValue) }
        }
    }
}
