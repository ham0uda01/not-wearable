package com.notwearable.app.workout

import java.time.DayOfWeek
import java.time.Instant
import java.time.ZoneId
import java.time.temporal.TemporalAdjusters

/** What the workouts of a week add up to. [seconds] is without the pauses. */
data class WeekTotals(
    val count: Int = 0,
    val seconds: Int = 0,
    val metres: Double = 0.0,
    val kcal: Double = 0.0
)

/** This week and the one before it, by the user's calendar. */
data class WeekSummary(val current: WeekTotals, val previous: WeekTotals) {
    companion object {
        /** The start of last week, this week and next week, in seconds since 1970. */
        fun bounds(now: Long, zone: ZoneId, firstDay: DayOfWeek): Triple<Long, Long, Long> {
            val today = Instant.ofEpochSecond(now).atZone(zone).toLocalDate()
            val start = today.with(TemporalAdjusters.previousOrSame(firstDay))
            fun seconds(weeks: Long) = start.plusWeeks(weeks).atStartOfDay(zone).toEpochSecond()
            return Triple(seconds(-1), seconds(0), seconds(1))
        }

        /** A workout belongs to the week it started in. */
        fun of(workouts: List<Workout>, now: Long, zone: ZoneId, firstDay: DayOfWeek): WeekSummary {
            val (before, start, end) = bounds(now, zone, firstDay)
            fun totals(from: Long, until: Long): WeekTotals {
                val some = workouts.filter { it.start >= from && it.start < until }
                return WeekTotals(
                    some.size, some.sumOf { it.active }, some.sumOf { it.distance.toDouble() },
                    some.sumOf { it.calories.toDouble() }
                )
            }
            return WeekSummary(totals(start, end), totals(before, start))
        }

        /** Reads only the workouts of these two weeks. */
        fun read(store: WorkoutStore, firstDay: DayOfWeek): WeekSummary {
            val now = System.currentTimeMillis() / 1000
            val zone = ZoneId.systemDefault()
            val since = bounds(now, zone, firstDay).first
            return of(store.ids().filter { it >= since }.mapNotNull(store::load), now, zone, firstDay)
        }
    }
}
