import ActivityKit

struct BudsActivityAttributes: ActivityAttributes {
    struct ContentState: Codable, Hashable {
        var left: Int?
        var right: Int?
        var caseLevel: Int?
        var noise: BudsNoise?
        var connected: Bool

        var lowerEarbud: Int? { [left, right].compactMap { $0 }.min() }
    }

    let name: String
}
