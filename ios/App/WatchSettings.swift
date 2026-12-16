import CoreFoundation
import Foundation

/// The short codes are shared with WatchSetting.kt. Android keys and tables stay on the watch.
enum WatchSettingsGroup: String {
    case display, battery, buttons
}

enum WatchSettingCode: String, CaseIterable {
    case brightness = "bri", adaptive = "auto", alwaysOn = "aod", wrist, touch, bezel
    case timeout = "time", lastApp = "last", protection = "protect", autoPower = "boot"
    case quickStart = "quick", backPress = "back", knock

    var group: WatchSettingsGroup {
        switch self {
        case .protection, .autoPower: .battery
        case .quickStart, .backPress, .knock: .buttons
        default: .display
        }
    }

    var usesSystemPermission: Bool {
        switch self {
        case .brightness, .adaptive, .timeout: true
        default: false
        }
    }

    func accepts(_ value: Int) -> Bool {
        switch self {
        case .brightness: (1...255).contains(value)
        case .timeout: [15000, 30000, 60000].contains(value)
        case .lastApp: [0, 5].contains(value)
        default: (0...1).contains(value)
        }
    }
}

enum WatchSettingsMessage {
    static let response = "watch-settings"

    static func ask(_ page: WatchSettingsGroup, session: Int, on: Bool) -> Data {
        Message.json("watch-settings?", ["page": page.rawValue, "session": session, "on": on])
    }

    static func edit(_ setting: WatchSettingCode, value: Int, session: Int, id: Int) -> Data? {
        guard setting.accepts(value), session > 0, id > 0 else { return nil }
        return Message.json("watch-setting", ["setting": setting.rawValue, "value": value, "session": session, "id": id])
    }

    static func integer(_ raw: Any?) -> Int? {
        guard let number = raw as? NSNumber, CFGetTypeID(number) != CFBooleanGetTypeID(),
              let value = number as? Int else { return nil }
        return value
    }

    static func boolean(_ raw: Any?) -> Bool? {
        guard let number = raw as? NSNumber, CFGetTypeID(number) == CFBooleanGetTypeID() else { return nil }
        return number.boolValue
    }
}

struct WatchSettingsState {
    let page: WatchSettingsGroup
    let session: Int
    let id: Int?
    let systemAccess: Bool
    let secureAccess: Bool
    let hasBezel: Bool
    let values: [WatchSettingCode: Int]
    let battery: WatchBatteryState?
    let say: String?

    init?(_ json: [String: Any]) {
        guard json["t"] as? String == WatchSettingsMessage.response,
              let pageName = json["page"] as? String, let page = WatchSettingsGroup(rawValue: pageName),
              let session = WatchSettingsMessage.integer(json["session"]), session > 0,
              let rawValues = json["values"] as? [String: Any],
              let system = WatchSettingsMessage.boolean(json["system"]),
              let secure = WatchSettingsMessage.boolean(json["secure"]),
              let bezel = WatchSettingsMessage.boolean(json["bezel"]) else { return nil }
        self.page = page
        self.session = session
        id = WatchSettingsMessage.integer(json["id"])
        systemAccess = system
        secureAccess = secure
        hasBezel = bezel
        var values: [WatchSettingCode: Int] = [:]
        for (name, raw) in rawValues {
            guard let code = WatchSettingCode(rawValue: name), code.group == page, code != .bezel || bezel,
                  let value = WatchSettingsMessage.integer(raw), code.accepts(value) else { continue }
            values[code] = value
        }
        self.values = values
        battery = page == .battery ? (json["battery"] as? [String: Any]).flatMap(WatchBatteryState.init) : nil
        say = (json["say"] as? String).flatMap { $0.isEmpty ? nil : $0 }
    }

    func editableValue(_ setting: WatchSettingCode) -> Int? {
        guard setting.usesSystemPermission ? systemAccess : secureAccess else { return nil }
        return values[setting]
    }
}

struct WatchBatteryState {
    struct Point: Identifiable {
        let date: Date
        let percent: Int
        let charging: Bool
        let segment: Int

        var id: Date { date }
    }

    let percent: Int
    let charging: Bool
    let minutes: Int?
    let history: [Point]

    init?(_ json: [String: Any]) {
        guard let percent = WatchSettingsMessage.integer(json["percent"]), (0...100).contains(percent),
              let charging = WatchSettingsMessage.boolean(json["charging"]) else { return nil }
        self.percent = percent
        self.charging = charging
        minutes = WatchSettingsMessage.integer(json["minutes"]).flatMap { $0 >= 0 ? $0 : nil }

        var points: [Point] = []
        let rows = (json["history"] as? [[Any]] ?? []).prefix(256)
        for row in rows {
            guard row.count == 3, let at = WatchSettingsMessage.integer(row[0]), at > 0,
                  let level = WatchSettingsMessage.integer(row[1]), (0...100).contains(level),
                  let plugged = WatchSettingsMessage.boolean(row[2]) else { continue }
            let date = Date(timeIntervalSince1970: TimeInterval(at))
            let previous = points.last
            if let previous, date <= previous.date { continue }
            let gap = previous.map { date.timeIntervalSince($0.date) > 3 * 3600 } ?? false
            points.append(Point(date: date, percent: level, charging: plugged,
                                segment: (previous?.segment ?? 0) + (gap ? 1 : 0)))
        }
        history = points
    }
}

/// The watch's own settings pages. The older cases keep their original messages.
enum DisplaySetting: String, CaseIterable {
    case alwaysOn = "aod", raiseToWake = "wake", buttons
    case display, battery, power

    var isLegacy: Bool {
        switch self {
        case .alwaysOn, .raiseToWake, .buttons: true
        case .display, .battery, .power: false
        }
    }

    var path: String {
        switch self {
        case .alwaysOn, .raiseToWake, .display: "Settings → Display"
        case .buttons: "Settings → Buttons and gestures"
        case .battery: "Settings → Battery"
        case .power: "Settings → Battery → Power saving"
        }
    }

    var openMessage: Data {
        Message.json(isLegacy ? "display" : "watch-setting-open", ["open": rawValue])
    }

    static func answer(_ json: [String: Any]) -> String? {
        guard let say = json["say"] as? String, !say.isEmpty else { return nil }
        return say
    }
}
