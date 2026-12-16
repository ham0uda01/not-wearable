package com.notwearable.app.health

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.DayOfWeek
import java.time.ZoneId
import java.time.ZonedDateTime

class BedtimeTest {
    private val zone = ZoneId.of("Asia/Dubai")

    /** March 2025: the 10th is a Monday. */
    private fun at(day: Int, hour: Int, minute: Int = 0, zone: ZoneId = this.zone) =
        ZonedDateTime.of(2025, 3, day, hour, minute, 0, 0, zone).toEpochSecond()

    private val on = Bedtime(enabled = true, minute = 22 * 60 + 30)

    @Test
    fun tonightOrTomorrow() {
        assertEquals(at(10, 22, 30), on.next(at(10, 12), zone))
        assertEquals(at(11, 22, 30), on.next(at(10, 22, 30), zone))
    }

    @Test
    fun onlyOnTheChosenDays() {
        val friday = on.copy(days = setOf(DayOfWeek.FRIDAY))
        assertEquals(at(14, 22, 30), friday.next(at(10, 12), zone))
        assertEquals(at(21, 22, 30), friday.next(at(14, 23), zone))
        assertNull(on.copy(days = emptySet()).next(at(10, 12), zone))
        assertNull(on.copy(enabled = false).next(at(10, 12), zone))
    }

    @Test
    fun onceADay() {
        // The clock set back after it rang
        val rang = Bedtime.dayOf(at(10, 22, 30), zone)
        assertEquals(at(11, 22, 30), on.next(at(10, 22), zone, rang))
        assertFalse(Bedtime.isDue(at(10, 22, 30), at(10, 22, 30), zone, rang))
    }

    @Test
    fun aClockThatSkipsTheTime() {
        val newYork = ZoneId.of("America/New_York")
        // 2:30 doesn't exist on 9 March: an hour later
        val night = on.copy(minute = 2 * 60 + 30)
        assertEquals(at(9, 3, 30, newYork), night.next(at(9, 0, 0, newYork), newYork))
    }

    @Test
    fun dueOnlyAroundItsTime() {
        val set = at(10, 22, 30)
        assertTrue(Bedtime.isDue(set, set, zone, null))
        assertTrue(Bedtime.isDue(set, set + 600, zone, null))
        assertFalse(Bedtime.isDue(set, set + 3600, zone, null))
        assertFalse(Bedtime.isDue(set, set - 3600, zone, null))
        assertFalse(Bedtime.isDue(0, 0, zone, null))
    }

    @Test
    fun notOffTheWristOrAsleep() {
        assertTrue(Bedtime.shouldBuzz(onWrist = true, asleep = false))
        assertTrue(Bedtime.shouldBuzz(onWrist = null, asleep = false))
        assertFalse(Bedtime.shouldBuzz(onWrist = false, asleep = false))
        assertFalse(Bedtime.shouldBuzz(onWrist = true, asleep = true))
        assertTrue(Bedtime.isAsleep(1000, 4600))
        assertFalse(Bedtime.isAsleep(0, 4600))
        // The end of that sleep was never heard of
        assertFalse(Bedtime.isAsleep(1000, 1000 + 40 * 3600))
    }
}
