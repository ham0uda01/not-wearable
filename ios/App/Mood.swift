import HealthKit
import SwiftUI

/*
 The watch's mood check-ins. They come with water, food and breathing (Wellness.swift): the value
 is how the person felt from 1 to 5 and `meal` holds the reason. Mood is private: it is not
 logged, not backed up to iCloud, and goes to Health only when the user turns that on.
 */

extension WellEntry {
    static let moodTitles = ["Awful", "Bad", "Okay", "Good", "Great"]

    var moodTitle: String? {
        kind == .mood && (1...5).contains(value) ? Self.moodTitles[value - 1] : nil
    }

    /// What it had to do with, if the person said.
    var moodReason: String? {
        guard kind == .mood else { return nil }
        return switch meal {
        case "tasks": "Tasks"
        case "family": "Family"
        case "friends": "Friends"
        case "health": "Health"
        case "fitness": "Fitness"
        case "money": "Money"
        case "weather": "Weather"
        default: nil
        }
    }

    /// Health's scale runs from -1, very unpleasant, to 1.
    var valence: Double { Double(value - 3) / 2 }

    /// State of Mind, which Health has from iOS 18.
    @available(iOS 18.0, *)
    func stateOfMind(metadata: [String: Any]) -> HKStateOfMind {
        let associations: [HKStateOfMind.Association] = switch meal {
        case "tasks": [.tasks]
        case "family": [.family]
        case "friends": [.friends]
        case "health": [.health]
        case "fitness": [.fitness]
        case "money": [.money]
        case "weather": [.weather]
        default: []
        }
        return HKStateOfMind(
            date: date, kind: .momentaryEmotion, valence: valence, labels: [], associations: associations,
            metadata: metadata
        )
    }
}

extension WellnessLog {
    /// Newest first.
    var moods: [WellEntry] { entries.filter { $0.kind == .mood }.sorted { $0.at > $1.at } }
}

/// The latest check-in on the Summary screen, leading to all of them.
struct MoodCard: View {
    @EnvironmentObject private var companion: Companion

    var body: some View { MoodSummary(wellness: companion.wellness) }
}

private struct MoodSummary: View {
    @ObservedObject var wellness: WellnessService

    var body: some View {
        if let latest = wellness.log.moods.first {
            NavigationLink { MoodHistoryView(wellness: wellness) } label: {
                HStack {
                    VStack(alignment: .leading, spacing: 4) {
                        Text("Mood").font(.headline)
                        // Not the mood itself: the Summary screen is often in others' sight
                        Text("Last check-in \(latest.date.formatted(.relative(presentation: .named)))")
                            .font(.subheadline)
                            .foregroundStyle(.secondary)
                    }
                    Spacer(minLength: 0)
                    Image(systemName: "chevron.right").font(.footnote.weight(.semibold)).foregroundStyle(.tertiary)
                }
                .card()
            }
            .buttonStyle(.plain)
        }
    }
}

struct MoodHistoryView: View {
    @ObservedObject var wellness: WellnessService
    @EnvironmentObject private var link: WatchLink

    var body: some View {
        let calendar = Calendar.current
        let days = Dictionary(grouping: wellness.log.moods) { calendar.startOfDay(for: $0.date) }
        ThemedList {
            if #available(iOS 18.0, *) {
                MoodHealthToggle(health: link.health) {
                    await wellness.syncHealth(link.health, watch: link.details?.model)
                }
            }
            ForEach(days.keys.sorted(by: >), id: \.self) { day in
                Section(day.formatted(date: .complete, time: .omitted)) {
                    ForEach(days[day] ?? []) { entry in
                        LabeledContent {
                            Text(entry.date.formatted(date: .omitted, time: .shortened))
                        } label: {
                            Text(entry.moodTitle ?? "")
                            if let reason = entry.moodReason { Text(reason) }
                        }
                    }
                }
            }
        }
        .navigationTitle("Mood")
    }
}

/// Saving to Health is the user's choice, off until they make it.
@available(iOS 18.0, *)
private struct MoodHealthToggle: View {
    @ObservedObject var health: HealthExporter
    let onSave: @MainActor () async -> Void
    @State private var isOn = UserDefaults.standard.bool(forKey: HealthExporter.moodKey)

    var body: some View {
        Section {
            Toggle("Save to Apple Health", isOn: $isOn)
                .disabled(health.state != .on)
                .onChange(of: isOn) { _, on in
                    Task {
                        await health.saveMood(on)
                        if on { await onSave() }
                    }
                }
        } footer: {
            Text(health.state == .on
                 ? "Check-ins are saved as State of Mind."
                 : "Turn on Apple Health first. Check-ins are kept on this iPhone.")
        }
    }
}
