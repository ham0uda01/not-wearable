import Foundation

/// One medicine: when to take it, every day. Times are minutes after midnight.
struct Medicine: Codable, Identifiable, Equatable {
    var id = UUID().uuidString
    var name = ""
    var dose = ""
    var times = [8 * 60]
}

enum DoseStatus: String, Codable {
    case taken, skipped, missed

    var title: String {
        switch self {
        case .taken: "Taken"
        case .skipped: "Skipped"
        case .missed: "Missed"
        }
    }
}

/// What became of one dose, as the watch told. The name is kept as it was then, so the history
/// still reads right after a medicine is renamed or removed.
struct DoseRecord: Codable, Identifiable, Equatable {
    var medicine: String
    var name: String
    var dose: String
    /// When it was due, in seconds since 1970.
    var at: Int
    var status: DoseStatus
    /// When it was answered, so a later answer replaces an earlier one.
    var time: Int

    var id: String { "\(medicine)-\(at)" }
    var date: Date { Date(timeIntervalSince1970: TimeInterval(at)) }
}

/// What the watch says happened: see MedicationLedger.kt.
struct DoseEvent: Equatable {
    var id: String, medicine: String, at: Int, status: DoseStatus, time: Int

    init?(_ json: [String: Any]) {
        guard let id = json["id"] as? String, !id.isEmpty, let medicine = json["m"] as? String,
              let at = (json["at"] as? NSNumber)?.intValue, let time = (json["ts"] as? NSNumber)?.intValue,
              let status = (json["s"] as? String).flatMap(DoseStatus.init) else { return nil }
        (self.id, self.medicine, self.at, self.status, self.time) = (id, medicine, at, status, time)
    }
}

struct MedicationData: Codable, Equatable {
    var isOn = false
    /// Whether a reminder on the watch says which medicine. Off, it only says "Medication reminder".
    var showsNames = false
    var medicines: [Medicine] = []
    var history: [DoseRecord] = []
}

/// Medication reminders: set up here, given by the watch, with or without the iPhone. This is
/// personal health data. It's kept in a file that never leaves the iPhone, goes to the watch over
/// Bluetooth and nowhere else, isn't saved to Health, and isn't written to the log. No dose is ever
/// suggested and medicines aren't compared with each other. See MedicationAlarms.kt for the other side.
@MainActor
final class MedicationService: ObservableObject {
    @Published private(set) var data: MedicationData
    var send: ((Data) -> Void)?

    private let file: PersonalFile<MedicationData>
    private var needsReload: Bool
    nonisolated static let longestHistory = 1000

    init(file: PersonalFile<MedicationData> = PersonalFile("medication")) {
        self.file = file
        let loaded = file.load()
        data = loaded ?? MedicationData()
        needsReload = loaded == nil && file.isUnreadable
    }

    /// False when what was saved can't be read. Then the watch must not be told that this is off:
    /// it would wipe its own copy.
    func reload() -> Bool {
        if needsReload, let saved = file.load() {
            data = saved
            needsReload = false
        }
        return !needsReload
    }

    var isOn: Bool { data.isOn }

    /// The setup for the watch, or that it's off, which makes the watch cancel its alarms and forget everything.
    var message: Data { Self.message(data) }

    nonisolated static func message(_ data: MedicationData) -> Data {
        guard data.isOn else { return Message.json("medcfg", ["on": false]) }
        return Message.json("medcfg", [
            "on": true, "names": data.showsNames,
            "items": data.medicines.filter { !$0.times.isEmpty }.map { medicine -> [Any] in
                [medicine.id, medicine.name, medicine.dose, Array(Set(medicine.times)).sorted()]
            }
        ])
    }

    func setOn(_ on: Bool) {
        change { $0.isOn = on }
    }

    func setShowsNames(_ on: Bool) {
        change { $0.showsNames = on }
    }

    /// Adds a medicine, or changes the one with the same id.
    func save(_ medicine: Medicine) {
        var medicine = medicine
        medicine.name = medicine.name.trimmingCharacters(in: .whitespacesAndNewlines)
        medicine.dose = medicine.dose.trimmingCharacters(in: .whitespacesAndNewlines)
        change {
            if let index = $0.medicines.firstIndex(where: { $0.id == medicine.id }) {
                $0.medicines[index] = medicine
            } else {
                $0.medicines.append(medicine)
            }
        }
    }

    func remove(_ id: String) {
        change { $0.medicines.removeAll { $0.id == id } }
    }

    /// Doses from the watch. Returns what to answer: every id, so the watch doesn't send them again.
    /// Nothing while the saved data can't be read, so the watch keeps them.
    func receive(_ json: [String: Any]) -> Data? {
        guard reload(), let rows = json["events"] as? [[String: Any]] else { return nil }
        var ids: [String] = []
        var events: [DoseEvent] = []
        for row in rows {
            if let id = row["id"] as? String { ids.append(id) }
            if let event = DoseEvent(row) { events.append(event) }
        }
        // Turned off here: the watch is told to stop, and these are left unsaved
        if data.isOn, !events.isEmpty {
            change { Self.apply(events, to: &$0) }
        }
        return ids.isEmpty ? nil : Message.json("medack", ["ids": ids])
    }

    /// The history is a list of the latest answer for each dose. Applying an event twice changes nothing.
    nonisolated static func apply(_ events: [DoseEvent], to data: inout MedicationData) {
        for event in events {
            let slot = "\(event.medicine)-\(event.at)"
            let existing = data.history.firstIndex { $0.id == slot }
            if let existing, data.history[existing].time > event.time { continue }
            let known = data.medicines.first { $0.id == event.medicine }
            let record = DoseRecord(
                medicine: event.medicine,
                name: known?.name ?? existing.map { data.history[$0].name } ?? "Removed medicine",
                dose: known?.dose ?? existing.map { data.history[$0].dose } ?? "",
                at: event.at, status: event.status, time: event.time
            )
            if let existing { data.history[existing] = record } else { data.history.append(record) }
        }
        data.history.sort { $0.at > $1.at }
        if data.history.count > longestHistory { data.history.removeLast(data.history.count - longestHistory) }
    }

    /// Asked for first (see MedicationView). The setup stays.
    func deleteHistory() {
        change { $0.history = [] }
    }

    private func change(_ edit: (inout MedicationData) -> Void) {
        let before = data
        edit(&data)
        guard data != before else { return }
        file.save(data)
        let setupChanged = before.isOn != data.isOn || before.showsNames != data.showsNames || before.medicines != data.medicines
        if setupChanged { send?(message) }
    }
}
