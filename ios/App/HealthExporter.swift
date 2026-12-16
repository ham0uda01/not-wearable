import CoreLocation
import Foundation
import HealthKit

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
    let store = HKHealthStore()
    private let defaults = UserDefaults.standard
    private var isExporting = false

    private static let enabledKey = "healthEnabled"
    private static let cursorKey = "healthCursor"
    private static let batchSize = 500

    /// The user wants Health used, and this install can.
    var isOn: Bool { state != .unavailable && defaults.bool(forKey: Self.enabledKey) }

    init() {
        if !HKHealthStore.isHealthDataAvailable() || !Signing.allowsHealthKit {
            state = .unavailable
        } else {
            state = defaults.bool(forKey: Self.enabledKey) ? .on : .off
        }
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
        defaults.set(on, forKey: Self.moodKey)
        if on, !Self.moodTypes.isEmpty {
            try? await store.requestAuthorization(toShare: Set(Self.moodTypes), read: [])
        }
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
        } catch {
            state = .failed(error.localizedDescription)
        }
    }

    func turnOff() {
        defaults.set(false, forKey: Self.enabledKey)
        state = .off
    }

    /// Saves what hasn't been saved yet. Harmless to repeat: every sample carries a sync
    /// identifier, so Health never ends up with one twice.
    func export(_ archive: HealthArchive, watch: String?) async {
        guard defaults.bool(forKey: Self.enabledKey), state != .unavailable, !isExporting else { return }
        isExporting = true
        defer { isExporting = false }

        let device = HKDevice(
            name: "Galaxy Watch", manufacturer: "Samsung", model: watch, hardwareVersion: nil,
            firmwareVersion: nil, softwareVersion: nil, localIdentifier: nil, udiDeviceIdentifier: nil
        )
        let allowed = Set(Self.types.filter { store.authorizationStatus(for: $0.value) == .sharingAuthorized }.keys)
        guard !allowed.isEmpty else {
            state = .failed("Allow Not Wearable in Health › your picture › Apps.")
            return
        }
        // "store/id", so a reinstalled watch app starts from the beginning
        let saved = defaults.string(forKey: Self.cursorKey)?.split(separator: "/") ?? []
        let cursor = saved.first.map(String.init) == String(archive.storeId) ? UInt32(saved.last ?? "") ?? 0 : 0
        let waiting = archive.records.filter { $0.id > cursor }
        do {
            for start in stride(from: 0, to: waiting.count, by: Self.batchSize) {
                let batch = waiting[start..<min(start + Self.batchSize, waiting.count)]
                let samples = batch.filter { allowed.contains($0.type) }
                    .compactMap { Self.sample($0, storeId: archive.storeId, device: device) }
                if !samples.isEmpty { try await store.save(samples) }
                defaults.set("\(archive.storeId)/\(batch.last!.id)", forKey: Self.cursorKey)
            }
            state = .on
        } catch {
            state = .failed(error.localizedDescription)
        }
    }

    /// Saves a workout with its route; true when it's there. The steps, distance and heart rate
    /// of that time come with the other records, so they aren't added again.
    func save(_ workout: Workout, name: String, watch: String?) async -> Bool {
        guard defaults.bool(forKey: Self.enabledKey), state != .unavailable,
              store.authorizationStatus(for: HKWorkoutType.workoutType()) == .sharingAuthorized else { return false }
        let device = HKDevice(
            name: "Galaxy Watch", manufacturer: "Samsung", model: watch, hardwareVersion: nil,
            firmwareVersion: nil, softwareVersion: nil, localIdentifier: nil, udiDeviceIdentifier: nil
        )
        // Fitness adds the active energy to the Move ring; the watch's calories include those burned at rest
        let savesEnergy = store.authorizationStatus(for: HKQuantityType(.activeEnergyBurned)) == .sharingAuthorized
        let active = savesEnergy ? Self.activeEnergy(of: workout, weight: await weight()) : 0
        let energy = active > 0 ? HKQuantity(unit: .kilocalorie(), doubleValue: active) : nil
        var metadata: [String: Any] = [
            HKMetadataKeySyncIdentifier: "notwearable-workout-\(workout.id)", HKMetadataKeySyncVersion: 1,
            HKMetadataKeyIndoorWorkout: workout.sport.isIndoor, HKMetadataKeyWorkoutBrandName: name
        ]
        if workout.ascent > 0 {
            metadata[HKMetadataKeyElevationAscended] = HKQuantity(unit: .meter(), doubleValue: workout.ascent)
        }
        let saved = HKWorkout(
            activityType: workout.sport.healthType, start: workout.startDate, end: workout.endDate,
            duration: TimeInterval(workout.active), totalEnergyBurned: energy,
            totalDistance: workout.distance > 0 ? HKQuantity(unit: .meter(), doubleValue: workout.distance) : nil,
            device: device, metadata: metadata
        )
        do {
            try await store.save(saved)
        } catch { return false }
        if let energy, workout.endDate > workout.startDate {
            let sample = HKQuantitySample(
                type: HKQuantityType(.activeEnergyBurned), quantity: energy,
                start: workout.startDate, end: workout.endDate, device: device, metadata: [
                    HKMetadataKeySyncIdentifier: "notwearable-energy-\(workout.id)", HKMetadataKeySyncVersion: 1
                ]
            )
            // Saved first: added to the workout straight away, it would lose its device
            if (try? await store.save(sample)) != nil { try? await store.addSamples([sample], to: saved) }
        }
        guard workout.hasRoute, store.authorizationStatus(for: HKSeriesType.workoutRoute()) == .sharingAuthorized
        else { return true }
        let locations = workout.points.compactMap { point -> CLLocation? in
            guard let coordinate = point.coordinate else { return nil }
            return CLLocation(
                coordinate: coordinate, altitude: point.altitude ?? 0, horizontalAccuracy: 8,
                verticalAccuracy: point.altitude == nil ? -1 : 5,
                timestamp: workout.startDate.addingTimeInterval(TimeInterval(point.time))
            )
        }
        let route = HKWorkoutRouteBuilder(healthStore: store, device: device)
        // Without the route the workout is still worth keeping
        try? await route.insertRouteData(locations)
        _ = try? await route.finishRoute(with: saved, metadata: nil)
        return true
    }

    /// The latest weight in Health, in kilograms. Nil without one, or while the iPhone is locked.
    private func weight() async -> Double? {
        let query = HKSampleQueryDescriptor(
            predicates: [.quantitySample(type: HKQuantityType(.bodyMass))],
            sortDescriptors: [SortDescriptor(\.endDate, order: .reverse)], limit: 1
        )
        return try? await query.result(for: store).first?.quantity.doubleValue(for: .gramUnit(with: .kilo))
    }

    /// The workout's energy without what the body uses anyway: about 1 kcal an hour for each kilogram.
    static func activeEnergy(of workout: Workout, weight: Double?) -> Double {
        max(0, workout.calories - (weight ?? 70) * Double(workout.active) / 3600)
    }

    /// Saves what the watch logged as water, food and breathing; returns the ids that are in Health
    /// now. Saving one again changes nothing: the sync identifier is the same.
    func save(_ entries: [WellEntry], watch: String?) async -> [Int] {
        guard defaults.bool(forKey: Self.enabledKey), state != .unavailable else { return [] }
        let device = HKDevice(
            name: "Galaxy Watch", manufacturer: "Samsung", model: watch, hardwareVersion: nil,
            firmwareVersion: nil, softwareVersion: nil, localIdentifier: nil, udiDeviceIdentifier: nil
        )
        let savesMood = defaults.bool(forKey: Self.moodKey)
        let allowed = entries.filter { entry in
            guard entry.kind != .mood || savesMood, let type = entry.healthType else { return false }
            return store.authorizationStatus(for: type) == .sharingAuthorized
        }
        guard !allowed.isEmpty else { return [] }
        do {
            try await store.save(allowed.compactMap { $0.sample(device: device) })
            return allowed.map(\.id)
        } catch { return [] }
    }

    /// Takes undone entries out of Health; true when they are gone. Only what this app saved can be.
    func remove(_ ids: [Int]) async -> Bool {
        guard defaults.bool(forKey: Self.enabledKey), state != .unavailable else { return false }
        let identifiers = ids.map(WellEntry.syncIdentifier)
        let predicate = HKQuery.predicateForObjects(withMetadataKey: HKMetadataKeySyncIdentifier, allowedValues: identifiers)
        do {
            // Without permission to save a type there's nothing of ours to remove from it
            for type in Self.wellnessTypes + Self.moodTypes where store.authorizationStatus(for: type) == .sharingAuthorized {
                _ = try await store.deleteObjects(of: type, predicate: predicate)
            }
            return true
        } catch { return false }
    }

    static func sample(_ record: HealthRecord, storeId: UInt64, device: HKDevice?) -> HKSample? {
        let metadata: [String: Any] = [
            HKMetadataKeySyncIdentifier: "notwearable-\(storeId)-\(record.id)",
            HKMetadataKeySyncVersion: 1
        ]
        func quantity(_ type: HKQuantityTypeIdentifier, _ unit: HKUnit, _ value: Double) -> HKSample {
            HKQuantitySample(
                type: HKQuantityType(type), quantity: HKQuantity(unit: unit, doubleValue: value),
                start: record.startDate, end: record.endDate, device: device, metadata: metadata
            )
        }
        let value = Double(record.value)
        switch record.type {
        case .steps: return quantity(.stepCount, .count(), value.rounded())
        case .distance: return quantity(.distanceWalkingRunning, .meter(), value)
        case .floors: return quantity(.flightsClimbed, .count(), value.rounded())
        case .heartRate: return quantity(.heartRate, .count().unitDivided(by: .minute()), value)
        case .sleep:
            return HKCategorySample(
                type: HKCategoryType(.sleepAnalysis),
                value: HKCategoryValueSleepAnalysis.asleepUnspecified.rawValue,
                start: record.startDate, end: record.endDate, device: device, metadata: metadata
            )
        // Includes energy burned at rest, so it would be wrong as active energy
        case .calories: return nil
        }
    }
}
