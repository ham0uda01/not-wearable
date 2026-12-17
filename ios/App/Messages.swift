import UIKit

/// What the apps tell each other: JSON with its kind in "t", or a letter and raw bytes for
/// something larger. Must match PhoneLink.kt.
enum Message {
    static func json(_ kind: String, _ values: [String: Any] = [:]) -> Data {
        var object = values
        object["t"] = kind
        // Sorted, so the same content is the same bytes
        return (try? JSONSerialization.data(withJSONObject: object, options: .sortedKeys)) ?? Data()
    }

    /// The picture of a workout's map, for its summary on the watch.
    static func map(workout id: UInt32, jpeg: Data) -> Data {
        var data = Data("M".utf8)
        data.append(little: id)
        return data + jpeg
    }

    /// The iPhone's own battery.
    static func battery(isCharging: Bool) -> Data { json("battery", ["charging": isCharging]) }

    static func preview(jpeg: Data) -> Data { Data("P".utf8) + jpeg }

    static func weather(_ forecast: Forecast, place: String) -> Data {
        json("weather", [
            "at": forecast.at, "place": place,
            "temp": forecast.temperature, "feels": forecast.feelsLike,
            "code": forecast.code, "day": forecast.isDay, "hi": forecast.high, "lo": forecast.low,
            "hours": forecast.hours.map { [$0.time, $0.temperature, $0.code, $0.isDay ? 1 : 0] },
            "days": forecast.days.map { [$0.time, $0.code, $0.high, $0.low] }
        ])
    }

    struct Event {
        var title: String, place: String, start: Int, end: Int, isAllDay: Bool, color: Int
    }

    struct Reminder {
        var id: String, title: String, due: Int?, color: Int, repeats = false
    }

    static func agenda(_ events: [Event], _ reminders: [Reminder]) -> Data {
        json("agenda", [
            "events": events.map { [$0.title, $0.place, $0.start, $0.end, $0.isAllDay ? 1 : 0, $0.color] as [Any] },
            // Only a repeating one has a fifth value; older watch apps read four
            "todos": reminders.map { todo -> [Any] in
                let row: [Any] = [todo.id, todo.title, todo.due ?? 0, todo.color]
                return todo.repeats ? row + [1] : row
            }
        ])
    }
}

/// The weather as the watch shows it, in the units of the iPhone's region.
struct Forecast: Equatable, Codable {
    struct Hour: Equatable, Codable { var time: Int, temperature: Int, code: Int, isDay: Bool }
    struct Day: Equatable, Codable { var time: Int, code: Int, high: Int, low: Int }
    var at: Int
    var temperature: Int, feelsLike: Int, code: Int, isDay: Bool, high: Int, low: Int
    var hours: [Hour], days: [Day]
}

extension UIDevice.BatteryState {
    /// Nil when iOS doesn't say, as in the simulator.
    var isPluggedIn: Bool? {
        switch self {
        case .charging, .full: true
        case .unplugged: false
        default: nil
        }
    }
}

struct HealthSyncStatus: Decodable, Equatable {
    static let requestKind = "health-sync?"
    static let responseKind = "health-sync"

    let id: Int
    let store: UInt64
    let recording: Bool
    let missing: [String]
    let problem: String?
    let finish: String?
    let waiting: Int?
    let synced: Int64?
    let latest: [String: Int64]?
    let storeProblem: String?
    let stress: Stress?

    struct Stress: Decodable, Equatable {
        let available: Bool
        let status: String?
    }

    static func request(id: Int, turnOn: Bool = false) -> Data {
        Message.json(requestKind, turnOn ? ["id": id, "on": true] : ["id": id])
    }

    init?(_ data: Data) {
        struct Kind: Decodable { let t: String }
        let decoder = JSONDecoder()
        guard let kind = try? decoder.decode(Kind.self, from: data), kind.t == Self.responseKind,
              let status = try? decoder.decode(Self.self, from: data), status.id > 0 else { return nil }
        self = status
    }

    func latestDate(for type: HealthType) -> Date? { date(latest?[String(type.rawValue)]) }
    var lastSync: Date? { date(synced) }

    private func date(_ seconds: Int64?) -> Date? {
        seconds.flatMap { $0 > 0 ? Date(timeIntervalSince1970: TimeInterval($0)) : nil }
    }
}
