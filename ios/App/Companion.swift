import Combine
import SwiftUI
import WidgetKit

/// Everything the two apps do together beyond health records: answers the watch's messages and
/// keeps it supplied. See PhoneLink.kt for the other side.
@MainActor
final class Companion: ObservableObject {
    static let shared = Companion()

    let link = WatchLink.shared
    let library: WorkoutLibrary
    let weather = WeatherService()
    let agenda = AgendaService()
    let shortcuts = ShortcutRunner()
    let wellness = WellnessService()
    let medication = MedicationService()
    let cycle = CycleService()
    let quickReplies = QuickReplies()
    let notifications = WatchNotifications()
    let finder = PhoneFinder()
    let mobilePlan = MobilePlanModel()
    let sound = WatchSoundModel()
    let watchSettings = WatchSettingsModel()
    let watchOptions = WatchOptionsModel()
    let medicalCard = MedicalCardModel()
    let camera = RemoteCamera()
    let music = MusicSync()
    let watchPlace = WatchPlaceKeeper()
    let plans = RunPlanStore()

    @Published private(set) var isWatchRinging = false
    /// Nil until the watch has said so.
    @Published private(set) var watchDoNotDisturb: Bool?
    @Published private(set) var canSetDoNotDisturb = false
    @Published var showsCamera = false
    @Published private(set) var savingAppleHealth = false
    @Published private(set) var healthReplayIssue: String?
    private var healthSyncPending = false
    private static let replayHealthKey = "replayHealthHistory"
    /// What the watch said about the last setting asked to be opened on it.
    @Published private(set) var displayAnswer: String?
    @Published var maxHeartRate = UserDefaults.standard.object(forKey: "maxHeartRate") as? Int ?? 190 {
        didSet {
            UserDefaults.standard.set(maxHeartRate, forKey: "maxHeartRate")
            if maxHeartRate != oldValue { hello() }
        }
    }

    /// Steps a day.
    @Published var stepGoal = UserDefaults.standard.object(forKey: "stepGoal") as? Int ?? 8000 {
        didSet {
            guard stepGoal != oldValue else { return }
            UserDefaults.standard.set(stepGoal, forKey: "stepGoal")
            hello()
            // Choosing a goal isn't reaching it
            shareSteps(celebrates: false)
        }
    }
    @Published var batteryAlerts = UserDefaults.standard.object(forKey: "batteryAlerts") as? Bool ?? true {
        didSet { UserDefaults.standard.set(batteryAlerts, forKey: "batteryAlerts") }
    }
    @Published var goalAlerts = UserDefaults.standard.object(forKey: "goalAlerts") as? Bool ?? true {
        didSet { UserDefaults.standard.set(goalAlerts, forKey: "goalAlerts") }
    }

    private var sharedSteps: StepsSnapshot?
    private var toldShare: PhoneShare?
    private var stepsReloadedAt = Date.distantPast
    private var toldUnits: String?
    private var toldCharging: Bool?
    private var toldBuds: Data?
    private var toldBudsTarget: BudsWatchTarget??
    /// Asked for while the watch was away: told to it when it's back.
    private var waitingDoNotDisturb: Bool?
    private var focusQuiet = UserDefaults.standard.bool(forKey: "focusWatchQuiet")
    private var focusSound = UserDefaults.standard.dictionary(forKey: "focusWatchSound") as? [String: String] ?? [:]
    private var wantsCamera = false
    private var watchRinging: Task<Void, Never>?
    private var wokenAt = Date.distantPast
    private var subscriptions: Set<AnyCancellable> = []

    private init() {
        #if DEBUG
        if Demo.isOn {
            library = WorkoutLibrary(folder: nil, workouts: Demo.workouts)
            watchDoNotDisturb = false
            canSetDoNotDisturb = true
            notifications.receive(Demo.alerts)
            return
        }
        #endif
        library = WorkoutLibrary(folder: WorkoutLibrary.defaultFolder)
        link.onReady = { [weak self] in
            guard let self else { return }
            self.watchOptions.reset()
            self.notifications.newConnection()
            self.medicalCard.newConnection()
            self.toldShare = nil
            self.toldBuds = nil
            self.toldBudsTarget = nil
            self.hello()
            self.tellBuds()
            self.tellBattery(always: true)
            self.supply()
        }
        link.onMessage = { [weak self] in self?.receive($0) }
        link.$canTalk.removeDuplicates().sink { BudsLink.shared.setWatchListening($0) }.store(in: &subscriptions)
        BudsLink.shared.$watchState.dropFirst().sink { [weak self] _ in
            // Read after @Published changes, once the current Bluetooth callback has finished.
            Task { @MainActor in self?.tellBuds() }
        }.store(in: &subscriptions)
        BudsLink.shared.sendToWatch = { [weak self] in self?.link.send($0) ?? false }
        BudsLink.shared.$watchTarget.dropFirst().sink { [weak self] _ in
            Task { @MainActor in self?.tellBuds() }
        }.store(in: &subscriptions)
        link.onStatus = { [weak self] in self?.tellBattery(); self?.wakeUp(); self?.watchPlace.watchIs(.seen) }
        watchPlace.isWatchNear = { [weak self] in self?.link.link == .connected }
        link.onConnection = { [weak self] in self?.watchPlace.watchIs($0 ? .connected : .left) }
        link.onChange = { [weak self] in self?.watchChanged(from: $0, to: $1) }
        link.onRecords = { [weak self] in self?.shareSteps() }
        link.onSaved = { [weak self] in await self?.syncAppleHealth() }
        link.health.requestSync = { [weak self] in await self?.syncAppleHealth() }
        weather.onUpdate = { [weak self] in self?.link.send($0) }
        weather.cities.onUpdate = { [weak self] in self?.link.send($0) }
        agenda.onUpdate = { [weak self] in self?.link.send($0) }
        shortcuts.onChange = { [weak self] in
            guard let self else { return }
            self.link.send(self.shortcuts.message)
        }
        quickReplies.onChange = { [weak self] in
            guard let self, let message = self.quickReplies.message else { return }
            self.link.send(message)
        }
        notifications.send = { [weak self] in self?.link.send($0) ?? false }
        medication.send = { [weak self] in self?.link.send($0) }
        cycle.send = { [weak self] in self?.link.send($0) }
        sound.send = { [weak self] in self?.link.send($0) ?? false }
        watchSettings.send = { [weak self] in self?.link.send($0) ?? false }
        watchOptions.send = { [weak self] in self?.link.send($0) ?? false }
        medicalCard.send = { [weak self] in self?.link.send($0) ?? false }
        plans.send = { [weak self] in _ = self?.link.send($0) }
        finder.onChange = { [weak self] on in self?.link.send(Message.json("ringing", ["on": on])) }
        camera.canSendPreview = { [weak self] in self?.link.isIdle == true }
        camera.onPreview = { [weak self] in self?.link.send(Message.preview(jpeg: $0), fast: true) }
        camera.$state.removeDuplicates().sink { [weak self] in self?.tellCamera($0) }.store(in: &subscriptions)
        camera.$isRecording.removeDuplicates().dropFirst().sink { [weak self] _ in
            // Published before it changes: tell the watch once it has
            Task { @MainActor in guard let self else { return }; self.tellCamera(self.camera.state) }
        }.store(in: &subscriptions)
        NotificationCenter.default.publisher(for: UIApplication.protectedDataDidBecomeAvailableNotification)
            .sink { [weak self] _ in
                Task { @MainActor in await self?.syncAppleHealth() }
            }.store(in: &subscriptions)
        UIDevice.current.isBatteryMonitoringEnabled = true
        NotificationCenter.default.publisher(for: UIDevice.batteryStateDidChangeNotification)
            .receive(on: RunLoop.main)
            .sink { [weak self] _ in self?.tellBattery() }.store(in: &subscriptions)
        WatchActions.findWatch = { [weak self] on in await self?.findWatchWhenNear(on) ?? false }
        WatchActions.setDoNotDisturb = { [weak self] on in self?.setDoNotDisturb(on) }
    }

    // MARK: Talking to the watch

    private func hello() {
        let units = DistanceUnits.current.name
        let isSent = link.send(Message.json("hello", [
            "maxHR": maxHeartRate, "fresh": library.isNew, "units": units, "goal": stepGoal,
            // This app reads mood check-ins, and the week starts where its calendar says
            "moods": true, "first": Calendar.current.firstWeekday,
            // Answers the watch's ticks and new events
            "acts": true, "buds": true
        ]))
        if isSent { toldUnits = units }
    }

    /// Charging or not. The watch gets the level from iOS itself, and asks for this when someone looks.
    private func tellBattery(always: Bool = false) {
        guard let isCharging = UIDevice.current.batteryState.isPluggedIn, always || isCharging != toldCharging,
              link.send(Message.battery(isCharging: isCharging)) else { return }
        toldCharging = isCharging
    }

    private func tellBuds() {
        guard link.canTalk else { return }
        let message = BudsWatchMessage.state(BudsLink.shared.watchState).data
        if message != toldBuds, link.send(message) { toldBuds = message }
        let target = BudsLink.shared.watchTarget
        if toldBudsTarget != .some(target), link.send(BudsRelay.message(target, told: toldBudsTarget ?? nil)) {
            toldBudsTarget = .some(target)
        }
    }

    private func controlBuds(_ message: Data) {
        guard link.canTalk, case let .request(id, session, change)? = BudsWatchMessage(message) else { return }
        answerBuds(id) { try BudsLink.shared.sendFromWatch(change, session: session) }
    }

    private func answerBuds(_ id: String, _ action: () throws -> Void) {
        let result: BudsWatchMessage.Result
        var busy = false
        do {
            try action()
            result = .sent
        } catch BudsError.disconnected {
            result = .notConnected
        } catch BudsError.busy {
            result = .unsupported
            busy = true
        } catch {
            result = .unsupported
        }
        tellBuds()
        link.send(BudsWatchMessage.result(id: id, result: result, busy: busy).data)
    }

    private func supply() {
        if let message = weather.message { link.send(message) }
        if let message = weather.cities.message { link.send(message) }
        if let message = agenda.message { link.send(message) }
        // Saved by the removed prayer times and verse, with a rough location.
        for name in ["faith.json", "verse.json"] {
            if let folder = Signing.groupContainer { try? FileManager.default.removeItem(at: folder.appending(path: name)) }
        }
        // Clear the cached verse on older watches.
        link.send(Message.json("forget", ["what": "verse"]))
        link.send(shortcuts.message)
        // Also when they're off: that's how the watch finds out
        if medication.reload() { link.send(medication.message) }
        if cycle.reload() { link.send(cycle.message) }
        if let message = quickReplies.message { link.send(message) }
        plans.resend()
        sendFocusSound()
        if let on = waitingDoNotDisturb { setDoNotDisturb(on) }
        Task {
            await countTogether()
            await agenda.refresh()
            weather.refresh(olderThan: 1800)
            await sendMaps()
        }
    }

    /// The app came to the front.
    func becameActive() {
        link.refresh()
        if link.canTalk, medicalCard.supported, !medicalCard.isSynced { medicalCard.sync() }
        watchPlace.watchIs(.connected)
        // The region may have been changed in Settings
        if toldUnits != nil, toldUnits != DistanceUnits.current.name {
            hello()
            plans.resend()
        }
        shareSteps()
        music.refresh()
        weather.refresh(olderThan: 1800)
        if wantsCamera {
            wantsCamera = false
            Alerts.remove(Alerts.camera)
            showsCamera = true
        }
        Task {
            if await link.health.shouldAskAgain() {
                await link.turnOnHealth()
            } else {
                await syncAppleHealth()
            }
            await agenda.refresh()
            await sendMaps()
        }
    }

    /// The watch woke the app: a chance to bring the weather and calendar up to date.
    /// The watch reports every few minutes; not each of those is worth the iPhone's battery.
    private func wakeUp() {
        music.woken()
        guard -wokenAt.timeIntervalSinceNow > 15 * 60 else { return }
        wokenAt = .now
        let background = UIApplication.shared.beginBackgroundTask()
        weather.refresh(olderThan: 3600)
        Task {
            await countTogether()
            await agenda.refresh()
            // Enough for the forecast to arrive
            try? await Task.sleep(for: .seconds(5))
            UIApplication.shared.endBackgroundTask(background)
        }
    }

    private func receive(_ message: Data) {
        if message.first == UInt8(ascii: "F") {
            Sharing.receive(file: message)
            return
        }
        if message.first == UInt8(ascii: "W") {
            receiveWorkout(message)
            return
        }
        guard let json = try? JSONSerialization.jsonObject(with: message) as? [String: Any] else { return }
        switch json["t"] as? String {
        case "find":
            if json["on"] as? Bool == true { finder.start() } else { finder.stop() }
        case "weather":
            weather.refresh(olderThan: 600)
        case "clip":
            if let text = json["text"] as? String { Sharing.receive(text: text) }
        case "buds-set":
            controlBuds(message)
        case "buds-do":
            if let id = json["id"] as? String, let control = json["control"] as? String, let option = json["option"] as? Int {
                answerBuds(id) { try BudsLink.shared.sendForWatch(control: control, option: option) }
            }
        case "buds-sent":
            if let control = json["control"] as? String, let option = json["option"] as? Int {
                BudsLink.shared.watchSent(control: control, option: option)
            }
        case "buds-relay-result":
            if let id = json["id"] as? String {
                BudsLink.shared.watchFinished(id: id, code: json["result"] as? String ?? "")
            }
        case "battery":
            tellBattery(always: true)
        case "unlocked?":
            // A notification on the watch waits for this
            link.send(Message.json("unlocked", ["on": WatchNotifications.isPhoneUnlocked]))
        case "sounds":
            sound.receive(json)
        case WatchSettingsMessage.response:
            watchSettings.receive(json)
        case WatchOptions.response:
            watchOptions.receive(message, id: json["id"] as? Int)
        case WatchOptions.samsungHealthOpened:
            watchOptions.samsungHealthOpened(json["say"] as? String)
        case MedicalCard.response:
            medicalCard.acknowledge(json)
        case FocusSoundUpdate.response:
            if focusSound["mode"] == nil, FocusSoundUpdate.accepted(json, id: focusSound["id"]) {
                focusSound = [:]
                UserDefaults.standard.removeObject(forKey: "focusWatchSound")
            }
        case "planat":
            plans.receive(json)
        case "alerts":
            notifications.receive(json)
        case "backup":
            // The watch's settings, for when it's reset or replaced
            if let prefs = json["prefs"], let data = try? JSONSerialization.data(withJSONObject: prefs) {
                UserDefaults.standard.set(data, forKey: "watchBackup")
            }
        case "restore?":
            let saved = UserDefaults.standard.data(forKey: "watchBackup").flatMap { try? JSONSerialization.jsonObject(with: $0) }
            link.send(Message.json("restore", saved.map { ["prefs": $0] } ?? [:]))
        case "remind":
            if let text = json["text"] as? String {
                link.send(Message.json("reminded", ["say": agenda.add(spoken: text)]))
            }
        case "run":
            if let name = json["name"] as? String {
                link.send(Message.json("ran", ["say": shortcuts.run(name)]))
            }
        case "myreplies":
            quickReplies.adopt(json["list"])
        case "done":
            if let id = json["id"] as? String { agenda.complete(id) }
        case "well":
            // Water, food and breathing: kept first, then confirmed so that the watch lets go of them
            guard let answer = wellness.receive(json) else { break }
            link.send(answer)
            let background = UIApplication.shared.beginBackgroundTask()
            Task {
                await syncAppleHealth()
                UIApplication.shared.endBackgroundTask(background)
            }
        case "med":
            if let answer = medication.receive(json) { link.send(answer) }
        case "cycle":
            if let answer = cycle.receive(json) { link.send(answer) }
        case "tick", "event":
            guard let request = AgendaRequest(json) else {
                if let id = json["aid"] as? String { link.send(AgendaResult.failed.message(for: id)) }
                break
            }
            // Finish also when the watch woke the app
            let background = UIApplication.shared.beginBackgroundTask()
            Task {
                if let result = await agenda.perform(request) { link.send(result.message(for: request.id)) }
                UIApplication.shared.endBackgroundTask(background)
            }
        case "state":
            watchDoNotDisturb = json["dnd"] as? Bool
            canSetDoNotDisturb = json["dndAllowed"] as? Bool ?? false
            if json["medicalCard"] as? Bool == true { medicalCard.watchIsSupported() }
            BudsLink.shared.setWatchPassesOn(json["budsRelay"] as? Bool == true)
        case "plan":
            mobilePlan.receive(json)
        case "planopened":
            mobilePlan.opened(json)
        case "displayed":
            displayAnswer = DisplaySetting.answer(json)
        case "cam":
            handleCamera(json["do"] as? String)
        case "music":
            music.receive(json)
        default:
            break
        }
    }

    // MARK: Battery and steps

    private func watchChanged(from old: WatchSnapshot?, to new: WatchSnapshot) {
        // Charging now: the warning is out of date
        if new.isCharging, old?.isCharging != true { Alerts.remove(Alerts.battery) }
        guard batteryAlerts, let alert = WatchAlert.of(old, new) else { return }
        switch alert {
        case .lowBattery(let percent):
            Alerts.show(Alerts.battery, title: "Watch Battery Low", text: "\(percent)% left on \(new.name).")
        case .fullyCharged:
            Alerts.show(Alerts.battery, title: "Watch Fully Charged", text: "\(new.name) is ready to wear.")
        }
    }

    /// Brings the iPhone's steps and the watch's together, here and on the watch.
    func countTogether() async {
        await link.refreshCounts()
        shareSteps()
        guard let share = await link.phoneShare(), share != toldShare, link.send(share.message()) else { return }
        toldShare = share
    }

    /// Keeps the widget up to date, and says so once a day when the goal is reached.
    private func shareSteps(celebrates: Bool = true) {
        let today = Calendar.current.startOfDay(for: .now)
        var steps = Int(link.today(.steps) ?? 0)
        // Started while the iPhone is locked, Health can't be read yet: don't fall back to fewer
        if link.health.isOn, link.counts.byDay[.steps]?[today] == nil, let last = sharedSteps ?? StepsSnapshot.load() {
            steps = max(steps, last.steps(on: .now))
        }
        let new = StepsSnapshot(day: today, steps: steps, goal: stepGoal)
        guard new != sharedSteps else { return }
        let isFirst = sharedSteps == nil || sharedSteps?.goal != new.goal
        sharedSteps = new
        new.save()

        var isReached = false
        if new.steps >= new.goal, UserDefaults.standard.object(forKey: "goalReached") as? Date != today {
            UserDefaults.standard.set(today, forKey: "goalReached")
            isReached = celebrates
        }
        if isReached, goalAlerts {
            Alerts.show(Alerts.goal, title: "Step Goal Reached", text: "\(new.steps.formatted()) steps today. Well done!")
        }
        // iOS limits how often a widget may reload while the app is closed
        let isActive = UIApplication.shared.applicationState == .active
        if isFirst || isReached || isActive || -stepsReloadedAt.timeIntervalSinceNow > 20 * 60 {
            stepsReloadedAt = .now
            WidgetCenter.shared.reloadTimelines(ofKind: StepsSnapshot.widgetKind)
        }
    }

    // MARK: Workouts

    private func receiveWorkout(_ data: Data) {
        let background = UIApplication.shared.beginBackgroundTask()
        guard let workout = library.add(data) else {
            UIApplication.shared.endBackgroundTask(background)
            return
        }
        link.send(Message.json("ack", ["id": Int(workout.id)]))
        Task {
            await syncAppleHealth()
            await sendMaps()
            UIApplication.shared.endBackgroundTask(background)
        }
    }

    /// One pass at a time, so a workout can clear overlapping estimates before more energy is written.
    func syncAppleHealth(replay: Bool = false) async {
        if replay { UserDefaults.standard.set(true, forKey: Self.replayHealthKey) }
        healthSyncPending = true
        guard !savingAppleHealth else { return }
        savingAppleHealth = true
        defer { savingAppleHealth = false }
        while healthSyncPending {
            healthSyncPending = false
            let health = link.health
            guard health.beginSync() else {
                if !health.isOn { await countTogether() }
                continue
            }
            if UserDefaults.standard.bool(forKey: Self.replayHealthKey) {
                guard wellness.replayHealthHistory() else {
                    healthReplayIssue = "Couldn't prepare your saved wellness data for export. Try again."
                    return
                }
                health.resetProgress()
                UserDefaults.standard.removeObject(forKey: Self.replayHealthKey)
                healthReplayIssue = nil
            }
            let watch = link.details?.model
            let retained = link.archive.retainedForHealth()
            for archive in retained { await health.export(archive, watch: nil) }
            await health.export(link.archive, watch: watch)
            for workout in library.workouts {
                if health.waitingForUnlock || !health.isOn { break }
                await health.saveWorkout(workout, name: library.name(of: workout), watch: watch)
            }
            await wellness.syncHealth(health, watch: watch)
            // Use the current library, including any workouts received during the pass.
            for archive in retained {
                await health.exportEstimatedEnergy(archive, workouts: library.workouts, watch: nil)
            }
            await health.exportEstimatedEnergy(link.archive, workouts: library.workouts, watch: watch)
            await countTogether()
        }
    }

    /// The watch can't draw a map itself; it gets a picture of each recent route.
    private func sendMaps() async {
        for workout in library.workouts.prefix(10) where workout.hasRoute && library.notes[workout.id]?.isMapSent != true {
            guard link.canTalk,
                  let image = await RouteMap.picture(
                      of: workout, size: CGSize(width: 400, height: 308), scale: 1, dark: true
                  ), let jpeg = image.jpegData(compressionQuality: 0.6) else { return }
            if link.send(Message.map(workout: workout.id, jpeg: jpeg)) {
                library.update(workout.id) { $0.isMapSent = true }
            }
        }
    }

    // MARK: Watch controls

    func findWatch(_ on: Bool) {
        guard link.send(Message.json("find", ["on": on])) else { return }
        isWatchRinging = on
        watchRinging?.cancel()
        guard on else { return }
        // The watch stops by itself after a minute
        watchRinging = Task { [weak self] in
            try? await Task.sleep(for: .seconds(60))
            guard !Task.isCancelled else { return }
            self?.isWatchRinging = false
        }
    }

    /// For Siri and Control Centre, which may have started the app just now.
    private func findWatchWhenNear(_ on: Bool) async -> Bool {
        for _ in 0..<20 where !link.canTalk { try? await Task.sleep(for: .milliseconds(400)) }
        guard link.canTalk else { return false }
        findWatch(on)
        return true
    }

    func openOnWatch(_ setting: DisplaySetting) {
        displayAnswer = link.send(setting.openMessage) ? "Asked the watch. Look for a notification there." : nil
    }

    func setFocus(soundMode: String?, quiet: Bool) {
        if soundMode != nil || focusSound["mode"] != nil {
            focusSound = ["id": UUID().uuidString]
            focusSound["mode"] = soundMode
            UserDefaults.standard.set(focusSound, forKey: "focusWatchSound")
        }
        sendFocusSound()
        if quiet || focusQuiet {
            focusQuiet = quiet
            UserDefaults.standard.set(quiet, forKey: "focusWatchQuiet")
            setDoNotDisturb(quiet)
        }
    }

    private func sendFocusSound() {
        guard let id = focusSound["id"] else { return }
        link.send(FocusSoundUpdate.message(mode: focusSound["mode"], id: id))
    }

    func setDoNotDisturb(_ on: Bool) {
        if link.send(Message.json("dnd", ["on": on])) {
            waitingDoNotDisturb = nil
            watchDoNotDisturb = on
        } else {
            waitingDoNotDisturb = on
        }
    }

    func setWatchPlace(_ on: Bool) {
        watchPlace.set(on: on)
        if on { watchPlace.watchIs(.connected) }
    }

    func setWeather(_ on: Bool) {
        weather.set(on: on)
        if !on {
            link.send(Message.json("forget", ["what": "weather"]))
            link.send(Message.json("forget", ["what": "cities"]))
        }
    }

    func setAgenda(_ on: Bool) async {
        await agenda.set(on: on)
        if !on { link.send(Message.json("forget", ["what": "agenda"])) }
    }

    // MARK: Camera

    private func handleCamera(_ action: String?) {
        switch action {
        case "open":
            if UIApplication.shared.applicationState == .active {
                if showsCamera { tellCamera(camera.state) } else { showsCamera = true }
            } else {
                wantsCamera = true
                Alerts.show(Alerts.camera, title: "Camera", text: "Tap to open the camera for your watch.")
                link.send(Message.json("cam", ["s": "tap"]))
            }
        case "shot": camera.takePhoto()
        case "rec": Task { await camera.startRecording() }
        case "stop": camera.stopRecording()
        case "flip": camera.flip()
        case "close":
            wantsCamera = false
            showsCamera = false
            Alerts.remove(Alerts.camera)
        default: break
        }
    }

    private func tellCamera(_ state: RemoteCamera.State) {
        let word: String? = switch state {
        case .on: "on"
        case .notAllowed, .unavailable: "denied"
        case .off: "off"
        case .starting: nil
        }
        if let word { link.send(Message.json("cam", ["s": word, "rec": camera.isRecording])) }
    }
}
