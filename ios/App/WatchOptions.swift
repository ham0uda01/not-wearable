import Foundation

enum LeftBehindMode: String, CaseIterable, Codable, Identifiable {
    case off, vibration, sound, both

    var id: Self { self }
    var title: String {
        switch self {
        case .off: "Off"
        case .vibration: "Vibration"
        case .sound: "Sound"
        case .both: "Sound and Vibration"
        }
    }
}

struct WatchOptions: Decodable, Equatable {
    struct Health: Decodable, Equatable {
        var heartRate: Bool
        var high: Int
        /// Zero disables the low limit.
        var low: Int
        var move: Bool
        var from: Int
        var to: Int
        /// Seven bits starting with Monday.
        var days: Int
        var workout: Bool

        static let highChoices = Array(stride(from: 100, through: 160, by: 10))
        static let lowChoices = [0, 35, 40, 45, 50, 55]
    }

    enum HeartRateMode: String, CaseIterable, Identifiable {
        case automatic, five = "5", ten = "10", thirty = "30", continuous

        var id: Self { self }
        var title: String {
            switch self {
            case .automatic: "Automatic"
            case .five: "Every 5 Minutes"
            case .ten: "Every 10 Minutes"
            case .thirty: "Every 30 Minutes"
            case .continuous: "Continuous"
            }
        }
    }

    struct Measurement: Decodable, Equatable {
        private let mode: String
        var schedule: HeartRateMode? { HeartRateMode(rawValue: mode) }
        let stepsDistance: Bool
        let floors: Bool
        let heartRate: Bool
        let sleep: Bool
        let status: String?
    }

    struct Speech: Decodable, Equatable {
        var on: Bool
        var headphones: Bool
        var language: String
        var speed: Int
        var apps: Set<String>
    }

    struct Tone: Decodable, Equatable, Identifiable {
        let id: String
        let title: String

        init(from decoder: Decoder) throws {
            var pair = try decoder.unkeyedContainer()
            id = try pair.decode(String.self)
            title = try pair.decode(String.self)
        }
    }

    let t: String
    var health: Health
    var measurement: Measurement?
    var leftBehind: LeftBehindMode
    var vibration: Bool
    var pattern: String
    var callPattern: String
    var tone: String
    let tones: [Tone]
    var speech: Speech
    let revision: Int

    static let response = "watchOptions"
    static let request = "watchOptions?"

    static func decode(_ data: Data) -> Self? {
        guard let options = try? JSONDecoder().decode(Self.self, from: data), options.t == response,
              (0...127).contains(options.health.days), (0...23).contains(options.health.from),
              (0...23).contains(options.health.to), (50...200).contains(options.speech.speed)
        else { return nil }
        return options
    }

    enum Group: String { case sound, speech, advanced, health, measurement }

    static let openSamsungHealth = "openSamsungHealth"
    static let samsungHealthOpened = "samsungHealthOpened"

    static func edit(_ group: Group, _ field: String, _ value: Any, id: Int, app: String? = nil) -> Data {
        var fields: [String: Any] = ["group": group.rawValue, "field": field, "value": value, "id": id]
        fields["app"] = app
        return Message.json("watchOption", fields)
    }
}

enum FocusSoundUpdate {
    static let response = "focusSoundAck"

    static func message(mode: String?, id: String) -> Data {
        Message.json("focusSound", ["id": id, "mode": mode ?? "end"])
    }

    static func accepted(_ json: [String: Any], id: String?) -> Bool {
        guard let id else { return false }
        return json["id"] as? String == id && json["ok"] as? Bool == true
    }
}
