import Foundation

/// A day on the calendar, whoever's clock it was on. Counted from 1 January 1970, so it has no
/// time zone to go wrong. Written as "2026-03-10", as in CycleLog.kt.
struct Day: Comparable, Hashable, Codable {
    var number: Int

    init(number: Int) {
        self.number = number
    }

    /// Nil for something that isn't a day, as "2026-02-30".
    init?(_ text: String) {
        let parts = text.split(separator: "-", omittingEmptySubsequences: false)
        guard parts.count == 3, parts[0].count == 4, parts[1].count == 2, parts[2].count == 2,
              let year = Int(parts[0]), let month = Int(parts[1]), let day = Int(parts[2]) else { return nil }
        let number = Self.days(year, month, day)
        guard Self.civil(number) == [year, month, day] else { return nil }
        self.number = number
    }

    /// The day on a calendar (this iPhone's, unless one is given) that a moment is in.
    init(_ date: Date, calendar: Calendar = .current) {
        let parts = calendar.dateComponents([.year, .month, .day], from: date)
        number = Self.days(parts.year!, parts.month!, parts.day!)
    }

    init(from decoder: Decoder) throws {
        let text = try decoder.singleValueContainer().decode(String.self)
        guard let day = Day(text) else {
            throw DecodingError.dataCorrupted(.init(codingPath: decoder.codingPath, debugDescription: "Not a day"))
        }
        self = day
    }

    func encode(to encoder: Encoder) throws {
        var container = encoder.singleValueContainer()
        try container.encode(text)
    }

    var text: String {
        let parts = Self.civil(number)
        return String(format: "%04d-%02d-%02d", parts[0], parts[1], parts[2])
    }

    /// The start of the day on this iPhone's calendar.
    var date: Date {
        let parts = Self.civil(number)
        return Calendar.current.date(from: DateComponents(year: parts[0], month: parts[1], day: parts[2])) ?? .now
    }

    func adding(_ days: Int) -> Day { Day(number: number + days) }

    static func < (a: Day, b: Day) -> Bool { a.number < b.number }

    /// Days from the second to the first.
    static func - (a: Day, b: Day) -> Int { a.number - b.number }

    private static func days(_ year: Int, _ month: Int, _ day: Int) -> Int {
        let y = month <= 2 ? year - 1 : year
        let era = (y >= 0 ? y : y - 399) / 400
        let yearOfEra = y - era * 400
        let dayOfYear = (153 * (month + (month > 2 ? -3 : 9)) + 2) / 5 + day - 1
        let dayOfEra = yearOfEra * 365 + yearOfEra / 4 - yearOfEra / 100 + dayOfYear
        return era * 146_097 + dayOfEra - 719_468
    }

    /// [year, month, day]
    private static func civil(_ number: Int) -> [Int] {
        let z = number + 719_468
        let era = (z >= 0 ? z : z - 146_096) / 146_097
        let dayOfEra = z - era * 146_097
        let yearOfEra = (dayOfEra - dayOfEra / 1460 + dayOfEra / 36_524 - dayOfEra / 146_096) / 365
        let dayOfYear = dayOfEra - (365 * yearOfEra + yearOfEra / 4 - yearOfEra / 100)
        let mp = (5 * dayOfYear + 2) / 153
        let day = dayOfYear - (153 * mp + 2) / 5 + 1
        let month = mp < 10 ? mp + 3 : mp - 9
        return [yearOfEra + era * 400 + (month <= 2 ? 1 : 0), month, day]
    }
}

enum CycleFlow: String, CaseIterable, Identifiable {
    case light, medium, heavy

    var id: Self { self }
    var title: String { rawValue.capitalized }
}

/// The symptoms that can be logged: a short list, the same on the watch.
enum CycleSymptom: String, CaseIterable, Identifiable {
    case cramps, headache, bloating, tired, nausea, mood, backache, tender

    var id: Self { self }
    var title: String {
        switch self {
        case .mood: "Mood Changes"
        default: rawValue.capitalized
        }
    }
}

/// One thing logged, on a day (on the clock of whoever logged it). The id is how the other device
/// knows it has it; the time is when it was logged, in seconds, so a later entry for a day wins.
struct CycleEntry: Codable, Equatable, Identifiable {
    enum Kind: String, Codable {
        case start, end, flow, symptom
    }

    var id: String
    var day: Day
    var kind: Kind
    var value: String?
    var time: Int

    init(id: String = UUID().uuidString, day: Day, kind: Kind, value: String? = nil, time: Int = Int(Date.now.timeIntervalSince1970)) {
        (self.id, self.day, self.kind, self.value, self.time) = (id, day, kind, value, time)
    }

    /// Nil for something the watch wouldn't write: a day that isn't one, a flow that isn't, and so on.
    init?(json: [String: Any]) {
        guard let id = json["id"] as? String, !id.isEmpty, id.count <= 64,
              let day = (json["d"] as? String).flatMap { Day($0) }, let kind = (json["k"] as? String).flatMap(Kind.init)
        else { return nil }
        let value = (json["v"] as? String).flatMap { $0.isEmpty ? nil : $0 }
        switch kind {
        case .flow: guard let value, CycleFlow(rawValue: value) != nil else { return nil }
        case .symptom: guard let value, CycleSymptom(rawValue: value) != nil else { return nil }
        case .start, .end: break
        }
        let isValued = kind == .flow || kind == .symptom
        self.init(id: id, day: day, kind: kind, value: isValued ? value : nil, time: (json["ts"] as? NSNumber)?.intValue ?? 0)
    }

    var json: [String: Any] {
        var values: [String: Any] = ["id": id, "d": day.text, "k": kind.rawValue, "ts": time]
        if let value { values["v"] = value }
        return values
    }
}

/// A period, from its first day to its last when that was logged.
struct CyclePeriod: Equatable {
    var start: Day, end: Day?
}

/// What the past cycles say about the next. An estimate and nothing more.
struct CycleEstimate: Equatable {
    var nextStart: Day, averageLength: Int, cycles: Int
}

/// The arithmetic on what was logged: plain averages of the person's own past cycles. Not for
/// contraception, and not a diagnosis. Must match CycleMath in CycleLog.kt.
enum CycleMath {
    /// Starts closer than this are one period, logged twice. Gaps longer than `longest` are a period that went unlogged.
    static let shortest = 15
    static let longest = 90
    /// Past cycles needed before an estimate is shown.
    static let cyclesNeeded = 2
    private static let cyclesUsed = 6

    /// The first day of each period, oldest first.
    static func starts(_ entries: [CycleEntry]) -> [Day] {
        var kept: [Day] = []
        for day in Set(entries.filter { $0.kind == .start }.map(\.day)).sorted() {
            if let last = kept.last, day - last < shortest { continue }
            kept.append(day)
        }
        return kept
    }

    /// Days from each start to the next, leaving out the gaps that are too long to be one cycle.
    static func lengths(_ starts: [Day]) -> [Int] {
        zip(starts, starts.dropFirst()).map { $1 - $0 }.filter { $0 <= longest }
    }

    /// Day 1 is the first day of the period; nil without one in the last 90 days.
    static func dayOfCycle(_ entries: [CycleEntry], today: Day) -> Int? {
        guard let start = starts(entries).last(where: { $0 <= today }) else { return nil }
        let day = today - start + 1
        return day <= longest ? day : nil
    }

    /// Nil with fewer than two past cycles.
    static func estimate(_ entries: [CycleEntry], today: Day) -> CycleEstimate? {
        let starts = starts(entries).filter { $0 <= today }
        let lengths = Array(lengths(starts).suffix(cyclesUsed))
        guard lengths.count >= cyclesNeeded, let last = starts.last else { return nil }
        // Half a day rounds up, as on the watch
        let average = Int((Double(lengths.reduce(0, +)) / Double(lengths.count)).rounded(.toNearestOrAwayFromZero))
        return CycleEstimate(nextStart: last.adding(average), averageLength: average, cycles: lengths.count)
    }

    /// Each period, newest first.
    static func periods(_ entries: [CycleEntry]) -> [CyclePeriod] {
        let starts = starts(entries)
        let ends = Set(entries.filter { $0.kind == .end }.map(\.day)).sorted()
        return starts.enumerated().map { index, start in
            let next = index + 1 < starts.count ? starts[index + 1] : nil
            return CyclePeriod(start: start, end: ends.first { $0 >= start && (next == nil || $0 < next!) })
        }.reversed()
    }

    /// The newest flow logged on a day.
    static func flow(_ entries: [CycleEntry], on day: Day) -> CycleFlow? {
        entries.filter { $0.kind == .flow && $0.day == day }.max { $0.time < $1.time }
            .flatMap { $0.value.flatMap(CycleFlow.init) }
    }

    static func symptoms(_ entries: [CycleEntry], on day: Day) -> Set<CycleSymptom> {
        Set(entries.filter { $0.kind == .symptom && $0.day == day }.compactMap { $0.value.flatMap(CycleSymptom.init) })
    }
}

struct CycleData: Codable, Equatable {
    var isOn = false
    /// Whether the flow goes to Apple Health too.
    var savesToHealth = false
    var entries: [CycleEntry] = []
    /// What Health has been given: the day, and the version of what it has for it.
    var savedToHealth: [String: Int] = [:]
}

/// Cycle tracking: logged here or on the watch, kept on both and nowhere else. This is personal
/// health data, so it's in a file that never leaves the iPhone, goes to the watch over Bluetooth
/// only, isn't written to the log, and reaches Apple Health only if that's turned on. The estimate is
/// an estimate: see CycleMath. See CycleStore.kt for the other side.
@MainActor
final class CycleService: ObservableObject {
    @Published private(set) var data: CycleData
    /// Health refused to take the flow.
    @Published private(set) var healthDenied = false
    var send: ((Data) -> Void)?

    private let file: PersonalFile<CycleData>
    private var needsReload: Bool
    private let writer = CycleHealthWriter()
    /// The watch only needs the recent ones.
    nonisolated static let daysForWatch = 400

    init(file: PersonalFile<CycleData> = PersonalFile("cycle")) {
        self.file = file
        let loaded = file.load()
        data = loaded ?? CycleData()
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

    /// The whole log for the watch, or that it's off, which makes the watch forget everything.
    var message: Data { Self.message(data, today: Day(.now)) }

    nonisolated static func message(_ data: CycleData, today: Day, clear: Bool = false) -> Data {
        guard data.isOn else { return Message.json("cyclecfg", ["on": false]) }
        let recent = data.entries.filter { today - $0.day <= daysForWatch }
        var values: [String: Any] = ["on": true, "entries": recent.map(\.json)]
        if clear { values["clear"] = true }
        return Message.json("cyclecfg", values)
    }

    func setOn(_ on: Bool) {
        let before = data.isOn
        data.isOn = on
        guard data.isOn != before else { return }
        file.save(data)
        send?(message)
    }

    /// Turning it on asks Health first, and stays off if Health says no.
    func setSavesToHealth(_ on: Bool) async {
        healthDenied = false
        if on, !(await writer.requestAccess()) {
            healthDenied = true
            data.savesToHealth = false
            file.save(data)
            return
        }
        data.savesToHealth = on
        file.save(data)
        saveToHealth()
    }

    /// Saves the flow that Health doesn't have yet, when that's turned on.
    func saveToHealth() {
        guard data.isOn, data.savesToHealth else { return }
        let records = CycleHealth.records(data.entries)
        let saved = data.savedToHealth
        Task {
            let done = await writer.save(records, alreadySaved: saved)
            if !done.isEmpty { markSavedToHealth(done) }
        }
    }

    /// Logs on this iPhone; the watch gets the whole log again. A start on a day that has one isn't logged twice.
    func log(_ kind: CycleEntry.Kind, _ value: String? = nil, on day: Day) {
        guard data.isOn else { return }
        let same = data.entries.filter { $0.day == day && $0.kind == kind }
        if kind == .start, !same.isEmpty { return }
        if kind == .symptom, same.contains(where: { $0.value == value }) { return }
        data.entries.append(CycleEntry(day: day, kind: kind, value: value))
        changed()
    }

    /// Takes one back, as a symptom logged by mistake.
    func remove(_ id: String) {
        data.entries.removeAll { $0.id == id }
        changed()
    }

    /// What the watch logged. Returns what to answer: every id, so the watch doesn't send them again.
    /// Nothing while the saved data can't be read, so the watch keeps them.
    func receive(_ json: [String: Any]) -> Data? {
        guard reload(), let rows = json["entries"] as? [[String: Any]] else { return nil }
        let ids = rows.compactMap { $0["id"] as? String }
        // Turned off here: the watch is told to stop, and these are left unsaved
        if data.isOn {
            let known = Set(data.entries.map(\.id))
            let new = rows.compactMap { CycleEntry(json: $0) }.filter { !known.contains($0.id) }
            if !new.isEmpty {
                data.entries.append(contentsOf: new)
                changed(tellsWatch: false)
            }
        }
        return ids.isEmpty ? nil : Message.json("cycleack", ["ids": ids])
    }

    /// Asked for first (see CycleView). The watch's copy goes too, and so does whatever it hadn't sent.
    /// What was already saved to Health stays there: it's Health's to delete.
    func deleteHistory() {
        data.entries = []
        data.savedToHealth = [:]
        file.save(data)
        send?(Self.message(data, today: Day(.now), clear: true))
    }

    private func markSavedToHealth(_ saved: [String: Int]) {
        data.savedToHealth.merge(saved) { $1 }
        file.save(data)
    }

    private func changed(tellsWatch: Bool = true) {
        data.entries.sort { ($0.day, $0.time) < ($1.day, $1.time) }
        file.save(data)
        if tellsWatch { send?(message) }
        saveToHealth()
    }
}
