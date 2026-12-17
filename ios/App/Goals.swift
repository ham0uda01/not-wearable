import SwiftUI

/*
 Daily goals for energy and active minutes, and this week's workouts. The goals are set on the
 watch; progress is counted here from the same records and workouts the watch has.
 */

/// Counted from steps: the length of every recorded stretch walked at 100 steps a minute or faster.
/// See DailyGoals.kt: the two must count alike.
enum ActiveMinutes {
    static let stepsPerMinute = 100
    /// A longer stretch than this is not believed.
    private static let longest = 600

    static func count(_ records: [HealthRecord]) -> Int {
        let seconds = records.filter { $0.type == .steps }.reduce(0) { total, record in
            let length = min(Int(record.duration), longest)
            let isBrisk = length > 0 && Double(record.value) * 60 >= Double(stepsPerMinute * length)
            return total + (isBrisk ? length : 0)
        }
        return seconds / 60
    }

    static func on(_ day: Date, _ records: [HealthRecord], calendar: Calendar = .current) -> Int {
        count(records.filter { calendar.isDate($0.startDate, inSameDayAs: day) })
    }
}

/// Energy burned and active minutes today, once the watch has said what the goals are.
struct GoalsCard: View {
    @EnvironmentObject private var companion: Companion

    var body: some View { GoalsSummary(wellness: companion.wellness) }
}

private struct GoalsSummary: View {
    @ObservedObject var wellness: WellnessService
    @EnvironmentObject private var link: WatchLink

    var body: some View {
        if let energyGoal = wellness.log.burnGoal, let activeGoal = wellness.log.activeGoal {
            // Every minute, so that a new day starts at midnight
            TimelineView(.everyMinute) { context in
                let energy = Int(link.archive.today(.energy, now: context.date) ?? 0)
                let active = ActiveMinutes.on(context.date, link.archive.byType[.steps] ?? [])
                VStack(alignment: .leading, spacing: 12) {
                    Text("Daily Goals").font(.headline)
                    row("Energy Burned", symbol: "flame.fill", color: .orange, value: energy, goal: energyGoal, unit: "kcal")
                    row("Active Minutes", symbol: "figure.run", color: .green, value: active, goal: activeGoal, unit: "min")
                    Text("Energy includes what your body uses at rest. Active minutes are walking or running at 100 steps a minute or more. Set these goals on your watch.")
                        .font(.caption2)
                        .foregroundStyle(.secondary)
                }
                .card()
            }
        }
    }

    private func row(_ title: String, symbol: String, color: Color, value: Int, goal: Int, unit: String) -> some View {
        VStack(alignment: .leading, spacing: 4) {
            HStack {
                Label(title, systemImage: symbol).font(.subheadline.weight(.semibold)).foregroundStyle(color)
                Spacer(minLength: 8)
                Text("\(value.formatted()) of \(goal.formatted()) \(unit)")
                    .font(.system(.subheadline, design: .rounded, weight: .medium))
            }
            ProgressView(value: min(Double(value) / Double(max(goal, 1)), 1)).tint(color)
        }
        .accessibilityElement(children: .combine)
    }
}

/// This week's workouts next to last week's, by the user's calendar.
struct WeekCard: View {
    @EnvironmentObject private var companion: Companion

    var body: some View { WeekSummaryView(library: companion.library) }
}

private struct WeekSummaryView: View {
    @ObservedObject var library: WorkoutLibrary

    var body: some View {
        if !library.workouts.isEmpty {
            TimelineView(.everyMinute) { context in
                let calendar = Calendar.current
                let thisWeek = calendar.dateInterval(of: .weekOfYear, for: context.date)?.start ?? context.date
                let lastWeek = calendar.date(byAdding: .weekOfYear, value: -1, to: thisWeek) ?? thisWeek
                let recent = library.workouts.prefix { $0.startDate >= lastWeek }
                let weeks = Training.weeks(Array(recent), count: 2, now: context.date, calendar: calendar)
                let last = weeks[0], this = weeks[1]
                let units = DistanceUnits.current
                VStack(alignment: .leading, spacing: 8) {
                    Text("This Week").font(.headline)
                    row("Workouts", this.count.formatted(), last.count.formatted())
                    row("Time", Self.duration(this.active), Self.duration(last.active))
                    row("Distance", "\(units.distance(this.distance)) \(units.name)", "\(units.distance(last.distance)) \(units.name)")
                    row("Energy", "\(Int(this.calories).formatted()) kcal", "\(Int(last.calories).formatted()) kcal")
                    Text("Energy includes what your body uses at rest.")
                        .font(.caption2)
                        .foregroundStyle(.secondary)
                }
                .card()
            }
        }
    }

    private func row(_ title: String, _ value: String, _ before: String) -> some View {
        HStack(alignment: .firstTextBaseline) {
            Text(title).font(.subheadline).foregroundStyle(.secondary)
            Spacer(minLength: 8)
            VStack(alignment: .trailing, spacing: 0) {
                Text(value).font(.system(.subheadline, design: .rounded, weight: .semibold))
                Text("Last week \(before)").font(.caption2).foregroundStyle(.secondary)
            }
        }
        .accessibilityElement(children: .combine)
    }

    private static func duration(_ seconds: Int) -> String {
        let minutes = (seconds + 30) / 60
        return minutes < 60 ? "\(minutes) min" : "\(minutes / 60) h \(minutes % 60) min"
    }
}
