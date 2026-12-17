import HealthKit
import SwiftUI

/*
 Water, food and breathing, logged on the watch. The watch keeps every entry until this app
 says it has it, and sends again until then: so an entry can arrive twice, or after it was
 undone. The ids make that harmless. See Wellness.kt for the other side; the messages must match.
 */

/// One thing the watch logged. `id` is unique for ever; `at` is seconds since 1970.
struct WellEntry: Codable, Equatable, Identifiable {
    enum Kind: String, Codable {
        /// Millilitres.
        case water = "w"
        /// Kilocalories.
        case food = "f"
        /// Seconds spent breathing.
        case breath = "b"
        /// A mood from 1 to 5 (see Mood.swift).
        case mood = "m"
    }

    var id: Int
    var kind: Kind
    var at: Int
    var value: Int
    /// The meal's code, a mood's reason, or empty.
    var meal = ""
    var isSavedToHealth = false
    var needsHealthReplay: Bool?

    var date: Date { Date(timeIntervalSince1970: TimeInterval(at)) }

    var mealName: String? {
        switch meal {
        case "b": "Breakfast"
        case "l": "Lunch"
        case "d": "Dinner"
        case "s": "Snack"
        default: nil
        }
    }

    /// How Health knows this entry: saving it again, or removing it, finds the same sample.
    var syncIdentifier: String { Self.syncIdentifier(id) }
    static func syncIdentifier(_ id: Int) -> String { "notwearable-well-\(id)" }
}

/// A "well" message from the watch: what it logged, what it undid, and its daily targets.
struct WellBatch: Equatable {
    var adds: [WellEntry] = []
    /// Entries that can't be read. They are confirmed anyway: sending them again would not help.
    var unreadable: [Int] = []
    var removals: [Int] = []
    var waterGoal: Int?
    var foodGoal: Int?
    /// Energy to burn and active minutes; an older watch app sends neither.
    var burnGoal: Int?
    var activeGoal: Int?

    init() {}

    init?(_ json: [String: Any]) {
        guard json["t"] as? String == "well" else { return nil }
        for case let row as [Any] in json["add"] as? [Any] ?? [] {
            guard let id = row.first as? Int else { continue }
            guard row.count >= 4, let code = row[1] as? String, let kind = WellEntry.Kind(rawValue: code),
                  let at = row[2] as? Int, let value = row[3] as? Int, value > 0, value <= 1_000_000,
                  kind != .mood || value <= 5 else {
                unreadable.append(id)
                continue
            }
            adds.append(WellEntry(id: id, kind: kind, at: at, value: value, meal: row.count > 4 ? row[4] as? String ?? "" : ""))
        }
        removals = (json["del"] as? [Any] ?? []).compactMap { $0 as? Int }
        let goals = json["goal"] as? [String: Any]
        waterGoal = goals?["w"] as? Int
        foodGoal = goals?["f"] as? Int
        burnGoal = goals?["e"] as? Int
        activeGoal = goals?["a"] as? Int
    }
}

/// Everything the watch logged that this app still needs, and what it must remember to stay right.
struct WellnessLog: Codable, Equatable {
    private static let keepDays = 60
    /// The mood history is for looking back further.
    private static let keepMoodDays = 365
    private static let rememberedIds = 1000

    var entries: [WellEntry] = []
    /// Undone on the watch. A copy of one that arrives later must not come back.
    var removed: [Int] = []
    /// Saved to Health, then undone: still to be taken out of it.
    var pendingRemovals: [Int] = []
    var waterGoal: Int?
    var foodGoal: Int?
    var burnGoal: Int?
    var activeGoal: Int?

    /// The watch has an app that logs these.
    var hasWatchData: Bool { waterGoal != nil || foodGoal != nil || !entries.isEmpty }

    var unsaved: [WellEntry] { entries.filter { !$0.isSavedToHealth || $0.needsHealthReplay == true } }

    /// What the watch has now got: confirmed so that it lets go of them.
    struct Answer: Equatable {
        var added: [Int]
        var removed: [Int]
    }

    /// Takes in a message. Safe to repeat, in any order.
    mutating func receive(_ batch: WellBatch, now: Date = .now) -> Answer {
        if let goal = batch.waterGoal, goal > 0 { waterGoal = goal }
        if let goal = batch.foodGoal, goal > 0 { foodGoal = goal }
        if let goal = batch.burnGoal, goal > 0 { burnGoal = goal }
        if let goal = batch.activeGoal, goal > 0 { activeGoal = goal }
        var confirmed = batch.unreadable
        for entry in batch.adds {
            confirmed.append(entry.id)
            if entries.contains(where: { $0.id == entry.id }) || removed.contains(entry.id) { continue }
            entries.append(entry)
        }
        for id in batch.removals {
            if let index = entries.firstIndex(where: { $0.id == id }) {
                if entries[index].isSavedToHealth { Self.append(id, to: &pendingRemovals) }
                entries.remove(at: index)
            }
            Self.append(id, to: &removed)
        }
        let oldest = Int(now.timeIntervalSince1970) - Self.keepDays * 86_400
        let oldestMood = Int(now.timeIntervalSince1970) - Self.keepMoodDays * 86_400
        entries.removeAll { $0.at < ($0.kind == .mood ? oldestMood : oldest) }
        if removed.count > Self.rememberedIds { removed.removeFirst(removed.count - Self.rememberedIds) }
        if pendingRemovals.count > Self.rememberedIds {
            pendingRemovals.removeFirst(pendingRemovals.count - Self.rememberedIds)
        }
        return Answer(added: confirmed, removed: batch.removals)
    }

    /// The entry is in Health. If it was undone while it was being saved, it has to come out again.
    mutating func markSaved(_ id: Int) {
        if let index = entries.firstIndex(where: { $0.id == id }) {
            entries[index].isSavedToHealth = true
            entries[index].needsHealthReplay = nil
        } else {
            Self.append(id, to: &pendingRemovals)
        }
    }

    mutating func finishedRemoving(_ ids: [Int]) {
        pendingRemovals.removeAll { ids.contains($0) }
    }

    /// Water in millilitres, food in kilocalories, breathing in seconds, on the calendar day of `day`.
    func total(_ kind: WellEntry.Kind, on day: Date = .now, calendar: Calendar = .current) -> Int {
        entries.filter { $0.kind == kind && calendar.isDate($0.date, inSameDayAs: day) }.reduce(0) { $0 + $1.value }
    }

    private static func append(_ id: Int, to list: inout [Int]) {
        if !list.contains(id) { list.append(id) }
    }
}

extension Message {
    /// Tells the watch which entries are here (so it stops sending them) and which removals are done.
    static func wellAck(_ answer: WellnessLog.Answer) -> Data {
        json("wellack", ["add": answer.added, "del": answer.removed])
    }
}

/// How amounts are written, in the user's region.
enum WellFormat {
    static var usesOunces: Bool { Locale.current.measurementSystem == .us }

    static func water(_ ml: Int, ounces: Bool = usesOunces) -> String {
        guard ounces else { return "\(ml.formatted()) ml" }
        let amount = Double(ml) / 29.5735
        return "\(amount.formatted(.number.precision(.fractionLength(0...1)))) fl oz"
    }

    static func calories(_ kcal: Int) -> String { "\(kcal.formatted()) kcal" }

    static func minutes(_ seconds: Int) -> String {
        seconds < 60 ? "\(seconds) s" : "\((seconds + 30) / 60) min"
    }
}

extension WellEntry {
    /// What Health stores: water in ml, food as dietary energy, breathing as mindful time, mood as
    /// State of Mind (nil before iOS 18, which has none).
    /// The sync identifier makes saving the same entry twice a no-op, and lets it be removed later.
    func sample(device: HKDevice?) -> HKSample? {
        var metadata: [String: Any] = [HKMetadataKeySyncIdentifier: syncIdentifier, HKMetadataKeySyncVersion: 1]
        switch kind {
        case .water:
            return HKQuantitySample(
                type: HKQuantityType(.dietaryWater), quantity: HKQuantity(unit: .literUnit(with: .milli), doubleValue: Double(value)),
                start: date, end: date, device: device, metadata: metadata
            )
        case .food:
            if let mealName { metadata[HKMetadataKeyFoodType] = mealName }
            return HKQuantitySample(
                type: HKQuantityType(.dietaryEnergyConsumed),
                quantity: HKQuantity(unit: .kilocalorie(), doubleValue: Double(value)),
                start: date, end: date, device: device, metadata: metadata
            )
        case .breath:
            return HKCategorySample(
                type: HKCategoryType(.mindfulSession), value: HKCategoryValue.notApplicable.rawValue,
                start: date, end: date.addingTimeInterval(TimeInterval(value)), device: device, metadata: metadata
            )
        case .mood:
            guard #available(iOS 18.0, *) else { return nil }
            return stateOfMind(metadata: metadata)
        }
    }

    var healthType: HKSampleType? {
        switch kind {
        case .water: return HKQuantityType(.dietaryWater)
        case .food: return HKQuantityType(.dietaryEnergyConsumed)
        case .breath: return HKCategoryType(.mindfulSession)
        case .mood:
            guard #available(iOS 18.0, *) else { return nil }
            return HKObjectType.stateOfMindType()
        }
    }
}

/// Keeps what the watch logged, answers it, and saves it to Health.
@MainActor
final class WellnessService: ObservableObject {
    @Published private(set) var log: WellnessLog
    private let file: URL?
    private var isSyncing = false
    private var runsAgain = false

    /// Nil keeps it in memory only.
    init(file: URL? = WellnessService.defaultFile) {
        self.file = file
        log = file.flatMap { try? Data(contentsOf: $0) }.flatMap { try? JSONDecoder().decode(WellnessLog.self, from: $0) }
            ?? WellnessLog()
    }

    nonisolated static var defaultFile: URL { .applicationSupportDirectory.appending(path: "wellness.json") }

    /// A message from the watch. Returns the answer, once what it says is kept; nil if it can't be,
    /// so that the watch sends it again.
    func receive(_ json: [String: Any]) -> Data? {
        guard let batch = WellBatch(json) else { return nil }
        var new = log
        let answer = new.receive(batch)
        guard save(new) else { return nil }
        log = new
        return Message.wellAck(answer)
    }

    func replayHealthHistory() -> Bool {
        var new = log
        for index in new.entries.indices where new.entries[index].isSavedToHealth {
            new.entries[index].needsHealthReplay = true
        }
        guard save(new) else { return false }
        log = new
        return true
    }

    /// Saves what isn't in Health yet and takes out what was undone. Harmless to repeat.
    func syncHealth(_ health: HealthExporter, watch: String?) async {
        guard !isSyncing else {
            runsAgain = true
            return
        }
        isSyncing = true
        defer { isSyncing = false }
        repeat {
            runsAgain = false
            let waiting = log.unsaved
            if !waiting.isEmpty {
                let saved = await health.save(waiting, watch: watch)
                if !saved.isEmpty { change { log in saved.forEach { log.markSaved($0) } } }
            }
            // After saving, so that an entry undone while it was being saved is taken out as well
            let removals = log.pendingRemovals
            if !removals.isEmpty, await health.remove(removals) { change { $0.finishedRemoving(removals) } }
        } while runsAgain
    }

    private func change(_ edit: (inout WellnessLog) -> Void) {
        var new = log
        edit(&new)
        // Not kept on disk: Health ignores a second save of the same entry, so it is only redone
        _ = save(new)
        log = new
    }

    private func save(_ new: WellnessLog) -> Bool {
        guard let file else { return true }
        do {
            try FileManager.default.createDirectory(at: file.deletingLastPathComponent(), withIntermediateDirectories: true)
            // Also writable while the phone is locked, when most syncs happen
            try JSONEncoder().encode(new).write(to: file, options: [.atomic, .completeFileProtectionUntilFirstUserAuthentication])
            // Mood is in here: not for iCloud. Set each time, as an atomic write makes a new file.
            var url = file
            var values = URLResourceValues()
            values.isExcludedFromBackup = true
            try? url.setResourceValues(values)
            return true
        } catch {
            return false
        }
    }
}

// MARK: - The Summary screen

/// Today's water, food and breathing, once the watch has said it logs them.
struct WellnessCard: View {
    @EnvironmentObject private var companion: Companion

    var body: some View { WellnessSummary(wellness: companion.wellness) }
}

private struct WellnessSummary: View {
    @ObservedObject var wellness: WellnessService

    var body: some View {
        if wellness.log.hasWatchData {
            // Every minute, so that a new day starts at midnight
            TimelineView(.everyMinute) { context in
                let log = wellness.log
                VStack(alignment: .leading, spacing: 12) {
                    Text("Water, Food, Breathing").font(.headline)
                    HStack(alignment: .top, spacing: 12) {
                        tile(
                            "Water", symbol: "drop.fill", color: .cyan,
                            value: WellFormat.water(log.total(.water, on: context.date)),
                            caption: log.waterGoal.map { "of \(WellFormat.water($0))" }
                        )
                        tile(
                            "Food", symbol: "fork.knife", color: .orange,
                            value: WellFormat.calories(log.total(.food, on: context.date)),
                            caption: log.foodGoal.map { "of \(WellFormat.calories($0))" }
                        )
                        tile(
                            "Breathing", symbol: "lungs.fill", color: .indigo,
                            value: WellFormat.minutes(log.total(.breath, on: context.date)), caption: "today"
                        )
                    }
                }
                .card()
            }
        }
    }

    private func tile(_ title: String, symbol: String, color: Color, value: String, caption: String?) -> some View {
        VStack(alignment: .leading, spacing: 4) {
            Label(title, systemImage: symbol)
                .font(.caption.weight(.semibold))
                .foregroundStyle(color)
                .lineLimit(1)
                .minimumScaleFactor(0.8)
            Text(value)
                .font(.system(.subheadline, design: .rounded, weight: .semibold))
                .lineLimit(2)
                .minimumScaleFactor(0.8)
            if let caption { Text(caption).font(.caption2).foregroundStyle(.secondary).lineLimit(2) }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .accessibilityElement(children: .combine)
    }
}
