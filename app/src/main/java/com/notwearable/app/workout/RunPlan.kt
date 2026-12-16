package com.notwearable.app.workout

import org.json.JSONArray
import org.json.JSONObject

// Running plans and the guidance through one of their sessions. The plans come from the iPhone
// (see RunPlans.swift); everything here is plain functions.

/** The codes are part of the messages from the iPhone app. */
enum class StepKind(val code: String, val title: String) {
    WARM_UP("w", "Warm up"), RUN("r", "Run"), WALK("k", "Walk"), COOL_DOWN("c", "Cool down");

    companion object {
        fun of(code: String) = entries.find { it.code == code }
    }
}

/** [amount] is seconds, or metres when [byDistance]. */
data class Step(val kind: StepKind, val byDistance: Boolean, val amount: Int)

data class Session(val steps: List<Step>)

/** A plan whose one session [repeats] is never finished: the custom interval session. */
data class RunPlan(val id: String, val name: String, val repeats: Boolean, val weeks: List<List<Session>>) {
    val sessions get() = weeks.flatten()

    /** The session to do after [done] of them; null when the plan is finished. */
    fun next(done: Int): Session? = if (repeats) sessions.firstOrNull() else sessions.getOrNull(done)

    fun title(done: Int): String {
        if (repeats) return name
        var left = done
        weeks.forEachIndexed { week, sessions ->
            if (left < sessions.size) return "Week ${week + 1} · Session ${left + 1}"
            left -= sessions.size
        }
        return "Plan finished"
    }
}

/**
 * How far the plan is: [done] sessions of the plan [id], empty when there is none. The newer
 * [rev] (seconds since 1970) wins between the watch and the iPhone, so a resend counts once.
 */
data class PlanProgress(val id: String = "", val done: Int = 0, val rev: Long = 0) {
    fun merge(other: PlanProgress) = if (other.rev > rev) other else this

    private fun changed(id: String, done: Int, now: Long) = PlanProgress(id, done, maxOf(now, rev + 1))

    /** The session number [index] of [plan] was finished; anything else changes nothing. */
    fun finished(plan: String, index: Int, repeats: Boolean, now: Long) =
        if (repeats || plan != id || index != done) this else changed(id, done + 1, now)

    fun skip(total: Int, now: Long) = if (done >= total) this else changed(id, done + 1, now)

    /** Does the last session again. */
    fun back(now: Long) = if (done <= 0) this else changed(id, done - 1, now)

    fun leave(now: Long) = changed("", 0, now)
}

/** Which step of a session it is, and where that step began. */
data class GuideState(val index: Int = 0, val fromSeconds: Int = 0, val fromDistance: Double = 0.0)

/**
 * Where the guidance is after [seconds] of active time and [distance] metres. Pauses don't count
 * as active time. After a gap it goes through every step that is over, keeping what was left.
 */
fun advance(steps: List<Step>, state: GuideState, seconds: Int, distance: Double): GuideState {
    var now = state
    while (now.index < steps.size) {
        val step = steps[now.index]
        now = if (step.byDistance) {
            if (distance - now.fromDistance < step.amount) break
            GuideState(now.index + 1, seconds, now.fromDistance + step.amount)
        } else {
            if (seconds - now.fromSeconds < step.amount) break
            GuideState(now.index + 1, now.fromSeconds + step.amount, distance)
        }
    }
    return now
}

/** Seconds or metres still to go in the current step, 0 when the session is over. */
fun remaining(steps: List<Step>, state: GuideState, seconds: Int, distance: Double): Int {
    val step = steps.getOrNull(state.index) ?: return 0
    val gone = if (step.byDistance) (distance - state.fromDistance).toInt() else seconds - state.fromSeconds
    return (step.amount - gone).coerceIn(0, step.amount)
}

/** A step's length or what is left of it: "01:30", "400 m", "1.5 km" or "0.25 mi". */
fun formatAmount(amount: Int, byDistance: Boolean, units: Units): String = when {
    !byDistance -> formatDuration(amount)
    units == Units.KILOMETRES && amount < 1000 -> "$amount m"
    else -> "%.2f".format(java.util.Locale.US, amount / units.metres).trimEnd('0').trimEnd('.') + " " + units.code
}

// --- The messages -------------------------------------------------------------------------------

private fun <T> JSONArray.mapArrays(read: (JSONArray) -> T): List<T> = List(length()) { read(getJSONArray(it)) }

fun parseSession(json: JSONArray): Session = Session(json.mapArrays { step ->
    val kind = requireNotNull(StepKind.of(step.getString(0))) { "Unknown step" }
    val amount = step.getInt(2)
    require(amount > 0) { "Empty step" }
    Step(kind, step.getString(1) == "d", amount)
})

fun Session.toJson(): JSONArray = JSONArray().also { array ->
    for (step in steps) {
        array.put(JSONArray().put(step.kind.code).put(if (step.byDistance) "d" else "t").put(step.amount))
    }
}

/** The "plan" message, or null when it can't be read. */
fun parsePlan(json: JSONObject): RunPlan? = runCatching {
    val weeks = json.getJSONArray("weeks")
    RunPlan(
        json.getString("id"), json.getString("name"), json.optBoolean("rep"),
        weeks.mapArrays { week -> week.mapArrays(::parseSession) }
    ).takeIf { it.id.isNotEmpty() && it.sessions.isNotEmpty() }
}.getOrNull()

/** From a "plan" or "planat" message. */
fun parseProgress(json: JSONObject) =
    PlanProgress(json.optString("id"), json.optInt("done").coerceAtLeast(0), json.optLong("rev"))
