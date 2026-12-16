import Foundation

struct BudsPreset: Codable, Equatable, Identifiable {
    let id: UUID
    var name: String
    var noise: BudsNoise
    var level: Int?
    var equalizer: BudsEQ
    var curve: [Int]?

    init(id: UUID = UUID(), name: String, noise: BudsNoise, level: Int? = nil, equalizer: BudsEQ, curve: [Int]? = nil) {
        self.id = id
        self.name = name.trimmingCharacters(in: .whitespacesAndNewlines)
        self.noise = noise
        self.level = level
        self.equalizer = equalizer
        self.curve = curve
    }

    static func maximumLevel(for noise: BudsNoise, on model: BudsModel) -> Int? {
        switch noise {
        case .anc: model.ancMax
        case .ambient: model.ambientMax
        case .off, .adaptive: nil
        }
    }

    /// Validate all commands first so an unsupported combination sends nothing.
    func commands(for model: BudsModel) throws -> [BudsCommand] {
        var commands: [BudsCommand] = [.noise(noise)]
        if let level {
            switch noise {
            case .anc: commands.append(.ancLevel(level))
            case .ambient: commands.append(.ambientLevel(level))
            case .off, .adaptive: throw BudsError.unsupported
            }
        }
        if equalizer == .custom, let curve {
            commands.append(.curve(curve))
        } else {
            commands.append(.equalizer(equalizer))
        }
        guard commands.allSatisfy({ !$0.messages(for: model).isEmpty }) else { throw BudsError.unsupported }
        return commands
    }
}

struct BudsPresetList: Codable, Equatable {
    private(set) var presets: [BudsPreset] = []

    mutating func save(_ preset: BudsPreset) {
        guard !preset.name.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty else { return }
        if let index = presets.firstIndex(where: { $0.id == preset.id }) {
            presets[index] = preset
        } else {
            presets.append(preset)
        }
    }

    mutating func delete(at offsets: IndexSet) {
        for index in offsets.reversed() { presets.remove(at: index) }
    }

    mutating func move(from offsets: IndexSet, to destination: Int) {
        let moving = offsets.map { presets[$0] }
        let index = destination - offsets.count(in: 0..<destination)
        delete(at: offsets)
        presets.insert(contentsOf: moving, at: index)
    }
}
