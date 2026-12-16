import Foundation
import Combine
import UserNotifications
import WidgetKit

struct BudsLowBatteryRule: Codable, Equatable {
    private(set) var notified: Set<BudsBatteryRole> = []

    mutating func observe(_ battery: [BudsBatteryRole: Int], alertsOn: Bool) -> [BudsBatteryRole] {
        var low: [BudsBatteryRole] = []
        for role in [BudsBatteryRole.left, .right] {
            guard let level = battery[role], (0...100).contains(level) else { continue }
            if level > 30 {
                notified.remove(role)
            } else if alertsOn, level <= 20, notified.insert(role).inserted {
                low.append(role)
            }
        }
        return low
    }
}

struct BudsBatterySample: Codable, Identifiable, Equatable {
    let date: Date
    let levels: [BudsBatteryRole: Int]

    var id: Date { date }
    static let retention: TimeInterval = 7 * 24 * 3600
    static let interval: TimeInterval = 15 * 60

    static func recent(_ history: [Self], at now: Date = .now) -> [Self] {
        history.filter { now.timeIntervalSince($0.date) < retention && $0.date <= now }
    }
}

@MainActor
final class BudsTools: ObservableObject {
    enum ActivityDuration: String, CaseIterable, Identifiable {
        case brief, connected

        var id: Self { self }
        var title: String {
            switch self {
            case .brief: "Hide after a few seconds"
            case .connected: "Keep while connected"
            }
        }
    }

    @Published var duration: ActivityDuration {
        didSet { if !demo { defaults.set(duration.rawValue, forKey: "buds.activityDuration") } }
    }
    @Published private(set) var lowBatteryAlerts: Bool
    @Published private(set) var history: [BudsBatterySample]
    @Published private(set) var presetList: BudsPresetList {
        didSet { if !demo { store(presetList, key: "buds.presets") } }
    }

    private let demo: Bool
    private let defaults = UserDefaults.standard
    private let historyFolder = URL.applicationSupportDirectory.appending(path: "BudsHistory", directoryHint: .isDirectory)
    private var historyFile: URL { historyFolder.appending(path: "battery.json") }
    private var lowRule: BudsLowBatteryRule
    private var snapshot: BudsSnapshot?

    init(demo: Bool, presets: [BudsPreset], samples: [BudsBatterySample]) {
        self.demo = demo
        duration = .brief
        lowBatteryAlerts = false
        lowRule = .init()
        presetList = .init()
        history = samples
        if demo {
            presets.forEach { presetList.save($0) }
        } else {
            duration = defaults.string(forKey: "buds.activityDuration").flatMap(ActivityDuration.init) ?? .brief
            lowBatteryAlerts = defaults.bool(forKey: "buds.lowBatteryAlerts")
            lowRule = load("buds.lowBatteryRule") ?? .init()
            presetList = load("buds.presets") ?? .init()
            snapshot = BudsSnapshot.load()
            history = (try? JSONDecoder().decode([BudsBatterySample].self, from: Data(contentsOf: historyFile))) ?? []
            pruneHistory()
        }
    }

    func savePreset(_ preset: BudsPreset) { presetList.save(preset) }
    func deletePresets(at offsets: IndexSet) { presetList.delete(at: offsets) }
    func movePresets(from offsets: IndexSet, to destination: Int) {
        presetList.move(from: offsets, to: destination)
    }

    func setLowBatteryAlerts(_ on: Bool) async -> Bool {
        if on, !demo, (try? await UNUserNotificationCenter.current().requestAuthorization(options: [.alert, .sound])) != true {
            return false
        }
        lowBatteryAlerts = on
        if !demo { defaults.set(on, forKey: "buds.lowBatteryAlerts") }
        return true
    }

    func observe(name: String, battery: [BudsBatteryRole: Int], noise: BudsNoise?, at now: Date = .now) {
        guard !demo else { return }
        updateLowBattery(name: name, battery: battery)
        recordHistory(battery, at: now)

        let reading = BudsSnapshot(name: name, left: battery[.left], right: battery[.right],
                                   caseLevel: battery[.caseLevel], noise: noise, updatedAt: now)
        if var previous = snapshot {
            let elapsed = now.timeIntervalSince(previous.updatedAt)
            previous.updatedAt = now
            guard reading != previous || elapsed >= 15 * 60 else { return }
        }
        saveSnapshot(reading)
    }

    func updateSnapshot(name: String, noise: BudsNoise?) {
        guard !demo else { return }
        var reading = snapshot ?? BudsSnapshot()
        reading.name = name
        reading.noise = noise
        if reading != snapshot { saveSnapshot(reading) }
    }

    func resetPair() {
        guard !demo else { return }
        snapshot = nil
        BudsSnapshot.delete()
        WidgetCenter.shared.reloadTimelines(ofKind: BudsSnapshot.widgetKind)
        lowRule = .init()
        defaults.removeObject(forKey: "buds.lowBatteryRule")
        history = []
        try? FileManager.default.removeItem(at: historyFile)
    }

    func pruneHistory(at now: Date = .now) {
        let recent = BudsBatterySample.recent(history, at: now)
        guard recent != history else { return }
        history = recent
        saveHistory()
    }

    private func recordHistory(_ levels: [BudsBatteryRole: Int], at now: Date) {
        pruneHistory(at: now)
        guard !levels.isEmpty else { return }
        let sample = BudsBatterySample(date: now, levels: levels)
        if let last = history.last, now.timeIntervalSince(last.date) < BudsBatterySample.interval {
            // Fill in readings that arrive separately when both earbuds first connect.
            let received = levels.filter { last.levels[$0.key] == nil }
            guard !received.isEmpty else { return }
            history[history.count - 1] = BudsBatterySample(date: last.date, levels: last.levels.merging(received) { old, _ in old })
        } else {
            history.append(sample)
        }
        saveHistory()
    }

    private func updateLowBattery(name: String, battery: [BudsBatteryRole: Int]) {
        let previous = lowRule
        let alerts = lowRule.observe(battery, alertsOn: lowBatteryAlerts)
        if previous != lowRule { store(lowRule, key: "buds.lowBatteryRule") }
        for role in alerts {
            guard let level = battery[role] else { continue }
            let content = UNMutableNotificationContent()
            content.title = "\(name) battery low"
            content.body = "\(role.rawValue) earbud has \(level)% battery left."
            content.sound = .default
            UNUserNotificationCenter.current().add(.init(identifier: "buds.low.\(role.rawValue)", content: content, trigger: nil))
        }
    }

    private func saveSnapshot(_ reading: BudsSnapshot) {
        do {
            try reading.save()
            snapshot = reading
            WidgetCenter.shared.reloadTimelines(ofKind: BudsSnapshot.widgetKind)
        } catch {
            // Retain the last saved reading so another report can retry.
        }
    }

    private func saveHistory() {
        guard !demo else { return }
        do {
            var folder = historyFolder
            try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
            var values = URLResourceValues()
            values.isExcludedFromBackup = true
            try folder.setResourceValues(values)
            try JSONEncoder().encode(history).write(to: historyFile, options: [.atomic, .completeFileProtectionUntilFirstUserAuthentication])
        } catch {
            // History remains available in memory until another reading can retry.
        }
    }

    private func load<T: Decodable>(_ key: String) -> T? {
        defaults.data(forKey: key).flatMap { try? JSONDecoder().decode(T.self, from: $0) }
    }

    private func store<T: Encodable>(_ value: T, key: String) {
        if let data = try? JSONEncoder().encode(value) { defaults.set(data, forKey: key) }
    }
}
