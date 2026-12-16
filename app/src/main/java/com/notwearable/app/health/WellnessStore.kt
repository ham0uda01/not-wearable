package com.notwearable.app.health

import android.content.Context
import android.util.Log
import com.notwearable.app.phone.PhoneLink
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject
import java.util.Locale

/**
 * What was logged for water, food and breathing, with the daily targets and the sizes last used.
 * Kept on the watch, so it all works without the iPhone; [WellnessSync] sends it when it's there.
 */
class WellnessStore private constructor(context: Context) {

    companion object {
        private const val KEY_LOG = "log"
        private const val KEY_CUP = "cup"
        private const val KEY_WATER_GOAL = "water_goal"
        private const val KEY_KCAL_GOAL = "kcal_goal"
        private const val KEY_CYCLES = "cycles"
        private const val KEY_KCAL = "kcal_"
        private const val DEFAULT_KCAL_GOAL = 2000
        private const val DEFAULT_KCAL = 300

        @Volatile private var instance: WellnessStore? = null
        fun get(context: Context): WellnessStore = instance ?: synchronized(this) {
            instance ?: WellnessStore(context.applicationContext).also { instance = it }
        }
    }

    private val app = context.applicationContext
    private val prefs = app.getSharedPreferences("wellness", Context.MODE_PRIVATE)
    private var log = WellLog.parse(prefs.getString(KEY_LOG, null))
    /** Sent over this connection and waiting for the answer: not sent again until the next one. */
    private val addsInFlight = mutableSetOf<Long>()
    private val removalsInFlight = mutableSetOf<Long>()

    private val _revision = MutableStateFlow(0)
    /** Changes whenever something is logged, undone or confirmed. */
    val revision: StateFlow<Int> = _revision.asStateFlow()

    /** Ml or fl oz, by the watch's region. */
    val units: VolumeUnit get() = VolumeUnit.ofRegion(Locale.getDefault())

    fun today(nowSeconds: Long = System.currentTimeMillis() / 1000): Day = Day.of(nowSeconds)

    @Synchronized fun total(kind: WellKind): Int = log.total(kind, today())
    @Synchronized fun entries(kind: WellKind): List<WellEntry> = log.live(kind, today())

    // --- Settings ------------------------------------------------------------------------------

    fun cup(): Int = prefs.getInt(KEY_CUP, units.defaultCup)
    fun setCup(ml: Int) {
        prefs.edit().putInt(KEY_CUP, ml).apply()
        _revision.update { it + 1 }
    }

    fun waterGoal(): Int = prefs.getInt(KEY_WATER_GOAL, units.defaultGoal)
    fun setWaterGoal(ml: Int) {
        prefs.edit().putInt(KEY_WATER_GOAL, ml.coerceIn(500, 10_000)).apply()
        changed(force = true)
    }

    fun kcalGoal(): Int = prefs.getInt(KEY_KCAL_GOAL, DEFAULT_KCAL_GOAL)
    fun setKcalGoal(kcal: Int) {
        prefs.edit().putInt(KEY_KCAL_GOAL, kcal.coerceIn(500, 10_000)).apply()
        changed(force = true)
    }

    fun goals() = WellGoals(
        waterGoal(), kcalGoal(), GoalSettings.kcal(app), GoalSettings.minutes(app), GoalSettings.phoneTakesMoods(app)
    )

    fun cycles(): Int = prefs.getInt(KEY_CYCLES, Breathing.DEFAULT_CYCLES)
        .coerceIn(Breathing.MIN_CYCLES, Breathing.MAX_CYCLES)
    fun setCycles(count: Int) =
        prefs.edit().putInt(KEY_CYCLES, count.coerceIn(Breathing.MIN_CYCLES, Breathing.MAX_CYCLES)).apply()

    /** The calories last logged for a meal, as a starting point for the next one. */
    fun kcal(meal: Meal): Int = prefs.getInt(KEY_KCAL + meal.code, DEFAULT_KCAL)

    // --- Logging -------------------------------------------------------------------------------

    fun addWater(): WellEntry = add(WellKind.WATER, cup(), null)

    fun addFood(meal: Meal, kcal: Int): WellEntry {
        prefs.edit().putInt(KEY_KCAL + meal.code, kcal).apply()
        return add(WellKind.FOOD, kcal, meal)
    }

    /** Nothing is logged for less than a whole cycle. */
    fun addBreathing(seconds: Int, startedAt: Long): WellEntry? =
        if (seconds <= 0) null else add(WellKind.BREATH, seconds, null, startedAt)

    fun addMood(mood: Mood, reason: MoodReason?): WellEntry = add(WellKind.MOOD, mood.value, null, reason = reason)

    private fun add(
        kind: WellKind, value: Int, meal: Meal?, at: Long = System.currentTimeMillis() / 1000,
        reason: MoodReason? = null
    ): WellEntry {
        val entry = synchronized(this) {
            val now = System.currentTimeMillis()
            log = log.add(kind, at, value, meal, now, reason).prune(now / 1000)
            save()
            log.entries.last { it.id == log.lastId }
        }
        changed()
        return entry
    }

    /** Takes back the last one of today. Null if there is none. */
    fun undo(kind: WellKind): WellEntry? {
        val taken = synchronized(this) {
            val (next, entry) = log.undo(kind, today()) ?: return null
            log = next
            save()
            entry
        }
        changed()
        return taken
    }

    // --- Syncing -------------------------------------------------------------------------------

    /**
     * What to send now. It counts as sent from here on, before it has left: something undone while
     * it is on its way must leave a marker, or the iPhone would keep it.
     */
    @Synchronized fun take(): WellBatch {
        val batch = log.batch(goals(), addsInFlight, removalsInFlight)
        if (batch.isEmpty) return batch
        addsInFlight += batch.adds.map { it.id }
        removalsInFlight += batch.removals
        log = log.markSent(batch.adds.map { it.id })
        save()
        return batch
    }

    /** [batch] didn't go out: it may be taken again. */
    @Synchronized fun notSent(batch: WellBatch) {
        addsInFlight -= batch.adds.map { it.id }.toSet()
        removalsInFlight -= batch.removals.toSet()
    }

    /** A new connection: whatever was on its way may have been lost. */
    @Synchronized fun forgetInFlight() {
        addsInFlight.clear()
        removalsInFlight.clear()
    }

    fun acknowledge(json: JSONObject) {
        val (added, removed) = WellLog.parseAck(json)
        synchronized(this) {
            log = log.acknowledge(added, removed)
            addsInFlight -= added.toSet()
            removalsInFlight -= removed.toSet()
            save()
        }
        _revision.update { it + 1 }
    }

    /** Is anything still waiting for the iPhone? */
    @Synchronized fun hasWaiting(): Boolean = log.waiting().isNotEmpty() || log.removals().isNotEmpty()

    private fun save() = prefs.edit().putString(KEY_LOG, log.toJson().toString()).apply()

    /** The targets were put back from a backup. */
    fun reload() = changed(force = true)

    private fun changed(force: Boolean = false) {
        _revision.update { it + 1 }
        WellnessSync.send(app, force)
    }
}

/** Sends the log to the iPhone when it's listening. It confirms every entry it has. */
object WellnessSync {
    private const val TAG = "WellnessSync"
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val sending = Mutex()

    /** Sends what is waiting. [force] sends the targets too when nothing else is. */
    fun send(context: Context, force: Boolean = false) {
        if (!PhoneLink.connected.value) return
        val store = WellnessStore.get(context)
        scope.launch {
            sending.withLock {
                val batch = store.take()
                if (batch.isEmpty && !force) return@withLock
                val isSent = HealthGattServer.instance?.sendMessage(batch.toJson().toString().toByteArray()) == true
                if (!isSent) {
                    store.notSent(batch)
                    Log.i(TAG, "Not sent")
                }
            }
        }
    }

    /** The iPhone app started listening: send everything not confirmed, and the targets. */
    fun connected(context: Context) {
        WellnessStore.get(context).forgetInFlight()
        send(context, force = true)
    }

    /** A batch has a limit, so there may be more to send after an answer. */
    fun acknowledge(context: Context, json: JSONObject) {
        WellnessStore.get(context).acknowledge(json)
        send(context)
    }
}
