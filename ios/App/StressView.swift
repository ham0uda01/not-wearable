import Charts
import SwiftUI

extension HealthArchive {
    func latestStress(_ type: HealthType) -> HealthRecord? {
        byType[type]?.max { $0.end < $1.end }
    }
}

private func stressLevel(_ value: Int) -> String {
    switch value {
    case ..<35: "Relaxed"
    case ..<60: "Normal"
    case ..<80: "Elevated"
    default: "High"
    }
}

struct StressCard: View {
    @EnvironmentObject private var link: WatchLink

    var body: some View {
        let latest = link.archive.latestStress(.stress)
        VStack(alignment: .leading, spacing: 8) {
            IconLabel("Stress estimate", symbol: "waveform.path", color: .teal)
            if let latest {
                let score = Int(latest.value)
                Text("\(score) / 100 · \(stressLevel(score))").font(.headline)
                Text(latest.endDate, format: .relative(presentation: .named))
                    .font(.caption).foregroundStyle(.secondary)
            } else {
                Text(link.stressMessage).font(.subheadline).foregroundStyle(.secondary)
            }
        }
        .card()
    }
}

struct StressView: View {
    private enum Period: String, CaseIterable {
        case day = "Day", week = "Week", month = "Month"
        var days: Int {
            switch self {
            case .day: 1
            case .week: 7
            case .month: 30
            }
        }
    }

    @EnvironmentObject private var link: WatchLink
    @Environment(\.scenePhase) private var scenePhase
    @ObservedObject var health: HealthExporter
    @State private var period = Period.day

    var body: some View {
        ThemedList {
            Section {
                Picker("Period", selection: $period) {
                    ForEach(Period.allCases, id: \.self) { Text($0.rawValue).tag($0) }
                }
                .pickerStyle(.segmented)
                if let latest = link.archive.latestStress(.stress) {
                    let score = Int(latest.value)
                    LabeledContent("Last Estimate", value: "\(score) / 100 · \(stressLevel(score))")
                }
                let points = chartPoints
                if points.isEmpty {
                    Text(link.archive.latestStress(.stress) == nil ? link.stressMessage : "No estimates in this period.")
                        .foregroundStyle(.secondary)
                } else {
                    Chart(points, id: \.date) { point in
                        PointMark(x: .value("Time", point.date), y: .value("Stress estimate", point.score))
                            .foregroundStyle(Color.teal)
                    }
                    .chartYScale(domain: 0.0...100.0)
                    .frame(height: 170)
                    .accessibilityLabel(period == .day ? "Stress estimates" : "Daily average stress estimates")
                }
            } footer: {
                Text(period == .day ? "This isn't Samsung's score or medical advice."
                     : "Daily averages. This isn't Samsung's score or medical advice.")
            }
            if let status = link.healthStatus?.stress?.status, link.archive.latestStress(.stress) != nil {
                Section { Text(status).foregroundStyle(.secondary) }
            }
            Section {
                if let sdnn = link.archive.latestStress(.hrvSDNN) {
                    LabeledContent("Last SDNN", value: "\(sdnn.value.formatted(.number.precision(.fractionLength(1)))) ms")
                }
                if let rmssd = link.archive.latestStress(.hrvRMSSD) {
                    LabeledContent("Last RMSSD", value: "\(rmssd.value.formatted(.number.precision(.fractionLength(1)))) ms")
                }
                Toggle("Save SDNN to Apple Health", isOn: Binding(
                    get: { health.exportsHRV },
                    set: { on in Task { await health.setHRVExport(on) } }
                ))
                .disabled(!health.isOn)
                if let issue = health.hrvIssue {
                    Text(issue).foregroundStyle(.secondary)
                } else if health.exportsHRV, case .failed(let issue) = health.state {
                    Text(issue).foregroundStyle(.secondary)
                }
                if !health.isOn {
                    Text("Turn on Apple Health in Summary to save SDNN.").foregroundStyle(.secondary)
                }
            } footer: {
                Text("Apple Health receives the measured SDNN as heart rate variability.")
            }
        }
        .navigationTitle("Stress estimate")
        .navigationBarTitleDisplayMode(.inline)
        .task(id: scenePhase) {
            guard scenePhase == .active else { return }
            while !Task.isCancelled {
                link.refreshHealthStatus()
                try? await Task.sleep(for: .seconds(10))
            }
        }
        .refreshable { link.syncHealthNow() }
    }

    private struct Point {
        let date: Date
        let score: Double
    }

    private var chartPoints: [Point] {
        let calendar = Calendar.current
        let today = calendar.startOfDay(for: .now)
        guard let first = calendar.date(byAdding: .day, value: 1 - period.days, to: today) else { return [] }
        let records = link.archive.byType[.stress, default: []].filter { $0.endDate >= first && $0.endDate <= .now }
        if period == .day {
            // The records use whole-second timestamps. Show every individual estimate.
            return records.sorted { $0.end < $1.end }.map { Point(date: $0.endDate, score: Double($0.value)) }
        }
        return Dictionary(grouping: records) { calendar.startOfDay(for: $0.endDate) }.map { day, entries in
            Point(date: day, score: entries.reduce(0) { $0 + Double($1.value) } / Double(entries.count))
        }.sorted { $0.date < $1.date }
    }
}

private extension WatchLink {
    var stressMessage: String {
        if let message = healthStatus?.stress?.status { return message }
        if archive.latestStress(.hrvSDNN) != nil { return "Learning your normal" }
        if link != .connected { return link.text }
        if supportsHealthSync == false || (healthStatus != nil && healthStatus?.stress == nil) {
            return "Update Not Wearable on the watch for stress estimates."
        }
        return "Tap Measure Now in Health > Stress on the watch."
    }
}
