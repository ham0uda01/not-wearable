import SwiftUI

/// The colours of the logo: deep navy, off-white and steel blue.
enum Theme {
    static let page = dynamic(light: 0xEEF1F6, dark: 0x0A111F)
    static let card = dynamic(light: 0xFFFFFF, dark: 0x162034)
    static let accent = dynamic(light: 0x2B5C9E, dark: 0x5B8FD0)
    static let steel = Color(hex: 0x8AA0BC)
    static let navy = Color(hex: 0x0A111F)

    private static func dynamic(light: UInt32, dark: UInt32) -> Color {
        Color(UIColor { UIColor(Color(hex: $0.userInterfaceStyle == .dark ? dark : light)) })
    }
}

extension Color {
    init(hex: UInt32) {
        self.init(red: Double(hex >> 16 & 0xFF) / 255, green: Double(hex >> 8 & 0xFF) / 255, blue: Double(hex & 0xFF) / 255)
    }
}

/// A list in the app's colours.
struct ThemedList<Content: View>: View {
    @ViewBuilder let content: Content

    var body: some View {
        List { Group { content }.listRowBackground(Theme.card) }
            .scrollContentBackground(.hidden)
            .background(Theme.page.ignoresSafeArea())
    }
}

/// A form in the app's colours.
struct ThemedForm<Content: View>: View {
    @ViewBuilder let content: Content

    var body: some View {
        Form { Group { content }.listRowBackground(Theme.card) }
            .scrollContentBackground(.hidden)
            .background(Theme.page.ignoresSafeArea())
    }
}

/// Cards settle into place as they scroll in.
private struct CardMotion: ViewModifier {
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    func body(content: Content) -> some View {
        content.scrollTransition(.interactive.threshold(.visible(0.1))) { [reduceMotion] card, phase in
            card.opacity(phase.isIdentity || reduceMotion ? 1 : 0.5)
                .scaleEffect(phase.isIdentity || reduceMotion ? 1 : 0.96)
        }
    }
}

extension View {
    func cardMotion() -> some View { modifier(CardMotion()) }
}

/// A card or button that gives a little under the finger.
struct PressStyle: ButtonStyle {
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    func makeBody(configuration: Configuration) -> some View {
        configuration.label
            .opacity(configuration.isPressed ? 0.75 : 1)
            .scaleEffect(configuration.isPressed && !reduceMotion ? 0.96 : 1)
            .animation(reduceMotion ? nil : .spring(duration: 0.28, bounce: 0.3), value: configuration.isPressed)
    }
}

/// Fills a ring or gauge from empty the first time it is seen, then follows its value.
struct Filling<Content: View>: View {
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @State private var shown = false
    let value: Double
    @ViewBuilder let content: (Double) -> Content

    var body: some View {
        content(shown || reduceMotion ? value : 0)
            .animation(reduceMotion ? nil : .smooth(duration: 0.9), value: shown)
            .animation(reduceMotion ? nil : .smooth, value: value)
            .onAppear { shown = true }
    }
}

/// Soft rings that spread out while the app looks for a device.
struct SearchingRings: View {
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    let isOn: Bool

    var body: some View {
        if isOn && !reduceMotion {
            TimelineView(.animation(minimumInterval: 1 / 30)) { timeline in
                let time = timeline.date.timeIntervalSinceReferenceDate / 2.4
                ZStack {
                    ForEach(0..<3, id: \.self) { ring in
                        let phase = (time + Double(ring) / 3).truncatingRemainder(dividingBy: 1)
                        Circle().strokeBorder(Theme.steel.opacity(0.45 * (1 - phase)), lineWidth: 1.5)
                            .frame(width: 132 + 120 * phase, height: 132 + 120 * phase)
                    }
                }
            }
            .allowsHitTesting(false)
            .accessibilityHidden(true)
        }
    }
}
