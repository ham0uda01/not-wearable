package com.notwearable.app.health

import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime

/**
 * When to remind about bedtime: at [minute] minutes after midnight, local time, on [days].
 * Plain logic, so it can be tested; BedtimeAlarm.kt does the Android part.
 */
data class Bedtime(
    val enabled: Boolean = false,
    val minute: Int = DEFAULT_MINUTE,
    val days: Set<DayOfWeek> = DayOfWeek.entries.toSet()
) {
    /**
     * The next time after [now], in seconds since 1970, or null when it is off. [firedDay] is the
     * day ([dayOf]) already reminded for, which is left out, so a clock set back doesn't repeat it.
     */
    fun next(now: Long, zone: ZoneId, firedDay: Long? = null): Long? {
        if (!enabled || days.isEmpty()) return null
        val today = Instant.ofEpochSecond(now).atZone(zone).toLocalDate()
        val time = LocalTime.of(minute / 60, minute % 60)
        return (0L..8L).asSequence().map { today.plusDays(it) }
            .filter { it.dayOfWeek in days && it.toEpochDay() != firedDay }
            // A time that the clocks skip over is moved forward
            .map { ZonedDateTime.of(it, time, zone).toEpochSecond() }
            .firstOrNull { it > now }
    }

    companion object {
        const val DEFAULT_MINUTE = 22 * 60 + 30

        /** Later than this, the moment has passed and the watch stays still. */
        const val LATE_S = 15 * 60L

        /** Longer asleep than this is not believed: the end of that sleep was missed. */
        private const val LONGEST_SLEEP_S = 18 * 3600L

        fun dayOf(at: Long, zone: ZoneId): Long =
            Instant.ofEpochSecond(at).atZone(zone).toLocalDate().toEpochDay()

        /** Is the alarm set for [at] still to be acted on at [now]? */
        fun isDue(at: Long, now: Long, zone: ZoneId, firedDay: Long?): Boolean =
            at > 0 && now - at in -60..LATE_S && dayOf(at, zone) != firedDay

        /** [since] is when the watch saw sleep start, or 0. */
        fun isAsleep(since: Long, now: Long): Boolean = since > 0 && now - since in 0..LONGEST_SLEEP_S

        /** [onWrist] is null when the watch can't tell, which is no reason to stay still. */
        fun shouldBuzz(onWrist: Boolean?, asleep: Boolean): Boolean = onWrist != false && !asleep
    }
}
