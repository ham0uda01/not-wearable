import SwiftUI

/// The watch's mobile plan, as it tells it. See MobilePlan.kt for the other side.
struct MobilePlanInfo: Equatable {
    enum Plan: String {
        case esim, on, off = "none", unknown = "?"
    }

    var lte: Bool, plan: Plan, carrier: String?

    /// Nil when the watch didn't say whether it has LTE. The other fields are optional.
    init?(_ json: [String: Any]) {
        guard let lte = json["lte"] as? Bool else { return nil }
        self.lte = lte
        plan = (json["plan"] as? String).flatMap(Plan.init) ?? .unknown
        let name = (json["carrier"] as? String)?.trimmingCharacters(in: .whitespaces)
        carrier = name?.isEmpty == false ? name : nil
    }

    var planText: String {
        switch plan {
        case .esim: "eSIM Plan Active"
        case .on: "Active"
        case .off: "Not Set Up"
        case .unknown: "Unknown"
        }
    }

    static let steps = [
        "On the watch, open Settings, then Connections, then Mobile networks. Look for Mobile plans (the name can differ).",
        "Choose to add a plan and follow your carrier's steps.",
        "The sure way is Galaxy Wearable on an Android phone, during the watch's first setup. Samsung's pages disagree on whether a plan can be added without one.",
        "Using your iPhone's number on the watch is up to your carrier. Ask them."
    ]
}

@MainActor
final class MobilePlanModel: ObservableObject {
    /// Nil until the watch has said.
    @Published private(set) var info: MobilePlanInfo?
    /// What happened when the watch was asked to open its screen.
    @Published private(set) var answer: String?
    /// The watch didn't answer: its app may be older.
    @Published private(set) var isSilent = false
    private var waitingForInfo: Task<Void, Never>?
    private var waitingForOpen: Task<Void, Never>?

    func ask(send: (Data) -> Bool) {
        isSilent = false
        answer = nil
        waitingForInfo?.cancel()
        guard send(Message.json("plan?")) else { return }
        waitingForInfo = after(5) { $0.isSilent = true }
    }

    func open(send: (Data) -> Bool) {
        waitingForOpen?.cancel()
        guard send(Message.json("planopen")) else {
            answer = "Your watch isn't connected right now."
            return
        }
        answer = "Asking your watch…"
        waitingForOpen = after(5) { $0.answer = "No answer from your watch. Open Mobile Plan on it instead." }
    }

    func receive(_ json: [String: Any]) {
        guard let new = MobilePlanInfo(json) else { return }
        waitingForInfo?.cancel()
        isSilent = false
        info = new
    }

    func opened(_ json: [String: Any]) {
        waitingForOpen?.cancel()
        answer = json["say"] as? String
    }

    private func after(_ seconds: Int, _ then: @escaping @MainActor (MobilePlanModel) -> Void) -> Task<Void, Never> {
        Task { [weak self] in
            try? await Task.sleep(for: .seconds(seconds))
            guard !Task.isCancelled, let self else { return }
            then(self)
        }
    }
}

/// Watch > Mobile Plan.
struct MobilePlanView: View {
    @EnvironmentObject private var link: WatchLink
    @ObservedObject var model: MobilePlanModel

    var body: some View {
        ThemedList {
            Section {
                if !link.canTalk {
                    Text("Connect your watch to see its plan.").foregroundStyle(.secondary)
                } else if let info = model.info {
                    LabeledContent("LTE", value: info.lte ? "Yes" : "No")
                    if info.lte {
                        LabeledContent("Plan", value: info.planText)
                        if let carrier = info.carrier { LabeledContent("Carrier", value: carrier) }
                    }
                } else if model.isSilent {
                    Text("No answer. Update Not Wearable on your watch.").foregroundStyle(.secondary)
                } else {
                    Text("Asking your watch…").foregroundStyle(.secondary)
                }
            } footer: {
                if link.canTalk, model.info?.lte == false {
                    Text("This watch has no LTE, so it can't have a mobile plan.")
                }
            }

            if link.canTalk, model.info?.lte == true {
                Section {
                    Button("Open Mobile Plan") { model.open(send: { link.send($0) }) }
                } footer: {
                    Text(model.answer ?? "Puts a notification on your watch. Tap it to open the plan screen.")
                }
            }

            if model.info?.lte != false {
                Section("Add a Plan") {
                    ForEach(MobilePlanInfo.steps, id: \.self) { Text($0) }
                }
            }
        }
        .navigationTitle("Mobile Plan")
        .task(id: link.canTalk) {
            if link.canTalk { model.ask(send: { link.send($0) }) }
        }
    }
}
