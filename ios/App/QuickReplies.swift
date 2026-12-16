import SwiftUI

/// The rules for the quick replies. The same limits as QuickReplies.kt on the watch.
enum QuickReplyRules {
    static let maxCount = 10
    static let maxLength = 100
    /// Characters read from one reply before it is cut: more than any reply, less than a flood.
    private static let readLimit = 1000

    static let defaults = ["OK", "On my way", "Can't talk now", "Call you later", "Thanks!", "👍"]

    /// Trimmed, on one line, cut to `maxLength` characters (as a person sees them, so an emoji
    /// is never cut in half), without blanks or repeats (capitals aside), at most `maxCount`.
    static func clean(_ raw: [String]) -> [String] {
        var seen = Set<String>()
        var result: [String] = []
        for item in raw {
            let text = trimmed(String(trimmed(oneLine(String(item.prefix(readLimit)))).prefix(maxLength)))
            guard !text.isEmpty, seen.insert(text.lowercased()).inserted else { continue }
            result.append(text)
            if result.count == maxCount { break }
        }
        return result
    }

    /// The list in a message, cleaned. Nil if it isn't a list.
    static func parse(_ value: Any?) -> [String]? {
        guard let array = value as? [Any] else { return nil }
        return clean(array.prefix(maxCount * 5).compactMap { $0 as? String })
    }

    /// Line breaks and other control characters become spaces.
    private static func oneLine(_ text: String) -> String {
        var scalars = String.UnicodeScalarView()
        for scalar in text.unicodeScalars {
            scalars.append(scalar.properties.generalCategory == .control ? " " : scalar)
        }
        return String(scalars)
    }

    private static func trimmed(_ text: String) -> String {
        text.trimmingCharacters(in: .whitespacesAndNewlines)
    }
}

/// The quick replies the watch offers on a notification. The iPhone owns the list and sends it
/// to the watch, which keeps a copy for when the iPhone is away.
@MainActor
final class QuickReplies: ObservableObject {
    private static let key = "quickReplies"

    @Published private(set) var replies: [String]
    /// A list was saved but can't be read: the watch's copy is left alone until the next change.
    @Published private(set) var isUnreadable: Bool
    var onChange: (() -> Void)?
    private var isNeverSaved: Bool
    private let store: UserDefaults

    init(store: UserDefaults = .standard) {
        self.store = store
        let saved = store.object(forKey: Self.key)
        // Only a list of text counts as read; anything else must not replace the watch's copy
        let list = (saved as? [String]).map(QuickReplyRules.clean)
        isNeverSaved = saved == nil
        isUnreadable = saved != nil && list == nil
        replies = list ?? QuickReplyRules.defaults
    }

    /// What to send the watch. With no list saved yet (a new or reinstalled app), a question:
    /// the watch may still have one. With an unreadable one, nothing.
    var message: Data? {
        if isUnreadable { return nil }
        if isNeverSaved { return Message.json("replies?") }
        return Message.json("replies", ["list": replies])
    }

    /// The watch's copy, taken only while the iPhone has never saved a list.
    func adopt(_ value: Any?) {
        guard isNeverSaved, let list = QuickReplyRules.parse(value) else { return }
        save(list)
    }

    var isFull: Bool { replies.count >= QuickReplyRules.maxCount }

    /// False if there was nothing new to add, or no room.
    @discardableResult
    func add(_ text: String) -> Bool {
        let list = QuickReplyRules.clean(replies + [text])
        guard list.count > replies.count else { return false }
        save(list)
        return true
    }

    /// False if the new text is blank or already in the list, so the old one stays.
    @discardableResult
    func replace(_ old: String, with text: String) -> Bool {
        guard let index = replies.firstIndex(of: old) else { return false }
        var list = replies
        list[index] = text
        list = QuickReplyRules.clean(list)
        guard list.count == replies.count else { return false }
        if list != replies { save(list) }
        return true
    }

    func remove(atOffsets offsets: IndexSet) {
        var list = replies
        list.remove(atOffsets: offsets)
        save(list)
    }

    func move(fromOffsets offsets: IndexSet, toOffset destination: Int) {
        var list = replies
        list.move(fromOffsets: offsets, toOffset: destination)
        save(list)
    }

    /// Saved like any other list, so the watch gets the originals too.
    func reset() { save(QuickReplyRules.defaults) }

    private func save(_ list: [String]) {
        replies = list
        isNeverSaved = false
        isUnreadable = false
        store.set(list, forKey: Self.key)
        onChange?()
    }
}

/// The page for the list: add, change, delete and reorder.
struct QuickRepliesEditor: View {
    @ObservedObject var quickReplies: QuickReplies
    @State private var text = ""
    @State private var isResetting = false

    var body: some View {
        ThemedList {
            Section {
                ForEach(quickReplies.replies, id: \.self) { reply in
                    QuickReplyRow(quickReplies: quickReplies, reply: reply)
                }
                .onDelete { quickReplies.remove(atOffsets: $0) }
                .onMove { quickReplies.move(fromOffsets: $0, toOffset: $1) }
                if !quickReplies.isFull {
                    HStack {
                        TextField("New Reply", text: $text)
                            .submitLabel(.done)
                            .onSubmit(add)
                        Button("Add", action: add).disabled(QuickReplyRules.clean([text]).isEmpty)
                    }
                }
            } footer: {
                VStack(alignment: .leading, spacing: 8) {
                    Text("Offered when you reply to a notification on the watch. Up to \(QuickReplyRules.maxCount), each up to \(QuickReplyRules.maxLength) characters. Voice and keyboard always work.")
                    if quickReplies.isUnreadable {
                        Text("Your saved replies couldn't be read, so the originals are shown. The watch keeps what it has until you change this list.")
                    }
                }
            }
            Section {
                Button("Reset to Originals") { isResetting = true }
                    .confirmationDialog("Replace your replies with the originals?", isPresented: $isResetting, titleVisibility: .visible) {
                        Button("Reset", role: .destructive) { quickReplies.reset() }
                    }
            }
        }
        .navigationTitle("Quick Replies")
        .toolbar { EditButton() }
    }

    private func add() {
        // A repeat stays in the field, so it's clear it wasn't added
        if quickReplies.add(text) { text = "" }
    }
}

/// One reply, changed in place; kept when Return is pressed or the field is left.
private struct QuickReplyRow: View {
    let quickReplies: QuickReplies
    let reply: String
    @State private var draft: String
    @FocusState private var isEditing: Bool

    init(quickReplies: QuickReplies, reply: String) {
        self.quickReplies = quickReplies
        self.reply = reply
        _draft = State(initialValue: reply)
    }

    var body: some View {
        TextField("Reply", text: $draft)
            .focused($isEditing)
            .submitLabel(.done)
            .onSubmit(commit)
            .onChange(of: isEditing) { if !isEditing { commit() } }
            .onDisappear(perform: commit)
    }

    private func commit() {
        guard draft != reply else { return }
        // Blank or a repeat: back to what it was. Otherwise as it was saved, trimmed and cut
        if quickReplies.replace(reply, with: draft) {
            draft = QuickReplyRules.clean([draft]).first ?? reply
        } else {
            draft = reply
        }
    }
}
