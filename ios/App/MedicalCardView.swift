import SwiftUI

@MainActor
final class MedicalCardModel: ObservableObject {
    @Published private(set) var card: MedicalCard?
    @Published private(set) var isSynced = false
    @Published private(set) var supported = false
    @Published private(set) var canRead = true
    var send: ((Data) -> Bool)?
    private var sent: String?
    private let file: PersonalFile<MedicalCard>

    init(file: PersonalFile<MedicalCard> = PersonalFile("medical-card")) {
        self.file = file
        card = file.load()
        canRead = card != nil || !file.isUnreadable
    }

    func newConnection() {
        supported = false
        sent = nil
        isSynced = false
    }

    func watchIsSupported() {
        if !supported { supported = true }
        if sent == nil { sync() }
    }

    func save(_ value: MedicalCard?) -> Bool {
        guard canRead else { return false }
        let clean = value?.cleaned
        if let clean, !clean.fields.isEmpty {
            file.save(clean)
            guard file.load() == clean else { return false }
            card = clean
        } else {
            file.delete()
            guard !FileManager.default.fileExists(atPath: file.url.path) else { return false }
            card = nil
        }
        sent = nil
        sync()
        return true
    }

    func acknowledge(_ json: [String: Any]) {
        guard let sent, json["id"] as? String == sent else { return }
        isSynced = true
    }

    func sync() {
        if !canRead, let loaded = file.load() {
            card = loaded
            canRead = true
        }
        guard canRead, supported else { return }
        isSynced = false
        let id = UUID().uuidString
        sent = send?(MedicalCard.message(card, id: id)) == true ? id : nil
    }
}

struct MedicalCardEditor: View {
    @ObservedObject var medical: MedicalCardModel
    @EnvironmentObject private var link: WatchLink
    @State private var on: Bool
    @State private var draft: MedicalCard
    @State private var failed = false

    init(medical: MedicalCardModel) {
        self.medical = medical
        _on = State(initialValue: medical.card != nil)
        _draft = State(initialValue: medical.card ?? MedicalCard())
    }

    var body: some View {
        ThemedForm {
            Section {
                Toggle("Show on Watch", isOn: $on)
                    .disabled(!medical.canRead)
            } footer: {
                Text("Anyone holding your unlocked watch can read this card. Not Wearable keeps it on your iPhone and watch, outside cloud backups.")
            }
            if on {
                Section {
                    ForEach(MedicalCard.Field.allCases) { field in
                        TextField(field.title, text: Binding(get: { draft[field] }, set: { draft[field] = $0 }), axis: .vertical)
                            .lineLimit(1...6)
                            .privacySensitive()
                    }
                }
            }
            Section {
                Button(on ? "Save Card" : "Remove Card") {
                    failed = !medical.save(on ? draft : nil)
                    if !on && !failed { draft = MedicalCard() }
                }
                .disabled(!medical.canRead || (on ? draft.cleaned.fields.isEmpty : medical.card == nil))
                if failed {
                    Text("The change couldn’t be saved on this iPhone.").foregroundStyle(.red)
                }
                if link.canTalk && medical.supported && !medical.isSynced && medical.canRead {
                    Button("Sync with Watch") { medical.sync() }
                }
            } footer: {
                if !medical.canRead {
                    Text("Unlock your iPhone to read the saved card.")
                } else if !link.canTalk {
                    Text("Saved changes, including removal, reach the watch when it reconnects.")
                } else if !medical.supported {
                    Text("Update Not Wearable on your watch to use the medical card.")
                } else if medical.isSynced {
                    Text("Up to date on your watch. Open Health → Medical Info, or add the Medical Info tile.")
                }
            }
            Section {
                Text("Set up Emergency SOS and hard fall detection in Samsung’s Safety and emergency settings on your watch.")
            }
        }
        .navigationTitle("Medical Info")
        .onChange(of: medical.canRead) { _, readable in
            if readable { draft = medical.card ?? MedicalCard(); on = medical.card != nil }
        }
    }
}
