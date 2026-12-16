package com.notwearable.app.health

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.DayOfWeek

/** The same stretches are in GoalsTests (Swift): the two must count alike. */
class DailyGoalsTest {
    private fun steps(start: Long, seconds: Long, count: Int) =
        HealthRecord(HealthType.STEPS, start, start + seconds, count.toDouble())

    @Test
    fun onlyBriskStretchesCount() {
        val records = listOf(
            // 100 a minute exactly, and faster
            steps(0, 120, 200), steps(300, 180, 390),
            // A stroll, and a record without a length
            steps(600, 300, 200), steps(900, 0, 50)
        )
        assertEquals(5, ActiveMinutes.of(records))
    }

    @Test
    fun partsOfAMinuteAddUp() {
        assertEquals(1, ActiveMinutes.of(listOf(steps(0, 30, 60), steps(300, 30, 60), steps(600, 30, 60))))
    }

    @Test
    fun otherRecordsAndImpossibleLengthsDoNotCount() {
        val calories = HealthRecord(HealthType.CALORIES, 0, 300, 5000.0)
        assertEquals(0, ActiveMinutes.of(listOf(calories)))
        assertEquals(10, ActiveMinutes.of(listOf(steps(0, 3600, 100_000))))
    }

    @Test
    fun theFirstWeekdayFromTheIphone() {
        assertEquals(DayOfWeek.SUNDAY, GoalSettings.firstDayOf(1))
        assertEquals(DayOfWeek.MONDAY, GoalSettings.firstDayOf(2))
        assertEquals(DayOfWeek.SATURDAY, GoalSettings.firstDayOf(7))
        // An older iPhone app says nothing
        assertNull(GoalSettings.firstDayOf(0))
    }
}
