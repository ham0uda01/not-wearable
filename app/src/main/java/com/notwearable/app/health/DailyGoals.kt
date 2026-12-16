package com.notwearable.app.health

import android.content.Context
import org.json.JSONObject
import java.time.DayOfWeek
import java.time.temporal.WeekFields
import java.util.Locale

/**
 * Active minutes, counted from the steps the watch records anyway: the length of every recorded
 * stretch (up to five minutes or so) walked at [STEPS_PER_MINUTE] or faster. No other sensor is
 * used, so cycling and strength training don't count. The iPhone counts the same way (Goals.swift).
 */
object ActiveMinutes {
    const val STEPS_PER_MINUTE = 100

    /** A longer stretch than this is not believed. */
    private const val LONGEST_S = 600L

    fun of(records: List<HealthRecord>): Int {
        val seconds = records.filter { it.type == HealthType.STEPS }.sumOf { record ->
            val length = (record.end - record.start).coerceAtMost(LONGEST_S)
            if (length > 0 && record.value * 60 >= STEPS_PER_MINUTE * length) length else 0L
        }
        return (seconds / 60).toInt()
    }
}

/** Today's energy burned (with what the body uses at rest) and active minutes. */
data class GoalProgress(val kcal: Int = 0, val activeMinutes: Int = 0) {
    companion object {
        fun read(store: HealthStore, day: Day = Day.of(System.currentTimeMillis() / 1000)) = GoalProgress(
            store.total(HealthType.CALORIES, day.start).toInt(),
            ActiveMinutes.of(store.steps(day))
        )

        private fun HealthStore.steps(day: Day): List<HealthRecord> =
            readableDatabase.query(
                "records", arrayOf("start", "end", "value"), "type = ? AND start >= ? AND start < ?",
                arrayOf(HealthType.STEPS.code.toString(), day.start.toString(), day.end.toString()),
                null, null, null
            ).use { cursor ->
                buildList {
                    while (cursor.moveToNext()) {
                        add(HealthRecord(HealthType.STEPS, cursor.getLong(0), cursor.getLong(1), cursor.getDouble(2)))
                    }
                }
            }
    }
}

/** The energy and active-minute targets, and what the iPhone said about itself. */
object GoalSettings {
    const val DEFAULT_KCAL = 2200
    const val DEFAULT_MINUTES = 30
    const val KCAL_STEP = 100
    const val MINUTES_STEP = 5

    private const val KEY_KCAL = "burn_kcal"
    private const val KEY_MINUTES = "active_minutes"
    private const val KEY_PHONE_MOODS = "phone_moods"
    private const val KEY_FIRST_DAY = "first_day"

    private fun prefs(context: Context) = context.getSharedPreferences("health_goals", Context.MODE_PRIVATE)

    fun kcal(context: Context): Int = prefs(context).getInt(KEY_KCAL, DEFAULT_KCAL)

    fun setKcal(context: Context, kcal: Int) {
        prefs(context).edit().putInt(KEY_KCAL, kcal.coerceIn(1000, 8000)).apply()
        WellnessSync.send(context, force = true)
    }

    fun minutes(context: Context): Int = prefs(context).getInt(KEY_MINUTES, DEFAULT_MINUTES)

    fun setMinutes(context: Context, minutes: Int) {
        prefs(context).edit().putInt(KEY_MINUTES, minutes.coerceIn(5, 240)).apply()
        WellnessSync.send(context, force = true)
    }

    /**
     * From the iPhone's "hello". An older iPhone app says nothing about moods: it would confirm
     * and then drop them, so they stay on the watch until it is updated.
     */
    fun hello(context: Context, json: JSONObject) {
        val edit = prefs(context).edit().putBoolean(KEY_PHONE_MOODS, json.optBoolean("moods"))
        firstDayOf(json.optInt("first"))?.let { edit.putInt(KEY_FIRST_DAY, it.value) }
        edit.apply()
    }

    fun phoneTakesMoods(context: Context): Boolean = prefs(context).getBoolean(KEY_PHONE_MOODS, false)

    /** The first day of the week: the iPhone's calendar, or the watch's region until that's known. */
    fun firstDay(context: Context): DayOfWeek =
        prefs(context).getInt(KEY_FIRST_DAY, 0).takeIf { it in 1..7 }?.let(DayOfWeek::of)
            ?: WeekFields.of(Locale.getDefault()).firstDayOfWeek

    /** The iPhone counts the days from 1 for Sunday. Null when it didn't say. */
    fun firstDayOf(iPhoneDay: Int): DayOfWeek? =
        if (iPhoneDay in 1..7) DayOfWeek.SUNDAY.plus(iPhoneDay - 1L) else null
}
