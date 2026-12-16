import SwiftUI

@main
struct NotWearableApp: App {
    @Environment(\.scenePhase) private var scenePhase
    @ObservedObject private var link: WatchLink
    @ObservedObject private var companion: Companion

    /// Here and not in a @StateObject: iOS also starts the app in the background for the watch,
    /// and then there is no window that would create one.
    init() {
        link = .shared
        companion = .shared
        BudsLink.shared.registerActions()
    }

    var body: some Scene {
        WindowGroup {
            content.tint(Theme.accent).environmentObject(link).environmentObject(companion)
        }
        .onChange(of: scenePhase) { _, phase in
            if phase == .active { companion.becameActive() }
            if phase == .background { BudsLink.shared.wentToBackground() }
        }
    }

    @ViewBuilder private var content: some View {
        #if DEBUG
        if let screen = Demo.screen { screen } else { RootView() }
        #else
        RootView()
        #endif
    }
}
