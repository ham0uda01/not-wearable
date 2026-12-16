import Foundation

/// Battery readings and the last noise command sent by Not Wearable.
struct BudsSnapshot: Codable, Equatable {
    static let widgetKind = "BudsBattery"

    var name = "Galaxy Buds"
    var left: Int?
    var right: Int?
    var caseLevel: Int?
    var noise: BudsNoise?
    var updatedAt = Date.distantPast

    var lowerEarbud: Int? { [left, right].compactMap { $0 }.min() }
    var hasBattery: Bool { left != nil || right != nil || caseLevel != nil }

    static let example = Self(name: "Galaxy Buds4 Pro", left: 94, right: 88, caseLevel: 76, noise: .ambient, updatedAt: .now)

    private static var file: URL {
        (Signing.groupContainer ?? .applicationSupportDirectory).appending(path: "buds.json")
    }

    static func load(from file: URL = Self.file) -> Self? {
        (try? Data(contentsOf: file)).flatMap { try? JSONDecoder().decode(Self.self, from: $0) }
    }

    func save(to file: URL = Self.file) throws {
        try FileManager.default.createDirectory(at: file.deletingLastPathComponent(), withIntermediateDirectories: true)
        try JSONEncoder().encode(self).write(to: file, options: .atomic)
    }

    static func delete() { try? FileManager.default.removeItem(at: file) }
}
