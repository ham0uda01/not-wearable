package com.notwearable.app.workout

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The JSON is what RunPlanTests (Swift) checks that the iPhone app sends: change both. */
class RunPlanTest {
    private val message = """{"t":"plan","id":"demo","name":"Demo","rep":false,"done":1,"rev":100,
        "weeks":[[[["w","t",300],["r","d",400],["c","t",60]],[["r","t",60]]],[[["k","t",90]]]]}"""

    private val steps = listOf(
        Step(StepKind.WARM_UP, false, 300), Step(StepKind.RUN, false, 60), Step(StepKind.WALK, false, 90),
        Step(StepKind.RUN, true, 400), Step(StepKind.COOL_DOWN, false, 60)
    )

    @Test
    fun parsing() {
        val json = JSONObject(message)
        val plan = parsePlan(json)!!
        assertEquals("demo", plan.id)
        assertEquals(3, plan.sessions.size)
        assertEquals(Step(StepKind.RUN, true, 400), plan.sessions[0].steps[1])
        assertEquals(PlanProgress("demo", 1, 100), parseProgress(json))
        assertEquals("Week 1 · Session 2", plan.title(1))
        assertEquals("Week 2 · Session 1", plan.title(2))
        assertEquals(plan.sessions[0], parseSession(plan.sessions[0].toJson()))
        assertNull(plan.next(3))
        assertNull(parsePlan(JSONObject("""{"id":"x","name":"X","weeks":[[[["z","t",1]]]]}""")))
        assertNull(parsePlan(JSONObject("""{"t":"planat","id":"demo","done":1,"rev":100}""")))
    }

    @Test
    fun stepsByTime() {
        assertEquals(GuideState(), advance(steps, GuideState(), 299, 900.0))
        assertEquals(GuideState(1, 300, 900.0), advance(steps, GuideState(), 300, 900.0))
        assertEquals(30, remaining(steps, GuideState(1, 300, 900.0), 330, 950.0))
    }

    @Test
    fun stepsByDistance() {
        val running = GuideState(3, 450, 1000.0)
        assertEquals(running, advance(steps, running, 500, 1399.0))
        assertEquals(GuideState(4, 560, 1400.0), advance(steps, running, 560, 1410.0))
        assertEquals(100, remaining(steps, running, 500, 1300.0))
    }

    @Test
    fun pausedTimeDoesNotCount() {
        // Active time stands still during a pause
        val state = advance(steps, GuideState(), 200, 500.0)
        assertEquals(state, advance(steps, state, 200, 500.0))
        assertEquals(100, remaining(steps, state, 200, 500.0))
    }

    @Test
    fun aGapGoesThroughEveryStepOnce() {
        // 300 + 60 + 90 seconds and then some, all at once
        val state = advance(steps, GuideState(), 470, 1200.0)
        assertEquals(GuideState(3, 450, 1200.0), state)
        // Told once: the same readings again change nothing, also after being saved and read back
        assertEquals(state, advance(steps, state.copy(), 470, 1200.0))
        val end = advance(steps, advance(steps, state, 600, 1600.0), 700, 1700.0)
        assertEquals(steps.size, end.index)
        assertEquals(end, advance(steps, end, 999, 9999.0))
        assertEquals(0, remaining(steps, end, 999, 9999.0))
    }

    @Test
    fun aSessionCountsOnce() {
        val start = PlanProgress("demo", 1, 100)
        val done = start.finished("demo", 1, false, 200)
        assertEquals(PlanProgress("demo", 2, 200), done)
        assertEquals(done, done.finished("demo", 1, false, 300))
        assertEquals(done, done.finished("other", 2, false, 300))
        // A resend or an older state changes nothing
        assertEquals(done, done.merge(done))
        assertEquals(done, done.merge(start))
        assertEquals(done, start.merge(done))
        assertEquals(start, start.finished("demo", 1, true, 200))
    }

    @Test
    fun skipRepeatAndLeave() {
        val start = PlanProgress("demo", 1, 500)
        // A clock that is behind still moves on
        assertEquals(PlanProgress("demo", 2, 501), start.skip(3, 200))
        assertEquals(PlanProgress("demo", 0, 600), start.back(600))
        assertEquals(PlanProgress("", 0, 600), start.leave(600))
        assertEquals(PlanProgress("demo", 3, 1), PlanProgress("demo", 3, 1).skip(3, 600))
    }

    @Test
    fun amounts() {
        assertEquals("01:30", formatAmount(90, false, Units.MILES))
        assertEquals("400 m", formatAmount(400, true, Units.KILOMETRES))
        assertEquals("1.5 km", formatAmount(1500, true, Units.KILOMETRES))
        assertEquals("0.25 mi", formatAmount(402, true, Units.MILES))
        assertEquals("1 mi", formatAmount(1609, true, Units.MILES))
    }
}
