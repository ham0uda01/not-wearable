package com.notwearable.app.health

import com.notwearable.app.workout.Sport
import java.time.DayOfWeek
import java.time.Instant
import java.time.ZoneId

/**
 * When the health alerts speak up: heart rate, time to move, and a workout that wasn't started.
 * Everything here is a plain function of its inputs, so it can be tested; [HealthAlertRunner]
 * gathers the inputs and shows the notifications.
 *
 * What Health Services gives us, and so what these rules can and can't do:
 * - Data arrives in batches, minutes after it was measured, so every rule judges by the time
 *   a measurement was taken, never by when it arrived. A batch of old readings changes nothing.
 * - Nothing is measured on purpose for the alerts. Heart rate comes whenever the watch measures
 *   it anyway, so how soon an alert can come depends on that, and on the batching.
 * - Whether the watch tells exercise from rest, and which sport, depends on the watch.
 */
object HealthAlerts {

    // Heart rate

    /** Readings older than this are ignored. */
    const val HR_LOOKBACK_S = 30 * 60L
    /** The newest reading of a run must be this recent, or it is old news. */
    const val HR_NEWEST_MAX_AGE_S = 15 * 60L
    /** Several readings, not one. */
    const val HR_MIN_READINGS = 3
    /** ... spread over at least this long. */
    const val HR_MIN_SPAN_S = 5 * 60L
    /** Two readings further apart than this aren't the same stretch. */
    const val HR_MAX_GAP_S = 12 * 60L
    /** No steps for this long before the stretch began. */
    const val HR_REST_BEFORE_S = 10 * 60L
    /** A few steps (getting up for water) still count as resting. */
    const val HR_REST_STEPS = 15.0
    /** After a workout the heart rate stays up for a while. */
    const val HR_AFTER_EXERCISE_S = 30 * 60L
    /** Waking up isn't resting either. */
    const val HR_AFTER_SLEEP_S = 10 * 60L
    /** At most one heart rate alert an hour. */
    const val HR_ALERT_GAP_S = 60 * 60L
    /** Readings outside this are sensor noise, not a heart rate. */
    val HR_PLAUSIBLE = 30..230

    // Time to move

    /** How long without enough steps. The newest [MOVE_LAG_S] of it is left out, see below. */
    const val MOVE_WINDOW_S = 45 * 60L
    /** Steps arrive late, so the judged time ends this long ago. With the window, "about 50 minutes". */
    const val MOVE_LAG_S = 5 * 60L
    /** This many steps in the window means you moved. */
    const val MOVE_STEPS = 100.0

    // Workout detected

    /** An exercise state reported later than this has probably ended. */
    const val WORKOUT_MAX_AGE_S = 5 * 60L
    /** Don't ask again this soon, also not for another stretch of exercise. */
    const val WORKOUT_ASK_GAP_S = 30 * 60L

    enum class Direction { ABOVE, BELOW }

    /** Where the heart rate alert applies. [low] is null when that half is off. */
    data class HeartRateLimits(val high: Int, val low: Int?)

    data class HeartRateAlert(val direction: Direction, val limit: Int, val from: Long, val to: Long) {
        /** Worded as information, not as advice. */
        val text: String
            get() = "Your heart rate was ${if (direction == Direction.ABOVE) "above" else "below"} " +
                "$limit while you seemed to be resting"
    }

    /** What the watch is doing right now; the same for all three alerts. */
    data class Situation(
        val now: Long,
        /** Null when the watch can't tell. */
        val onWrist: Boolean?,
        val charging: Boolean,
        val asleep: Boolean,
        val doNotDisturb: Boolean,
        /** Switched to an Android phone. */
        val usingAndroid: Boolean,
        /** Health recording is on. */
        val recording: Boolean
    ) {
        /** No alert at all, whatever the numbers say. */
        val silenced: Boolean
            get() = !recording || usingAndroid || doNotDisturb || asleep || charging || onWrist == false
    }

    /**
     * Exercise as far as the watch has told us, in seconds since 1970: [activeSince] is when
     * exercise began and 0 when none is going on; [lastEnd] is when the latest ended, or 0.
     * A workout recorded in Not Wearable counts too.
     */
    data class Exercise(val activeSince: Long = 0, val lastEnd: Long = 0) {
        val active get() = activeSince != 0L
    }

    /**
     * An alert for a heart rate that stayed above the high limit, or below the low one, over
     * several readings while resting; or null.
     *
     * [heartRates], [steps] and [sleeps] are stored records (any order, repeats are fine);
     * [lastAlertAt] is when the last heart rate alert was shown, or 0.
     */
    fun heartRateAlert(
        limits: HeartRateLimits,
        situation: Situation,
        exercise: Exercise,
        heartRates: List<HealthRecord>,
        steps: List<HealthRecord>,
        sleeps: List<HealthRecord>,
        lastAlertAt: Long
    ): HeartRateAlert? {
        val now = situation.now
        if (situation.silenced || exercise.active) return null
        if (lastAlertAt != 0L && now - lastAlertAt in 0 until HR_ALERT_GAP_S) return null

        val readings = heartRates
            .filter { it.type == HealthType.HEART_RATE && it.start in (now - HR_LOOKBACK_S)..now }
            .filter { it.value.toInt() in HR_PLAUSIBLE }
            .distinctBy { it.start }
            .sortedBy { it.start }

        for ((direction, limit) in listOfNotNull(
            Direction.ABOVE to limits.high,
            limits.low?.let { Direction.BELOW to it }
        )) {
            val run = trailingRun(readings) {
                if (direction == Direction.ABOVE) it.value > limit else it.value < limit
            }
            if (run.size < HR_MIN_READINGS) continue
            val from = run.first().start
            val to = run.last().start
            if (to - from < HR_MIN_SPAN_S || now - to > HR_NEWEST_MAX_AGE_S) continue
            if (exercise.lastEnd > from - HR_AFTER_EXERCISE_S) continue
            if (stepsBetween(steps, from - HR_REST_BEFORE_S, now) > HR_REST_STEPS) continue
            if (sleeps.any { it.start <= to && it.end + HR_AFTER_SLEEP_S >= from }) continue
            return HeartRateAlert(direction, limit, from, to)
        }
        return null
    }

    /** The newest readings in a row that all match, close enough together to be one stretch. */
    private fun trailingRun(sorted: List<HealthRecord>, matches: (HealthRecord) -> Boolean): List<HealthRecord> {
        val run = ArrayList<HealthRecord>()
        for (reading in sorted.asReversed()) {
            if (!matches(reading)) break
            if (run.isNotEmpty() && run.last().start - reading.start > HR_MAX_GAP_S) break
            run.add(reading)
        }
        return run.asReversed()
    }

    /**
     * Steps taken between the two times. An interval that only partly lies inside counts for the
     * part that does, as if the steps were spread evenly.
     */
    fun stepsBetween(steps: List<HealthRecord>, from: Long, to: Long): Double =
        steps.asSequence()
            .filter { it.type == HealthType.STEPS && it.value > 0 }
            .distinctBy { it.start to it.end }
            .sumOf { record ->
                val length = (record.end - record.start).coerceAtLeast(1)
                val overlap = (minOf(record.end, to) - maxOf(record.start, from)).coerceAtLeast(0)
                // A zero-length interval is a point: all or nothing
                if (record.end <= record.start) {
                    if (record.start in from..to) record.value else 0.0
                } else record.value * overlap / length
            }

    // Time to move

    /** Hours of the day (0-23) the alert may speak in; from == to means all day. */
    data class Hours(val from: Int, val to: Int, val days: Int = 127) {
        fun contains(time: Long, zone: ZoneId): Boolean {
            val local = Instant.ofEpochSecond(time).atZone(zone)
            val hour = local.hour
            val active = from == to || if (from < to) hour in from until to else hour >= from || hour < to
            // Overnight hours belong to the day on which the scheduled window begins.
            val day = if (from > to && hour < to) local.minusDays(1).dayOfWeek else local.dayOfWeek
            return active && includes(day)
        }

        fun includes(day: DayOfWeek): Boolean = days and (1 shl day.ordinal) != 0
    }

    /**
     * Whether to buzz because there haven't been enough steps for about 50 minutes.
     *
     * [quietSince] is when the clock may start: the latest of being put on, the end of exercise
     * or sleep, and the last buzz. [dataAt] is when data last arrived, since steps that haven't
     * been delivered yet would look like none. The window ends [MOVE_LAG_S] ago; unless data
     * arrived after that, nothing can be said.
     */
    fun timeToMove(
        hours: Hours,
        zone: ZoneId,
        situation: Situation,
        exercise: Exercise,
        steps: List<HealthRecord>,
        quietSince: Long,
        dataAt: Long
    ): Boolean {
        val now = situation.now
        if (situation.silenced || exercise.active) return false
        val windowEnd = now - MOVE_LAG_S
        val windowStart = windowEnd - MOVE_WINDOW_S
        if (windowStart < quietSince || windowStart < exercise.lastEnd) return false
        if (dataAt < windowEnd) return false
        if (!hours.contains(windowStart, zone) || !hours.contains(now, zone)) return false
        return stepsBetween(steps, windowStart, now) < MOVE_STEPS
    }

    // Workout detected

    /**
     * Whether to ask "Start recording?". [changedAt] is when the watch says exercise began, not
     * when it told us. [busy]: a workout is recorded here, another app records one, or we can't
     * tell. [lastAskedFor] is the [changedAt] we last asked about and [lastAskedAt] when, or 0.
     */
    fun askToRecord(
        situation: Situation,
        changedAt: Long,
        busy: Boolean,
        lastAskedFor: Long,
        lastAskedAt: Long
    ): Boolean {
        val now = situation.now
        if (situation.silenced || busy) return false
        if (now - changedAt > WORKOUT_MAX_AGE_S || changedAt - now > 60) return false
        if (changedAt == lastAskedFor) return false
        if (lastAskedAt != 0L && now - lastAskedAt in 0 until WORKOUT_ASK_GAP_S) return false
        return true
    }

    /** The sport in the Workout app for what the watch noticed, or null when it isn't one we have. */
    fun sportFor(exerciseTypeId: Int?): Sport? {
        if (exerciseTypeId == null) return null
        return Sport.entries.firstOrNull { it.type.id == exerciseTypeId && it != Sport.OTHER }
    }

    // What this watch can do

    /** What the watch said it can report, saved when recording was set up; null if never. */
    data class Support(val heartRate: Boolean, val steps: Boolean, val exercise: Boolean)

    enum class Feature { HEART_RATE, MOVE, WORKOUT }

    sealed interface Availability {
        data object Ready : Availability
        /** Health recording is off. */
        data object NeedsRecording : Availability
        /** Why this can't work on this watch or yet. */
        data class Unavailable(val reason: String) : Availability
    }

    fun availability(feature: Feature, recording: Boolean, support: Support?): Availability {
        if (!recording || support == null) return Availability.NeedsRecording
        return when (feature) {
            Feature.HEART_RATE ->
                if (support.heartRate) Availability.Ready
                else Availability.Unavailable("Needs the heart rate permission, under Health")
            Feature.MOVE ->
                if (support.steps) Availability.Ready
                else Availability.Unavailable("Needs the activity permission, under Health")
            Feature.WORKOUT ->
                if (support.exercise) Availability.Ready
                else Availability.Unavailable("This watch doesn't tell when you start exercising")
        }
    }
}
