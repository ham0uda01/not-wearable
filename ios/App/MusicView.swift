import SwiftUI
import UniformTypeIdentifiers

/// Music from Files to the watch's Music: what's there, what's waiting, and Auto Sync.
struct MusicView: View {
    @ObservedObject var music: MusicSync
    @EnvironmentObject private var link: WatchLink
    @State private var pick: Pick = .files
    @State private var showsPicker = false

    enum Pick { case files, folder, autoFolder }

    var body: some View {
        ThemedList {
            progress
            Section {
                Toggle("Auto Sync", isOn: Binding(
                    get: { music.isOn },
                    set: { on in
                        if on && music.saved.autoFolder == nil { choose(.autoFolder) } else { music.setAuto(on) }
                    }
                ))
                if let name = music.saved.autoFolderName {
                    LabeledContent("Folder", value: name)
                    Button("Choose Another Folder") { choose(.autoFolder) }
                }
            } footer: {
                Text("Songs added to the folder are sent to the watch when Not Wearable is open, or when your watch wakes it. Songs already in the folder are not sent; add them with Add Folder. iOS may pause Not Wearable in the background, and then it carries on next time you open it.")
            }

            if !music.waiting.isEmpty {
                Section("Waiting") {
                    ForEach(music.waiting) { item in
                        TrackRow(name: item.name, size: item.size, detail: music.sendingName == item.name ? "Sending…" : nil)
                    }
                    .onDelete { music.remove(fromList: $0.map { music.waiting[$0].id }) }
                }
            }

            Section {
                if let tracks = music.onWatch {
                    if tracks.isEmpty { Text("Nothing yet.").foregroundStyle(.secondary) }
                    ForEach(tracks) { TrackRow(name: $0.name, size: $0.size, detail: nil) }
                        .onDelete { music.remove(fromWatch: $0.map { tracks[$0].id }) }
                } else {
                    Text(link.canTalk ? "Asking your watch…" : "Your watch isn't connected.").foregroundStyle(.secondary)
                }
            } header: {
                Text("On Watch")
            } footer: {
                Text("Swipe to remove. Only songs sent from here are listed, and only those can be removed. They are in the watch's Music, for its music app.")
            }

            if !music.skipped.isEmpty {
                Section("Not Sent") {
                    ForEach(music.skipped) { item in
                        TrackRow(name: item.name, size: item.size, detail: item.why)
                    }
                    .onDelete { music.remove(fromList: $0.map { music.skipped[$0].id }) }
                }
            }

            Section {} footer: {
                Text("Apple Music and Spotify downloads are protected, and iOS doesn't let apps read them. Use music files in Files, such as ones you bought or made. Songs go one at a time over Bluetooth, which is slow, up to 16 MB each. Sending stops when the watch is low on storage, or at 15% battery and not charging.")
            }
        }
        .navigationTitle("Music")
        .toolbar {
            Menu {
                Button("Add Songs", systemImage: "music.note") { choose(.files) }
                Button("Add Folder", systemImage: "folder") { choose(.folder) }
            } label: { Label("Add", systemImage: "plus") }
        }
        .fileImporter(
            isPresented: $showsPicker,
            allowedContentTypes: pick == .files ? [.audio] : [.folder],
            allowsMultipleSelection: pick == .files
        ) { result in
            guard case .success(let urls) = result, let first = urls.first else { return }
            switch pick {
            case .files: music.add(files: urls)
            case .folder: music.add(folder: first)
            case .autoFolder: music.chooseAutoFolder(first)
            }
        }
        .task { music.refresh() }
    }

    private func choose(_ what: Pick) {
        pick = what
        showsPicker = true
    }

    @ViewBuilder private var progress: some View {
        if let status = music.status {
            Section {
                VStack(alignment: .leading, spacing: 8) {
                    Text(status)
                    if music.batch.total > 0 {
                        ProgressView(value: Double(min(music.batch.done, music.batch.total)), total: Double(music.batch.total))
                        Text("\(music.batch.done) of \(music.batch.total) songs").font(.footnote).foregroundStyle(.secondary)
                    }
                }
            }
        } else if music.watchAnswered == false {
            Section { Text("Your watch didn't answer. Update Not Wearable on it to receive music.") }
        }
    }
}

private struct TrackRow: View {
    let name: String, size: Int, detail: String?

    var body: some View {
        VStack(alignment: .leading, spacing: 2) {
            Text(name).lineLimit(1)
            Text([detail, size.formatted(.byteCount(style: .file))].compactMap { $0 }.joined(separator: " · "))
                .font(.footnote).foregroundStyle(.secondary)
        }
    }
}
