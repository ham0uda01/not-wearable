import Foundation
import HealthKit

/*
 The iPhone and the watch both count steps. Adding the two up would count most of a day twice, so
 this asks Apple Health for the total: where several devices counted at the same time, it counts
 once. What the watch counted itself is the least it can be: Health may prefer the iPhone's
 numbers, and the newest records may not be in it yet.
 */

/// What Health has counted from all devices together, in the units of the watch's records.
struct HealthCounts: Equatable {
    /// One device or app, and what it counted today by itself.
    struct Source: Equatable, Identifiable {
        var id: String
        var name: String
        var value: Double
    }

    /// Counted by the iPhone too. The others only come from the watch.
    static let metrics: [Metric] = [.steps, .distance, .floors]

    /// By the start of the day, for as long as the app keeps records.
    var byDay: [Metric: [Date: Double]] = [:]
    /// Today, by the start of the hour.
    var byHour: [Metric: [Date: Double]] = [:]
    /// Today, without this app: the watch's own are known better here.
    var others: [Metric: [Source]] = [:]

    /// The higher of both, for every hour or day that either of them has.
    static func merge(_ watch: [ChartValue], _ health: [Date: Double], scale: Double) -> [ChartValue] {
        var values = Dictionary(watch.map { ($0.date, $0) }, uniquingKeysWith: { first, _ in first })
        for (date, raw) in health where raw > 0 {
            let value = raw * scale
            if value > values[date]?.high ?? 0 { values[date] = ChartValue(date: date, low: 0, high: value) }
        }
        return values.values.sorted { $0.date < $1.date }
    }

    func daily(
        _ metric: Metric, days: Int, ago: Int = 0, with archive: HealthArchive,
        now: Date = .now, calendar: Calendar = .current
    ) -> [ChartValue] {
        let watch = archive.daily(metric, days: days, ago: ago, now: now, calendar: calendar)
        guard let counted = byDay[metric] else { return watch }
        let today = calendar.startOfDay(for: now)
        let first = calendar.date(byAdding: .day, value: 1 - days - ago, to: today)!
        let last = calendar.date(byAdding: .day, value: -ago, to: today)!
        return Self.merge(watch, counted.filter { $0.key >= first && $0.key <= last }, scale: metric.scale)
    }

    func today(
        _ metric: Metric, with archive: HealthArchive, now: Date = .now, calendar: Calendar = .current
    ) -> Double? {
        guard byDay[metric] != nil else { return archive.today(metric, now: now, calendar: calendar) }
        return daily(metric, days: 1, with: archive, now: now, calendar: calendar).first?.high
    }

    func hourly(
        _ metric: Metric, with archive: HealthArchive, now: Date = .now, calendar: Calendar = .current
    ) -> [ChartValue] {
        let watch = archive.hourly(metric, on: now, calendar: calendar)
        guard let counted = byHour[metric] else { return watch }
        return Self.merge(watch, counted.filter { calendar.isDate($0.key, inSameDayAs: now) }, scale: metric.scale)
    }

    func weeklyAverage(
        _ metric: Metric, ago: Int, with archive: HealthArchive, now: Date = .now, calendar: Calendar = .current
    ) -> Double? {
        guard byDay[metric] != nil else { return archive.weeklyAverage(metric, ago: ago, now: now, calendar: calendar) }
        let days = daily(metric, days: 7, ago: ago, with: archive, now: now, calendar: calendar)
        return days.count < 3 ? nil : days.reduce(0) { $0 + $1.high } / Double(days.count)
    }
}

/// What only the iPhone counted today, for the watch to add to its own count. See PhoneDay.kt.
struct PhoneShare: Equatable {
    var day: Date
    var steps = 0
    var metres = 0
    var floors = 0

    /// `total` is what Health counted up to the watch's newest record, `watch` what the watch did.
    static func extra(total: Double, watch: Double) -> Int { Int(max(0, total - watch).rounded()) }

    func message(timeZone: TimeZone = .current) -> Data {
        // Always the Gregorian date, whatever calendar the iPhone shows
        let date = day.formatted(Date.ISO8601FormatStyle(timeZone: timeZone).year().month().day())
        return Message.json("day", ["day": date, "steps": steps, "m": metres, "floors": floors])
    }
}

extension HealthExporter {
    private static func counted(_ metric: Metric) -> (HKQuantityType, HKUnit)? {
        switch metric {
        case .steps: (HKQuantityType(.stepCount), .count())
        case .distance: (HKQuantityType(.distanceWalkingRunning), .meter())
        case .floors: (HKQuantityType(.flightsClimbed), .count())
        default: nil
        }
    }

    /// Nil when Health can't be read: it's turned off here, or the iPhone is locked. Without
    /// permission to read there is no error, only less: then Health shows just what this app saved.
    func counts(now: Date = .now, calendar: Calendar = .current) async -> HealthCounts? {
        guard isOn else { return nil }
        let today = calendar.startOfDay(for: now)
        let first = calendar.date(byAdding: .day, value: -29, to: today)!
        var result = HealthCounts()
        do {
            for metric in HealthCounts.metrics {
                guard let (type, unit) = Self.counted(metric) else { continue }
                func statistics(
                    from start: Date, every interval: DateComponents, options: HKStatisticsOptions = .cumulativeSum
                ) async throws -> [HKStatistics] {
                    do {
                        return try await HKStatisticsCollectionQueryDescriptor(
                            predicate: .quantitySample(
                                type: type, predicate: HKQuery.predicateForSamples(withStart: start, end: now)
                            ),
                            options: options, anchorDate: today, intervalComponents: interval
                        ).result(for: store).statistics()
                    } catch let error as HKError where error.code == .errorNoData {
                        return []
                    }
                }
                func totals(_ statistics: [HKStatistics]) -> [Date: Double] {
                    Dictionary(statistics.compactMap { part in
                        part.sumQuantity().map { (part.startDate, $0.doubleValue(for: unit)) }
                    }, uniquingKeysWith: { first, _ in first })
                }
                let days = try await statistics(from: first, every: DateComponents(day: 1))
                result.byDay[metric] = totals(days)
                result.byHour[metric] = totals(try await statistics(from: today, every: DateComponents(hour: 1)))
                // Request totals and per-source counts separately so HealthKit merges overlapping counts.
                let sources = try await statistics(
                    from: today, every: DateComponents(day: 1), options: [.cumulativeSum, .separateBySource]
                )
                if let day = sources.first(where: { $0.startDate == today }) {
                    result.others[metric] = (day.sources ?? []).compactMap { source in
                        guard source != .default(), let sum = day.sumQuantity(for: source) else { return nil }
                        return HealthCounts.Source(
                            id: source.bundleIdentifier, name: source.name, value: sum.doubleValue(for: unit)
                        )
                    }
                }
            }
            return result
        } catch { return nil }
    }

    /// What only the iPhone counted today. Looks no further than the watch's newest steps: a walk
    /// that the watch is still to report would be added now, and once more when it does.
    func phoneShare(
        _ archive: HealthArchive, now: Date = .now, calendar: Calendar = .current
    ) async -> PhoneShare? {
        let today = calendar.startOfDay(for: now)
        var share = PhoneShare(day: today)
        guard isOn else { return share }
        let newest = (archive.byType[.steps] ?? []).map(\.endDate).max()
        guard let newest, newest > today else { return nil }
        do {
            func extra(_ metric: Metric) async throws -> Int {
                guard let (type, unit) = Self.counted(metric) else { return 0 }
                let watch = (archive.byType[metric.type] ?? []).filter { $0.startDate >= today }
                    .reduce(0) { $0 + Double($1.value) }
                let query = HKStatisticsQueryDescriptor(
                    predicate: .quantitySample(type: type, predicate: HKQuery.predicateForSamples(
                        withStart: today, end: newest, options: [.strictStartDate, .strictEndDate]
                    )),
                    options: .cumulativeSum
                )
                do {
                    let total = try await query.result(for: store)?.sumQuantity()?.doubleValue(for: unit)
                    return PhoneShare.extra(total: total ?? 0, watch: watch)
                } catch HKError.errorNoData { return 0 }
            }
            share.steps = try await extra(.steps)
            share.metres = try await extra(.distance)
            share.floors = try await extra(.floors)
            return share
        } catch { return nil }
    }
}
