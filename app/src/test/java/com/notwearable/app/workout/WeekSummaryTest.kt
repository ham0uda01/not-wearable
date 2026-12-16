package com.notwearable.app.workout

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.DayOfWeek
import java.time.ZoneId
import java.time.ZonedDateTime

class WeekSummaryTest {
    private val zone = ZoneId.of("Asia/Dubai")

    /** March 2025: the 10th is a Monday. */
    private fun at(day: Int, hour: Int = 12) = ZonedDateTime.of(2025, 3, day, hour, 0, 0, 0, zone).toEpochSecond()

    private fun workout(day: Int, minutes: Int) =
        Workout(Sport.RUN, at(day), at(day) + minutes * 60, minutes * 60, 1000f, 100f, 0f, emptyList())

    private val workouts = listOf(workout(2, 10), workout(3, 20), workout(9, 30), workout(10, 40), workout(12, 50))

    @Test
    fun weeksStartingOnMonday() {
        val week = WeekSummary.of(workouts, at(13), zone, DayOfWeek.MONDAY)
        assertEquals(WeekTotals(2, 90 * 60, 2000.0, 200.0), week.current)
        assertEquals(WeekTotals(2, 50 * 60, 2000.0, 200.0), week.previous)
    }

    @Test
    fun weeksStartingOnSunday() {
        val week = WeekSummary.of(workouts, at(13), zone, DayOfWeek.SUNDAY)
        assertEquals(3, week.current.count)
        assertEquals(2, week.previous.count)
    }

    @Test
    fun theWeekBeginsAtMidnight() {
        val (before, start, end) = WeekSummary.bounds(at(10, 0), zone, DayOfWeek.MONDAY)
        assertEquals(at(3, 0), before)
        assertEquals(at(10, 0), start)
        assertEquals(at(17, 0), end)
    }
}
