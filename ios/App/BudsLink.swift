import AVFAudio
import CoreBluetooth
import Foundation
import Combine
import UIKit

enum BudsError: LocalizedError {
    case disconnected, unsupported, busy, presetInterrupted, watchAway
    case watch(BudsRelay.Result)

    var errorDescription: String? {
        switch self {
        case .disconnected: "Connect your Galaxy Buds in Not Wearable first."
        case .unsupported: "This setting is unavailable for your Galaxy Buds."
        case .busy: "Bluetooth is busy. Try again in a moment."
        case .presetInterrupted: "Bluetooth could not finish sending the preset."
        case .watchAway: "Your watch didn’t answer. Open Not Wearable on it and try again."
        case .watch(let result): result.message
        }
    }
}

@MainActor
final class BudsLink: NSObject, ObservableObject {
    enum Link: String {
        case bluetoothOff = "Bluetooth is off"
        case notAllowed = "Bluetooth isn’t allowed"
        case searching = "Searching for Galaxy Buds…"
        case connecting = "Connecting…"
        case connected = "Connected"
        case batteryOnly = "Battery only"
        case disconnected = "Disconnected"
        case demo = "Demo"
    }

    struct Nearby: Identifiable {
        let id: UUID
        let label: String
        var name: String
        var model: BudsModel
        var systemConnected = false
        var connectable: Bool?
        var seen = Date()
    }

    struct Volume: Equatable {
        let level: Int
        let muted: Bool
        let counter: UInt8

        init?(_ data: Data) {
            let bytes = [UInt8](data)
            guard bytes.count == 3, bytes[1] <= 1 else { return nil }
            level = Int(bytes[0])
            muted = bytes[1] == 1
            counter = bytes[2]
        }

        var percent: Int { Int((Double(level) * 100 / 255).rounded()) }

        func request(percent: Int) -> Data {
            Data([0x04, counter, UInt8((Double(percent) * 255 / 100).rounded())])
        }
    }

    private struct Pair: Codable {
        var ids: Set<UUID>
        var name: String
        var model: BudsModel
        var key: Data?
        /// The broadcast’s model and colour number. With the key, the watch tells this pair from others.
        var color: Int?
        var settings: [String: BudsCommand] = [:]
        var needsFindStop = false
    }

    private final class Candidate {
        var peripheral: CBPeripheral
        var ad: BudsAdvertisement?
        var retry = BudsRetry()
        var lastConnectable: Date?
        var returnedAfterSilence = false
        var loggedAdvertisement: String?

        init(_ peripheral: CBPeripheral) { self.peripheral = peripheral }
    }

    private final class Probe {
        let peripheral: CBPeripheral
        let started = Date()
        var deadline: Date
        var waitingForChannel = true
        var channel: CBCharacteristic?
        var model: BudsModel?
        var waitingForModel = false
        var modelDeadline = Date.distantFuture
        var firmware: String?
        var batteryCharacteristics: [CBCharacteristic] = []
        var batteryRoles: [ObjectIdentifier: BudsBatteryRole] = [:]
        var battery: [BudsBatteryRole: Int] = [:]
        var volumeState: CBCharacteristic?
        var volumeControl: CBCharacteristic?
        var volume: Volume?

        init(_ peripheral: CBPeripheral, deadline: Date) {
            self.peripheral = peripheral
            self.deadline = deadline
        }
    }

    private struct Write {
        let command: BudsCommand
        var frames: [Data]
        var started = false
        var presetID: UUID?
    }

    /// Settings on their way to the earbuds through the watch.
    private struct Relay {
        let commands: [BudsCommand]
        let pair: Data
        var finished: ((Result<Void, BudsError>) -> Void)?
        var timeout: Task<Void, Never>?
    }

    static let shared: BudsLink = {
        #if DEBUG
        if Demo.isOn { return Demo.buds }
        #endif
        return BudsLink()
    }()

    @Published private(set) var link: Link = .searching
    @Published private(set) var nearby: [Nearby] = []
    @Published private(set) var battery: [BudsBatteryRole: Int] = [:]
    @Published private(set) var volume: Volume?
    @Published private(set) var canSetVolume = false
    @Published private(set) var firmware: String?
    @Published private(set) var model: BudsModel = .unknown
    @Published private(set) var sent: [String: BudsCommand] = [:]
    @Published private(set) var sentNotice: String?
    @Published private(set) var finding = false
    @Published private(set) var findStartPending = false
    @Published private(set) var findStopPending = false
    @Published private(set) var log: [String] = []
    @Published private(set) var watchState: BudsWatchMessage.State?
    @Published private(set) var watchTarget: BudsWatchTarget?
    /// The watch app is connected and can pass settings on.
    @Published private(set) var watchCanSend = false
    var sendToWatch: ((Data) -> Bool)?

    private static let channelService = CBUUID(string: "A7A473E9-19C6-491B-AEA6-7EA92B8F043A")
    private static let writeID = CBUUID(string: "A7A48311-19C6-491B-AEA6-7EA92B8F043A")
    private static let notifyID = CBUUID(string: "A7A48322-19C6-491B-AEA6-7EA92B8F043A")
    private static let batteryService = CBUUID(string: "180F")
    private static let batteryID = CBUUID(string: "2A19")
    private static let presentationID = CBUUID(string: "2904")
    private static let infoService = CBUUID(string: "180A")
    private static let modelID = CBUUID(string: "2A24")
    private static let firmwareID = CBUUID(string: "2A26")
    private static let volumeService = CBUUID(string: "1844")
    private static let volumeStateID = CBUUID(string: "2B7D")
    private static let volumeControlID = CBUUID(string: "2B7E")
    private static let services = [channelService, batteryService, infoService, volumeService]
    /// LE Audio: each earbud announces these, also when it has no name in a list.
    private static let audioServices = ["184E", "184F", "1846", "1850"].map { CBUUID(string: $0) }
    private static let pairPreference = "buds.selectedPair"
    private static let watchPreference = "buds.watchPassesSettingsOn"

    private var central: CBCentralManager?
    private var pair: Pair?
    private var candidates: [UUID: Candidate] = [:]
    private var systemConnectedIDs: Set<UUID> = []
    private var heard: Set<UUID> = []
    private var heardAudio: Set<UUID> = []
    private var loggedConnected: String?
    private var identityLabels: [UUID: String] = [:]
    private var probes: [UUID: Probe] = [:]
    private var retiring: [UUID: Date] = [:]
    private var active: UUID?
    private var activeSince: Date?
    private var hasBeenConnected = false
    private var foreground = false
    private var watchListening = false
    private var watchSession = UUID().uuidString
    private var intentWaiters = 0
    private var selectionGeneration = 0
    private var maintainingConnection: Bool {
        foreground || intentWaiters > 0 || (watchListening && hasPair)
    }
    private var wasConnected = false
    private var connectionGeneration = 0
    private var lastPlaceReport = Date.distantPast
    private var presetWriteID: UUID?
    private var presetWriteComplete = false
    private let activity = BudsLiveActivity()
    let tools: BudsTools
    let place: WatchPlaceKeeper
    private var heartbeat: Task<Void, Never>?
    private var lastRefresh = Date.distantPast
    private var advertisedBattery: (values: [BudsBatteryRole: Int], date: Date)?
    private var writes: [Write] = []
    private var relays: [String: Relay] = [:]
    private var lastWatchStop = Date.distantPast
    private var watchStops = 0
    private var heartbeatSeconds = 0
    private var findTimer: Task<Void, Never>?
    private var pendingVolume: Int?
    private var volumeWriting = false
    private var refreshingVolume = false
    private let demo: Bool

    var name: String { pair?.name ?? model.name }
    var hasPair: Bool { pair != nil }
    /// The battery comes from a broadcast, and nothing is connected that could take commands.
    var needsConnection: Bool { hasPair && !demo && !isConnected && !usesWatch && (link == .batteryOnly || link == .disconnected) }
    var isConnected: Bool { demo || activeProbe?.peripheral.state == .connected }
    var canControl: Bool { isDirect || usesWatch }
    private var isDirect: Bool { (link == .connected || link == .demo) && !model.hasLimitedProfile }
    /// The iPhone has no link that takes settings, so the watch sends them. iPhone 17 and newer can’t see
    /// the earbuds’ settings entry at all: developer.apple.com/forums/thread/855997
    var usesWatch: Bool {
        !demo && link != .connected && watchCanSend && pair?.key != nil && pair?.color != nil && !model.hasLimitedProfile
    }
    /// The watch could help, but the broadcast that names this pair hasn’t been heard yet.
    var needsBroadcast: Bool { !demo && hasPair && link != .connected && watchCanSend && (pair?.key == nil || pair?.color == nil) }
    var status: String { usesWatch ? "Controlled through your watch" : link.rawValue }
    var wasSentNoise: BudsNoise? {
        guard case let .noise(mode) = sent["noise"] else { return nil }
        return mode
    }

    /// Compose another edit to a shared payload while the previous one is queued.
    /// Display settings from sent so the UI reflects completed writes.
    func settingForEdit(_ key: String) -> BudsCommand? {
        writes.last { $0.command.key == key }?.command ?? sent[key]
    }

    init(demo: Bool = false, demoBattery: [BudsBatteryRole: Int] = [:], demoSettings: [BudsCommand] = [],
         demoPresets: [BudsPreset] = [], demoHistory: [BudsBatterySample] = []) {
        self.demo = demo
        tools = BudsTools(demo: demo, presets: demoPresets, samples: demoHistory)
        let placeFile = URL.applicationSupportDirectory.appending(path: "buds-place.json")
        place = WatchPlaceKeeper(store: WatchPlaceStore(file: placeFile), preference: "buds.place", demo: demo)
        super.init()
        place.isWatchNear = { [weak self] in self?.isConnected == true }
        if demo {
            model = .buds4Pro
            link = .demo
            battery = demoBattery
            for setting in demoSettings where !setting.messages(for: model).isEmpty {
                sent[setting.key] = setting
            }
            return
        }
        pair = UserDefaults.standard.data(forKey: Self.pairPreference)
            .flatMap { try? JSONDecoder().decode(Pair.self, from: $0) }
        model = pair?.model ?? .unknown
        sent = pair?.settings ?? [:]
        findStopPending = pair?.needsFindStop == true
        publishWatchState()
    }

    func registerActions() {
        if !demo { activity.removeLeftovers() }
        BudsActions.showBattery = { [weak self] in
            guard let self else { throw BudsActionError.disconnected }
            try await self.showBatteryActivity()
        }
        BudsActions.setNoise = { [weak self] mode in
            guard let self else { throw BudsActionError.disconnected }
            try await self.runNoiseIntent(mode)
        }
    }

    func open() {
        guard !demo else { return }
        foreground = true
        tools.pruneHistory()
        startCentral()
    }

    /// Keep looking for the saved pair while the watch is listening, including when iOS wakes us.
    func setWatchListening(_ on: Bool) {
        guard !demo, watchListening != on else { return }
        watchListening = on
        updateWatchRoute()
        if on && hasPair {
            startCentral()
        } else {
            stopIdleWork()
        }
    }

    /// The watch app says whether it can pass settings on. Remembered, so a shortcut needn’t wait for it.
    func setWatchPassesOn(_ on: Bool) {
        guard !demo else { return }
        UserDefaults.standard.set(on, forKey: Self.watchPreference)
        updateWatchRoute()
    }

    private func updateWatchRoute() {
        let on = watchListening && UserDefaults.standard.bool(forKey: Self.watchPreference)
        guard watchCanSend != on else { return }
        watchCanSend = on
        note(on ? "The watch can pass settings on" : "The watch is away")
        if on {
            stopFindingThroughWatch()
        } else {
            for id in Array(relays.keys) { failRelay(id, .watchAway, keeping: false) }
        }
    }

    private func startCentral() {
        if central == nil {
            central = CBCentralManager(delegate: self, queue: .main, options: [CBCentralManagerOptionShowPowerAlertKey: false])
        } else {
            resume()
        }
    }

    func wentToBackground() {
        guard foreground else { return }
        stopFinding()
        foreground = false
        if central?.state == .poweredOn { central?.stopScan() }
        writes.removeAll { $0.command != .find(false) && $0.presetID == nil }
        pendingVolume = nil
        stopIdleWork()
        // Goes on slowly while the watch listens
        if maintainingConnection { resume() }
    }

    private func stopIdleWork(connectionTimedOut: Bool = false) {
        guard !maintainingConnection else { return }
        heartbeat?.cancel()
        heartbeat = nil
        for id in Array(probes.keys) where id != active {
            if connectionTimedOut { failed(id) }
            retire(id)
        }
        updateLink()
    }

    private func withIntentConnection<T>(battery requiresBattery: Bool = false,
                                         operation: () async throws -> T) async throws -> T {
        guard pair != nil || demo else { throw BudsActionError.noPair }
        let deadline = ContinuousClock.now + .seconds(10)
        let selection = selectionGeneration
        var connectionTimedOut = false
        intentWaiters += 1
        defer {
            intentWaiters -= 1
            stopIdleWork(connectionTimedOut: connectionTimedOut)
        }
        if !demo { startCentral() }
        while selection == selectionGeneration, !readyForIntent(requiresBattery: requiresBattery) {
            guard ContinuousClock.now < deadline else {
                connectionTimedOut = !isConnected
                if requiresBattery { throw BudsActionError.noBattery }
                if isConnected { throw BudsError.unsupported }
                throw BudsActionError.disconnected
            }
            if link == .bluetoothOff || link == .notAllowed { throw BudsActionError.disconnected }
            try await Task.sleep(for: .milliseconds(100))
        }
        guard selection == selectionGeneration else { throw BudsActionError.disconnected }
        try Task.checkCancellation()
        return try await operation()
    }

    private func readyForIntent(requiresBattery: Bool) -> Bool {
        if requiresBattery { return isConnected && !battery.isEmpty }
        return demo || usesWatch || (isConnected && link == .connected)
    }

    private func showBatteryActivity() async throws {
        guard !demo else { return }
        try await withIntentConnection(battery: true) {
            let generation = connectionGeneration
            try await activity.start(name: name, fromIntent: true, duration: tools.duration) {
                self.activityState(for: generation)
            }
        }
    }

    func runNoiseIntent(_ mode: BudsNoise?) async throws {
        try await withIntentConnection {
            if usesWatch { try await relayAndWait([.noise(try next(mode))], slot: "noise") } else { try shortcut(mode) }
        }
    }

    func setActivityDuration(_ duration: BudsTools.ActivityDuration) {
        tools.duration = duration
        activity.setDuration(duration)
    }

    func setLastPlace(_ on: Bool) {
        place.set(on: on)
        if on { place.watchIs(.connected) }
    }

    func refresh() {
        guard !demo else { return }
        for candidate in candidates.values {
            candidate.retry = BudsRetry()
            candidate.returnedAfterSilence = false
        }
        open()
    }

    func isSelected(_ id: UUID) -> Bool { pair?.ids.contains(id) == true }

    func choose(_ device: Nearby, additional: Bool = false) {
        guard let candidate = candidates[device.id] else { return }
        if !additional {
            if isSelected(device.id) { refresh(); return }
            forget()
            pair = Pair(ids: [device.id], name: device.name, model: device.model)
            selectionGeneration += 1
            model = device.model
        } else {
            guard pair != nil else { return }
            if let key = pair?.key, let other = candidate.ad?.pairKey, key != other {
                note("Skipped \(device.label): its broadcast belongs to another pair")
                sentNotice = "That identity belongs to a different pair."
                return
            }
            pair?.ids.insert(device.id)
        }
        storePair()
        publishWatchState()
        tools.updateSnapshot(name: name, noise: wasSentNoise)
        note("Selected \(device.label)\(additional ? " as an additional identity" : "")")
        if let ad = candidate.ad { useAdvertisement(ad, from: device.id, at: device.seen) }
        refresh()
    }

    func forget() {
        guard pair != nil else { return }
        stopFinding()
        if pair?.needsFindStop == true { note("Find stop could not be sent before forgetting") }
        for id in Array(probes.keys) { retire(id) }
        clearActive()
        pair = nil
        selectionGeneration += 1
        tools.resetPair()
        place.forgetPlace()
        storePair()
        model = .unknown
        sent = [:]
        advertisedBattery = nil
        battery = [:]
        findStopPending = false
        hasBeenConnected = false
        sentNotice = nil
        note("Forgot the selected Galaxy Buds")
        updateLink()
    }

    /// A watch tap is for this Buds connection only. Hand off its single frame immediately.
    func sendFromWatch(_ change: BudsWatchMessage.Change, session: String) throws {
        guard hasPair, session == watchSession, let probe = activeProbe, probe.peripheral.state == .connected else {
            throw BudsError.disconnected
        }
        guard isDirect, let target = probe.channel else { throw BudsError.unsupported }
        let command: BudsCommand
        switch change {
        case .mode(let code):
            guard let raw = UInt8(exactly: code), let mode = BudsNoise(rawValue: raw) else { throw BudsError.unsupported }
            command = .noise(mode)
        case .level(let level):
            guard wasSentNoise == .ambient, (1...5).contains(level) else { throw BudsError.unsupported }
            command = .ambientLevel(level - 1)
        }
        let frames = try frames(for: command)
        let peripheral = probe.peripheral
        guard frames.count == 1, let frame = frames.first else { throw BudsError.unsupported }
        guard peripheral.canSendWriteWithoutResponse, writes.isEmpty, !findStopPending else { throw BudsError.busy }
        peripheral.writeValue(frame, for: target, type: .withoutResponse)
        noteFrame(frame, to: peripheral, channel: "Samsung")
        record(command, notice: "Command sent")
    }

    /// Shortcuts report success only after the noise frame has been handed to CoreBluetooth.
    func shortcut(_ mode: BudsNoise?) throws {
        if demo {
            try send(.noise(mode ?? (wasSentNoise == .anc ? .ambient : .anc)))
            return
        }
        guard link == .connected, let probe = activeProbe, probe.peripheral.state == .connected else {
            throw BudsError.disconnected
        }
        guard probe.peripheral.canSendWriteWithoutResponse, writes.isEmpty, !findStopPending else {
            throw BudsError.busy
        }
        try send(.noise(next(mode)))
    }

    private func next(_ mode: BudsNoise?) throws -> BudsNoise {
        if mode == nil, !Set([BudsNoise.anc, .ambient]).isSubset(of: Set(model.noiseModes)) {
            throw BudsError.unsupported
        }
        return mode ?? (wasSentNoise == .anc ? .ambient : .anc)
    }

    func send(_ command: BudsCommand) throws {
        if usesWatch {
            try relay([command], slot: command.key)
            return
        }
        let frames = try frames(for: command)
        if demo {
            record(command, notice: "Demo setting")
            return
        }
        if let index = writes.lastIndex(where: { !$0.started && $0.presetID == nil && $0.command.key == command.key }) {
            writes[index] = Write(command: command, frames: frames)
        } else {
            writes.append(Write(command: command, frames: frames))
        }
        flushWrites()
    }

    private func frames(for command: BudsCommand) throws -> [Data] {
        guard link == .connected || demo else { throw BudsError.disconnected }
        let messages = command.messages(for: model)
        guard !messages.isEmpty else { throw BudsError.unsupported }
        let frames = messages.map { $0.frame(legacy: model == .buds) }
        if !demo {
            guard let probe = activeProbe, probe.peripheral.state == .connected else { throw BudsError.disconnected }
            guard frames.allSatisfy({ $0.count <= probe.peripheral.maximumWriteValueLength(for: .withoutResponse) }) else {
                note("Frame exceeds this link’s write size")
                throw BudsError.unsupported
            }
        }
        return frames
    }

    func applyPresetIntent(_ id: UUID) async throws {
        guard tools.presetList.presets.contains(where: { $0.id == id }) else { throw BudsActionError.missingPreset }
        try await withIntentConnection {
            guard let preset = tools.presetList.presets.first(where: { $0.id == id }) else {
                throw BudsActionError.missingPreset
            }
            try await applyPreset(preset)
        }
    }

    func applyPreset(_ preset: BudsPreset) async throws {
        guard link == .connected || demo || usesWatch else { throw BudsActionError.disconnected }
        let commands = try preset.commands(for: model)
        if usesWatch {
            try await relayAndWait(commands, slot: "preset")
            return
        }
        if demo {
            for command in commands { try send(command) }
            return
        }
        guard presetWriteID == nil, writes.isEmpty, !findStopPending else { throw BudsError.busy }
        let id = UUID()
        let batch = try commands.map { command in
            Write(command: command, frames: try frames(for: command), presetID: id)
        }
        presetWriteID = id
        presetWriteComplete = false
        defer {
            writes.removeAll { $0.presetID == id }
            presetWriteID = nil
        }
        writes.append(contentsOf: batch)
        flushWrites()
        let deadline = ContinuousClock.now + .seconds(3)
        while !presetWriteComplete {
            guard isConnected else { throw BudsActionError.disconnected }
            guard writes.contains(where: { $0.presetID == id }), ContinuousClock.now < deadline else {
                throw BudsError.presetInterrupted
            }
            try await Task.sleep(for: .milliseconds(100))
        }
    }

    func submit(_ command: BudsCommand) {
        do { try send(command) }
        catch { sentNotice = error.localizedDescription }
    }

    func setVolume(_ percent: Int) {
        guard canSetVolume, (0...100).contains(percent) else { return }
        pendingVolume = percent
        flushVolume()
    }

    func startFinding() throws {
        guard !finding, !findStartPending, !findStopPending else { return }
        try send(.find(true))
        findStartPending = !finding
    }

    func stopFinding() {
        findTimer?.cancel()
        findTimer = nil
        writes.removeAll { $0.command == .find(true) }
        findStartPending = false
        guard finding || pair?.needsFindStop == true else { return }
        finding = false
        findStopPending = !demo
        if demo { record(.find(false), notice: "Demo stop"); return }
        flushWrites()
        lastWatchStop = .distantPast
        watchStops = 0
        stopFindingThroughWatch()
    }

    // MARK: Through the watch

    private func relay(_ commands: [BudsCommand], slot: String,
                       finished: ((Result<Void, BudsError>) -> Void)? = nil) throws {
        guard let key = pair?.key, let color = pair?.color else { throw BudsError.disconnected }
        let frames = commands.map { BudsRelay.frames($0, for: model) }
        guard frames.allSatisfy({ !$0.isEmpty }) else { throw BudsError.unsupported }
        let id = UUID().uuidString
        let request = BudsRelay.request(id: id, pair: key, color: color, slot: slot, frames: Array(frames.joined()))
        guard sendToWatch?(request) == true else { throw BudsError.watchAway }
        note("To the watch: \(slot) \(frames.joined().joined(separator: " "))")
        if commands == [.find(true)] {
            pair?.needsFindStop = true
            storePair()
        }
        // Shown at once, and taken back if it doesn’t arrive
        for command in commands where command.key != "find" { sent[command.key] = command }
        sentNotice = "Sending through your watch…"
        let timeout = Task { [weak self] in
            try? await Task.sleep(for: .seconds(25))
            guard !Task.isCancelled else { return }
            self?.failRelay(id, .watchAway, keeping: true)
        }
        relays[id] = Relay(commands: commands, pair: key, finished: finished, timeout: timeout)
    }

    private func relayAndWait(_ commands: [BudsCommand], slot: String) async throws {
        try await withCheckedThrowingContinuation { (continuation: CheckedContinuation<Void, Error>) in
            do {
                try relay(commands, slot: slot) { continuation.resume(with: $0.mapError { $0 as Error }) }
            } catch {
                continuation.resume(throwing: error)
            }
        }
    }

    func watchFinished(id: String, code: String) {
        guard let relay = relays[id] else { return }
        let result = BudsRelay.Result(rawValue: code) ?? .noLink
        note("The watch answered: \(code)")
        guard result == .sent || result == .replaced else {
            failRelay(id, .watch(result), keeping: false)
            return
        }
        relays.removeValue(forKey: id)
        relay.timeout?.cancel()
        if result == .sent, relay.pair == pair?.key {
            for command in relay.commands {
                // Stopped meanwhile: the stop is on its way
                if command == .find(true), !findStartPending { continue }
                record(command, notice: result.message)
            }
        }
        relay.finished?(.success(()))
    }

    /// A late answer still counts, so a relay that only took too long is kept.
    private func failRelay(_ id: String, _ error: BudsError, keeping: Bool) {
        guard let relay = relays[id] else { return }
        relay.timeout?.cancel()
        relays[id] = keeping ? Relay(commands: relay.commands, pair: relay.pair) : nil
        relay.finished?(.failure(error))
        guard relay.pair == pair?.key else { return }
        for command in relay.commands where command.key != "find" {
            let isWaiting = relays.contains { $0.key != id && $0.value.timeout != nil && $0.value.commands.contains { $0.key == command.key } }
            if !isWaiting { sent[command.key] = pair?.settings[command.key] }
        }
        if relay.commands == [.find(true)], findStartPending {
            findStartPending = false
            if case .watch(let result) = error, result.neverArrived {
                pair?.needsFindStop = false
                storePair()
            } else {
                stopFinding()
            }
        }
        sentNotice = error.localizedDescription
        publishWatchState()
    }

    private func stopFindingThroughWatch() {
        guard usesWatch, pair?.needsFindStop == true, !finding, !findStartPending, -lastWatchStop.timeIntervalSinceNow > 6 else { return }
        // Back in their case, they have stopped by themselves and can't be reached
        guard watchStops < 5 else {
            pair?.needsFindStop = false
            findStopPending = false
            storePair()
            return
        }
        watchStops += 1
        lastWatchStop = .now
        try? relay([.find(false)], slot: "find")
    }

    /// The watch changed a setting by itself.
    func watchSent(control: String, option: Int) {
        guard hasPair, let command = BudsWatchControl.command(id: control, option: option, for: model), command.key != "find" else { return }
        record(command, notice: "Changed on your watch")
    }

    /// The watch asks this iPhone, as it has the link to the earbuds.
    func sendForWatch(control: String, option: Int) throws {
        guard isDirect, !demo, let command = BudsWatchControl.command(id: control, option: option, for: model) else {
            throw BudsError.disconnected
        }
        switch command {
        case .find(true): try startFinding()
        case .find(false): stopFinding()
        default: try send(command)
        }
    }

    var diagnostics: String {
        let info = Bundle.main.infoDictionary
        let version = "\(info?["CFBundleShortVersionString"] ?? "") (\(info?["CFBundleVersion"] ?? ""))"
        return ([
            "Not Wearable Galaxy Buds Diagnostics", "\(model.name) \(model.rawValue) · \(link.rawValue)",
            "App \(version) · iOS \(UIDevice.current.systemVersion)",
            "Through the watch: \(usesWatch ? "yes" : watchCanSend ? "possible" : "no") · pair known \(pair?.key != nil && pair?.color != nil ? "yes" : "no")", "Sound now: \(Self.audioRoute)",
            "Bluetooth LE devices heard: \(heard.count) · unnamed LE Audio: \(heardAudio.count)"
        ] + log).joined(separator: "\n")
    }

    /// How the sound leaves the iPhone. Classic carries sound but gives apps no way to send settings.
    private static var audioRoute: String {
        AVAudioSession.sharedInstance().currentRoute.outputs.map { output in
            let kind = switch output.portType {
            case .bluetoothA2DP, .bluetoothHFP: "Bluetooth Classic"
            case .bluetoothLE: "Bluetooth LE"
            case .builtInSpeaker, .builtInReceiver: "iPhone"
            default: "other"
            }
            let model = BudsModel.detect(name: output.portName)
            return model == .unknown ? kind : "\(kind), \(model.name)"
        }.joined(separator: " + ")
    }

    private var activeProbe: Probe? { active.flatMap { probes[$0] } }

    private func storePair() {
        guard !demo else { return }
        UserDefaults.standard.set(pair.flatMap { try? JSONEncoder().encode($0) }, forKey: Self.pairPreference)
    }

    private func note(_ line: String) {
        log.append("[\(Date().formatted(date: .omitted, time: .standard))] \(line)")
        if log.count > 250 { log.removeFirst(log.count - 250) }
    }

    private func label(_ id: UUID) -> String {
        if let label = identityLabels[id] { return label }
        let label = "Identity \(identityLabels.count + 1)"
        identityLabels[id] = label
        return label
    }

    private func noteError(_ error: Error?, _ action: String, _ p: CBPeripheral) {
        guard let error else { return }
        let value = error as NSError
        let domain = value.domain == CBATTErrorDomain ? "ATT" : value.domain == CBErrorDomain ? "Bluetooth" : "Other"
        note("\(label(p.identifier)) \(action): \(domain) error \(value.code)")
    }

    private func noteFrame(_ data: Data, to p: CBPeripheral, channel: String) {
        let hex = data.map { String(format: "%02X", $0) }.joined(separator: " ")
        note("\(label(p.identifier)) sent \(channel) \(hex)")
    }

    private func resume() {
        guard maintainingConnection, let central, central.state == .poweredOn else { return }
        collectConnected()
        if let ids = pair?.ids {
            for p in central.retrievePeripherals(withIdentifiers: Array(ids)) {
                if let item = candidates[p.identifier] {
                    if probes[p.identifier] == nil && retiring[p.identifier] == nil { item.peripheral = p }
                } else {
                    candidates[p.identifier] = Candidate(p)
                    note("\(label(p.identifier)) remembered; connectability unknown")
                }
            }
        }
        tryCandidates(at: .now)
        // iOS then says when the Buds connect, such as when the case opens.
        central.registerForConnectionEvents(options: [.serviceUUIDs: [Self.channelService, Self.batteryService, Self.volumeService] + Self.audioServices])
        if foreground && !central.isScanning {
            // Name-only and nonconnectable battery broadcasts are missed by a service filter.
            central.scanForPeripherals(withServices: nil, options: [CBCentralManagerScanOptionAllowDuplicatesKey: true])
        }
        updateLink()
        // In the background iOS itself waits for the earbuds: looking more often would only cost battery
        let seconds = foreground || intentWaiters > 0 ? 2 : 20
        if heartbeatSeconds != seconds {
            heartbeat?.cancel()
            heartbeat = nil
        }
        guard heartbeat == nil else { return }
        heartbeatSeconds = seconds
        heartbeat = Task { [weak self] in
            while !Task.isCancelled {
                try? await Task.sleep(for: .seconds(seconds))
                guard !Task.isCancelled, let self else { return }
                self.tick()
            }
        }
    }

    private func collectConnected() {
        guard let central else { return }
        let throughSamsung = central.retrieveConnectedPeripherals(withServices: [Self.channelService])
        let others = central.retrieveConnectedPeripherals(withServices: [Self.batteryService, Self.volumeService] + Self.audioServices)
        let summary = "\(throughSamsung.count) with Samsung channel, \(others.filter { BudsModel.detect(name: $0.name) != .unknown }.count) other Buds"
        if loggedConnected != summary {
            loggedConnected = summary
            note("Connected to this iPhone over Bluetooth LE: \(summary)")
        }
        adoptConnected(throughSamsung + others)
        let connectedIDs = Set((throughSamsung + others).map(\.identifier))
        // The saved pair can return to iOS without a background advertisement.
        for id in connectedIDs.subtracting(systemConnectedIDs) where isSelected(id) {
            if let candidate = candidates[id], candidate.retry.exhausted {
                candidate.retry = BudsRetry()
                candidate.returnedAfterSilence = false
            }
        }
        systemConnectedIDs = connectedIDs
        for p in throughSamsung where foreground || isSelected(p.identifier) {
            saveNearby(p, name: p.name, model: BudsModel.detect(name: p.name), connected: true)
        }
        let samsungIDs = Set(throughSamsung.map(\.identifier))
        for p in others where !samsungIDs.contains(p.identifier) && (foreground || isSelected(p.identifier)) {
            let detected = BudsModel.detect(name: p.name)
            guard detected != .unknown || isSelected(p.identifier) else { continue }
            saveNearby(p, name: p.name, model: detected, connected: true)
        }
    }

    /// The entry that broadcasts the battery often can't be connected to. Buds of the same model that
    /// are connected to this iPhone are the owner's, so use them without asking. Ones that only
    /// advertise may be a stranger's: those stay a choice in Manage Earbuds.
    private func adoptConnected(_ connected: [CBPeripheral]) {
        guard let pair, pair.model != .unknown else { return }
        for p in connected where !isSelected(p.identifier) && BudsModel.detect(name: p.name) == pair.model {
            if let key = pair.key, let other = candidates[p.identifier]?.ad?.pairKey, key != other { continue }
            self.pair?.ids.insert(p.identifier)
            note("\(label(p.identifier)) is connected to this iPhone; using it for the selected pair")
            storePair()
        }
    }

    private func saveNearby(_ p: CBPeripheral, name: String?, model detected: BudsModel, connected: Bool = false,
                            connectable: Bool? = nil, ad: BudsAdvertisement? = nil, services: [CBUUID] = []) {
        let id = p.identifier
        let now = Date()
        let existing = nearby.firstIndex { $0.id == id }
        var info = existing.map { nearby[$0] } ?? Nearby(id: id, label: label(id), name: name ?? detected.name, model: detected)
        let item = candidates[id] ?? Candidate(p)
        candidates[id] = item
        if probes[id] == nil && retiring[id] == nil { item.peripheral = p }
        if let ad { item.ad = ad }
        if connectable == true {
            // A fresh appearance after silence gives the reopened case another bounded set of attempts.
            if item.retry.exhausted, item.lastConnectable.map({ now.timeIntervalSince($0) > 35 }) ?? true {
                item.returnedAfterSilence = true
            }
            item.lastConnectable = now
        }
        let serviceList = services.map(\.uuidString).sorted().joined(separator: ", ")
        let advertisement = connected ? "present in iOS connected list" :
            "advertised; connectable \(connectable.map { $0 ? "yes" : "no" } ?? "unknown"); services \(serviceList.isEmpty ? "none advertised" : serviceList)"
        if existing == nil || (connected && !info.systemConnected) || (!connected && item.loggedAdvertisement != advertisement) {
            note("\(info.label) \(detected.name) \(advertisement)")
        }
        if !connected { item.loggedAdvertisement = advertisement }
        let updateRow = existing == nil || now.timeIntervalSince(info.seen) >= 2 ||
            (connectable != nil && connectable != info.connectable) || (connected && !info.systemConnected)
        info.seen = now
        if let name, !name.isEmpty { info.name = name }
        if detected != .unknown { info.model = detected }
        if connected { info.systemConnected = true }
        if let connectable { info.connectable = connectable }
        if let existing {
            if updateRow { nearby[existing] = info }
        } else {
            nearby.append(info)
        }
        if let ad { useAdvertisement(ad, from: id, at: now) }
    }

    private func useAdvertisement(_ ad: BudsAdvertisement, from id: UUID, at now: Date) {
        if let key = pair?.key, key == ad.pairKey, !isSelected(id) {
            pair?.ids.insert(id)
            storePair()
            note("Matched \(label(id)) to the selected pair’s broadcast")
        }
        guard isSelected(id), let key = ad.pairKey else { return }
        if key == pair?.key, pair?.color != ad.color {
            pair?.color = ad.color
            storePair()
        }
        if pair?.key == nil {
            pair?.key = key
            pair?.color = ad.color
            if pair?.model == .unknown {
                let detected = BudsModel.detect(color: ad.color)
                pair?.model = detected
                model = detected
            }
            storePair()
            // The broadcast identity may have been found before the one the user picked.
            for (other, candidate) in candidates where other != id && candidate.ad?.pairKey == key {
                if !isSelected(other) {
                    pair?.ids.insert(other)
                    note("Matched \(label(other)) to the selected pair’s broadcast")
                }
            }
            storePair()
        }
        guard key == pair?.key else { return }
        advertisedBattery = (ad.battery, now)
        publishTelemetry(batteryReport: !ad.battery.isEmpty)
    }

    private func tick() {
        guard maintainingConnection, central?.state == .poweredOn else { return }
        let now = Date()
        // A timed-out connection may reach Disconnected without delivering its cancellation callback.
        for (id, cancelled) in retiring where now.timeIntervalSince(cancelled) > 4 && candidates[id]?.peripheral.state == .disconnected {
            retiring.removeValue(forKey: id)
        }
        for (id, probe) in probes where now >= probe.deadline && probe.waitingForChannel {
            note("\(label(id)) connection or channel discovery timed out")
            failed(id)
            retire(id)
        }
        promote(at: now)
        if now.timeIntervalSince(lastRefresh) >= 12 {
            lastRefresh = now
            collectConnected()
            if let probe = activeProbe {
                for c in probe.batteryCharacteristics where c.properties.contains(.read) {
                    probe.peripheral.readValue(for: c)
                }
            }
            // Rows can go away after the broadcasts stop while remembered identities stay available.
            let old = nearby.filter { !isSelected($0.id) && now.timeIntervalSince($0.seen) > 40 }
            for device in old { candidates.removeValue(forKey: device.id) }
            if !old.isEmpty {
                let ids = Set(old.map(\.id))
                nearby.removeAll { ids.contains($0.id) }
            }
        }
        publishTelemetry()
        stopFindingThroughWatch()
        tryCandidates(at: now)
        updateLink()
    }

    private func tryCandidates(at now: Date) {
        guard maintainingConnection, let central, central.state == .poweredOn, activeProbe?.channel == nil, let ids = pair?.ids else { return }
        let order = nearby.filter { $0.systemConnected }.map(\.id) + Array(ids)
        for id in order {
            guard ids.contains(id), let item = candidates[id], probes[id] == nil, retiring[id] == nil else { continue }
            if item.returnedAfterSilence && now >= item.retry.next {
                item.retry = BudsRetry()
                item.returnedAfterSilence = false
            }
            guard item.retry.allows(at: now) else { continue }
            let p = item.peripheral
            guard p.state != .disconnecting else { continue }
            // An earbud can go minutes between connectable broadcasts, also when its battery broadcast
            // says it isn't connectable. iOS waits for one, so short attempts would keep missing it.
            let probe = Probe(p, deadline: now.addingTimeInterval(150))
            probes[id] = probe
            p.delegate = self
            note("\(label(id)) connection attempt \(item.retry.failures + 1) of 3, waiting up to 150 seconds")
            // Connect even if another app holds the system link, so this central owns its session.
            central.connect(p, options: nil)
        }
    }

    private func failed(_ id: UUID) {
        guard let candidate = candidates[id] else { return }
        candidate.retry.failed(at: .now)
        if candidate.retry.exhausted { note("\(label(id)) retry limit reached") }
    }

    private func retire(_ id: UUID) {
        guard let probe = probes.removeValue(forKey: id) else { return }
        if central?.state == .poweredOn, probe.peripheral.state != .disconnected {
            retiring[id] = .now
            central?.cancelPeripheralConnection(probe.peripheral)
        }
    }

    private func promote(at now: Date = .now) {
        if activeProbe?.channel != nil {
            updateLink()
            return
        }
        let candidates = probes.values.filter {
            !$0.waitingForChannel && (!$0.waitingForModel || now >= $0.modelDeadline)
        }
        let writable = candidates.first { $0.channel != nil }
        guard let next = writable ?? activeProbe ?? candidates.first else {
            updateLink()
            return
        }
        let id = next.peripheral.identifier
        let changed = active != id
        if changed {
            if let active { retire(active) }
            clearActive(reportDisconnect: false)
            active = id
            activeSince = now
            hasBeenConnected = true
            if let detected = next.model ?? nearby.first(where: { $0.id == id && $0.model != .unknown })?.model {
                applyModel(detected)
            }
            if next.channel != nil {
                note("\(label(id)) selected the Samsung write channel")
                for other in Array(probes.keys) where other != id { retire(other) }
            } else {
                note("\(label(id)) connected for battery without a Samsung write channel")
            }
        }
        updateLink()
        publishTelemetry(batteryReport: changed && !next.battery.isEmpty)
        publishConnection()
        flushWrites()
    }

    private func updateLink() {
        let value: Link
        switch central?.state {
        case .unauthorized: value = .notAllowed
        case .poweredOff, .unsupported: value = .bluetoothOff
        case .poweredOn:
            if let probe = activeProbe {
                value = probe.channel == nil ? .batteryOnly : .connected
            } else if probes.values.contains(where: { $0.peripheral.state == .connected || -$0.started.timeIntervalSinceNow < 10 }) {
                value = .connecting
            } else if advertisedBattery.map({ Date().timeIntervalSince($0.date) < 40 && !$0.values.isEmpty }) == true ||
                        ((model == .budsFE || model == .buds3FE) && nearby.contains { isSelected($0.id) && Date().timeIntervalSince($0.seen) < 40 }) {
                value = .batteryOnly
            } else if !probes.isEmpty {
                value = .connecting
            } else if hasBeenConnected || pair?.ids.contains(where: { candidates[$0]?.retry.exhausted == true }) == true {
                value = .disconnected
            } else {
                value = .searching
            }
        default: value = .searching
        }
        if link != value { link = value }
        publishWatchState()
    }

    private func clearActive(reportDisconnect: Bool = true) {
        if finding { stopFindingAfterLinkLoss() }
        active = nil
        watchSession = UUID().uuidString
        activeSince = nil
        writes.removeAll()
        findStartPending = false
        pendingVolume = nil
        volumeWriting = false
        refreshingVolume = false
        sentNotice = nil
        if reportDisconnect { publishConnection() }
        publishTelemetry()
    }

    private func applyModel(_ detected: BudsModel) {
        guard model != detected else { return }
        writes.removeAll()
        findStartPending = false
        model = detected
        pair?.model = detected
        storePair()
        publishWatchState()
    }

    private func publishWatchState() {
        let state: BudsWatchMessage.State?
        if hasPair {
            let level: Int? = if case let .ambientLevel(value) = sent["ambient"] { value + 1 } else { nil }
            state = .init(
                session: watchSession, name: name, connected: isConnected, controls: isDirect && isConnected,
                left: battery[.left], right: battery[.right], caseLevel: battery[.caseLevel],
                modes: model.noiseModes, mode: wasSentNoise, level: level, ambientMax: model.ambientMax.map { $0 + 1 }
            )
        } else {
            state = nil
        }
        if state != watchState { watchState = state }
        let target = pair.flatMap { pair in
            pair.key.flatMap { key in pair.color.flatMap { BudsRelay.target(pair: key, color: $0, model: model, sent: sent) } }
        }
        if target != watchTarget { watchTarget = target }
    }

    private var activityState: BudsActivityAttributes.ContentState {
        .init(left: battery[.left], right: battery[.right], caseLevel: battery[.caseLevel],
              noise: wasSentNoise, connected: isConnected)
    }

    private func activityState(for generation: Int) -> BudsActivityAttributes.ContentState {
        var state = activityState
        state.connected = state.connected && connectionGeneration == generation
        return state
    }

    private func publishConnection() {
        let connected = isConnected
        guard wasConnected != connected else { return }
        wasConnected = connected
        connectionGeneration += 1
        place.watchIs(connected ? .connected : .left)
        if connected {
            lastPlaceReport = .now
            guard UIApplication.shared.applicationState == .active else { return }
            let generation = connectionGeneration
            Task { [weak self] in
                guard let self else { return }
                try? await activity.start(name: name, fromIntent: false, duration: tools.duration) {
                    self.activityState(for: generation)
                }
            }
        } else {
            activity.end(disconnected: true)
        }
    }

    private func publishTelemetry(batteryReport: Bool = false) {
        var values: [BudsBatteryRole: Int] = [:]
        if let ad = advertisedBattery, Date().timeIntervalSince(ad.date) < 40 { values = ad.values }
        values.merge(activeProbe?.battery ?? [:]) { _, live in live }
        if battery != values { battery = values }
        if volume != activeProbe?.volume { volume = activeProbe?.volume }
        if firmware != activeProbe?.firmware { firmware = activeProbe?.firmware }
        let writable = activeProbe?.channel != nil && activeProbe?.volumeControl != nil && volume != nil
        if canSetVolume != writable { canSetVolume = writable }
        if batteryReport, !values.isEmpty, pair != nil {
            tools.observe(name: name, battery: values, noise: wasSentNoise)
            if place.isOn, isConnected, -lastPlaceReport.timeIntervalSinceNow >= 10 * 60 {
                lastPlaceReport = .now
                place.watchIs(.seen)
            }
        }
        if isConnected { activity.refresh(activityState) }
        publishWatchState()
    }

    private func flushWrites() {
        guard let probe = activeProbe, let rx = probe.channel, probe.peripheral.state == .connected else { return }
        let p = probe.peripheral
        // Give an outstanding Find stop the first available write. Never replay a start.
        if pair?.needsFindStop == true, !finding {
            guard p.canSendWriteWithoutResponse else { return }
            let frame = BudsMessage(0xA1).frame(legacy: model == .buds)
            p.writeValue(frame, for: rx, type: .withoutResponse)
            noteFrame(frame, to: p, channel: "Samsung")
            record(.find(false), notice: "Stop command sent")
        }
        while p.canSendWriteWithoutResponse && !writes.isEmpty {
            let command = writes[0].command
            let frame = writes[0].frames.removeFirst()
            writes[0].started = true
            if command == .find(true) {
                pair?.needsFindStop = true
                storePair()
            }
            p.writeValue(frame, for: rx, type: .withoutResponse)
            noteFrame(frame, to: p, channel: "Samsung")
            if writes[0].frames.isEmpty {
                let completed = writes.removeFirst()
                if let id = completed.presetID, !writes.contains(where: { $0.presetID == id }) {
                    presetWriteComplete = true
                }
                record(command, notice: "Command sent")
            }
        }
    }

    private func record(_ command: BudsCommand, notice: String) {
        if case let .find(on) = command {
            finding = on
            findStartPending = false
            findStopPending = false
            pair?.needsFindStop = on
            if on {
                findTimer?.cancel()
                findTimer = Task { [weak self] in
                    try? await Task.sleep(for: .seconds(10))
                    guard !Task.isCancelled else { return }
                    self?.stopFinding()
                }
            }
        } else {
            sent[command.key] = command
            pair?.settings[command.key] = command
            if case .noise = command {
                tools.updateSnapshot(name: name, noise: wasSentNoise)
                if isConnected { activity.refresh(activityState) }
            }
        }
        storePair()
        sentNotice = notice
        publishWatchState()
    }

    private func stopFindingAfterLinkLoss() {
        findTimer?.cancel()
        findTimer = nil
        finding = false
        findStopPending = pair?.needsFindStop == true
        if findStopPending { note("Find stop waiting for the selected Buds to reconnect") }
    }

    private func flushVolume() {
        guard !volumeWriting, !refreshingVolume, let percent = pendingVolume,
              let probe = activeProbe, let control = probe.volumeControl,
              let volume = probe.volume, probe.peripheral.state == .connected else { return }
        pendingVolume = nil
        guard volume.percent != percent else { return }
        let data = volume.request(percent: percent)
        volumeWriting = true
        probe.peripheral.writeValue(data, for: control, type: .withResponse)
        noteFrame(data, to: probe.peripheral, channel: "Volume Control")
    }
}

extension BudsLink: @preconcurrency CBCentralManagerDelegate {
    func centralManagerDidUpdateState(_ central: CBCentralManager) {
        note("Bluetooth state \(central.state.rawValue)")
        if central.state == .poweredOn {
            for candidate in candidates.values {
                candidate.retry = BudsRetry()
                candidate.returnedAfterSilence = false
            }
            resume()
        } else {
            heartbeat?.cancel()
            heartbeat = nil
            probes.removeAll()
            systemConnectedIDs.removeAll()
            retiring.removeAll()
            advertisedBattery = nil
            clearActive()
        }
        updateLink()
    }

    func centralManager(_ central: CBCentralManager, didDiscover p: CBPeripheral,
                        advertisementData data: [String: Any], rssi: NSNumber) {
        let name = (data[CBAdvertisementDataLocalNameKey] as? String) ?? p.name
        let serviceData = data[CBAdvertisementDataServiceDataKey] as? [CBUUID: Data] ?? [:]
        let advertised = data[CBAdvertisementDataServiceUUIDsKey] as? [CBUUID] ?? []
        let overflow = data[CBAdvertisementDataOverflowServiceUUIDsKey] as? [CBUUID] ?? []
        let services = Set(advertised + overflow + Array(serviceData.keys))
        let ad = (data[CBAdvertisementDataManufacturerDataKey] as? Data).flatMap(BudsAdvertisement.init)
        let hintedColor: Int? = serviceData[Self.channelService].flatMap {
            let bytes = [UInt8]($0)
            guard bytes.count >= 2 else { return nil }
            return Int(bytes[0]) << 8 | Int(bytes[1])
        }
        let detected = BudsModel.detect(color: ad?.color ?? hintedColor, name: name)
        let connectable = (data[CBAdvertisementDataIsConnectable] as? NSNumber)?.boolValue
        heard.insert(p.identifier)
        // An earbud can announce LE Audio without its name. Only a very near one is offered, as it may be someone else's.
        let isNamelessAudio = name?.isEmpty != false && connectable == true && !services.isDisjoint(with: Self.audioServices)
        if isNamelessAudio, heardAudio.insert(p.identifier).inserted {
            note("\(label(p.identifier)) unnamed LE Audio device; signal \(rssi.intValue)")
        }
        let isNearAudio = isNamelessAudio && (-60..<0).contains(rssi.intValue)
        guard detected != .unknown || services.contains(Self.channelService) || ad != nil || isNearAudio ||
                isSelected(p.identifier) else { return }
        saveNearby(p, name: isNearAudio && detected == .unknown ? "Unnamed LE Audio device" : name, model: detected, connectable: connectable, ad: ad, services: Array(services))
        tryCandidates(at: .now)
        updateLink()
    }

    func centralManager(_ central: CBCentralManager, connectionEventDidOccur event: CBConnectionEvent, for p: CBPeripheral) {
        guard event == .peerConnected, maintainingConnection, probes[p.identifier] == nil,
              isSelected(p.identifier) || BudsModel.detect(name: p.name) != .unknown else { return }
        note("\(label(p.identifier)) connected to this iPhone")
        collectConnected()
        tryCandidates(at: .now)
    }

    func centralManager(_ central: CBCentralManager, didConnect p: CBPeripheral) {
        let id = p.identifier
        guard let probe = probes[id] else {
            if retiring[id] != nil { central.cancelPeripheralConnection(p) }
            return
        }
        note("\(label(id)) connected; discovering services")
        probe.deadline = .now.addingTimeInterval(8)
        p.discoverServices(nil)
    }

    func centralManager(_ central: CBCentralManager, didFailToConnect p: CBPeripheral, error: Error?) {
        connectionEnded(p, error: error, action: "connection failed")
    }

    func centralManager(_ central: CBCentralManager, didDisconnectPeripheral p: CBPeripheral, error: Error?) {
        connectionEnded(p, error: error, action: "disconnected")
    }

    private func connectionEnded(_ p: CBPeripheral, error: Error?, action: String) {
        let id = p.identifier
        if retiring.removeValue(forKey: id) != nil {
            tryCandidates(at: .now)
            return
        }
        guard probes.removeValue(forKey: id) != nil else { return }
        note("\(label(id)) \(action)")
        noteError(error, action, p)
        if let index = nearby.firstIndex(where: { $0.id == id }) { nearby[index].systemConnected = false }
        if id == active {
            if let activeSince, Date().timeIntervalSince(activeSince) > 15 {
                candidates[id]?.retry = BudsRetry()
            }
            clearActive()
        }
        failed(id)
        promote()
        tryCandidates(at: .now)
        updateLink()
    }
}

extension BudsLink: @preconcurrency CBPeripheralDelegate {
    func peripheral(_ p: CBPeripheral, didDiscoverServices error: Error?) {
        let id = p.identifier
        guard let probe = probes[id] else { return }
        noteError(error, "service discovery", p)
        guard error == nil else {
            failed(id)
            retire(id)
            updateLink()
            return
        }
        let services = p.services ?? []
        note("\(label(id)) services: \(services.map { $0.uuid.uuidString }.sorted().joined(separator: ", "))")
        probe.waitingForChannel = services.contains { $0.uuid == Self.channelService }
        probe.waitingForModel = services.contains { $0.uuid == Self.infoService }
        probe.modelDeadline = .now.addingTimeInterval(3)
        for service in services where Self.services.contains(service.uuid) {
            p.discoverCharacteristics(nil, for: service)
        }
        promote()
    }

    func peripheral(_ p: CBPeripheral, didDiscoverCharacteristicsFor service: CBService, error: Error?) {
        let id = p.identifier
        guard let probe = probes[id] else { return }
        noteError(error, "characteristic discovery \(service.uuid.uuidString)", p)
        let characteristics = error == nil ? service.characteristics ?? [] : []
        switch service.uuid {
        case Self.channelService:
            probe.channel = characteristics.first {
                $0.uuid == Self.writeID && $0.properties.contains(.writeWithoutResponse)
            }
            probe.waitingForChannel = false
            let notify = characteristics.contains { $0.uuid == Self.notifyID }
            note("\(label(id)) Samsung channel \(probe.channel == nil ? "has no write-without-response" : "found") · notify \(notify ? "present" : "absent")")
        case Self.batteryService:
            for c in characteristics where c.uuid == Self.batteryID {
                probe.batteryCharacteristics.append(c)
                p.discoverDescriptors(for: c)
                readAndSubscribe(c, on: p)
            }
        case Self.infoService:
            let readable = characteristics.filter { $0.properties.contains(.read) }
            probe.waitingForModel = readable.contains { $0.uuid == Self.modelID }
            for c in readable where c.uuid == Self.modelID || c.uuid == Self.firmwareID { p.readValue(for: c) }
        case Self.volumeService:
            if let state = characteristics.first(where: { $0.uuid == Self.volumeStateID }) {
                probe.volumeState = state
                probe.volumeControl = characteristics.first { $0.uuid == Self.volumeControlID && $0.properties.contains(.write) }
                readAndSubscribe(state, on: p)
            }
        default: break
        }
        promote()
        if active == id { publishTelemetry() }
    }

    private func readAndSubscribe(_ c: CBCharacteristic, on p: CBPeripheral) {
        if c.properties.contains(.read) { p.readValue(for: c) }
        if c.properties.contains(.notify) || c.properties.contains(.indicate) { p.setNotifyValue(true, for: c) }
    }

    func peripheral(_ p: CBPeripheral, didDiscoverDescriptorsFor characteristic: CBCharacteristic, error: Error?) {
        guard probes[p.identifier] != nil else { return }
        noteError(error, "battery descriptor discovery", p)
        guard error == nil else { return }
        for d in characteristic.descriptors ?? [] where d.uuid == Self.presentationID { p.readValue(for: d) }
    }

    func peripheral(_ p: CBPeripheral, didUpdateValueFor descriptor: CBDescriptor, error: Error?) {
        guard let probe = probes[p.identifier] else { return }
        noteError(error, "battery descriptor read", p)
        guard error == nil, descriptor.uuid == Self.presentationID, let c = descriptor.characteristic,
              let data = descriptor.value as? Data, let role = BudsBatteryRole(descriptor: data) else { return }
        probe.batteryRoles[ObjectIdentifier(c)] = role
        updateBattery(probe, c)
    }

    private func updateBattery(_ probe: Probe, _ c: CBCharacteristic) {
        guard let role = probe.batteryRoles[ObjectIdentifier(c)] else { return }
        // Two sources claiming the same role may mean the labelling is ambiguous.
        let sameRole = probe.batteryRoles.values.filter { $0 == role }.count
        if sameRole == 1, let value = c.value, value.count == 1, let level = value.first, level <= 100 {
            probe.battery[role] = Int(level)
        } else {
            probe.battery.removeValue(forKey: role)
        }
        if probe.peripheral.identifier == active { publishTelemetry(batteryReport: true) }
    }

    func peripheral(_ p: CBPeripheral, didUpdateValueFor c: CBCharacteristic, error: Error?) {
        let id = p.identifier
        guard let probe = probes[id] else { return }
        noteError(error, "read \(c.uuid.uuidString)", p)
        if c.uuid == Self.modelID {
            probe.waitingForModel = false
            if error == nil, let bytes = c.value, let number = String(data: bytes, encoding: .utf8) {
                let clean = number.trimmingCharacters(in: .whitespacesAndNewlines.union(.controlCharacters))
                let detected = BudsModel.detect(number: clean)
                if detected != .unknown || clean.uppercased().hasPrefix("SM-") {
                    probe.model = detected
                    note("\(label(id)) model: \(detected == .unknown ? "unrecognised" : detected.rawValue)")
                    if active == id { applyModel(detected) }
                }
            }
            promote()
        }
        if c.uuid == Self.volumeStateID && active == id && refreshingVolume {
            refreshingVolume = false
            if error != nil { pendingVolume = nil }
        }
        guard error == nil, let data = c.value else { return }
        switch c.uuid {
        case Self.batteryID: updateBattery(probe, c)
        case Self.firmwareID:
            if let raw = String(data: data, encoding: .utf8) {
                let value = raw.trimmingCharacters(in: .whitespacesAndNewlines.union(.controlCharacters))
                if value.range(of: #"^R[0-9]{3}[A-Z0-9]{4,16}$"#, options: .regularExpression) != nil {
                    probe.firmware = value
                    note("\(label(id)) firmware \(value)")
                }
            }
        case Self.volumeStateID:
            probe.volume = Volume(data)
            if active == id { flushVolume() }
        default: break
        }
        if active == id { publishTelemetry() }
    }

    func peripheral(_ p: CBPeripheral, didUpdateNotificationStateFor c: CBCharacteristic, error: Error?) {
        guard probes[p.identifier] != nil else { return }
        noteError(error, "subscribe \(c.uuid.uuidString)", p)
    }

    func peripheral(_ p: CBPeripheral, didWriteValueFor c: CBCharacteristic, error: Error?) {
        guard p.identifier == active, c.uuid == Self.volumeControlID else { return }
        noteError(error, "Volume Control write", p)
        volumeWriting = false
        // Refresh the server’s counter before submitting the latest queued level.
        if let state = activeProbe?.volumeState, state.properties.contains(.read) {
            refreshingVolume = true
            p.readValue(for: state)
        } else {
            pendingVolume = nil
        }
        sentNotice = error == nil ? "Volume command sent" : "Volume command failed"
    }

    func peripheralIsReady(toSendWriteWithoutResponse p: CBPeripheral) {
        if p.identifier == active { flushWrites() }
    }

    func peripheral(_ p: CBPeripheral, didModifyServices invalidatedServices: [CBService]) {
        let id = p.identifier
        guard probes[id] != nil else { return }
        note("\(label(id)) services changed; rediscovering on reconnect")
        if active == id { clearActive() }
        failed(id)
        retire(id)
        updateLink()
    }
}
