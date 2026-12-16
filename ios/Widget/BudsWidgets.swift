import ActivityKit
import AppIntents
import SwiftUI
import WidgetKit

struct BudsBatteryWidget: Widget {
    var body: some WidgetConfiguration {
        StaticConfiguration(kind: BudsSnapshot.widgetKind, provider: BudsBatteryProvider()) { entry in
            BudsBatteryWidgetView(buds: entry.buds)
                .containerBackground(.background, for: .widget)
        }
        .configurationDisplayName("Buds Battery")
        .description("The last battery readings from your Galaxy Buds.")
        .supportedFamilies([.systemSmall, .systemMedium, .accessoryCircular])
    }
}

private struct BudsBatteryEntry: TimelineEntry {
    var date = Date.now
    let buds: BudsSnapshot?
}

private struct BudsBatteryProvider: TimelineProvider {
    func placeholder(in context: Context) -> BudsBatteryEntry { .init(buds: .example) }

    func getSnapshot(in context: Context, completion: @escaping (BudsBatteryEntry) -> Void) {
        completion(.init(buds: BudsSnapshot.load() ?? (context.isPreview ? .example : nil)))
    }

    func getTimeline(in context: Context, completion: @escaping (Timeline<BudsBatteryEntry>) -> Void) {
        completion(Timeline(entries: [.init(buds: BudsSnapshot.load())], policy: .never))
    }
}

private struct BudsBatteryWidgetView: View {
    @Environment(\.widgetFamily) private var family
    let buds: BudsSnapshot?

    var body: some View {
        if family == .accessoryCircular {
            BudsChargeRing(level: buds?.lowerEarbud, updatedAt: updateTime)
        } else {
            let medium = family == .systemMedium
            VStack(alignment: .leading, spacing: 0) {
                Text(buds?.name ?? "Galaxy Buds").font(.headline).lineLimit(1).minimumScaleFactor(0.75)
                Spacer(minLength: 5)
                BudsChargeGauges(left: buds?.left, right: buds?.right, caseLevel: buds?.caseLevel, size: medium ? 48 : 32)
                Spacer(minLength: 5)
                Group {
                    if let updateTime {
                        Text("Updated \(updateTime, style: .relative) ago")
                    } else {
                        Text("No battery readings yet")
                    }
                }
                .font(.caption2)
                .foregroundStyle(.secondary)
                .lineLimit(1)
                .minimumScaleFactor(0.75)
            }
            .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .leading)
        }
    }

    private var updateTime: Date? {
        guard let buds, buds.updatedAt != .distantPast else { return nil }
        return buds.updatedAt
    }
}

struct BudsBatteryActivity: Widget {
    var body: some WidgetConfiguration {
        ActivityConfiguration(for: BudsActivityAttributes.self) { context in
            BudsActivityPanel(name: context.attributes.name, state: context.state, stale: context.isStale)
                .padding(14)
        } dynamicIsland: { context in
            DynamicIsland {
                DynamicIslandExpandedRegion(.bottom) {
                    BudsActivityPanel(name: context.attributes.name, state: context.state, stale: context.isStale)
                        .padding(.horizontal, 6)
                }
            } compactLeading: {
                BudsEarbudIcon(mirrored: false, size: 23)
            } compactTrailing: {
                BudsChargeRing(level: context.state.lowerEarbud)
                    .frame(width: 26, height: 26)
            } minimal: {
                BudsChargeRing(level: context.state.lowerEarbud)
                    .frame(width: 25, height: 25)
            }
        }
    }
}

private struct BudsActivityPanel: View {
    let name: String
    let state: BudsActivityAttributes.ContentState
    let stale: Bool
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    var body: some View {
        VStack(alignment: .leading, spacing: 6) {
            HStack(alignment: .firstTextBaseline) {
                Text(name).font(.headline).lineLimit(1).minimumScaleFactor(0.75)
                Spacer(minLength: 5)
                Text(stale ? "Out of date" : state.connected ? "Connected" : "Disconnected")
                    .font(.caption2)
                    .foregroundStyle(.secondary)
            }
            BudsChargeGauges(left: state.left, right: state.right, caseLevel: state.caseLevel, size: 44)
            Text(state.noise?.title ?? "Noise mode: –")
                .font(.caption)
                .foregroundStyle(.secondary)
                .accessibilityLabel("Last noise mode sent")
                .accessibilityValue(state.noise?.title ?? "Unknown")
        }
        .transaction { if reduceMotion { $0.animation = nil } }
    }
}

private struct BudsEarbudIcon: View {
    let mirrored: Bool
    let size: CGFloat

    var body: some View {
        BudsEarbudDrawing()
            .scaleEffect(size / 90)
            .scaleEffect(x: mirrored ? -1 : 1)
            .rotationEffect(.degrees(mirrored ? 17 : -17))
            .frame(width: size, height: size)
            .accessibilityHidden(true)
    }
}

private struct BudsChargeGauges: View {
    let left: Int?
    let right: Int?
    let caseLevel: Int?
    let size: CGFloat

    var body: some View {
        HStack(spacing: 4) {
            gauge("Left", level: left) { BudsEarbudIcon(mirrored: true, size: size * 0.62) }
            gauge("Right", level: right) { BudsEarbudIcon(mirrored: false, size: size * 0.62) }
            gauge("Case", level: caseLevel) {
                BudsCaseDrawing()
                    .scaleEffect(size / 219)
                    .frame(width: size * 0.59, height: size * 0.59)
            }
        }
    }

    private func gauge(_ title: String, level: Int?, @ViewBuilder icon: () -> some View) -> some View {
        VStack(spacing: 0) {
            ZStack {
                BudsChargeArc(level: level, span: 0.75, width: 2.5)
                icon()
            }
            .frame(width: size, height: size)
            Text(level.map { "\($0)%" } ?? "–")
                .font(.system(.caption, design: .rounded, weight: .semibold))
                .monospacedDigit()
            Text(title).font(.caption2).foregroundStyle(.secondary)
        }
        .frame(maxWidth: .infinity)
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(title)
        .accessibilityValue(level.map { "\($0) percent" } ?? "Unknown")
    }
}

private struct BudsChargeRing: View {
    let level: Int?
    var updatedAt: Date?
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    var body: some View {
        ZStack {
            BudsChargeArc(level: level, span: 1, width: updatedAt == nil ? 2 : 3)
            VStack(spacing: 0) {
                Text(level.map(String.init) ?? "–")
                    .font(.system(size: updatedAt == nil ? 9 : 15, weight: .semibold, design: .rounded))
                    .monospacedDigit()
                    .contentTransition(reduceMotion ? .identity : .numericText())
                if let updatedAt {
                    Text(updatedAt, style: .time)
                        .font(.system(size: 8, weight: .medium))
                        .lineLimit(1)
                        .minimumScaleFactor(0.7)
                }
            }
            .padding(.horizontal, 5)
        }
        .padding(2)
        .aspectRatio(1, contentMode: .fit)
        .accessibilityElement(children: .ignore)
        .accessibilityLabel("Lower earbud battery")
        .accessibilityValue(accessibilityValue)
        .transaction { if reduceMotion { $0.animation = nil } }
    }

    private var accessibilityValue: String {
        let reading = level.map { "\($0) percent" } ?? "Unknown"
        if let updatedAt { return "\(reading). Updated \(updatedAt.formatted())." }
        return reading
    }
}

private struct BudsChargeArc: View {
    let level: Int?
    let span: CGFloat
    let width: CGFloat

    var body: some View {
        ZStack {
            arc(span).stroke(.primary.opacity(0.17), style: stroke)
            if let level, level > 0 {
                arc(span * CGFloat(level) / 100)
                    .stroke(level <= 20 ? Color.red : Color.green, style: stroke)
                    .widgetAccentable()
            }
        }
        .rotationEffect(.degrees(span == 1 ? -90 : 135))
        .padding(width / 2)
        .accessibilityHidden(true)
    }

    private var stroke: StrokeStyle { StrokeStyle(lineWidth: width, lineCap: .round) }
    private func arc(_ end: CGFloat) -> some Shape { Circle().trim(from: 0, to: end) }
}

@available(iOS 18.0, *)
struct BudsNoiseCancellingControl: ControlWidget {
    var body: some ControlWidgetConfiguration {
        StaticControlConfiguration(kind: "com.notwearable.app.buds.anc") {
            ControlWidgetButton(action: BudsNoiseCancellingIntent()) {
                Label("Noise Cancelling", systemImage: "waveform.path")
            }
        }
        .displayName("Buds Noise Cancelling")
    }
}

@available(iOS 18.0, *)
struct BudsAmbientControl: ControlWidget {
    var body: some ControlWidgetConfiguration {
        StaticControlConfiguration(kind: "com.notwearable.app.buds.ambient") {
            ControlWidgetButton(action: BudsAmbientIntent()) {
                Label("Ambient", systemImage: "ear")
            }
        }
        .displayName("Buds Ambient Sound")
    }
}

@available(iOS 18.0, *)
struct BudsSwitchControl: ControlWidget {
    var body: some ControlWidgetConfiguration {
        StaticControlConfiguration(kind: "com.notwearable.app.buds.switch") {
            ControlWidgetButton(action: BudsSwitchNoiseIntent()) {
                Label("Switch", systemImage: "arrow.left.arrow.right")
            }
        }
        .displayName("Switch Buds Noise Control")
    }
}
