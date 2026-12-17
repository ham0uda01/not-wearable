import SwiftUI

struct RootView: View {
    enum Tab: Hashable { case watch, summary, buds }

    @EnvironmentObject private var companion: Companion
    @State private var tab: Tab
    private let showWorkoutsOnLaunch: Bool

    init(tab: Tab = .watch, showWorkoutsOnLaunch: Bool = false) {
        _tab = State(initialValue: tab)
        self.showWorkoutsOnLaunch = showWorkoutsOnLaunch
    }

    var body: some View {
        TabView(selection: $tab) {
            ControlsView()
                .tabItem { Label("Watch", systemImage: "applewatch") }
                .tag(Tab.watch)
            HomeView(showWorkoutsOnLaunch: showWorkoutsOnLaunch)
                .tabItem { Label("Summary", systemImage: "heart.text.square.fill") }
                .tag(Tab.summary)
            BudsTab(buds: .shared)
                .tabItem { Label("Buds", systemImage: "earbuds") }
                .tag(Tab.buds)
        }
        .tint(Theme.accent)
        .fullScreenCover(isPresented: $companion.showsCamera) {
            RemoteCameraView(camera: companion.camera) { companion.showsCamera = false }
        }
        .overlay(alignment: .top) { FindingBanner(finder: companion.finder) }
    }
}

/// On top of everything while the iPhone rings for the watch.
private struct FindingBanner: View {
    @ObservedObject var finder: PhoneFinder

    var body: some View {
        if finder.isRinging {
            HStack(spacing: 12) {
                Image(systemName: "iphone.radiowaves.left.and.right").font(.title2)
                Text("Found Your iPhone?").font(.headline)
                Spacer()
                Button("Stop") { finder.stop() }.buttonStyle(.borderedProminent).buttonBorderShape(.capsule)
            }
            .padding(14)
            .background(.regularMaterial, in: RoundedRectangle(cornerRadius: 22, style: .continuous))
            .padding(.horizontal)
            .shadow(color: .black.opacity(0.15), radius: 12, y: 4)
        }
    }
}
