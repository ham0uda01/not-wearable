import Combine
import Foundation

/// Sends requests and waits for the watch's values, including when the watch refuses a change.
@MainActor
final class WatchSettingsModel: ObservableObject {
    @Published private(set) var state: WatchSettingsState?
    @Published private(set) var isUnanswered = false
    @Published private(set) var say: String?
    @Published private(set) var pending: WatchSettingCode?
    var send: ((Data) -> Bool)?

    private var page: WatchSettingsGroup?
    // A restarted iPhone app must not accept an in-flight reply from its previous session.
    private var session = Int.random(in: 1...Int(Int32.max / 2))
    private var edit = 0
    private var timeout: Task<Void, Never>?

    func open(_ page: WatchSettingsGroup) {
        if let current = self.page { close(current) }
        self.page = page
        session += 1
        isUnanswered = false
        say = nil
        guard send?(WatchSettingsMessage.ask(page, session: session, on: true)) == true else {
            isUnanswered = true
            return
        }
        waitForAnswer()
    }

    func close(_ page: WatchSettingsGroup) {
        guard self.page == page else { return }
        self.page = nil
        timeout?.cancel()
        pending = nil
        state = nil
        isUnanswered = false
        say = nil
        _ = send?(WatchSettingsMessage.ask(page, session: session, on: false))
    }

    func receive(_ json: [String: Any]) {
        guard let new = WatchSettingsState(json), new.page == page, new.session == session else { return }
        state = new
        isUnanswered = false
        if pending != nil {
            guard new.id == edit else { return }
            pending = nil
            say = new.say
        }
        timeout?.cancel()
    }

    func set(_ setting: WatchSettingCode, to value: Int) {
        guard pending == nil, let current = state?.editableValue(setting), current != value else { return }
        edit += 1
        guard let request = WatchSettingsMessage.edit(setting, value: value, session: session, id: edit),
              send?(request) == true else {
            say = "Couldn't send the change to the watch."
            return
        }
        say = nil
        pending = setting
        waitForAnswer()
    }

    private func waitForAnswer() {
        timeout?.cancel()
        // A full battery history can take longer to arrive on a slow Bluetooth link.
        let seconds = page == .battery ? 12 : 5
        timeout = Task { [weak self] in
            try? await Task.sleep(for: .seconds(seconds))
            guard let self, !Task.isCancelled else { return }
            if self.pending != nil {
                self.pending = nil
                self.say = "The watch didn't confirm the change."
            } else {
                self.isUnanswered = true
            }
        }
    }
}
