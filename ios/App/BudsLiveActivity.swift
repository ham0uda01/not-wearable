import ActivityKit
import UIKit

@MainActor
final class BudsLiveActivity {
    private var activity: Activity<BudsActivityAttributes>?
    private var content: BudsActivityAttributes.ContentState?
    private var startup: Task<Void, Never>?
    private var update: Task<Void, Never>?
    private var ending: Task<Void, Never>?
    private var hide: Task<Void, Never>?
    private var background = UIBackgroundTaskIdentifier.invalid
    private var staleDate: Date?

    func removeLeftovers() {
        let leftovers = Activity<BudsActivityAttributes>.activities
        startup = Task {
            for activity in leftovers { await activity.end(nil, dismissalPolicy: .immediate) }
        }
    }

    func start(name: String, fromIntent: Bool, duration: BudsTools.ActivityDuration,
               state: () -> BudsActivityAttributes.ContentState) async throws {
        await startup?.value
        while let ending { await ending.value }
        try Task.checkCancellation()
        guard fromIntent || UIApplication.shared.applicationState == .active else { return }
        let state = state()
        guard state.connected else { throw BudsActionError.disconnected }
        guard ActivityAuthorizationInfo().areActivitiesEnabled else { throw BudsActionError.unavailable }

        if let activity, activity.activityState == .active || activity.activityState == .stale {
            refresh(state)
            await update?.value
            return
        }

        let activity: Activity<BudsActivityAttributes>
        do {
            staleDate = duration == .brief ? .now.addingTimeInterval(8) : nil
            activity = try .request(attributes: .init(name: name),
                                    content: .init(state: state, staleDate: staleDate), pushType: nil)
        } catch {
            throw BudsActionError.couldNotStart
        }
        self.activity = activity
        content = state
        let alert = AlertConfiguration(title: "Galaxy Buds Battery", body: "\(name) connected", sound: .default)
        let initial = ActivityContent(state: state, staleDate: staleDate)
        update = Task { await activity.update(initial, alertConfiguration: alert) }
        setDuration(duration)
        await update?.value
    }

    func refresh(_ state: BudsActivityAttributes.ContentState) {
        guard let activity, ending == nil, state != content else { return }
        content = state
        sendUpdate(to: activity, state: state)
    }

    func setDuration(_ duration: BudsTools.ActivityDuration) {
        guard let activity, let content, ending == nil else { return }
        let previous = staleDate
        hide?.cancel()
        hide = nil
        staleDate = duration == .brief ? (staleDate ?? .now.addingTimeInterval(8)) : nil
        if previous != staleDate { sendUpdate(to: activity, state: content) }

        if let staleDate {
            if background == .invalid {
                background = UIApplication.shared.beginBackgroundTask(withName: "Dismiss Buds battery") { [weak self] in
                    self?.end()
                    self?.finishBackgroundTask()
                }
            }
            hide = Task { [weak self] in
                try? await Task.sleep(for: .seconds(max(0, staleDate.timeIntervalSinceNow)))
                guard !Task.isCancelled else { return }
                self?.end()
            }
        } else {
            finishBackgroundTask()
        }
    }

    func end(disconnected: Bool = false) {
        guard let activity, var content, ending == nil else { return }
        hide?.cancel()
        hide = nil
        if disconnected { content.connected = false }
        let previous = update
        ending = Task {
            await previous?.value
            await activity.end(.init(state: content, staleDate: nil), dismissalPolicy: .immediate)
            self.activity = nil
            self.content = nil
            update = nil
            ending = nil
            staleDate = nil
            finishBackgroundTask()
        }
    }

    private func sendUpdate(to activity: Activity<BudsActivityAttributes>, state: BudsActivityAttributes.ContentState) {
        let previous = update
        let next = ActivityContent(state: state, staleDate: staleDate)
        update = Task {
            await previous?.value
            await activity.update(next)
        }
    }

    private func finishBackgroundTask() {
        guard background != .invalid else { return }
        UIApplication.shared.endBackgroundTask(background)
        background = .invalid
    }
}
