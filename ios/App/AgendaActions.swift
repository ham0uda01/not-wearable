import Foundation

/// Something the watch asks to have changed in Reminders or Calendar. Its id makes sure it
/// happens once, however often it's sent. Must match AgendaOutbox.kt.
struct AgendaRequest: Equatable {
    enum Change: Equatable {
        /// `due` is what the watch showed, in seconds since 1970; 0 without one.
        case tick(reminder: String, due: Int)
        case event(title: String, start: Date, minutes: Int, zone: TimeZone)
    }

    let id: String
    let change: Change

    init?(_ json: [String: Any]) {
        guard let id = json["aid"] as? String, !id.isEmpty else { return nil }
        self.id = id
        switch json["t"] as? String {
        case "tick":
            guard let reminder = json["id"] as? String, !reminder.isEmpty else { return nil }
            change = .tick(reminder: reminder, due: json["due"] as? Int ?? 0)
        case "event":
            let title = (json["title"] as? String ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
            guard !title.isEmpty, let start = json["start"] as? Int, start > 0,
                  let minutes = json["mins"] as? Int, (1...24 * 60).contains(minutes) else { return nil }
            // The watch's zone, so the event reads as it was chosen there
            let zone = (json["tz"] as? String).flatMap { TimeZone(identifier: $0) } ?? .current
            change = .event(
                title: String(title.prefix(200)), start: Date(timeIntervalSince1970: TimeInterval(start)),
                minutes: minutes, zone: zone
            )
        default:
            return nil
        }
    }
}

/// How it went. `why` is nil when it was done.
struct AgendaResult: Equatable, Codable {
    var why: String?

    static let done = AgendaResult()
    /// Not Wearable may not change it, it's no longer there, or no longer what the watch showed.
    static let access = AgendaResult(why: "access"), gone = AgendaResult(why: "gone")
    static let changed = AgendaResult(why: "changed"), noCalendar = AgendaResult(why: "nocalendar")
    /// Interrupted while saving: not tried again, so it can't happen twice.
    static let unsure = AgendaResult(why: "unsure"), failed = AgendaResult(why: "failed")

    func message(for id: String) -> Data {
        var values: [String: Any] = ["aid": id, "ok": why == nil]
        if let why { values["why"] = why }
        return Message.json("acted", values)
    }
}

/// Which actions have been carried out, kept across restarts.
struct ActionLedger: Codable, Equatable {
    private struct Entry: Codable, Equatable {
        var id: String
        /// Nil while it's being saved.
        var result: AgendaResult?
    }

    private var entries: [Entry] = []
    static let most = 500

    /// Nil for an action not seen before.
    func result(of id: String) -> AgendaResult? {
        entries.first { $0.id == id }.map { $0.result ?? .unsure }
    }

    mutating func start(_ id: String) { set(id, nil) }

    mutating func finish(_ id: String, _ result: AgendaResult) { set(id, result) }

    private mutating func set(_ id: String, _ result: AgendaResult?) {
        entries.removeAll { $0.id == id }
        entries.append(Entry(id: id, result: result))
        if entries.count > Self.most { entries.removeFirst(entries.count - Self.most) }
    }

    static func load(from defaults: UserDefaults = .standard) -> ActionLedger {
        defaults.data(forKey: "agendaLedger").flatMap { try? JSONDecoder().decode(ActionLedger.self, from: $0) }
            ?? ActionLedger()
    }

    func save(to defaults: UserDefaults = .standard) {
        if let data = try? JSONEncoder().encode(self) { defaults.set(data, forKey: "agendaLedger") }
    }
}
