import Foundation

/// A small file of personal data, for medication and the cycle. It stays on this iPhone: it is
/// left out of iCloud and computer backups, and locked with the iPhone (but readable once it has
/// been unlocked after a restart, so a message from the watch can be saved while it's locked).
struct PersonalFile<Value: Codable> {
    let url: URL

    init(_ name: String) {
        let folder = (try? FileManager.default.url(
            for: .applicationSupportDirectory, in: .userDomainMask, appropriateFor: nil, create: true
        )) ?? FileManager.default.temporaryDirectory
        url = folder.appendingPathComponent("\(name).json")
    }

    init(url: URL) {
        self.url = url
    }

    func load() -> Value? {
        guard let data = try? Data(contentsOf: url) else { return nil }
        return try? JSONDecoder().decode(Value.self, from: data)
    }

    /// There is a file, but it can't be read (yet): not the same as having nothing.
    var isUnreadable: Bool { FileManager.default.fileExists(atPath: url.path) && load() == nil }

    func save(_ value: Value) {
        guard let data = try? JSONEncoder().encode(value) else { return }
        try? data.write(to: url, options: [.atomic, .completeFileProtectionUntilFirstUserAuthentication])
        var file = url
        var values = URLResourceValues()
        values.isExcludedFromBackup = true
        try? file.setResourceValues(values)
    }

    func delete() {
        try? FileManager.default.removeItem(at: url)
    }
}
