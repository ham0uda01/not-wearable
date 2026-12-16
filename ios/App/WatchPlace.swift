import CoreLocation
import UIKit

/// Where the watch was last with the iPhone. The iPhone's own position, since the watch is
/// within Bluetooth range of it: so a place is only as exact as the fix plus that range.
struct WatchPlace: Codable, Equatable {
    var latitude: Double
    var longitude: Double
    /// Metres, as the fix reported it.
    var accuracy: Double
    /// When the watch was last seen there.
    var date: Date

    /// Bluetooth reaches about this far: the watch could be anywhere within it of the iPhone.
    static let bluetoothRange = 30.0
    /// A fix rougher than this tells nothing useful, and one older than this isn't where we are now.
    static let roughest = 1000.0
    static let oldestFix: TimeInterval = 2 * 60
    /// After this the watch has probably been moved.
    static let oldAge: TimeInterval = 60 * 60

    /// How far from the point the watch can be.
    var radius: Double { max(accuracy, 0) + Self.bluetoothRange }
    var coordinate: CLLocationCoordinate2D { CLLocationCoordinate2D(latitude: latitude, longitude: longitude) }

    init(latitude: Double, longitude: Double, accuracy: Double, date: Date) {
        (self.latitude, self.longitude, self.accuracy, self.date) = (latitude, longitude, accuracy, date)
    }

    init(_ fix: CLLocation) {
        self.init(
            latitude: fix.coordinate.latitude, longitude: fix.coordinate.longitude,
            accuracy: fix.horizontalAccuracy, date: fix.timestamp
        )
    }

    // MARK: Which place to keep

    /// What to keep when `candidate` is offered at `now`; nil if there is nothing worth keeping.
    /// A bad, rough or old fix never replaces a better one, and a newer but rougher fix inside the
    /// kept place only says the watch was seen again there.
    static func keeping(_ current: WatchPlace?, offering candidate: WatchPlace, now: Date) -> WatchPlace? {
        let isValid = candidate.accuracy >= 0 && candidate.accuracy <= roughest
            && abs(candidate.latitude) <= 90 && abs(candidate.longitude) <= 180
        // Taken just now, not remembered by the system from a while ago
        let age = now.timeIntervalSince(candidate.date)
        guard isValid, age <= oldestFix, age > -oldestFix else { return current }
        guard let current else { return candidate }
        guard candidate.date > current.date else { return current }
        if candidate.accuracy > current.accuracy {
            let apart = CLLocation(latitude: current.latitude, longitude: current.longitude)
                .distance(from: CLLocation(latitude: candidate.latitude, longitude: candidate.longitude))
            if apart <= current.radius {
                var same = current
                same.date = candidate.date
                return same
            }
        }
        return candidate
    }

    /// The watch was connected well after this place was saved, so it has been elsewhere or may have.
    func isOutdated(by lastConnected: Date?) -> Bool {
        lastConnected.map { $0.timeIntervalSince(date) > 15 * 60 } ?? false
    }

    // MARK: Wording

    /// "5 min ago". Nothing is said of the second.
    func ageText(now: Date) -> String {
        let seconds = max(now.timeIntervalSince(date), 0)
        let minutes = Int(seconds / 60), hours = Int(seconds / 3600), days = Int(seconds / 86400)
        if minutes < 1 { return "Just now" }
        if hours < 1 { return "\(minutes) min ago" }
        if days < 1 { return hours == 1 ? "1 hour ago" : "\(hours) hours ago" }
        return days == 1 ? "1 day ago" : "\(days) days ago"
    }

    /// The next size up, never a number that sounds exact.
    func accuracyText() -> String {
        let sizes: [Double] = [50, 100, 250, 500, 1000, 2000]
        guard let size = sizes.first(where: { radius <= $0 }) else { return "Within a few kilometres" }
        return size >= 1000 ? "Within \(Int(size / 1000)) km" : "Within \(Int(size)) m"
    }

    func isOld(now: Date) -> Bool { now.timeIntervalSince(date) > Self.oldAge }

    /// A pin says "here"; only a recent, tight place may say it.
    func showsPin(now: Date) -> Bool { !isOld(now: now) && radius <= 250 }

    /// What to say about how far to trust it, or nil when there is no doubt worth mentioning.
    func caution(now: Date) -> String? {
        if isOld(now: now) { return "This was a while ago. The watch may have been moved since." }
        if radius > 250 { return "The place is rough: look around the whole circle." }
        return nil
    }
}

/// The place, in a file on the iPhone that isn't backed up. Nothing else about the watch's whereabouts.
struct WatchPlaceStore {
    var file: URL = .applicationSupportDirectory.appending(path: "watch-place.json")

    func load() -> WatchPlace? {
        (try? Data(contentsOf: file)).flatMap { try? JSONDecoder().decode(WatchPlace.self, from: $0) }
    }

    func save(_ place: WatchPlace) {
        guard let data = try? JSONEncoder().encode(place) else { return }
        try? FileManager.default.createDirectory(
            at: file.deletingLastPathComponent(), withIntermediateDirectories: true
        )
        try? data.write(to: file, options: [.atomic, .completeFileProtectionUntilFirstUserAuthentication])
        var url = file
        var values = URLResourceValues()
        values.isExcludedFromBackup = true
        try? url.setResourceValues(values)
    }

    func delete() { try? FileManager.default.removeItem(at: file) }
}

/// Saves the iPhone's position when the watch connects or goes away, like headphones do, so the
/// place can be shown later. It only ever asks for one fix at a time: no continuous updates.
///
/// What iOS allows: the app is started in the background for Bluetooth, but with "While Using"
/// location it gets no new fix there; at most the system's last one, which the age check below
/// usually refuses. With "Always" the same wake can ask for one fix. So "While Using" is enough
/// to save a place whenever the app is open, and "Always" adds the places seen with it closed.
@MainActor
final class WatchPlaceKeeper: NSObject, ObservableObject {
    enum Moment { case connected, seen, left }

    @Published private(set) var isOn: Bool
    @Published private(set) var place: WatchPlace?
    /// When the watch was last connected, also if no place could be saved then. A time, not a place.
    @Published private(set) var lastConnected: Date?
    @Published private(set) var access = CLAuthorizationStatus.notDetermined
    /// False with Precise Location off: iOS then gives places too rough to keep.
    @Published private(set) var isPrecise = true
    /// A place is only saved for a watch that is here.
    var isWatchNear: () -> Bool = { false }

    private let store: WatchPlaceStore
    private let preference: String
    private let demo: Bool
    private let locations = CLLocationManager()
    private var isAsking = false
    private var askedAt: [Moment: Date] = [:]
    private var background = UIBackgroundTaskIdentifier.invalid
    private var timeout: Task<Void, Never>?

    init(store: WatchPlaceStore = WatchPlaceStore(), preference: String = "watchPlace", demo: Bool = false) {
        self.store = store
        self.preference = preference
        self.demo = demo
        isOn = !demo && UserDefaults.standard.bool(forKey: preference + "On")
        lastConnected = demo ? nil : UserDefaults.standard.object(forKey: preference + "Seen") as? Date
        super.init()
        guard !demo else { return }
        access = locations.authorizationStatus
        locations.delegate = self
        locations.desiredAccuracy = kCLLocationAccuracyNearestTenMeters
        if isOn { place = store.load() } else { store.delete() }
    }

    var isAlways: Bool { access == .authorizedAlways }
    var isDenied: Bool { access == .denied || access == .restricted }

    /// Turning it off forgets the place.
    func set(on: Bool) {
        isOn = on
        guard !demo else { return }
        UserDefaults.standard.set(on, forKey: preference + "On")
        if on {
            if access == .notDetermined { locations.requestWhenInUseAuthorization() }
        } else {
            forgetPlace()
        }
    }

    func forgetPlace() {
        place = nil
        lastConnected = nil
        askedAt = [:]
        if !demo {
            UserDefaults.standard.removeObject(forKey: preference + "Seen")
            store.delete()
        }
        finish()
    }

    /// For the second question: iOS asks it once; after that only Settings can change it.
    func askForAlways() {
        guard access == .authorizedWhenInUse else { return }
        if UserDefaults.standard.bool(forKey: preference + "AskedAlways") {
            if let url = URL(string: UIApplication.openSettingsURLString) { UIApplication.shared.open(url) }
        } else {
            UserDefaults.standard.set(true, forKey: preference + "AskedAlways")
            locations.requestAlwaysAuthorization()
        }
    }

    /// The watch connected, was heard from, or went away. `.seen` comes every few minutes while it is near.
    func watchIs(_ moment: Moment) {
        guard !demo, isOn, moment == .left || isWatchNear() else { return }
        lastConnected = .now
        UserDefaults.standard.set(lastConnected, forKey: preference + "Seen")
        guard !isDenied, access != .notDetermined else { return }
        let wait: TimeInterval = switch moment {
        case .connected: 60
        case .seen: 10 * 60
        case .left: 0
        }
        if let last = askedAt[moment], -last.timeIntervalSinceNow < wait { return }
        let isOpen = UIApplication.shared.applicationState == .active
        if isOpen || isAlways {
            guard !isAsking else { return }
            isAsking = true
            askedAt[moment] = .now
            // A few seconds are all a Bluetooth wake gives
            if background == .invalid { background = UIApplication.shared.beginBackgroundTask { [weak self] in self?.finish() } }
            timeout?.cancel()
            timeout = Task { [weak self] in
                try? await Task.sleep(for: .seconds(8))
                guard !Task.isCancelled else { return }
                self?.offer(self?.locations.location)
                self?.finish()
            }
            locations.requestLocation()
        } else {
            // "While Using" in the background: only what the system already knows, if it's fresh enough
            offer(locations.location)
        }
    }

    private func offer(_ fix: CLLocation?) {
        guard isOn, let fix else { return }
        guard let kept = WatchPlace.keeping(place, offering: WatchPlace(fix), now: .now), kept != place else { return }
        place = kept
        store.save(kept)
    }

    private func finish() {
        timeout?.cancel()
        isAsking = false
        if background != .invalid {
            UIApplication.shared.endBackgroundTask(background)
            background = .invalid
        }
    }
}

extension WatchPlaceKeeper: @preconcurrency CLLocationManagerDelegate {
    func locationManagerDidChangeAuthorization(_ manager: CLLocationManager) {
        access = manager.authorizationStatus
        isPrecise = manager.accuracyAuthorization == .fullAccuracy
        // Allowed just now, while the watch is near
        if isOn, access == .authorizedWhenInUse || access == .authorizedAlways {
            askedAt = [:]
            watchIs(.connected)
        }
    }

    func locationManager(_ manager: CLLocationManager, didUpdateLocations locations: [CLLocation]) {
        guard isAsking else { return }
        offer(locations.last)
        finish()
    }

    func locationManager(_ manager: CLLocationManager, didFailWithError error: Error) {
        guard isAsking else { return }
        offer(manager.location)
        finish()
    }
}
