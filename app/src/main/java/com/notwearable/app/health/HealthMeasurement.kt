package com.notwearable.app.health

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class HeartRateMode(val code: String, val title: String, val intervalMs: Long? = null) {
    AUTOMATIC("automatic", "Automatic"),
    EVERY_5("5", "Every 5 Minutes", 5 * 60_000L),
    EVERY_10("10", "Every 10 Minutes", 10 * 60_000L),
    EVERY_30("30", "Every 30 Minutes", 30 * 60_000L),
    CONTINUOUS("continuous", "Continuous");

    companion object {
        fun of(code: String?) = entries.firstOrNull { it.code == code }
    }
}

data class HealthMeasurement(
    val mode: HeartRateMode = HeartRateMode.AUTOMATIC,
    val stepsDistance: Boolean = true,
    val floors: Boolean = true,
    val heartRate: Boolean = true,
    val sleep: Boolean = true
) {
    val usesSensor get() = heartRate && mode != HeartRateMode.AUTOMATIC

    fun edit(field: String, value: Any?): HealthMeasurement? = when (field) {
        "mode" -> HeartRateMode.of(value as? String)?.let { copy(mode = it) }
        "stepsDistance" -> (value as? Boolean)?.let { copy(stepsDistance = it) }
        "floors" -> (value as? Boolean)?.let { copy(floors = it) }
        "heartRate" -> (value as? Boolean)?.let { copy(heartRate = it) }
        "sleep" -> (value as? Boolean)?.let { copy(sleep = it) }
        else -> null
    }
}

object HealthMeasurementSettings {
    private const val PREFS = "health_measurement"
    private val _state = MutableStateFlow(HealthMeasurement())
    val state = _state.asStateFlow()

    fun init(context: Context) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        _state.value = HealthMeasurement(
            HeartRateMode.of(prefs.getString("mode", null)) ?: HeartRateMode.AUTOMATIC,
            prefs.getBoolean("stepsDistance", true),
            prefs.getBoolean("floors", true),
            prefs.getBoolean("heartRate", true),
            prefs.getBoolean("sleep", true)
        )
    }

    @Synchronized
    fun edit(context: Context, field: String, value: Any?) {
        val before = _state.value
        val next = before.edit(field, value) ?: return
        if (before == next) return
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString("mode", next.mode.code)
            .putBoolean("stepsDistance", next.stepsDistance)
            .putBoolean("floors", next.floors)
            .putBoolean("heartRate", next.heartRate)
            .putBoolean("sleep", next.sleep)
            .apply()
        if (!next.sleep) HealthRecorder.clearSleep(context)
        _state.value = next
        HealthRecorder.reapply(context)
        if (before.heartRate != next.heartRate || before.mode != next.mode) HeartRateService.ensure(context)
    }
}

internal object HeartRateSchedule {
    const val READING_MS = 25_000L

    enum class Pause(val text: String) {
        CHARGING("Paused while charging."),
        BATTERY_SAVER("Paused in battery saver."),
        OFF_WRIST("Paused while off your wrist."),
        WRIST_UNKNOWN("Waiting to detect your wrist."),
        WORKOUT("Paused during a workout.")
    }

    fun pause(onWrist: Boolean?, charging: Boolean, batterySaver: Boolean, workout: Boolean): Pause? = when {
        charging -> Pause.CHARGING
        batterySaver -> Pause.BATTERY_SAVER
        workout -> Pause.WORKOUT
        onWrist == false -> Pause.OFF_WRIST
        onWrist == null -> Pause.WRIST_UNKNOWN
        else -> null
    }

    fun nextAt(mode: HeartRateMode, lastAttempt: Long?, now: Long): Long =
        if (lastAttempt == null || mode.intervalMs == null) now else maxOf(now, lastAttempt + mode.intervalMs)
}
