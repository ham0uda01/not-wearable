import Foundation

/// JSON on the watch message channel. Must match BudsMessage.kt.
enum BudsWatchMessage: Equatable {
    struct State: Codable, Equatable {
        let session: String
        let name: String
        let connected: Bool
        let controls: Bool
        let left: Int?
        let right: Int?
        let caseLevel: Int?
        let modes: [BudsNoise]
        let mode: BudsNoise?
        let level: Int?
        let ambientMax: Int?
    }

    enum Change: Equatable {
        /// Keep the wire code so a mode added by a newer watch can receive an unsupported result.
        case mode(Int)
        case level(Int)
    }

    enum Result: String, Codable, Equatable {
        case sent, notConnected, unsupported
    }

    case state(State?)
    case request(id: String, session: String, change: Change)
    case result(id: String, result: Result, busy: Bool = false)

    private struct Wire: Codable {
        let t: String
        var state: State?
        var id: String?
        var session: String?
        var mode: Int?
        var level: Int?
        var result: Result?
        var busy: Bool?
    }

    var data: Data {
        let wire: Wire = switch self {
        case .state(let state): Wire(t: "buds", state: state)
        case .request(let id, let session, .mode(let mode)):
            Wire(t: "buds-set", id: id, session: session, mode: mode)
        case .request(let id, let session, .level(let level)):
            Wire(t: "buds-set", id: id, session: session, level: level)
        case .result(let id, let result, let busy):
            Wire(t: "buds-result", id: id, result: result, busy: busy ? true : nil)
        }
        let encoder = JSONEncoder()
        encoder.outputFormatting = [.sortedKeys, .withoutEscapingSlashes]
        return (try? encoder.encode(wire)) ?? Data()
    }

    init?(_ data: Data) {
        guard let wire = try? JSONDecoder().decode(Wire.self, from: data) else { return nil }
        switch wire.t {
        case "buds":
            self = .state(wire.state)
        case "buds-set":
            guard let id = wire.id, !id.isEmpty, let session = wire.session, !session.isEmpty else { return nil }
            switch (wire.mode, wire.level) {
            case (let mode?, nil): self = .request(id: id, session: session, change: .mode(mode))
            case (nil, let level?): self = .request(id: id, session: session, change: .level(level))
            default: return nil
            }
        case "buds-result":
            guard let id = wire.id, !id.isEmpty, let result = wire.result else { return nil }
            self = .result(id: id, result: result, busy: wire.busy == true)
        default:
            return nil
        }
    }
}
