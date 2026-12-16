import SwiftUI

// Running plans: the iPhone has them and sends the chosen one to the watch, which guides the
// workout and counts the sessions. See RunPlan.kt for the other side.

struct RunStep: Equatable {
    /// The codes are part of the messages to the watch.
    enum Kind: String { case warmUp = "w", run = "r", walk = "k", coolDown = "c"
        var title: String {
            switch self {
            case .warmUp: "Warm up"
            case .run: "Run"
            case .walk: "Walk"
            case .coolDown: "Cool down"
            }
        }
    }

    var kind: Kind
    var isByDistance = false
    /// Seconds, or metres when by distance.
    var amount: Int

    var wire: [Any] { [kind.rawValue, isByDistance ? "d" : "t", amount] }

    func text(_ units: DistanceUnits) -> String {
        guard isByDistance else { return "\(kind.title) \(String(format: "%d:%02d", amount / 60, amount % 60))" }
        if units.isMetric && amount < 1000 { return "\(kind.title) \(amount) m" }
        let value = (Double(amount) / units.metres).formatted(.number.precision(.fractionLength(0...2)))
        return "\(kind.title) \(value) \(units.name)"
    }
}

struct RunPlan: Equatable {
    var id: String, name: String, summary: String
    /// Its one session is never finished: the custom interval session.
    var repeats = false
    /// Weeks of sessions of steps.
    var weeks: [[[RunStep]]]

    var sessions: [[RunStep]] { weeks.flatMap { $0 } }

    /// The session to do after `done` of them; nil when the plan is finished.
    func next(_ done: Int) -> [RunStep]? {
        if repeats { return sessions.first }
        return sessions.indices.contains(done) ? sessions[done] : nil
    }

    func title(_ done: Int) -> String {
        if repeats { return name }
        var left = done
        for (week, sessions) in weeks.enumerated() {
            if left < sessions.count { return "Week \(week + 1) · Session \(left + 1)" }
            left -= sessions.count
        }
        return "Plan finished"
    }

    func message(_ progress: RunPlanProgress) -> Data {
        Message.json("plan", [
            "id": id, "name": name, "rep": repeats, "done": progress.done, "rev": progress.rev,
            "weeks": weeks.map { week in week.map { session in session.map(\.wire) } }
        ])
    }
}

/// How far the plan is. The newer `rev` (seconds since 1970) wins between the watch and the
/// iPhone, so a resend counts once.
struct RunPlanProgress: Equatable {
    var id = ""
    var done = 0
    var rev = 0

    var message: Data { Message.json("planat", ["id": id, "done": done, "rev": rev]) }

    /// A change made here: always newer than what there was.
    func changed(id: String, done: Int, now: Int = Int(Date.now.timeIntervalSince1970)) -> RunPlanProgress {
        RunPlanProgress(id: id, done: done, rev: max(now, rev + 1))
    }

    /// From a "planat" message.
    init?(_ json: [String: Any]) {
        guard let id = json["id"] as? String, let done = json["done"] as? Int, let rev = json["rev"] as? Int
        else { return nil }
        self.init(id: id, done: max(done, 0), rev: rev)
    }

    init(id: String = "", done: Int = 0, rev: Int = 0) {
        (self.id, self.done, self.rev) = (id, done, rev)
    }
}

/// General training suggestions written for Not Wearable.
enum RunPlans {
    /// Warm up and cool down are a walk of five minutes.
    private static let warmUp = RunStep(kind: .warmUp, amount: 300)
    private static let coolDown = RunStep(kind: .coolDown, amount: 300)

    /// Runs with a walk between them.
    static func intervals(_ run: RunStep, rest: Int, times: Int) -> [RunStep] {
        var steps = [warmUp]
        for index in 0..<max(times, 1) {
            if index > 0 { steps.append(RunStep(kind: .walk, amount: rest)) }
            steps.append(run)
        }
        return steps + [coolDown]
    }

    static func custom(run: Int, rest: Int, times: Int) -> RunPlan {
        RunPlan(
            id: "custom", name: "Intervals", summary: "Your own run and rest times", repeats: true,
            weeks: [[intervals(RunStep(kind: .run, amount: run), rest: rest, times: times)]]
        )
    }

    /// Round numbers in the region's unit: hundreds of metres, or quarter miles.
    static func metres(_ km: Double, _ units: DistanceUnits) -> Int {
        if units.isMetric { return Int((km * 10).rounded()) * 100 }
        return Int(((km * 1000 / units.metres * 4).rounded() / 4 * units.metres).rounded())
    }

    static func builtIn(_ units: DistanceUnits) -> [RunPlan] { [first5K, tenK(units)] }

    static var first5K: RunPlan {
        // Seconds running, seconds walking, times
        let build = [
            (60, 90, 8), (90, 90, 6), (120, 90, 5), (180, 90, 4), (420, 120, 2), (480, 120, 2),
            (540, 90, 2), (600, 90, 2), (1320, 0, 1), (1500, 0, 1), (1680, 0, 1), (1800, 0, 1)
        ]
        var weeks = build.map { run, rest, times in
            Array(repeating: intervals(RunStep(kind: .run, amount: run), rest: rest, times: times), count: 3)
        }
        weeks[weeks.count - 1][2] = [warmUp, RunStep(kind: .run, isByDistance: true, amount: 5000), coolDown]
        return RunPlan(
            id: "5k", name: "First 5 km", summary: "From run and walk to 5 km · 12 weeks, 3 a week", weeks: weeks
        )
    }

    static func tenK(_ units: DistanceUnits) -> RunPlan {
        // Easy run km, number of 400 m repeats, long run km
        let build: [(Double, Int, Double)] = [
            (3, 4, 5), (3, 5, 5.5), (3.5, 6, 6), (3, 4, 5), (4, 6, 7),
            (4, 7, 7.5), (4.5, 8, 8), (4, 5, 6.5), (5, 8, 9), (3, 4, 10)
        ]
        func run(_ metres: Int) -> RunStep { RunStep(kind: .run, isByDistance: true, amount: metres) }
        var weeks = build.map { easy, repeats, long in
            [
                [warmUp, run(metres(easy, units)), coolDown],
                intervals(run(metres(0.4, units)), rest: 90, times: repeats),
                [warmUp, run(metres(long, units)), coolDown]
            ]
        }
        // The goal itself is exact, also in miles
        weeks[weeks.count - 1][2] = [warmUp, run(10_000), coolDown]
        return RunPlan(
            id: "10k", name: "10 km", summary: "For those who can run 5 km · 10 weeks, 3 a week", weeks: weeks
        )
    }
}

/// The chosen plan, how far it is, and the custom session's times.
@MainActor
final class RunPlanStore: ObservableObject {
    private let defaults: UserDefaults
    var send: (Data) -> Void = { _ in }

    @Published private(set) var progress: RunPlanProgress {
        didSet {
            defaults.set(progress.id, forKey: "runPlan")
            defaults.set(progress.done, forKey: "runPlanDone")
            defaults.set(progress.rev, forKey: "runPlanRev")
        }
    }
    @Published var run: Int { didSet { defaults.set(run, forKey: "intervalRun") } }
    @Published var rest: Int { didSet { defaults.set(rest, forKey: "intervalRest") } }
    @Published var times: Int { didSet { defaults.set(times, forKey: "intervalTimes") } }

    init(defaults: UserDefaults = .standard) {
        self.defaults = defaults
        progress = RunPlanProgress(
            id: defaults.string(forKey: "runPlan") ?? "", done: defaults.integer(forKey: "runPlanDone"),
            rev: defaults.integer(forKey: "runPlanRev")
        )
        run = defaults.object(forKey: "intervalRun") as? Int ?? 60
        rest = defaults.object(forKey: "intervalRest") as? Int ?? 90
        times = defaults.object(forKey: "intervalTimes") as? Int ?? 6
    }

    var custom: RunPlan { RunPlans.custom(run: run, rest: rest, times: times) }
    var plan: RunPlan? { (RunPlans.builtIn(.current) + [custom]).first { $0.id == progress.id } }

    /// Gives the watch the plan, or says there is none.
    func resend() {
        guard progress.rev > 0 else { return }
        send(plan?.message(progress) ?? progress.message)
    }

    private func change(id: String, done: Int) {
        progress = progress.changed(id: id, done: done)
        resend()
    }

    func choose(_ id: String) { change(id: id, done: 0) }
    func skip() { if progress.done < plan?.sessions.count ?? 0 { change(id: progress.id, done: progress.done + 1) } }
    func back() { if progress.done > 0 { change(id: progress.id, done: progress.done - 1) } }
    func leave() { change(id: "", done: 0) }

    /// The watch's "planat": takes a newer one, and answers an older one.
    func receive(_ json: [String: Any]) {
        guard let theirs = RunPlanProgress(json) else { return }
        if theirs.rev > progress.rev {
            let isOtherPlan = theirs.id != progress.id
            progress = theirs
            // The watch may only know which plan, not its sessions
            if isOtherPlan { resend() }
        } else if theirs.rev < progress.rev {
            resend()
        }
    }
}

struct RunPlansView: View {
    @ObservedObject var plans: RunPlanStore
    @State private var isLeaving = false
    private let units = DistanceUnits.current

    var body: some View {
        ThemedList {
            if let plan = plans.plan { current(plan) }
            Section("Plans") {
                ForEach(RunPlans.builtIn(units), id: \.id) { plan in
                    VStack(alignment: .leading, spacing: 4) {
                        Text(plan.name).font(.headline)
                        Text(plan.summary).font(.subheadline).foregroundStyle(.secondary)
                        if plans.progress.id != plan.id {
                            Button("Start Plan") { plans.choose(plan.id) }.buttonStyle(.borderless)
                        }
                    }
                }
            }
            Section {
                Stepper("Run \(clock(plans.run))", value: $plans.run, in: 15...900, step: 15)
                Stepper("Rest \(clock(plans.rest))", value: $plans.rest, in: 15...600, step: 15)
                Stepper("Repeats \(plans.times)", value: $plans.times, in: 1...30)
                Button("Use on Watch") { plans.choose("custom") }
            } header: {
                Text("Custom Intervals")
            } footer: {
                Text("With a 5 minute walk before and after. These are general suggestions: if you have a health condition, ask a doctor before training.")
            }
        }
        .navigationTitle("Running Plans")
        .confirmationDialog("Leave this plan?", isPresented: $isLeaving, titleVisibility: .visible) {
            Button("Leave Plan", role: .destructive) { plans.leave() }
        }
    }

    @ViewBuilder private func current(_ plan: RunPlan) -> some View {
        let done = plans.progress.done
        Section {
            VStack(alignment: .leading, spacing: 4) {
                Text(plan.name).font(.headline)
                Text(plan.title(done)).foregroundStyle(.secondary)
                if !plan.repeats {
                    ProgressView(value: Double(min(done, plan.sessions.count)), total: Double(plan.sessions.count))
                        .tint(.orange)
                }
            }
            if let steps = plan.next(done) {
                Text(steps.map { $0.text(units) }.joined(separator: "\n")).font(.subheadline)
            }
            if !plan.repeats {
                if done < plan.sessions.count { Button("Skip Session") { plans.skip() } }
                if done > 0 { Button("Repeat Last Session") { plans.back() } }
            }
            Button("Leave Plan", role: .destructive) { isLeaving = true }
        } header: {
            Text("Your Plan")
        } footer: {
            Text("Open Workout on your watch and tap the plan to start.")
        }
    }

    private func clock(_ seconds: Int) -> String { String(format: "%d:%02d", seconds / 60, seconds % 60) }
}
