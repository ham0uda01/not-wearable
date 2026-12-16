import XCTest
@testable import NotWearable

/// The JSON is what RunPlanTest.kt reads: change both.
final class RunPlanTests: XCTestCase {
    private func object(_ data: Data) throws -> NSDictionary {
        try XCTUnwrap(JSONSerialization.jsonObject(with: data) as? NSDictionary)
    }

    func testSendsWhatTheWatchReads() throws {
        let plan = RunPlan(
            id: "demo", name: "Demo", summary: "",
            weeks: [
                [
                    [
                        RunStep(kind: .warmUp, amount: 300), RunStep(kind: .run, isByDistance: true, amount: 400),
                        RunStep(kind: .coolDown, amount: 60)
                    ],
                    [RunStep(kind: .run, amount: 60)]
                ],
                [[RunStep(kind: .walk, amount: 90)]]
            ]
        )
        let expected = """
            {"t":"plan","id":"demo","name":"Demo","rep":false,"done":1,"rev":100,
            "weeks":[[[["w","t",300],["r","d",400],["c","t",60]],[["r","t",60]]],[[["k","t",90]]]]}
            """
        let progress = RunPlanProgress(id: "demo", done: 1, rev: 100)
        XCTAssertEqual(try object(plan.message(progress)), try object(Data(expected.utf8)))
        XCTAssertEqual(plan.title(2), "Week 2 · Session 1")
        XCTAssertNil(plan.next(3))
    }

    func testReadsProgress() throws {
        XCTAssertEqual(
            RunPlanProgress(["t": "planat", "id": "5k", "done": 3, "rev": 7]),
            RunPlanProgress(id: "5k", done: 3, rev: 7)
        )
        XCTAssertNil(RunPlanProgress(["t": "planat"]))
        // A clock that is behind still moves on
        XCTAssertEqual(RunPlanProgress(rev: 500).changed(id: "5k", done: 0, now: 200).rev, 501)
    }

    func testBuiltInPlans() {
        let metric = DistanceUnits(isMetric: true), imperial = DistanceUnits(isMetric: false)
        for units in [metric, imperial] {
            for plan in RunPlans.builtIn(units) {
                for session in plan.sessions {
                    XCTAssertEqual(session.first?.kind, .warmUp)
                    XCTAssertEqual(session.last?.kind, .coolDown)
                    XCTAssertTrue(session.allSatisfy { $0.amount > 0 })
                }
            }
        }
        XCTAssertEqual(RunPlans.first5K.sessions.count, 36)
        XCTAssertEqual(RunPlans.tenK(metric).sessions.count, 30)
        XCTAssertEqual(RunPlans.metres(0.4, metric), 400)
        XCTAssertEqual(RunPlans.metres(0.4, imperial), 402)
        XCTAssertEqual(RunPlans.custom(run: 30, rest: 60, times: 3).sessions[0].map(\.amount), [300, 30, 60, 30, 60, 30, 300])
    }

    @MainActor
    func testAResendCountsOnce() throws {
        let defaults = try XCTUnwrap(UserDefaults(suiteName: "RunPlanTests"))
        defaults.removePersistentDomain(forName: "RunPlanTests")
        let store = RunPlanStore(defaults: defaults)
        var sent = 0
        store.send = { _ in sent += 1 }
        store.choose("5k")
        let finished: [String: Any] = ["id": "5k", "done": 1, "rev": store.progress.rev + 1]
        store.receive(finished)
        store.receive(finished)
        XCTAssertEqual(store.progress.done, 1)
        XCTAssertEqual(sent, 1)
        // An older state is answered with the newer one
        store.receive(["id": "5k", "done": 0, "rev": 1])
        XCTAssertEqual(store.progress.done, 1)
        XCTAssertEqual(sent, 2)
    }
}
