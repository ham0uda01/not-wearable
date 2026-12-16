package com.notwearable.app.workout

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject

/**
 * The plan from the iPhone, how far it is, and the session being run. Kept in preferences, so it
 * works without the iPhone and survives the app being ended.
 */
class RunPlanStore private constructor(context: Context) {

    companion object {
        private const val KEY_PLAN = "plan"
        private const val KEY_PROGRESS = "progress"
        private const val KEY_ACTIVE = "active"

        @Volatile private var instance: RunPlanStore? = null
        fun get(context: Context): RunPlanStore = instance ?: synchronized(this) {
            instance ?: RunPlanStore(context.applicationContext).also { instance = it }
        }
    }

    /** [plan] is null when there is none, or its sessions haven't arrived. */
    data class Current(val plan: RunPlan?, val progress: PlanProgress)

    /** The session [index] of the plan [planId], run in the workout that started at [workout]. */
    data class Active(
        val workout: Long, val planId: String, val repeats: Boolean, val index: Int,
        val session: Session, val state: GuideState = GuideState()
    ) {
        val step get() = session.steps.getOrNull(state.index)
        val isFinished get() = state.index >= session.steps.size
    }

    private val prefs = context.getSharedPreferences("run_plan", Context.MODE_PRIVATE)
    private var plan: RunPlan? = saved(KEY_PLAN)?.let(::parsePlan)
    private var progress = saved(KEY_PROGRESS)?.let(::parseProgress) ?: PlanProgress()

    private val _current = MutableStateFlow(currentNow())
    val current: StateFlow<Current> = _current.asStateFlow()

    private val _active = MutableStateFlow(runCatching { saved(KEY_ACTIVE)?.let(::readActive) }.getOrNull())
    val active: StateFlow<Active?> = _active.asStateFlow()

    private fun saved(key: String) = prefs.getString(key, null)?.let { runCatching { JSONObject(it) }.getOrNull() }

    private fun currentNow() = Current(plan?.takeIf { it.id == progress.id }, progress)

    private fun now() = System.currentTimeMillis() / 1000

    // --- From the iPhone ------------------------------------------------------------------------

    /** A "plan" or "planat" message. True when the watch knows better and should say so. */
    @Synchronized
    fun receive(json: JSONObject): Boolean {
        val theirs = parseProgress(json)
        val merged = progress.merge(theirs)
        parsePlan(json)?.takeIf { it.id == merged.id }?.let {
            plan = it
            prefs.edit().putString(KEY_PLAN, json.toString()).apply()
        }
        val isOlder = theirs.rev < progress.rev
        set(merged)
        return isOlder
    }

    // --- On the watch ---------------------------------------------------------------------------

    @Synchronized
    fun skip() = set(progress.skip(plan?.sessions?.size ?: 0, now()))

    @Synchronized
    fun back() = set(progress.back(now()))

    @Synchronized
    fun leave() = set(progress.leave(now()))

    private fun set(new: PlanProgress) {
        progress = new
        val json = JSONObject().put("id", new.id).put("done", new.done).put("rev", new.rev)
        prefs.edit().putString(KEY_PROGRESS, json.toString()).apply()
        _current.value = currentNow()
    }

    // --- The session being run ------------------------------------------------------------------

    /** Guides the workout that started at [workout] through the next session. */
    @Synchronized
    fun begin(workout: Long) {
        val plan = currentNow().plan
        val session = plan?.next(progress.done)
        set(
            if (plan == null || session == null) null
            else Active(workout, plan.id, plan.repeats, progress.done, session)
        )
    }

    /** Moves on. Returns the guidance when a step was finished, so the change is told once. */
    @Synchronized
    fun update(workout: Long, seconds: Int, distance: Double): Active? {
        val active = _active.value?.takeIf { it.workout == workout && !it.isFinished } ?: return null
        val state = advance(active.session.steps, active.state, seconds, distance)
        if (state == active.state) return null
        val next = active.copy(state = state)
        if (next.isFinished) set(progress.finished(next.planId, next.index, next.repeats, now()))
        set(next)
        return next
    }

    @Synchronized
    fun end() = set(null as Active?)

    private fun set(new: Active?) {
        _active.value = new
        if (new == null) {
            prefs.edit().remove(KEY_ACTIVE).apply()
            return
        }
        val json = JSONObject().put("workout", new.workout).put("id", new.planId).put("rep", new.repeats)
            .put("index", new.index).put("steps", new.session.toJson()).put("step", new.state.index)
            .put("seconds", new.state.fromSeconds).put("distance", new.state.fromDistance)
        prefs.edit().putString(KEY_ACTIVE, json.toString()).apply()
    }

    private fun readActive(json: JSONObject) = Active(
        json.getLong("workout"), json.getString("id"), json.getBoolean("rep"), json.getInt("index"),
        parseSession(json.getJSONArray("steps")),
        GuideState(json.getInt("step"), json.getInt("seconds"), json.getDouble("distance"))
    )
}
