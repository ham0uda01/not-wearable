import Combine
import CryptoKit
import SwiftUI
import UniformTypeIdentifiers

/// A track that is waiting for the watch, is on it, or was left out. Kept between launches, so a
/// track is never sent twice and a break in the connection picks up where it stopped.
struct MusicItem: Codable, Identifiable, Equatable {
    enum State: String, Codable {
        /// Waiting to be sent.
        case waiting
        /// The watch has it.
        case onWatch
        /// Not sent, for the reason in `why`.
        case skipped
        /// Taken off the list or off the watch: Auto Sync leaves it alone.
        case removed
    }

    var id: String
    var name: String
    var size: Int
    var state: State = .waiting
    var why: String?
    /// How to open the file again: security-scoped, from the Files picker. Only while waiting.
    var bookmark: Data?
    /// Times it was sent without the watch confirming it.
    var attempts = 0
}

/// What decides how music goes to the watch. Must match MusicRules in MusicSync.kt.
enum MusicRules {
    static let version = 1
    /// At this level or lower, and not charging, the watch takes no more tracks.
    static let lowestBattery = 15
    /// Space the watch keeps for itself.
    static let storageReserve: Int64 = 256 * 1024 * 1024
    /// Between two tracks, for the watch's notifications and other messages.
    static let rest: TimeInterval = 5
    /// After a track has left, how long the watch has to say it saved it.
    static let confirmWait: TimeInterval = 45
    static let tries = 3

    /// What the watch plays, with the type of each: the same list as in MusicSync.kt.
    static let types = [
        "mp3": "audio/mpeg", "m4a": "audio/mp4", "aac": "audio/aac", "flac": "audio/flac",
        "wav": "audio/x-wav", "ogg": "audio/ogg", "oga": "audio/ogg", "opus": "audio/ogg"
    ]

    static func mime(of name: String) -> String? { types[(name as NSString).pathExtension.lowercased()] }

    /// Why a file is not sent, or nil when it can be.
    static func skipReason(name: String, size: Int) -> String? {
        if mime(of: name) == nil { return "The watch can't play this kind of file." }
        if size <= 0 { return "The file is empty." }
        if size > Sharing.largestFile { return "Over 16 MB: too large to send over Bluetooth." }
        return nil
    }

    /// The same file is the same id, wherever it is picked from; a changed file is a new one.
    static func trackID(path: String, size: Int, modified: Int) -> String {
        SHA256.hash(data: Data("\(path)|\(size)|\(modified)".utf8)).prefix(16).map { String(format: "%02x", $0) }.joined()
    }

    // MARK: What to send next

    enum Stop: Equatable {
        case notConnected
        /// The watch hasn't said it can take music. An older Not Wearable never does.
        case noAnswer
        case lowBattery(Int)
        case lowStorage
        /// Something is still on its way, or the watch hasn't confirmed it.
        case busy
        case resting
    }

    enum Step: Equatable {
        case send(String)
        case stop(Stop)
        case nothing
    }

    struct Conditions {
        var canTalk = false
        var watchAnswered = false
        /// False after a track went out unconfirmed: the watch's list tells whether it arrived.
        var listIsFresh = true
        var battery: Int?
        var isCharging = false
        var freeBytes: Int64?
        /// Bluetooth is still busy with a message.
        var isSending = false
        var sinceLastSaved: TimeInterval?
        /// The watch refused a track for this reason, and nothing has changed since.
        var refused: Stop?
    }

    /// The next track to send, or why none. One at a time, in the order they were added.
    static func next(_ queue: [MusicItem], onWatch: Set<String>, _ now: Conditions) -> Step {
        guard let item = queue.first(where: { $0.state == .waiting && !onWatch.contains($0.id) }) else { return .nothing }
        if !now.canTalk { return .stop(.notConnected) }
        if !now.watchAnswered { return .stop(.noAnswer) }
        if let battery = now.battery, battery <= lowestBattery, !now.isCharging { return .stop(.lowBattery(battery)) }
        if let free = now.freeBytes, free - Int64(item.size) < storageReserve { return .stop(.lowStorage) }
        if let refused = now.refused { return .stop(refused) }
        if now.isSending || !now.listIsFresh { return .stop(.busy) }
        if let since = now.sinceLastSaved, since < rest { return .stop(.resting) }
        return .send(item.id)
    }

    /// What the watch's list says about the ones the iPhone thinks it has: waiting tracks that are
    /// already there are done, and ones that were taken off the watch are not sent again.
    static func reconcile(_ queue: [MusicItem], onWatch: Set<String>) -> [MusicItem] {
        queue.map { item in
            var item = item
            switch item.state {
            case .waiting where onWatch.contains(item.id):
                item.state = .onWatch
                item.bookmark = nil
            case .onWatch where !onWatch.contains(item.id):
                item.state = .removed
            default: break
            }
            return item
        }
    }

    /// Adds tracks. Ones already known are left as they are; asked for by hand, a track that was
    /// removed or failed is waiting again.
    static func adding(_ new: [MusicItem], to queue: [MusicItem], byHand: Bool) -> [MusicItem] {
        var queue = queue
        for item in new {
            guard let index = queue.firstIndex(where: { $0.id == item.id }) else {
                queue.append(item)
                continue
            }
            let old = queue[index]
            if byHand, item.state == .waiting, old.state == .removed || old.state == .skipped {
                queue[index] = item
            }
        }
        return queue
    }

    /// Files in the Auto Sync folder that weren't there, or sent, before.
    static func newFiles(_ found: [MusicItem], known: [MusicItem], baseline: Set<String>) -> [MusicItem] {
        let ids = Set(known.map(\.id)).union(baseline)
        return found.filter { !ids.contains($0.id) }
    }

    // MARK: The watch's answers

    struct WatchState: Equatable {
        var free: Int64?
        var battery: Int?
        var isCharging = false
    }

    struct WatchTrack: Equatable, Identifiable {
        var id: String, name: String, size: Int
    }

    enum Answer: Equatable {
        case list([WatchTrack], WatchState)
        case saved(String, WatchState)
        case refused(String, Why, WatchState)
    }

    enum Why: String, Equatable { case storage, battery, size, name, failed }

    static func parse(_ json: [String: Any]) -> Answer? {
        guard json["t"] as? String == "music", let kind = json["s"] as? String else { return nil }
        let battery = (json["bat"] as? Int).flatMap { (0...100).contains($0) ? $0 : nil }
        let state = WatchState(free: (json["free"] as? NSNumber)?.int64Value, battery: battery, isCharging: json["chg"] as? Bool ?? false)
        switch kind {
        case "list":
            let tracks = (json["tracks"] as? [[Any]] ?? []).compactMap { entry -> WatchTrack? in
                guard entry.count == 3, let id = entry[0] as? String, let name = entry[1] as? String,
                      let size = (entry[2] as? NSNumber)?.intValue else { return nil }
                return WatchTrack(id: id, name: name, size: size)
            }
            return .list(tracks, state)
        case "saved":
            return (json["id"] as? String).map { Answer.saved($0, state) }
        case "refused":
            guard let id = json["id"] as? String else { return nil }
            return .refused(id, (json["why"] as? String).flatMap(Why.init) ?? .failed, state)
        default:
            return nil
        }
    }

    /// A track as the watch gets it: a file message with the track's id in its header.
    static func message(id: String, name: String, data: Data) -> Data {
        let header = (try? JSONSerialization.data(withJSONObject: ["name": name, "type": mime(of: name) ?? "audio/mpeg", "music": id]))
            ?? Data("{}".utf8)
        var message = Data("F".utf8)
        message.append(little: UInt16(header.count))
        return message + header + data
    }

    static func text(for stop: Stop) -> String {
        switch stop {
        case .notConnected: "Waiting for your watch."
        case .noAnswer: "Waiting for your watch. If this stays, update Not Wearable on it."
        case .lowBattery(let percent): "Paused: the watch is at \(percent)%. It carries on when it charges."
        case .lowStorage: "Paused: the watch is low on storage."
        case .busy: "Checking what is on your watch."
        case .resting: "Next track soon."
        }
    }

    static func text(for why: Why) -> String {
        switch why {
        case .storage: "The watch is low on storage."
        case .battery: "The watch's battery is low."
        case .size: "Over 16 MB: too large to send over Bluetooth."
        case .name: "The watch can't use this file name."
        case .failed: "The watch couldn't save it."
        }
    }
}

/// Music on the watch, from Files: one track at a time, each confirmed before the next. See MusicSync.kt.
@MainActor
final class MusicSync: ObservableObject {
    struct Saved: Codable {
        var items: [MusicItem] = []
        var isAutoOn = false
        var autoFolder: Data?
        var autoFolderName: String?
        /// What was in the folder when Auto Sync was turned on: it's not sent.
        var baseline: Set<String> = []
    }

    @Published private(set) var saved: Saved
    /// What the watch has, from its own list. Nil until it answers.
    @Published private(set) var onWatch: [MusicRules.WatchTrack]?
    /// Nil until the watch answers; false when it doesn't (an older Not Wearable).
    @Published private(set) var watchAnswered: Bool?
    @Published private(set) var sendingName: String?
    @Published private(set) var stop: MusicRules.Stop?
    @Published private(set) var isScanning = false
    /// Tracks asked for since the list last emptied, and how many of those are done.
    @Published private(set) var batch = (total: 0, done: 0)

    private let link: WatchLink
    private let file: URL?
    private var watchState = MusicRules.WatchState()
    private var inFlight: String?
    private var lastAutoScan = Date.distantPast
    private var listIsFresh = false
    private var refused: MusicRules.Stop?
    private var lastSavedAt: Date?
    private var watchdog: Task<Void, Never>?
    private var answerWait: Task<Void, Never>?
    private var nextPump: Task<Void, Never>?
    private var subscriptions: Set<AnyCancellable> = []

    init(link: WatchLink = .shared, file: URL? = MusicSync.defaultFile) {
        self.link = link
        self.file = file
        saved = file.flatMap { try? Data(contentsOf: $0) }.flatMap { try? JSONDecoder().decode(Saved.self, from: $0) } ?? Saved()
        // Published before it changes: both look at the link, so they run once it has
        link.$canTalk.removeDuplicates().receive(on: DispatchQueue.main).sink { [weak self] in self?.linkChanged(canTalk: $0) }.store(in: &subscriptions)
        link.$watch.map { [$0?.battery, $0?.isCharging == true ? 1 : 0] }.removeDuplicates()
            .dropFirst().receive(on: DispatchQueue.main).sink { [weak self] _ in self?.refused = nil; self?.pump() }.store(in: &subscriptions)
    }

    nonisolated static var defaultFile: URL? {
        guard let folder = try? FileManager.default.url(for: .applicationSupportDirectory, in: .userDomainMask, appropriateFor: nil, create: true)
        else { return nil }
        return folder.appending(path: "Music Sync.json")
    }

    var waiting: [MusicItem] { saved.items.filter { $0.state == .waiting } }
    var skipped: [MusicItem] { saved.items.filter { $0.state == .skipped } }
    var isOn: Bool { saved.isAutoOn }

    /// What to tell someone, in a line.
    var status: String? {
        if let name = sendingName { return "Sending \(name)" }
        guard !waiting.isEmpty else { return nil }
        if watchAnswered == false { return "Your watch didn't answer. Update Not Wearable on it to receive music." }
        return stop.map { MusicRules.text(for: $0) }
    }

    // MARK: Adding music

    /// Files from the picker; each is kept open by a bookmark until it's sent.
    func add(files urls: [URL]) {
        let found = urls.compactMap { Self.item(at: $0, relativeTo: nil) }
        enqueue(found, byHand: true)
    }

    /// Every song in a folder, now.
    func add(folder url: URL) {
        Task {
            let found = await scan(folder: url)
            enqueue(found, byHand: true)
        }
    }

    /// The folder Auto Sync watches. What's in it already is not sent.
    func chooseAutoFolder(_ url: URL) {
        let opened = url.startAccessingSecurityScopedResource()
        let made = try? url.bookmarkData()
        if opened { url.stopAccessingSecurityScopedResource() }
        guard let bookmark = made else { return }
        saved.autoFolder = bookmark
        saved.autoFolderName = url.lastPathComponent
        Task {
            var stale = false
            guard let folder = try? URL(resolvingBookmarkData: bookmark, bookmarkDataIsStale: &stale) else { return }
            saved.baseline = Set(await scan(folder: folder, bookmarks: false).map(\.id))
            saved.isAutoOn = true
            persist()
        }
    }

    func setAuto(_ on: Bool) {
        saved.isAutoOn = on && saved.autoFolder != nil
        persist()
        if saved.isAutoOn { Task { await autoSync() } }
    }

    /// New files in the Auto Sync folder. Runs when the app opens and when the watch wakes it.
    func autoSync() async {
        guard saved.isAutoOn, let bookmark = saved.autoFolder, !isScanning else { return }
        var stale = false
        guard let url = try? URL(resolvingBookmarkData: bookmark, bookmarkDataIsStale: &stale) else { return }
        if stale, url.startAccessingSecurityScopedResource() {
            saved.autoFolder = (try? url.bookmarkData()) ?? bookmark
            url.stopAccessingSecurityScopedResource()
        }
        let known = Set(saved.items.map(\.id)).union(saved.baseline)
        let found = await scan(folder: url, skipping: known)
        enqueue(MusicRules.newFiles(found, known: saved.items, baseline: saved.baseline), byHand: false)
    }

    /// [skipping]: ones already known need no bookmark. Without [bookmarks], only to learn what's there.
    private func scan(folder url: URL, bookmarks: Bool = true, skipping known: Set<String> = []) async -> [MusicItem] {
        isScanning = true
        defer { isScanning = false }
        return await Task.detached {
            guard url.startAccessingSecurityScopedResource() else { return [] }
            defer { url.stopAccessingSecurityScopedResource() }
            return Self.songs(in: url, bookmarks: bookmarks, skipping: known)
        }.value
    }

    private func enqueue(_ new: [MusicItem], byHand: Bool) {
        let before = Set(saved.items.filter { $0.state == .waiting }.map(\.id))
        saved.items = MusicRules.adding(new, to: saved.items, byHand: byHand)
        let added = saved.items.filter { $0.state == .waiting && !before.contains($0.id) }.count
        if waiting.isEmpty == false, added > 0 {
            if before.isEmpty { batch = (0, 0) }
            batch.total += added
        }
        persist()
        pump()
    }

    // MARK: Removing

    /// From the watch: only tracks it lists, which are the ones this put there.
    func remove(fromWatch ids: [String]) {
        let known = Set((onWatch ?? []).map(\.id))
        let ids = ids.filter(known.contains)
        guard !ids.isEmpty, link.send(Message.json("music-rm", ["ids": ids])) else { return }
        onWatch?.removeAll { ids.contains($0.id) }
        mark(ids, .removed)
    }

    /// From the list of what's waiting or left out.
    func remove(fromList ids: [String]) {
        if let inFlight, ids.contains(inFlight) { return }
        mark(ids, .removed)
    }

    private func mark(_ ids: [String], _ state: MusicItem.State) {
        for index in saved.items.indices where ids.contains(saved.items[index].id) {
            saved.items[index].state = state
            saved.items[index].bookmark = nil
        }
        persist()
    }

    // MARK: Talking to the watch

    /// The page opened, or the app came to the front.
    func refresh() {
        refused = nil
        if link.canTalk { askList() }
        Task { await autoSync() }
        pump()
    }

    /// The watch woke the app.
    func woken() {
        guard link.canTalk, saved.isAutoOn || !waiting.isEmpty else { return }
        refused = nil
        askList()
        // Not at every report from the watch: a look at a folder costs the iPhone's battery
        guard -lastAutoScan.timeIntervalSinceNow > 5 * 60 else { return }
        lastAutoScan = .now
        let background = UIApplication.shared.beginBackgroundTask()
        Task {
            await autoSync()
            UIApplication.shared.endBackgroundTask(background)
        }
    }

    private func linkChanged(canTalk: Bool) {
        watchdog?.cancel()
        sendingName = nil
        inFlight = nil
        listIsFresh = false
        if canTalk {
            refused = nil
            askList()
        } else {
            answerWait?.cancel()
            watchAnswered = nil
            stop = .notConnected
        }
    }

    private func askList() {
        guard link.send(Message.json("music?")) else { return }
        answerWait?.cancel()
        // An older Not Wearable ignores this
        answerWait = Task { [weak self] in
            try? await Task.sleep(for: .seconds(8))
            guard !Task.isCancelled, let self, self.watchAnswered != true else { return }
            self.watchAnswered = false
        }
    }

    func receive(_ json: [String: Any]) {
        guard let answer = MusicRules.parse(json) else { return }
        switch answer {
        case .list(let tracks, let state):
            answerWait?.cancel()
            watchAnswered = true
            watchState = state
            onWatch = tracks
            listIsFresh = true
            saved.items = MusicRules.reconcile(saved.items, onWatch: Set(tracks.map(\.id)))
            persist()
        case .saved(let id, let state):
            watchState = state
            guard let index = saved.items.firstIndex(where: { $0.id == id }) else { break }
            let item = saved.items[index]
            saved.items[index].state = .onWatch
            saved.items[index].bookmark = nil
            if onWatch?.contains(where: { $0.id == id }) == false { onWatch?.append(.init(id: id, name: item.name, size: item.size)) }
            finish(id)
            if item.state == .waiting { batch.done += 1 }
            lastSavedAt = .now
            persist()
        case .refused(let id, let why, let state):
            watchState = state
            guard let index = saved.items.firstIndex(where: { $0.id == id }) else { break }
            switch why {
            case .storage: refused = .lowStorage
            case .battery: refused = .lowBattery(state.battery ?? MusicRules.lowestBattery)
            case .size, .name, .failed:
                saved.items[index].state = .skipped
                saved.items[index].why = MusicRules.text(for: why)
                saved.items[index].bookmark = nil
                batch.done += 1
            }
            finish(id)
            persist()
        }
        pump()
    }

    private func finish(_ id: String) {
        guard inFlight == id else { return }
        inFlight = nil
        sendingName = nil
        // The watch has answered for it, so what is known of its list is right again
        listIsFresh = true
        watchdog?.cancel()
    }

    // MARK: Sending

    private var conditions: MusicRules.Conditions {
        var now = MusicRules.Conditions()
        now.canTalk = link.canTalk
        now.watchAnswered = watchAnswered == true
        now.listIsFresh = listIsFresh
        now.battery = link.watch?.battery ?? watchState.battery
        now.isCharging = link.watch?.isCharging ?? watchState.isCharging
        now.freeBytes = watchState.free
        now.isSending = inFlight != nil
        now.sinceLastSaved = lastSavedAt.map { -$0.timeIntervalSinceNow }
        now.refused = refused
        return now
    }

    /// Sends the next track if the rules allow, or says why not.
    func pump() {
        let step = MusicRules.next(saved.items, onWatch: Set((onWatch ?? []).map(\.id)), conditions)
        switch step {
        case .nothing:
            stop = nil
            if inFlight == nil, batch.total > 0 { batch = (0, 0) }
        case .stop(let reason):
            stop = reason
            if reason == .resting { pumpAgain(after: MusicRules.rest) }
        case .send(let id):
            stop = nil
            send(id)
        }
    }

    private func pumpAgain(after seconds: TimeInterval) {
        nextPump?.cancel()
        nextPump = Task { [weak self] in
            try? await Task.sleep(for: .seconds(seconds))
            guard !Task.isCancelled else { return }
            self?.pump()
        }
    }

    private func send(_ id: String) {
        guard let index = saved.items.firstIndex(where: { $0.id == id }) else { return }
        let item = saved.items[index]
        inFlight = id
        sendingName = item.name
        Task {
            let data = await Task.detached { Self.read(item.bookmark) }.value
            // The link may have gone while the file was read
            guard inFlight == id else { return }
            guard let data else {
                skip(id, "The file isn't in Files anymore.")
                return
            }
            if let reason = MusicRules.skipReason(name: item.name, size: data.count) {
                skip(id, reason)
                return
            }
            guard link.send(MusicRules.message(id: id, name: item.name, data: data), fast: true) else {
                inFlight = nil
                sendingName = nil
                return
            }
            // Not sent twice: until the watch has said so, its list decides
            listIsFresh = false
            watch(id)
        }
    }

    private func skip(_ id: String, _ why: String) {
        mark([id], .skipped)
        if let index = saved.items.firstIndex(where: { $0.id == id }) { saved.items[index].why = why }
        batch.done += 1
        finish(id)
        persist()
        pump()
    }

    /// Gives the watch time to save the track once it has left. If it doesn't say, its list does.
    private func watch(_ id: String) {
        watchdog?.cancel()
        watchdog = Task { [weak self] in
            var left = MusicRules.confirmWait
            while left > 0 {
                try? await Task.sleep(for: .seconds(1))
                guard !Task.isCancelled, let self, self.inFlight == id else { return }
                // Only counts once Bluetooth has sent all of it
                if self.link.isIdle { left -= 1 }
            }
            guard let self, self.inFlight == id else { return }
            self.inFlight = nil
            self.sendingName = nil
            if let index = self.saved.items.firstIndex(where: { $0.id == id }) {
                self.saved.items[index].attempts += 1
                if self.saved.items[index].attempts >= MusicRules.tries {
                    self.saved.items[index].state = .skipped
                    self.saved.items[index].why = "The watch didn't confirm it."
                    self.saved.items[index].bookmark = nil
                    self.batch.done += 1
                }
            }
            self.persist()
            // The list says whether it arrived before anything is sent again
            self.askList()
            self.pump()
        }
    }

    // MARK: Files

    private func persist() {
        guard let file, let data = try? JSONEncoder().encode(saved) else { return }
        try? data.write(to: file, options: .atomic)
    }

    /// One picked file, or one found in a folder.
    nonisolated static func item(at url: URL, relativeTo folder: URL?, bookmark: Bool = true) -> MusicItem? {
        let opened = url.startAccessingSecurityScopedResource()
        defer { if opened { url.stopAccessingSecurityScopedResource() } }
        let values = try? url.resourceValues(forKeys: [.fileSizeKey, .contentModificationDateKey])
        let size = values?.fileSize ?? 0
        let name = url.lastPathComponent
        let path = folder.map { relativePath(of: url, in: $0) } ?? name
        let id = MusicRules.trackID(path: path, size: size, modified: Int(values?.contentModificationDate?.timeIntervalSince1970 ?? 0))
        var item = MusicItem(id: id, name: name, size: size)
        if let why = MusicRules.skipReason(name: name, size: size) {
            item.state = .skipped
            item.why = why
        } else if bookmark {
            item.bookmark = try? url.bookmarkData()
            if item.bookmark == nil {
                item.state = .skipped
                item.why = "Not Wearable can't open this file."
            }
        }
        return item
    }

    nonisolated private static func relativePath(of url: URL, in folder: URL) -> String {
        let base = folder.standardizedFileURL.path(percentEncoded: false)
        let path = url.standardizedFileURL.path(percentEncoded: false)
        return path.hasPrefix(base) ? String(path.dropFirst(base.count)).trimmingCharacters(in: CharacterSet(charactersIn: "/")) : url.lastPathComponent
    }

    /// The music files in a folder, and its folders. A file still in iCloud is asked for, and found next time.
    nonisolated static func songs(in folder: URL, bookmarks: Bool = true, skipping known: Set<String> = []) -> [MusicItem] {
        let keys: [URLResourceKey] = [.isRegularFileKey, .ubiquitousItemDownloadingStatusKey]
        guard let files = FileManager.default.enumerator(at: folder, includingPropertiesForKeys: keys, options: [.skipsHiddenFiles])
        else { return [] }
        var found: [MusicItem] = []
        for case let url as URL in files {
            let values = try? url.resourceValues(forKeys: Set(keys))
            guard values?.isRegularFile == true else { continue }
            // Files the watch can't play are not listed at all: a folder has covers and notes too
            guard MusicRules.mime(of: url.lastPathComponent) != nil else { continue }
            if let status = values?.ubiquitousItemDownloadingStatus, status != .current {
                try? FileManager.default.startDownloadingUbiquitousItem(at: url)
                continue
            }
            guard var song = item(at: url, relativeTo: folder, bookmark: false) else { continue }
            if bookmarks, !known.contains(song.id), song.state == .waiting {
                song.bookmark = try? url.bookmarkData()
                if song.bookmark == nil { (song.state, song.why) = (.skipped, "Not Wearable can't open this file.") }
            }
            found.append(song)
        }
        return found.sorted { $0.name.localizedStandardCompare($1.name) == .orderedAscending }
    }

    /// The file's bytes. Coordinated, so a file in iCloud is brought down first.
    nonisolated private static func read(_ bookmark: Data?) -> Data? {
        guard let bookmark else { return nil }
        var stale = false
        guard let url = try? URL(resolvingBookmarkData: bookmark, bookmarkDataIsStale: &stale) else { return nil }
        let opened = url.startAccessingSecurityScopedResource()
        defer { if opened { url.stopAccessingSecurityScopedResource() } }
        var data: Data?
        var problem: NSError?
        NSFileCoordinator().coordinate(readingItemAt: url, options: [], error: &problem) {
            data = try? Data(contentsOf: $0, options: .mappedIfSafe)
        }
        return data
    }
}
