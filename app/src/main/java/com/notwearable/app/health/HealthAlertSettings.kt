package com.notwearable.app.health

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** What the user chose for the health alerts (Settings > Alerts), and what the watch can do. */
data class HealthAlertConfig(
    val heartRate: Boolean = false,
    val high: Int = 120,
    /** Null: no alert for a low heart rate. */
    val low: Int? = 40,
    val move: Boolean = false,
    val moveFrom: Int = 9,
    val moveTo: Int = 18,
    val workout: Boolean = false,
    val moveDays: Int = 127
) {
    val limits get() = HealthAlerts.HeartRateLimits(high, low)
    val hours get() = HealthAlerts.Hours(moveFrom, moveTo, moveDays)
    val any get() = heartRate || move || workout
}

object HealthAlertSettings {
    const val PREFS_NAME = "notwearable_health_alerts"
    private const val KEY_HEART_RATE = "heart_rate"
    private const val KEY_HIGH = "high"
    private const val KEY_LOW = "low"
    private const val KEY_MOVE = "move"
    private const val KEY_FROM = "move_from"
    private const val KEY_TO = "move_to"
    private const val KEY_DAYS = "move_days"
    private const val KEY_WORKOUT = "workout"
    private const val KEY_SUPPORT_KNOWN = "support_known"
    private const val KEY_SUPPORT_HR = "support_hr"
    private const val KEY_SUPPORT_STEPS = "support_steps"
    private const val KEY_SUPPORT_EXERCISE = "support_exercise"

    /** The choices a tap goes through. */
    val HIGH_CHOICES = listOf(100, 110, 120, 130, 140, 150, 160)
    /** Null is off. */
    val LOW_CHOICES = listOf(null, 35, 40, 45, 50, 55)

    private var flow: MutableStateFlow<HealthAlertConfig>? = null

    fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    @Synchronized
    private fun mutable(context: Context): MutableStateFlow<HealthAlertConfig> = flow ?: MutableStateFlow(read(context)).also { flow = it }

    private fun read(context: Context): HealthAlertConfig {
        val prefs = prefs(context)
        val default = HealthAlertConfig()
        return HealthAlertConfig(
            heartRate = prefs.getBoolean(KEY_HEART_RATE, false),
            high = prefs.getInt(KEY_HIGH, default.high),
            low = prefs.getInt(KEY_LOW, default.low ?: 0).takeIf { it > 0 },
            move = prefs.getBoolean(KEY_MOVE, false),
            moveFrom = prefs.getInt(KEY_FROM, default.moveFrom).coerceIn(0, 23),
            moveTo = prefs.getInt(KEY_TO, default.moveTo).coerceIn(0, 23),
            workout = prefs.getBoolean(KEY_WORKOUT, false),
            moveDays = prefs.getInt(KEY_DAYS, default.moveDays) and 127
        )
    }

    fun config(context: Context): StateFlow<HealthAlertConfig> = mutable(context).asStateFlow()

    /** The settings were put back from a backup. */
    @Synchronized
    fun reload(context: Context) {
        mutable(context).value = read(context)
    }

    /** Read fresh from storage: the data service may run in a process the screen doesn't share. */
    fun current(context: Context): HealthAlertConfig = read(context)

    @Synchronized
    fun update(context: Context, change: (HealthAlertConfig) -> HealthAlertConfig) {
        val old = mutable(context).value
        val config = change(old)
        if (old == config) return
        prefs(context).edit()
            .putBoolean(KEY_HEART_RATE, config.heartRate)
            .putInt(KEY_HIGH, config.high)
            .putInt(KEY_LOW, config.low ?: 0)
            .putBoolean(KEY_MOVE, config.move)
            .putInt(KEY_FROM, config.moveFrom)
            .putInt(KEY_TO, config.moveTo)
            .putBoolean(KEY_WORKOUT, config.workout)
            .putInt(KEY_DAYS, config.moveDays)
            .apply()
        mutable(context).value = config
    }

    /** What the watch said it can report, saved each time recording is set up. */
    fun saveSupport(context: Context, support: HealthAlerts.Support) {
        prefs(context).edit()
            .putBoolean(KEY_SUPPORT_KNOWN, true)
            .putBoolean(KEY_SUPPORT_HR, support.heartRate)
            .putBoolean(KEY_SUPPORT_STEPS, support.steps)
            .putBoolean(KEY_SUPPORT_EXERCISE, support.exercise)
            .apply()
    }

    fun support(context: Context): HealthAlerts.Support? {
        val prefs = prefs(context)
        if (!prefs.getBoolean(KEY_SUPPORT_KNOWN, false)) return null
        return HealthAlerts.Support(
            prefs.getBoolean(KEY_SUPPORT_HR, false),
            prefs.getBoolean(KEY_SUPPORT_STEPS, false),
            prefs.getBoolean(KEY_SUPPORT_EXERCISE, false)
        )
    }
}
