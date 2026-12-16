import Foundation
import HealthKit

/// A day of flow as Apple Health has it.
struct FlowRecord: Equatable {
    var day: Day
    /// Nil is a period start with no flow logged: Health's "unspecified".
    var flow: CycleFlow?
    /// Health needs to be told which day starts a cycle.
    var isCycleStart: Bool
    /// Rises when the day is logged again, so Health replaces what it has.
    var version: Int

    /// One sample for a day, however often it's saved.
    var syncIdentifier: String { "notwearable-cycle-\(day.text)" }
}

/// What goes to Apple Health: the flow, and nothing else. Symptoms and period ends stay in Not Wearable.
enum CycleHealth {
    /// A record for each day that has a flow or starts a period.
    static func records(_ entries: [CycleEntry]) -> [FlowRecord] {
        let starts = Set(CycleMath.starts(entries))
        let days = Set(entries.filter { $0.kind == .flow }.map(\.day)).union(starts).sorted()
        return days.map { day in
            let logged = entries.filter { $0.day == day && ($0.kind == .flow || $0.kind == .start) }
            return FlowRecord(
                day: day, flow: CycleMath.flow(entries, on: day), isCycleStart: starts.contains(day),
                version: max(1, logged.map(\.time).max() ?? 1)
            )
        }
    }
}

/// Writes the flow to Apple Health. Only if it was turned on, only what's new or changed, and
/// Health keeps one sample a day, so saving again does no harm.
@MainActor
final class CycleHealthWriter {
    private let store = HKHealthStore()
    private static let type = HKCategoryType(.menstrualFlow)

    static var isAvailable: Bool { HKHealthStore.isHealthDataAvailable() && Signing.allowsHealthKit }

    /// Asks Health for permission to save the flow; true when it's allowed.
    func requestAccess() async -> Bool {
        guard Self.isAvailable else { return false }
        do {
            try await store.requestAuthorization(toShare: [Self.type], read: [])
        } catch {
            return false
        }
        return store.authorizationStatus(for: Self.type) == .sharingAuthorized
    }

    /// Saves the records that Health doesn't have in this version yet; returns what it saved.
    func save(_ records: [FlowRecord], alreadySaved: [String: Int]) async -> [String: Int] {
        guard Self.isAvailable, store.authorizationStatus(for: Self.type) == .sharingAuthorized else { return [:] }
        let waiting = records.filter { alreadySaved[$0.day.text] != $0.version }
        guard !waiting.isEmpty else { return [:] }
        do {
            try await store.save(waiting.map(Self.sample))
            return Dictionary(uniqueKeysWithValues: waiting.map { ($0.day.text, $0.version) })
        } catch {
            return [:]
        }
    }

    /// A day of flow. Health's menstrual flow needs to say whether it starts a cycle.
    static func sample(_ record: FlowRecord) -> HKCategorySample {
        let value: HKCategoryValueMenstrualFlow = switch record.flow {
        case .light: .light
        case .medium: .medium
        case .heavy: .heavy
        case nil: .unspecified
        }
        // From the start of the day to its last second
        let start = record.day.date
        let end = (Calendar.current.date(byAdding: .day, value: 1, to: start) ?? start.addingTimeInterval(86_400))
            .addingTimeInterval(-1)
        return HKCategorySample(
            type: type, value: value.rawValue, start: start, end: end,
            metadata: [
                HKMetadataKeyMenstrualCycleStart: record.isCycleStart,
                HKMetadataKeySyncIdentifier: record.syncIdentifier,
                HKMetadataKeySyncVersion: record.version
            ]
        )
    }
}
