import Foundation

enum BudsNoise: UInt8, CaseIterable, Codable, Identifiable {
    case off = 0, anc, ambient, adaptive
    var id: Self { self }
    var title: String {
        switch self {
        case .off: "Off"
        case .anc: "Active noise cancelling"
        case .ambient: "Ambient sound"
        case .adaptive: "Adaptive"
        }
    }
    var holdBit: UInt8 {
        switch self {
        case .off: 4
        case .anc: 8
        case .ambient: 1
        case .adaptive: 2
        }
    }
}
