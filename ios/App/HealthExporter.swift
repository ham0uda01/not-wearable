import CoreLocation
import Foundation
import HealthKit
import UIKit

/// Saves the watch's records to Apple Health. HealthCounts.swift has what it reads there.
@MainActor
final class HealthExporter: ObservableObject {
    enum State: Equatable {
        case off, on
        /// This copy of the app was signed without Apple Health, or the device has none.
        case unavailable
        case failed(String)
    }

    @Published private(set) var state: State
    @Published private(set) var missingWriteAccess: [HealthType] = []
    @Published private(set) var exportsHRV = UserDefaults.standard.bool(forKey: "healthHRV")
    @Published private(set) var hrvIssue: String?
    @Published private(set) var estimatesActiveEnergy = UserDefaults.standard.bool(forKey: "healthDailyActiveEnergy")
    @Published private(set) var exportsMood = UserDefaults.standard.bool(forKey: "healthMood")
    @Published private(set) var allowed: Set<HealthExportProgress.Kind> = []
    @Published private(set) var issues: [HealthExportProgress.Kind: String] = [:]
    @Published private(set) var waitingForUnlock = false
    @Published private var progress = HealthExportProgress()
    let store = HKHealthStore()
    private let defaults = UserDefaults.standard
    var requestSync: (() async -> Void)?

    private static let enabledKey = "healthEnabled"
    private static let hrvKey = "healthHRV"
    private static let energyKey = "healthDailyActiveEnergy"
    private static let progressKey = "healthExportProgress"
    private static let dailyEnergyTag = "NotWearableDailyActiveEnergyEstimate"
    private static let hrvType = HKQuantityType(.heartRateVariabilitySDNN)
    private static let energyType = HKQuantityType(.activeEnergyBurned)
    private static let batchSize = 500

    /// The user wants Health used, and this install can.
    var isOn: Bool { state != .unavailable && defaults.bool(forKey: Self.enabledKey) }

    init() {
        if !HKHealthStore.isHealthDataAvailable() || !Signing.allowsHealthKit {
            state = .unavailable
        } else {
            state = defaults.bool(forKey: Self.enabledKey) ? .on : .off
        }
        if let saved = defaults.data(forKey: Self.progressKey),
           let loaded = try? JSONDecoder().decode(HealthExportProgress.self, from: saved) {
            progress = loaded
        }
        refreshAccess()
    }

    private static let types: [HealthType: HKSampleType] = [
        .steps: HKQuantityType(.stepCount),
        .distance: HKQuantityType(.distanceWalkingRunning),
        .floors: HKQuantityType(.flightsClimbed),
        .heartRate: HKQuantityType(.heartRate),
        .sleep: HKCategoryType(.sleepAnalysis)
    ]

    /// What the watch's water, food and breathing are saved as.
    private static let wellnessTypes: [HKSampleType] = [
        HKQuantityType(.dietaryWater), HKQuantityType(.dietaryEnergyConsumed), HKCategoryType(.mindfulSession)
    ]

    /// Whether the user chose to save mood check-ins to Health.
    static let moodKey = "healthMood"

    /// State of Mind, from iOS 18. Allowed separately, when the user asks for it.
    private static var moodTypes: [HKSampleType] {
        guard #available(iOS 18.0, *) else { return [] }
        return [HKObjectType.stateOfMindType()]
    }

    func saveMood(_ on: Bool) async {
        if on, !Self.moodTypes.isEmpty {
            do {
                try await store.requestAuthorization(toShare: Set(Self.moodTypes), read: [])
            } catch {
                report(error, for: .mood)
                return
            }
        }
        defaults.set(on, forKey: Self.moodKey)
        exportsMood = on
        refreshAccess()
        await requestSync?()
    }

    private static let shared = Set(types.values).union([
        HKWorkoutType.workoutType(), HKSeriesType.workoutRoute(), HKQuantityType(.activeEnergyBurned)
    ])
    .union(wellnessTypes)

    /// What the iPhone counts as well, and the weight, for a workout's energy without that at rest.
    private static let read: Set<HKObjectType> = [
        HKQuantityType(.stepCount), HKQuantityType(.distanceWalkingRunning), HKQuantityType(.flightsClimbed),
        HKQuantityType(.bodyMass)
    ]

    /// Turned on by a version that didn't know all of these yet. Health then asks about the new ones only.
    func shouldAskAgain() async -> Bool {
        guard isOn else { return false }
        return (try? await store.statusForAuthorizationRequest(toShare: Self.shared, read: Self.read)) == .shouldRequest
    }

    func turnOn() async {
        do {
            try await store.requestAuthorization(toShare: Self.shared, read: Self.read)
            defaults.set(true, forKey: Self.enabledKey)
            state = .on
            refreshAccess()
        } catch {
            state = .failed(error.localizedDescription)
        }
    }

    func turnOff() {
        defaults.set(false, forKey: Self.enabledKey)
        state = .off
        waitingForUnlock = false
        issues = [:]
        refreshAccess()
    }

    func setHRVExport(_ enabled: Bool) async {
        hrvIssue = nil
        guard enabled else {
            exportsHRV = false
            defaults.set(false, forKey: Self.hrvKey)
            refreshAccess()
            return
        }
        guard isOn else { return }
        do {
            try await store.requestAuthorization(toShare: [Self.hrvType], read: [])
            exportsHRV = true
            defaults.set(true, forKey: Self.hrvKey)
            refreshAccess()
            await requestSync?()
        } catch {
            hrvIssue = error.localizedDescription
        }
    }

    func setEstimatedEnergy(_ enabled: Bool) async {
        if enabled {
            guard isOn else { return }
            do {
                try await store.requestAuthorization(toShare: [Self.energyType], read: [HKQuantityType(.bodyMass)])
            } catch {
                report(error, for: .estimatedEnergy)
                return
            }
        }
        estimatesActiveEnergy = enabled
        defaults.set(enabled, forKey: Self.energyKey)
        refreshAccess()
        if enabled { await requestSync?() }
    }

    func lastSaved(_ kind: HealthExportProgress.Kind) -> Date? { progress.lastSaved[kind] }

    func switchIsOff(_ kind: HealthExportProgress.Kind) -> Bool {
        switch kind {
        case .mood: !exportsMood
        case .hrv: !exportsHRV
        case .estimatedEnergy: !estimatesActiveEnergy
        default: false
        }
    }

    func refreshAccess() {
        allowed = Set(HealthExportProgress.Kind.allCases.filter { kind in
            guard state != .unavailable, let type = Self.sampleType(kind) else { return false }
            return store.authorizationStatus(for: type) == .sharingAuthorized
        })
        if exportsHRV {
            hrvIssue = allowed.contains(.hrv) ? nil : "Allow Heart Rate Variability in Apple Health."
        }
        missingWriteAccess = Self.types.keys.sorted { $0.rawValue < $1.rawValue }.filter {
            guard let kind = HealthExportProgress.Kind(record: $0) else { return false }
            return isOn && !allowed.contains(kind)
        }
    }

    private static func sampleType(_ kind: HealthExportProgress.Kind) -> HKSampleType? {
        switch kind {
        case .steps: return types[.steps]
        case .distance: return types[.distance]
        case .floors: return types[.floors]
        case .heartRate: return types[.heartRate]
        case .sleep: return types[.sleep]
        case .workouts: return HKWorkoutType.workoutType()
        case .routes: return HKSeriesType.workoutRoute()
        case .workoutEnergy, .estimatedEnergy: return energyType
        case .water: return HKQuantityType(.dietaryWater)
        case .food: return HKQuantityType(.dietaryEnergyConsumed)
        case .breathing: return HKCategoryType(.mindfulSession)
        case .mood: return moodTypes.first
        case .hrv: return hrvType
        }
    }

    func beginSync() -> Bool {
        refreshAccess()
        guard isOn else { return false }
        waitingForUnlock = !UIApplication.shared.isProtectedDataAvailable
        return !waitingForUnlock
    }

    func resetProgress() {
        progress.reset()
        persist()
    }

    private func persist() {
        if let encoded = try? JSONEncoder().encode(progress) {
            defaults.set(encoded, forKey: Self.progressKey)
        }
    }

    private func report(_ error: Error, for kind: HealthExportProgress.Kind) {
        if (error as? HKError)?.code == .errorDatabaseInaccessible || !UIApplication.shared.isProtectedDataAvailable {
            waitingForUnlock = true
        } else {
            issues[kind] = error.localizedDescription
        }
        refreshAccess()
    }

    private func markedSaved(_ kind: HealthExportProgress.Kind) {
        progress.lastSaved[kind] = .now
        issues[kind] = nil
        persist()
    }

    private static func device(_ watch: String?) -> HKDevice {
        HKDevice(name: "Galaxy Watch", manufacturer: "Samsung", model: watch, hardwareVersion: nil,
                 firmwareVersion: nil, softwareVersion: nil, localIdentifier: nil, udiDeviceIdentifier: nil)
    }

    /// All cursors are scoped to the watch store and the type. Only a completed HealthKit write commits a batch.
    func export(_ archive: HealthArchive, watch: String?) async {
        guard isOn, !waitingForUnlock else { return }
        let device = Self.device(watch)
        for type in HealthType.allCases {
            guard let kind = HealthExportProgress.Kind(record: type), allowed.contains(kind),
                  !switchIsOff(kind) else { continue }
            await exportRecords(archive, type: type, kind: kind) {
                Self.sample($0, storeId: archive.storeId, device: device)
            }
        }
    }

    private func exportRecords(
        _ archive: HealthArchive, type: HealthType, kind: HealthExportProgress.Kind,
        sample: (HealthRecord) -> HKSample?
    ) async {
        let waiting = progress.pending(
            archive.byType[type, default: []], kind: kind, store: archive.storeId,
            canWrite: isOn && allowed.contains(kind) && !switchIsOff(kind), locked: waitingForUnlock
        )
        for start in stride(from: 0, to: waiting.count, by: Self.batchSize) {
            guard isOn, !waitingForUnlock, allowed.contains(kind), !switchIsOff(kind) else { return }
            let batch = waiting[start..<min(start + Self.batchSize, waiting.count)]
            guard let last = batch.last else { return }
            let samples = batch.compactMap(sample)
            do {
                if !samples.isEmpty { try await saveSamples(samples) }
                progress.complete(kind, store: archive.storeId, through: last.id, savedAt: samples.isEmpty ? nil : .now)
                issues[kind] = nil
                persist()
            } catch {
                report(error, for: kind)
                return
            }
        }
    }

    private func ownSamples(
        _ type: HKSampleType, matching predicate: NSPredicate, limit: Int = HKObjectQueryNoLimit
    ) async throws -> [HKSample] {
        let own = NSCompoundPredicate(andPredicateWithSubpredicates: [HKQuery.predicateForObjects(from: HKSource.default()), predicate])
        return try await withCheckedThrowingContinuation { continuation in
            let query = HKSampleQuery(sampleType: type, predicate: own, limit: limit, sortDescriptors: nil) { _, samples, error in
                if let error { continuation.resume(throwing: error) }
                else { continuation.resume(returning: samples ?? []) }
            }
            store.execute(query)
        }
    }

    private func saveSamples(_ samples: [HKSample]) async throws {
        do {
            try await store.save(samples)
        } catch let error as HKError where error.code == .errorInvalidArgument {
            // If HealthKit rejected a repeated write, retry just the samples that are absent.
            guard let type = samples.first?.sampleType else { throw error }
            let ids = samples.compactMap { $0.metadata?[HKMetadataKeySyncIdentifier] as? String }
            guard ids.count == samples.count else { throw error }
            let query = HKQuery.predicateForObjects(withMetadataKey: HKMetadataKeySyncIdentifier, allowedValues: ids)
            let existing = try await ownSamples(type, matching: query)
            let known = Set(existing.compactMap { $0.metadata?[HKMetadataKeySyncIdentifier] as? String })
            guard !known.isEmpty else { throw error }
            let missing: [HKSample] = zip(samples, ids).compactMap { sample, id in known.contains(id) ? nil : sample }
            if !missing.isEmpty { try await store.save(missing) }
        }
    }

    private static func matching(_ identifier: String) -> NSPredicate {
        HKQuery.predicateForObjects(withMetadataKey: HKMetadataKeySyncIdentifier, allowedValues: [identifier])
    }

    private static func metadata(_ identifier: String) -> [String: Any] {
        [HKMetadataKeySyncIdentifier: identifier, HKMetadataKeySyncVersion: 1]
    }

    /// Workouts, routes and workout energy can be allowed or retried independently.
    func saveWorkout(_ workout: Workout, name: String, watch: String?) async {
        guard isOn, !waitingForUnlock else { return }
        let done = progress.workouts[workout.id, default: []]
        guard allowed.contains(.workouts) || done.contains(.workouts) else { return }
        let routePending = workout.hasRoute && allowed.contains(.routes) && !done.contains(.routes)
        let energyPending = allowed.contains(.workoutEnergy) && !done.contains(.workoutEnergy)
        guard (allowed.contains(.workouts) && !done.contains(.workouts)) || routePending || energyPending else { return }
        let device = Self.device(watch)
        let identifier = "notwearable-workout-\(workout.id)"
        let saved: HKWorkout
        do {
            if let existing = try await ownSamples(HKWorkoutType.workoutType(), matching: Self.matching(identifier), limit: 1).first as? HKWorkout {
                saved = existing
            } else {
                guard allowed.contains(.workouts) else { return }
                var metadata = Self.metadata(identifier)
                metadata[HKMetadataKeyIndoorWorkout] = workout.sport.isIndoor
                metadata[HKMetadataKeyWorkoutBrandName] = name
                if workout.ascent > 0 {
                    metadata[HKMetadataKeyElevationAscended] = HKQuantity(unit: .meter(), doubleValue: workout.ascent)
                }
                var energy: HKQuantity?
                if energyPending {
                    do {
                        let active = Self.activeEnergy(of: workout, weight: try await weight())
                        if active > 0 {
                            try await clearOverlappingEstimates(workout)
                            energy = HKQuantity(unit: .kilocalorie(), doubleValue: active)
                        }
                    } catch { report(error, for: .workoutEnergy) }
                }
                guard isOn, !waitingForUnlock else { return }
                saved = HKWorkout(
                    activityType: workout.sport.healthType, start: workout.startDate, end: workout.endDate,
                    duration: TimeInterval(workout.active), totalEnergyBurned: energy,
                    totalDistance: workout.distance > 0 ? HKQuantity(unit: .meter(), doubleValue: workout.distance) : nil,
                    device: device, metadata: metadata
                )
                try await store.save(saved)
            }
            if !done.contains(.workouts) {
                progress.workouts[workout.id, default: []].insert(.workouts)
                markedSaved(.workouts)
            }
        } catch {
            report(error, for: .workouts)
            return
        }
        if energyPending, isOn, !waitingForUnlock { await saveWorkoutEnergy(workout, saved: saved, device: device) }
        if routePending, isOn, !waitingForUnlock { await saveRoute(workout, saved: saved, device: device) }
    }

    private func clearOverlappingEstimates(_ workout: Workout) async throws {
        let dates = HKQuery.predicateForSamples(withStart: workout.startDate, end: workout.endDate, options: [])
        let tagged = HKQuery.predicateForObjects(withMetadataKey: Self.dailyEnergyTag, allowedValues: [true])
        let previous = try await ownSamples(
            Self.energyType, matching: NSCompoundPredicate(andPredicateWithSubpredicates: [dates, tagged])
        ).filter { $0.startDate < workout.endDate && workout.startDate < $0.endDate }
        if !previous.isEmpty { try await store.delete(previous) }
    }

    private func saveWorkoutEnergy(_ workout: Workout, saved: HKWorkout, device: HKDevice) async {
        do {
            // A late workout can arrive after estimates for the same interval. Clear those before adding energy.
            try await clearOverlappingEstimates(workout)

            let identifier = "notwearable-energy-\(workout.id)"
            let matching = Self.matching(identifier)
            let associated = NSCompoundPredicate(andPredicateWithSubpredicates: [matching, HKQuery.predicateForObjects(from: saved)])
            let attached = try await ownSamples(Self.energyType, matching: associated, limit: 1)
            if attached.isEmpty {
                // Older installs could save the sample but fail to attach it.
                if let existing = try await ownSamples(Self.energyType, matching: matching, limit: 1).first {
                    try await store.addSamples([existing], to: saved)
                } else {
                    let energy: Double
                    if let total = saved.totalEnergyBurned {
                        energy = total.doubleValue(for: .kilocalorie())
                    } else {
                        energy = Self.activeEnergy(of: workout, weight: try await weight())
                    }
                    guard energy > 0, workout.end > workout.start else {
                        progress.workouts[workout.id, default: []].insert(.workoutEnergy)
                        issues[.workoutEnergy] = nil
                        persist()
                        return
                    }
                    let sample = HKQuantitySample(
                        type: Self.energyType, quantity: HKQuantity(unit: .kilocalorie(), doubleValue: energy),
                        start: workout.startDate, end: workout.endDate, device: device, metadata: Self.metadata(identifier)
                    )
                    // Saving first preserves the watch device. An interrupted attachment finds this same sample again.
                    try await saveSamples([sample])
                    if let written = try await ownSamples(Self.energyType, matching: matching, limit: 1).first {
                        try await store.addSamples([written], to: saved)
                    } else {
                        try await store.addSamples([sample], to: saved)
                    }
                }
            }
            progress.workouts[workout.id, default: []].insert(.workoutEnergy)
            markedSaved(.workoutEnergy)
        } catch { report(error, for: .workoutEnergy) }
    }

    private func saveRoute(_ workout: Workout, saved: HKWorkout, device: HKDevice) async {
        do {
            let associated = HKQuery.predicateForObjects(from: saved)
            if try await ownSamples(HKSeriesType.workoutRoute(), matching: associated, limit: 1).isEmpty {
                let locations = workout.points.compactMap { point -> CLLocation? in
                    guard let coordinate = point.coordinate else { return nil }
                    return CLLocation(
                        coordinate: coordinate, altitude: point.altitude ?? 0, horizontalAccuracy: 8,
                        verticalAccuracy: point.altitude == nil ? -1 : 5,
                        timestamp: workout.startDate.addingTimeInterval(TimeInterval(point.time))
                    )
                }
                let route = HKWorkoutRouteBuilder(healthStore: store, device: device)
                try await route.insertRouteData(locations)
                _ = try await route.finishRoute(with: saved, metadata: Self.metadata("notwearable-route-\(workout.id)"))
            }
            progress.workouts[workout.id, default: []].insert(.routes)
            markedSaved(.routes)
        } catch { report(error, for: .routes) }
    }

    func exportEstimatedEnergy(_ archive: HealthArchive, workouts: [Workout], watch: String?) async {
        guard isOn, !waitingForUnlock, estimatesActiveEnergy, allowed.contains(.estimatedEnergy),
              let calories = archive.byType[.calories] else { return }
        let after = progress.cursor(for: .estimatedEnergy, store: archive.storeId)
        guard let first = calories.lazy.filter({ $0.id > after }).map(\.startDate).min() else { return }
        do {
            let dates = HKQuery.predicateForSamples(withStart: first, end: nil, options: [])
            let saved = try await ownSamples(HKWorkoutType.workoutType(), matching: dates)
            let intervals = workouts.compactMap { Self.interval($0.startDate, $0.endDate) } +
                saved.compactMap { Self.interval($0.startDate, $0.endDate) }
            let bodyMass = try await weight()
            let device = Self.device(watch)
            await exportRecords(archive, type: .calories, kind: .estimatedEnergy) { record in
                guard let energy = Self.estimatedActiveEnergy(record, weight: bodyMass, workouts: intervals) else { return nil }
                var metadata = Self.metadata("notwearable-active-\(archive.storeId)-\(record.id)")
                metadata[Self.dailyEnergyTag] = true
                return HKQuantitySample(
                    type: Self.energyType, quantity: HKQuantity(unit: .kilocalorie(), doubleValue: energy),
                    start: record.startDate, end: record.endDate, device: device, metadata: metadata
                )
            }
        } catch { report(error, for: .estimatedEnergy) }
    }

    private static func interval(_ start: Date, _ end: Date) -> DateInterval? {
        end > start ? DateInterval(start: start, end: end) : nil
    }

    /// The watch reports total energy for the interval. Overlapping workout intervals cannot be split reliably.
    static func estimatedActiveEnergy(_ record: HealthRecord, weight: Double?, workouts: [DateInterval]) -> Double? {
        guard record.type == .calories, record.duration > 0, record.value.isFinite,
              !workouts.contains(where: { $0.start < record.endDate && record.startDate < $0.end }) else { return nil }
        let active = Double(record.value) - (weight ?? 70) * Double(record.duration) / 3600
        return active > 0 ? active : nil
    }

    /// The latest available weight, in kilograms. If Health is locked, defer the estimate.
    private func weight() async throws -> Double? {
        let query = HKSampleQueryDescriptor(
            predicates: [.quantitySample(type: HKQuantityType(.bodyMass))],
            sortDescriptors: [SortDescriptor(\.endDate, order: .reverse)], limit: 1
        )
        do {
            let kilograms = try await query.result(for: store).first?.quantity.doubleValue(for: .gramUnit(with: .kilo))
            return kilograms.flatMap { $0.isFinite && $0 > 0 ? $0 : nil }
        } catch let error as HKError where error.code == .errorNoData {
            return nil
        }
    }

    /// The workout's energy without what the body uses anyway: about 1 kcal an hour for each kilogram.
    static func activeEnergy(of workout: Workout, weight: Double?) -> Double {
        max(0, workout.calories - (weight ?? 70) * Double(workout.active) / 3600)
    }

    /// Saves what the watch logged as water, food and breathing; returns the ids that are in Health
    /// now. Saving one again changes nothing: the sync identifier is the same.
    func save(_ entries: [WellEntry], watch: String?) async -> [Int] {
        guard isOn, !waitingForUnlock else { return [] }
        let device = Self.device(watch)
        var saved: [Int] = []
        for kind in HealthExportProgress.Kind.wellness {
            guard isOn, !waitingForUnlock, allowed.contains(kind), !switchIsOff(kind) else { continue }
            let waiting = entries.filter { HealthExportProgress.Kind(wellness: $0.kind) == kind }
            for start in stride(from: 0, to: waiting.count, by: Self.batchSize) {
                guard isOn, !waitingForUnlock, !switchIsOff(kind) else { break }
                let batch = waiting[start..<min(start + Self.batchSize, waiting.count)]
                let samples = batch.compactMap { entry in entry.sample(device: device).map { (entry.id, $0) } }
                guard !samples.isEmpty else { continue }
                do {
                    try await saveSamples(samples.map { $0.1 })
                    saved += samples.map { $0.0 }
                    markedSaved(kind)
                } catch {
                    report(error, for: kind)
                    break
                }
            }
        }
        return saved
    }

    /// An undo stays queued until all relevant samples have been removed.
    func remove(_ ids: [Int]) async -> Bool {
        guard isOn, !waitingForUnlock else { return false }
        let predicate = HKQuery.predicateForObjects(
            withMetadataKey: HKMetadataKeySyncIdentifier, allowedValues: ids.map(WellEntry.syncIdentifier)
        )
        var complete = true
        for kind in HealthExportProgress.Kind.wellness {
            guard let type = Self.sampleType(kind), !waitingForUnlock else { continue }
            do {
                let samples = try await ownSamples(type, matching: predicate)
                if !samples.isEmpty { try await store.delete(samples) }
            } catch {
                report(error, for: kind)
                complete = false
            }
        }
        return complete && !waitingForUnlock
    }

    static func sample(_ record: HealthRecord, storeId: UInt64, device: HKDevice?) -> HKSample? {
        let metadata = Self.metadata("notwearable-\(storeId)-\(record.id)")
        func quantity(_ type: HKQuantityTypeIdentifier, _ unit: HKUnit, _ value: Double) -> HKSample {
            HKQuantitySample(
                type: HKQuantityType(type), quantity: HKQuantity(unit: unit, doubleValue: value),
                start: record.startDate, end: record.endDate, device: device, metadata: metadata
            )
        }
        let value = Double(record.value)
        guard value.isFinite, value >= 0 else { return nil }
        switch record.type {
        case .steps: return quantity(.stepCount, .count(), value.rounded())
        case .distance: return quantity(.distanceWalkingRunning, .meter(), value)
        case .floors: return quantity(.flightsClimbed, .count(), value.rounded())
        case .heartRate: return quantity(.heartRate, .count().unitDivided(by: .minute()), value)
        case .sleep:
            guard record.duration > 0 else { return nil }
            return HKCategorySample(
                type: HKCategoryType(.sleepAnalysis),
                value: HKCategoryValueSleepAnalysis.asleepUnspecified.rawValue,
                start: record.startDate, end: record.endDate, device: device, metadata: metadata
            )
        case .hrvSDNN:
            guard record.duration > 0, value.isFinite, value >= 0 else { return nil }
            return quantity(.heartRateVariabilitySDNN, .secondUnit(with: .milli), value)
        case .calories, .stress, .hrvRMSSD: return nil
        }
    }
}

/// Persisted only after a successful write. Replay clears progress but keeps the last save dates.
struct HealthExportProgress: Codable {
    enum Kind: String, Codable, CaseIterable, Identifiable {
        case steps, distance, floors, heartRate, sleep, workouts, routes, workoutEnergy, estimatedEnergy
        case water, food, breathing, mood, hrv

        var id: Self { self }

        var title: String {
            switch self {
            case .steps: "Steps"
            case .distance: "Walking + Running Distance"
            case .floors: "Flights Climbed"
            case .heartRate: "Heart Rate"
            case .sleep: "Sleep"
            case .workouts: "Workouts"
            case .routes: "Workout Routes"
            case .workoutEnergy: "Workout Energy"
            case .estimatedEnergy: "Daily Active Energy (Estimate)"
            case .water: "Water"
            case .food: "Food Energy"
            case .breathing: "Mindful Minutes"
            case .mood: "State of Mind"
            case .hrv: "Heart Rate Variability"
            }
        }

        static let wellness: [Self] = [.water, .food, .breathing, .mood]

        init(wellness: WellEntry.Kind) {
            switch wellness {
            case .water: self = .water
            case .food: self = .food
            case .breath: self = .breathing
            case .mood: self = .mood
            }
        }

        init?(record: HealthType) {
            switch record {
            case .steps: self = .steps
            case .distance: self = .distance
            case .floors: self = .floors
            case .heartRate: self = .heartRate
            case .sleep: self = .sleep
            case .hrvSDNN: self = .hrv
            case .calories, .stress, .hrvRMSSD: return nil
            }
        }
    }

    private var cursors: [UInt64: [Kind: UInt32]] = [:]
    var lastSaved: [Kind: Date] = [:]
    var workouts: [UInt32: Set<Kind>] = [:]

    func cursor(for kind: Kind, store: UInt64) -> UInt32 { cursors[store]?[kind] ?? 0 }

    func pending(_ records: [HealthRecord], kind: Kind, store: UInt64, canWrite: Bool, locked: Bool) -> [HealthRecord] {
        guard canWrite, !locked else { return [] }
        let saved = cursor(for: kind, store: store)
        return records.filter { $0.id > saved }
    }

    mutating func complete(_ kind: Kind, store: UInt64, through id: UInt32, savedAt: Date?) {
        let previous = cursor(for: kind, store: store)
        cursors[store, default: [:]][kind] = max(previous, id)
        if let savedAt { lastSaved[kind] = savedAt }
    }

    mutating func reset() {
        cursors = [:]
        workouts = [:]
    }
}
