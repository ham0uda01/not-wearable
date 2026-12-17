import CoreBluetooth
import UIKit
import WidgetKit

/// Talks to the watch over the Bluetooth link iOS already has with it. The watch announces
/// changes, which also wakes the app in the background. Everything runs on the main queue.
@MainActor
final class WatchLink: NSObject, ObservableObject {
    enum Link: Equatable {
        case bluetoothOff, notAllowed, searching, connecting, connected
    }

    static let shared = WatchLink()

    @Published private(set) var link: Link = .searching
    @Published private(set) var watch: WatchSnapshot?
    @Published private(set) var details: WatchDetails?
    @Published private(set) var archive: HealthArchive
    /// What Health counted, the iPhone's steps among it. Empty when it isn't used.
    @Published private(set) var counts = HealthCounts()
    @Published private(set) var isSyncing = false
    @Published private(set) var healthStatus: HealthSyncStatus?
    @Published private(set) var healthSyncIssue: String?
    @Published private(set) var healthStatusIssue: String?
    @Published private(set) var healthUpdatesMissing = false
    @Published private(set) var healthSetupMessage: String?
    @Published private(set) var turningOnRecording = false
    @Published private var status: SyncProtocol.Status?

    var recording: Bool? { status?.isRecording }
    var supportsHealthSync: Bool? { status?.supportsHealthSync }
    /// The watch app takes messages: false with an older one.
    @Published private(set) var canTalk = false
    let health = HealthExporter()

    var onReady: (() -> Void)?
    var onMessage: ((Data) -> Void)?
    /// The watch was heard from, perhaps in the background.
    var onStatus: (() -> Void)?
    /// The watch connected (true) or went away.
    var onConnection: ((Bool) -> Void)?
    /// What it said before, and what it says now.
    var onChange: ((WatchSnapshot?, WatchSnapshot) -> Void)?
    /// New health records were saved.
    var onRecords: (() -> Void)?
    /// They are in Health too, and the watch has no more for now.
    var onSaved: (() async -> Void)?

    private var joiner = Framing.Joiner()
    /// Pieces waiting for their turn. A fast one is gone once sent; the others are confirmed.
    private var outbox: [(piece: Data, isFast: Bool)] = []
    private var isWriting = false

    private var central: CBCentralManager?
    private var peripheral: CBPeripheral?
    private var characteristics: [CBUUID: CBCharacteristic] = [:]
    private enum HealthWrite {
        case read
        case ack(storeId: UInt64, id: UInt32)
    }

    private var transfer: HealthTransfer?
    private var transferTimeout: Task<Void, Never>?
    private var controlWrite: HealthWrite?
    private var controlTimeout: Task<Void, Never>?
    private var confirmedAck: UInt32 = 0
    private var nextToken: UInt16 = 0
    private var healthRetries = 0
    private var healthBlocked = false
    private var healthReconnectRequested = false
    private var retryTask: Task<Void, Never>?
    private var resettingDataNotify = false
    private var awaitingHealthStatus = false
    private var needsHealthExport = false
    private var healthRequestId = 0
    private var healthReplyTimeout: Task<Void, Never>?
    private var search: Task<Void, Never>?

    private static let peripheralKey = "peripheral"
    private static let detailsKey = "details"
    private static let services = [SyncProtocol.service]

    override init() {
        #if DEBUG
        if Demo.isOn {
            archive = Demo.archive()
            super.init()
            counts = Demo.counts(archive)
            watch = .example
            details = Demo.details
            link = .connected
            canTalk = true
            return
        }
        #endif
        archive = HealthArchive(file: HealthArchive.defaultFile)
        super.init()
        watch = WatchSnapshot.load()
        details = UserDefaults.standard.data(forKey: Self.detailsKey)
            .flatMap { try? JSONDecoder().decode(WatchDetails.self, from: $0) }
        central = CBCentralManager(
            delegate: self, queue: .main, options: [CBCentralManagerOptionRestoreIdentifierKey: "watch"]
        )
    }

    /// The app came to the front, or the user pulled to refresh.
    func refresh() {
        guard let peripheral, link == .connected else {
            if let peripheral, peripheral.state == .connected {
                peripheral.discoverServices(Self.services)
            } else {
                findWatch()
            }
            return
        }
        if let status = characteristics[SyncProtocol.status] {
            if healthUpdatesMissing { peripheral.setNotifyValue(true, for: status) }
            peripheral.readValue(for: status)
        }
        if let details = characteristics[SyncProtocol.details] { peripheral.readValue(for: details) }
    }

    func turnOnHealth() async {
        await health.turnOn()
        await onSaved?()
    }

    func turnOffHealth() async {
        health.turnOff()
        await onSaved?()
    }

    // MARK: The watch and the iPhone together

    /// Today's total, the same wherever the app shows it. Steps that both counted are counted once.
    func today(_ metric: Metric) -> Double? { counts.today(metric, with: archive) }

    func hourly(_ metric: Metric) -> [ChartValue] { counts.hourly(metric, with: archive) }

    func daily(_ metric: Metric, days: Int, ago: Int = 0) -> [ChartValue] {
        counts.daily(metric, days: days, ago: ago, with: archive)
    }

    func weeklyAverage(_ metric: Metric, ago: Int) -> Double? { counts.weeklyAverage(metric, ago: ago, with: archive) }

    /// While the iPhone is locked Health can't be read: what it said last is kept.
    func refreshCounts() async {
        #if DEBUG
        if Demo.isOn { return }
        #endif
        guard health.isOn else {
            counts = HealthCounts()
            return
        }
        if let new = await health.counts(), new != counts { counts = new }
    }

    /// What to tell the watch. Nil while it has records the iPhone doesn't have yet, or Health can't be read.
    func phoneShare() async -> PhoneShare? {
        guard !isSyncing, let status, status.storeId == archive.storeId, status.newestId <= archive.lastId else { return nil }
        return await health.phoneShare(archive)
    }

    // MARK: Finding the watch

    private func findWatch() {
        guard let central, central.state == .poweredOn, link != .connected else { return }
        if peripheral == nil {
            let saved = UserDefaults.standard.string(forKey: Self.peripheralKey).flatMap(UUID.init)
            // Connected to iOS already (that's how notifications get to it), or known from before
            peripheral = central.retrieveConnectedPeripherals(withServices: Self.services).first
                ?? saved.flatMap { central.retrievePeripherals(withIdentifiers: [$0]).first }
        }
        if let peripheral {
            peripheral.delegate = self
            link = .connecting
            if peripheral.state == .connected {
                peripheral.discoverServices(Self.services)
            } else {
                // Never times out: iOS connects whenever the watch is near, also in the background
                central.connect(peripheral)
            }
        } else {
            link = .searching
            searchAgainSoon()
        }
    }

    private func searchAgainSoon() {
        search?.cancel()
        search = Task { [weak self] in
            try? await Task.sleep(for: .seconds(3))
            guard !Task.isCancelled else { return }
            self?.findWatch()
        }
    }

    private func forgetLink() {
        characteristics = [:]
        canTalk = false
        outbox = []
        isWriting = false
        joiner = Framing.Joiner()
        status = nil
        healthStatus = nil
        healthSetupMessage = nil
        healthReplyTimeout?.cancel()
        healthReplyTimeout = nil
        turningOnRecording = false
        healthStatusIssue = nil
        healthUpdatesMissing = false
        controlWrite = nil
        controlTimeout?.cancel()
        confirmedAck = 0
        retryTask?.cancel()
        retryTask = nil
        resettingDataNotify = false
        awaitingHealthStatus = false
        endTransfer()
        exportHealthIfNeeded()
    }

    // MARK: Messages

    @discardableResult
    func send(_ message: Data, fast: Bool = false) -> Bool {
        guard canTalk, let peripheral else { return false }
        let size = peripheral.maximumWriteValueLength(for: .withoutResponse)
        outbox += Framing.split(message, packetSize: size).map { ($0, fast) }
        sendWaiting()
        return true
    }

    /// Nothing is waiting, and Bluetooth has room.
    var isIdle: Bool { canTalk && outbox.isEmpty && !isWriting && peripheral?.canSendWriteWithoutResponse == true }

    private func sendWaiting() {
        guard let peripheral, let target = characteristics[SyncProtocol.toWatch] else { return }
        while !isWriting, let next = outbox.first {
            if next.isFast {
                guard peripheral.canSendWriteWithoutResponse else { return }
            } else {
                isWriting = true
            }
            outbox.removeFirst()
            peripheral.writeValue(next.piece, for: target, type: next.isFast ? .withoutResponse : .withResponse)
        }
    }

    // MARK: Health status and recording

    func refreshHealthStatus() { askHealthStatus(turnOn: false) }

    func turnOnRecording() { askHealthStatus(turnOn: true) }

    private func askHealthStatus(turnOn: Bool) {
        guard supportsHealthSync == true, canTalk else { return }
        if turnOn {
            guard !turningOnRecording else { return }
        } else {
            guard healthReplyTimeout == nil else { return }
        }
        healthRequestId = healthRequestId == Int(Int32.max) ? 1 : healthRequestId + 1
        guard send(HealthSyncStatus.request(id: healthRequestId, turnOn: turnOn)) else { return }
        turningOnRecording = turnOn
        if turnOn {
            healthStatusIssue = nil
            healthSetupMessage = nil
        }
        healthReplyTimeout?.cancel()
        healthReplyTimeout = Task { [weak self] in
            try? await Task.sleep(for: .seconds(turnOn ? 35 : 15))
            guard !Task.isCancelled, let self else { return }
            self.healthReplyTimeout = nil
            self.turningOnRecording = false
            self.healthStatusIssue = turnOn
                ? "The watch didn't confirm. Check Record Health on the watch."
                : "The watch didn't send health details."
        }
    }

    private func handle(_ reply: HealthSyncStatus) {
        guard healthReplyTimeout != nil, reply.id == healthRequestId,
              var current = status, current.storeId == reply.store else { return }
        healthReplyTimeout?.cancel()
        healthReplyTimeout = nil
        turningOnRecording = false
        healthStatusIssue = nil
        healthStatus = reply
        healthSetupMessage = reply.finish ?? healthSetupMessage
        current.isRecording = reply.recording
        status = current
        if reply.recording, reply.finish == nil { healthSetupMessage = nil }
        refresh()
    }

    func syncHealthNow() {
        healthRetries = 0
        healthBlocked = false
        needsHealthExport = true
        exportHealthIfNeeded()
        refreshHealthStatus()
        guard link == .connected else { refresh(); return }
        if !isSyncing, controlWrite == nil,
           healthSyncIssue != nil || healthUpdatesMissing || characteristics[SyncProtocol.data]?.isNotifying != true {
            recoverHealthSync(healthSyncIssue ?? "Restoring the health connection.")
        } else {
            refresh()
        }
    }

    // MARK: Health transfers

    private func handle(_ new: SyncProtocol.Status) {
        if awaitingHealthStatus, characteristics[SyncProtocol.data]?.isNotifying == true, !resettingDataNotify {
            awaitingHealthStatus = false
            endTransfer()
        }
        if status?.storeId != new.storeId {
            endTransfer()
            confirmedAck = 0
            if status != nil || archive.storeId != new.storeId {
                healthRetries = 0
                healthBlocked = false
                healthSyncIssue = nil
                healthStatus = nil
                healthStatusIssue = nil
                healthSetupMessage = nil
                healthReplyTimeout?.cancel()
                healthReplyTimeout = nil
                turningOnRecording = false
            }
        }
        status = new
        if new.isRecording, healthStatus?.finish == nil { healthSetupMessage = nil }
        var snapshot = watch ?? WatchSnapshot()
        snapshot.battery = new.battery
        snapshot.isCharging = new.isCharging
        snapshot.isOnWrist = new.isOnWrist
        snapshot.isBatterySaverOn = new.isBatterySaverOn
        snapshot.isRecording = new.isRecording
        snapshot.updatedAt = .now
        // iOS limits how often a widget may reload: only for something it shows
        let changed = watch?.battery != snapshot.battery || watch?.isCharging != snapshot.isCharging
            || watch?.isStale(at: .now) != false
        onChange?(watch, snapshot)
        watch = snapshot
        snapshot.save()
        if changed { WidgetCenter.shared.reloadTimelines(ofKind: WatchSnapshot.widgetKind) }
        if selectHealthStore(new.storeId) { requestRecords() }
        onStatus?()
    }

    private func selectHealthStore(_ storeId: UInt64) -> Bool {
        guard archive.storeId != storeId else { return true }
        guard retryTask == nil, !healthBlocked else { return false }
        guard archive.retainForHealth() else {
            recoverHealthSync("Couldn't keep the previous watch's health records on this iPhone.")
            return false
        }
        var replacement = archive
        replacement.use(storeId: storeId)
        guard replacement.add([], upTo: 0) else {
            recoverHealthSync("Couldn't save the watch's health data on this iPhone.")
            return false
        }
        archive = replacement
        return true
    }

    private func requestRecords() {
        guard let status, !healthBlocked, retryTask == nil, !resettingDataNotify, !awaitingHealthStatus,
              controlWrite == nil, transfer == nil, let peripheral,
              let control = characteristics[SyncProtocol.control],
              characteristics[SyncProtocol.data]?.isNotifying == true else { return }

        guard selectHealthStore(status.storeId) else { return }
        let ack = min(archive.lastId, status.newestId)
        if ack > max(status.ackedId, confirmedAck) {
            let value = status.supportsHealthSync
                ? SyncProtocol.acknowledge(ack, storeId: status.storeId) : SyncProtocol.acknowledge(ack)
            writeHealth(value, as: .ack(storeId: status.storeId, id: ack), to: control, on: peripheral)
            return
        }
        guard status.newestId > archive.lastId else {
            healthSyncIssue = nil
            healthRetries = 0
            exportHealthIfNeeded()
            return
        }
        nextToken &+= 1
        let next = HealthTransfer(
            storeId: status.storeId, after: archive.lastId, token: status.supportsHealthSync ? nextToken : nil
        )
        transfer = next
        isSyncing = true
        watchForStall("Health sync stopped. Retrying…")
        writeHealth(next.request, as: .read, to: control, on: peripheral)
    }

    private func writeHealth(
        _ value: Data, as operation: HealthWrite, to control: CBCharacteristic, on peripheral: CBPeripheral
    ) {
        controlWrite = operation
        peripheral.writeValue(value, for: control, type: .withResponse)
        controlTimeout?.cancel()
        controlTimeout = Task { [weak self] in
            try? await Task.sleep(for: .seconds(15))
            guard !Task.isCancelled, let self else { return }
            self.recoverHealthSync("The watch didn't confirm the health transfer.", reconnect: true)
        }
    }

    private func watchForStall(_ message: String) {
        transferTimeout?.cancel()
        transferTimeout = Task { [weak self] in
            try? await Task.sleep(for: .seconds(15))
            guard !Task.isCancelled, let self else { return }
            self.recoverHealthSync(message, reconnect: self.controlWrite != nil)
        }
    }

    private func endTransfer() {
        transferTimeout?.cancel()
        transfer = nil
        isSyncing = false
    }

    private func recoverHealthSync(_ reason: String, reconnect: Bool = false) {
        endTransfer()
        exportHealthIfNeeded()
        guard retryTask == nil else { return }
        healthSyncIssue = reason
        if healthRetries >= 2 {
            healthBlocked = true
            if reconnect { reconnectForHealth() }
            return
        }
        healthRetries += 1
        retryTask = Task { [weak self] in
            try? await Task.sleep(for: .seconds(1))
            guard !Task.isCancelled, let self else { return }
            self.retryTask = nil
            guard let peripheral = self.peripheral, self.link == .connected else { return }
            if reconnect {
                self.reconnectForHealth()
                return
            }
            guard let data = self.characteristics[SyncProtocol.data] else { return }
            self.resettingDataNotify = data.isNotifying
            self.awaitingHealthStatus = true
            peripheral.setNotifyValue(!data.isNotifying, for: data)
            self.watchForStall("The watch's health connection didn't respond.")
        }
    }

    private func reconnectForHealth() {
        guard let central, let peripheral else { return }
        healthReconnectRequested = true
        central.cancelPeripheralConnection(peripheral)
    }

    private func handle(_ frame: SyncProtocol.Frame) {
        guard var current = transfer, let status else { return }
        switch current.receive(frame, storeId: status.storeId) {
        case .ignored:
            break
        case .receiving:
            transfer = current
            watchForStall("Health sync stopped before all records arrived.")
        case .incomplete:
            recoverHealthSync("Some health records didn't arrive.")
        case .finished(let id, let records):
            endTransfer()
            // Older watches could advertise ids they never stored. Don't request the same empty range in a loop.
            guard id > current.after else {
                healthSyncIssue = "The watch reported records it couldn't send. Try Sync Now."
                exportHealthIfNeeded()
                return
            }
            guard archive.add(records, upTo: id) else {
                recoverHealthSync("Couldn't save the watch's health data on this iPhone.")
                return
            }
            healthRetries = 0
            healthSyncIssue = nil
            needsHealthExport = true
            onRecords?()
            requestRecords()
        }
    }

    private func exportHealthIfNeeded() {
        guard needsHealthExport else { return }
        needsHealthExport = false
        let background = UIApplication.shared.beginBackgroundTask()
        Task {
            await onSaved?()
            UIApplication.shared.endBackgroundTask(background)
        }
    }

}

// MARK: - CoreBluetooth

extension WatchLink: @preconcurrency CBCentralManagerDelegate {
    func centralManagerDidUpdateState(_ central: CBCentralManager) {
        switch central.state {
        case .poweredOn:
            if peripheral?.state == .connected {
                link = .connecting
                peripheral?.discoverServices(Self.services)
            } else {
                link = .searching
                findWatch()
            }
        case .unauthorized:
            link = .notAllowed
            forgetLink()
        default:
            link = .bluetoothOff
            forgetLink()
        }
    }

    /// iOS ended the app to free memory and started it again for the watch.
    func centralManager(_ central: CBCentralManager, willRestoreState dict: [String: Any]) {
        let restored = dict[CBCentralManagerRestoredStatePeripheralsKey] as? [CBPeripheral]
        peripheral = restored?.first
        peripheral?.delegate = self
    }

    func centralManager(_ central: CBCentralManager, didConnect peripheral: CBPeripheral) {
        peripheral.discoverServices(Self.services)
    }

    func centralManager(
        _ central: CBCentralManager, didFailToConnect peripheral: CBPeripheral, error: Error?
    ) {
        self.peripheral = nil
        link = .searching
        searchAgainSoon()
    }

    func centralManager(
        _ central: CBCentralManager, didDisconnectPeripheral peripheral: CBPeripheral, error: Error?
    ) {
        if !healthReconnectRequested {
            healthRetries = 0
            healthBlocked = false
        }
        healthReconnectRequested = false
        forgetLink()
        link = .connecting
        onConnection?(false)
        central.connect(peripheral)
    }
}

extension WatchLink: @preconcurrency CBPeripheralDelegate {
    func peripheral(_ peripheral: CBPeripheral, didDiscoverServices error: Error?) {
        guard let service = peripheral.services?.first(where: { $0.uuid == SyncProtocol.service }) else {
            // After an update the watch can take a moment to publish the service again.
            link = .searching
            searchAgainSoon()
            return
        }
        search?.cancel()
        UserDefaults.standard.set(peripheral.identifier.uuidString, forKey: Self.peripheralKey)
        peripheral.discoverCharacteristics(nil, for: service)
    }

    /// The watch app was restarted or updated.
    func peripheral(_ peripheral: CBPeripheral, didModifyServices invalidated: [CBService]) {
        guard characteristics.isEmpty || invalidated.contains(where: { $0.uuid == SyncProtocol.service })
        else { return }
        healthRetries = 0
        healthBlocked = false
        forgetLink()
        link = .connecting
        peripheral.discoverServices(Self.services)
    }

    func peripheral(
        _ peripheral: CBPeripheral, didDiscoverCharacteristicsFor service: CBService, error: Error?
    ) {
        for characteristic in service.characteristics ?? [] {
            characteristics[characteristic.uuid] = characteristic
        }
        guard let status = characteristics[SyncProtocol.status],
              let data = characteristics[SyncProtocol.data],
              characteristics[SyncProtocol.control] != nil else {
            healthSyncIssue = "The watch's health service is unavailable."
            searchAgainSoon()
            return
        }
        link = .connected
        onConnection?(true)
        peripheral.setNotifyValue(true, for: data)
        peripheral.setNotifyValue(true, for: status)
        if let messages = characteristics[SyncProtocol.fromWatch] { peripheral.setNotifyValue(true, for: messages) }
        refresh()
    }

    func peripheral(
        _ peripheral: CBPeripheral, didUpdateNotificationStateFor characteristic: CBCharacteristic, error: Error?
    ) {
        guard characteristics[characteristic.uuid] === characteristic else { return }
        switch characteristic.uuid {
        case SyncProtocol.data:
            if error != nil {
                resettingDataNotify = false
                recoverHealthSync("The iPhone couldn't subscribe to watch health data.")
            } else if resettingDataNotify && !characteristic.isNotifying {
                resettingDataNotify = false
                peripheral.setNotifyValue(true, for: characteristic)
            } else if characteristic.isNotifying {
                resettingDataNotify = false
                if awaitingHealthStatus {
                    if let status = characteristics[SyncProtocol.status] {
                        if !status.isNotifying { peripheral.setNotifyValue(true, for: status) }
                        peripheral.readValue(for: status)
                    }
                } else {
                    requestRecords()
                }
            } else {
                recoverHealthSync("The watch health data subscription was lost.")
            }
        case SyncProtocol.status:
            healthUpdatesMissing = error != nil || !characteristic.isNotifying
        case SyncProtocol.fromWatch:
            let isNew = characteristic.isNotifying && !canTalk
            canTalk = characteristic.isNotifying
            if isNew { onReady?() }
        default:
            break
        }
    }

    func peripheral(_ peripheral: CBPeripheral, didWriteValueFor characteristic: CBCharacteristic, error: Error?) {
        guard characteristics[characteristic.uuid] === characteristic else { return }
        if characteristic.uuid == SyncProtocol.control {
            guard let operation = controlWrite else { return }
            controlWrite = nil
            controlTimeout?.cancel()
            if error != nil {
                recoverHealthSync("The watch refused the health transfer.")
                return
            }
            if case .ack(let storeId, let id) = operation, status?.storeId == storeId {
                confirmedAck = max(confirmedAck, id)
            }
            requestRecords()
            return
        }
        guard characteristic.uuid == SyncProtocol.toWatch else { return }
        isWriting = false
        // The rest of a broken message would be of no use
        if error != nil { outbox = [] }
        sendWaiting()
    }

    func peripheralIsReady(toSendWriteWithoutResponse peripheral: CBPeripheral) {
        sendWaiting()
    }

    func peripheral(
        _ peripheral: CBPeripheral, didUpdateValueFor characteristic: CBCharacteristic, error: Error?
    ) {
        guard characteristics[characteristic.uuid] === characteristic else { return }
        guard error == nil, let value = characteristic.value else {
            if characteristic.uuid == SyncProtocol.status { recoverHealthSync("Couldn't read health status from the watch.") }
            if characteristic.uuid == SyncProtocol.data { recoverHealthSync("Couldn't read health data from the watch.") }
            return
        }
        switch characteristic.uuid {
        case SyncProtocol.status:
            if let status = SyncProtocol.parseStatus(value) {
                handle(status)
            } else {
                recoverHealthSync("The watch sent a health status this app couldn't read.")
            }
        case SyncProtocol.data:
            if let frame = SyncProtocol.parseFrame(value) { handle(frame) }
        case SyncProtocol.fromWatch:
            if let message = joiner.add(value) {
                if let reply = HealthSyncStatus(message) { handle(reply) } else { onMessage?(message) }
            }
        case SyncProtocol.details:
            if let new = try? JSONDecoder().decode(WatchDetails.self, from: value) {
                details = new
                UserDefaults.standard.set(value, forKey: Self.detailsKey)
            }
        default:
            break
        }
    }
}
