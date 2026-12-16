package com.notwearable.app.health

import androidx.health.services.client.data.ExerciseType
import com.notwearable.app.health.HealthAlerts.Availability
import com.notwearable.app.health.HealthAlerts.Direction
import com.notwearable.app.health.HealthAlerts.Exercise
import com.notwearable.app.health.HealthAlerts.Feature
import com.notwearable.app.health.HealthAlerts.Hours
import com.notwearable.app.health.HealthAlerts.Situation
import com.notwearable.app.workout.Sport
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneOffset

class HealthAlertsTest {
    /** Midnight UTC; the tests run in UTC. */
    private val day = 1_765_324_800L
    private val noon = day + 12 * 3600
    private val min = 60L
    private val utc = ZoneOffset.UTC

    private fun situation(now: Long = noon, change: (Situation) -> Situation = { it }) = change(
        Situation(now, onWrist = true, charging = false, asleep = false, doNotDisturb = false, usingAndroid = false, recording = true)
    )

    private fun hr(time: Long, bpm: Int) = HealthRecord(HealthType.HEART_RATE, time, time, bpm.toDouble())
    private fun steps(start: Long, end: Long, count: Int) = HealthRecord(HealthType.STEPS, start, end, count.toDouble())

    private val limits = HealthAlerts.HeartRateLimits(high = 120, low = 40)

    /** Four readings above 120, the newest 2 minutes before [now]. */
    private fun highRun(now: Long = noon) = listOf(
        hr(now - 11 * min, 130), hr(now - 8 * min, 128), hr(now - 5 * min, 131), hr(now - 2 * min, 127)
    )

    private fun heartRate(
        readings: List<HealthRecord> = highRun(),
        sit: Situation = situation(),
        exercise: Exercise = Exercise(),
        steps: List<HealthRecord> = emptyList(),
        sleeps: List<HealthRecord> = emptyList(),
        lastAlertAt: Long = 0,
        limits: HealthAlerts.HeartRateLimits = this.limits
    ) = HealthAlerts.heartRateAlert(limits, sit, exercise, readings, steps, sleeps, lastAlertAt)

    @Test
    fun inactivityWeekdaysUseWatchTimeAndOvernightHoursBelongToTheStartDay() {
        fun at(iso: String) = java.time.Instant.parse(iso).epochSecond
        val monday = 1
        val mondayNight = Hours(22, 6, monday)
        val mondayNoon = at("2026-12-14T12:00:00Z")
        val mondayLate = at("2026-12-14T23:45:00Z")
        val tuesdayEarly = at("2026-12-15T00:45:00Z")
        assertTrue(Hours(0, 0, monday).contains(mondayNoon, utc))
        assertFalse(Hours(9, 18, monday).contains(mondayNoon, ZoneOffset.ofHours(-5)))
        assertFalse(Hours(0, 0, monday).contains(tuesdayEarly, utc))
        assertTrue(Hours(0, 0).contains(tuesdayEarly, utc))
        assertFalse(Hours(0, 0, 0).contains(mondayNoon, utc))
        assertTrue(mondayNight.contains(mondayLate, utc))
        assertTrue(mondayNight.contains(tuesdayEarly, utc))
        assertFalse(mondayNight.contains(at("2026-12-15T06:00:00Z"), utc))
        assertTrue(HealthAlerts.timeToMove(mondayNight, utc, situation(tuesdayEarly), Exercise(),
            emptyList(), 0, tuesdayEarly))
        assertFalse(HealthAlerts.timeToMove(Hours(22, 6, 2), utc, situation(tuesdayEarly), Exercise(),
            emptyList(), 0, tuesdayEarly))
    }

    // Heart rate

    @Test
    fun highHeartRateWhileResting() {
        val alert = heartRate()!!
        assertEquals(Direction.ABOVE, alert.direction)
        assertEquals(noon - 11 * min, alert.from)
        assertEquals(noon - 2 * min, alert.to)
        assertEquals("Your heart rate was above 120 while you seemed to be resting", alert.text)
    }

    @Test
    fun oneOrTwoReadingsAreNotEnough() {
        assertNull(heartRate(highRun().takeLast(1)))
        assertNull(heartRate(highRun().takeLast(2)))
    }

    @Test
    fun readingsMustSpanSomeMinutes() {
        val close = listOf(hr(noon - 4 * min, 130), hr(noon - 3 * min, 130), hr(noon - 2 * min, 130), hr(noon - 1 * min, 130))
        assertNull(heartRate(close))
    }

    @Test
    fun aReadingBackBelowTheLimitEndsTheStretch() {
        val readings = listOf(hr(noon - 11 * min, 130), hr(noon - 8 * min, 130), hr(noon - 5 * min, 100), hr(noon - 2 * min, 130))
        assertNull(heartRate(readings))
    }

    @Test
    fun readingsFarApartAreNotOneStretch() {
        val readings = listOf(hr(noon - 29 * min, 130), hr(noon - 16 * min, 130), hr(noon - 3 * min, 130))
        assertNull(heartRate(readings))
    }

    @Test
    fun noiseIsIgnored() {
        val readings = highRun() + hr(noon - 1 * min, 250) + hr(noon - 1 * min + 1, 0)
        // The implausible newest readings are dropped, the stretch before them still counts
        assertNotNull(heartRate(readings))
    }

    @Test
    fun lowHeartRateWhileResting() {
        val readings = listOf(hr(noon - 11 * min, 38), hr(noon - 8 * min, 37), hr(noon - 5 * min, 39), hr(noon - 2 * min, 38))
        val alert = heartRate(readings)!!
        assertEquals(Direction.BELOW, alert.direction)
        assertEquals("Your heart rate was below 40 while you seemed to be resting", alert.text)
        assertNull(heartRate(readings, limits = HealthAlerts.HeartRateLimits(120, null)))
    }

    // Late and repeated batches

    @Test
    fun anOldBatchIsIgnored() {
        // Delivered late: measured 40 minutes ago, at 'now' it says nothing
        assertNull(heartRate(highRun(noon - 40 * min)))
        // Newest reading 20 minutes old: still old news
        assertNull(heartRate(highRun(noon - 18 * min)))
    }

    @Test
    fun deliveryOrderAndRepeatsDontMatter() {
        val readings = highRun()
        val shuffled = (readings.reversed() + readings + readings.take(2)).shuffled(kotlin.random.Random(1))
        assertEquals(heartRate(readings), heartRate(shuffled))
        assertNotNull(heartRate(shuffled))
    }

    @Test
    fun theSameBatchTwiceAlertsOnce() {
        val readings = highRun()
        val first = heartRate(readings)!!
        val again = heartRate(readings + readings, sit = situation(noon + 1 * min), lastAlertAt = noon)
        assertNull(again)
        assertNotNull(first)
    }

    @Test
    fun atMostOneAnHour() {
        val now = noon + 3 * 3600
        assertNull(heartRate(highRun(now), sit = situation(now), lastAlertAt = now - 59 * min))
        assertNotNull(heartRate(highRun(now), sit = situation(now), lastAlertAt = now - 60 * min))
        // A clock set back doesn't silence the alert for good
        assertNotNull(heartRate(highRun(now), sit = situation(now), lastAlertAt = now + 5 * 3600))
    }

    @Test
    fun aLateStepsBatchCanStillCancelIt() {
        // Walking during the stretch, delivered after the heart rates
        assertNull(heartRate(steps = listOf(steps(noon - 9 * min, noon - 6 * min, 300))))
    }

    // Resting

    @Test
    fun stepsBeforeTheStretchCountAsNotResting() {
        assertNull(heartRate(steps = listOf(steps(noon - 17 * min, noon - 13 * min, 200))))
        // Long before, it was resting
        assertNotNull(heartRate(steps = listOf(steps(noon - 30 * min, noon - 25 * min, 200))))
    }

    @Test
    fun aFewStepsStillCountAsResting() {
        assertNotNull(heartRate(steps = listOf(steps(noon - 7 * min, noon - 6 * min, 10))))
    }

    @Test
    fun notDuringOrSoonAfterExercise() {
        assertNull(heartRate(exercise = Exercise(activeSince = noon - 20 * min)))
        assertNull(heartRate(exercise = Exercise(lastEnd = noon - 30 * min)))
        assertNull(heartRate(exercise = Exercise(lastEnd = noon - 11 * min - 29 * min)))
        assertNotNull(heartRate(exercise = Exercise(lastEnd = noon - 11 * min - 31 * min)))
    }

    @Test
    fun notAfterSleep() {
        val slept = listOf(HealthRecord(HealthType.SLEEP, noon - 9 * 3600, noon - 15 * min, 1.0))
        assertNull(heartRate(sleeps = slept))
        val earlier = listOf(HealthRecord(HealthType.SLEEP, noon - 10 * 3600, noon - 3 * 3600, 1.0))
        assertNotNull(heartRate(sleeps = earlier))
    }

    @Test
    fun silencedWhenTheWatchIsNotWornOrBusy() {
        assertNull(heartRate(sit = situation { it.copy(onWrist = false) }))
        assertNull(heartRate(sit = situation { it.copy(asleep = true) }))
        assertNull(heartRate(sit = situation { it.copy(doNotDisturb = true) }))
        assertNull(heartRate(sit = situation { it.copy(usingAndroid = true) }))
        assertNull(heartRate(sit = situation { it.copy(recording = false) }))
        assertNull(heartRate(sit = situation { it.copy(charging = true) }))
        // Can't tell: the readings themselves show it was worn
        assertNotNull(heartRate(sit = situation { it.copy(onWrist = null) }))
    }

    // Time to move

    private fun move(
        now: Long = noon,
        sit: Situation = situation(now),
        exercise: Exercise = Exercise(),
        steps: List<HealthRecord> = emptyList(),
        quietSince: Long = day,
        dataAt: Long = now,
        hours: Hours = Hours(9, 18)
    ) = HealthAlerts.timeToMove(hours, utc, sit, exercise, steps, quietSince, dataAt)

    @Test
    fun buzzesWhenThereWereNoSteps() {
        assertTrue(move())
    }

    @Test
    fun enoughStepsCountAsMoving() {
        assertFalse(move(steps = listOf(steps(noon - 30 * min, noon - 25 * min, 100))))
        assertTrue(move(steps = listOf(steps(noon - 30 * min, noon - 25 * min, 99))))
    }

    @Test
    fun anIntervalOnlyCountsForTheTimeInsideTheWindow() {
        // Window starts 50 minutes ago. 100 steps over 20 minutes, half of it before that
        val partly = steps(noon - 60 * min, noon - 40 * min, 100)
        assertTrue(move(steps = listOf(partly)))
        assertFalse(move(steps = listOf(partly, steps(noon - 30 * min, noon - 29 * min, 60))))
    }

    @Test
    fun stepsAfterTheWindowEndCountToo() {
        // Walked in the last few minutes: the late-arriving data is used when it is there
        assertFalse(move(steps = listOf(steps(noon - 3 * min, noon - 1 * min, 150))))
    }

    @Test
    fun onlyInTheChosenHours() {
        assertFalse(move(now = day + 20 * 3600))
        // The clock starts when the hours do: at 9:30 the window began before 9
        assertFalse(move(now = day + 9 * 3600 + 30 * min, quietSince = day))
        assertTrue(move(now = day + 9 * 3600 + 50 * min, quietSince = day))
        assertTrue(move(now = noon, hours = Hours(22, 14)))
        assertFalse(move(now = day + 15 * 3600, hours = Hours(22, 14)))
        assertTrue(move(now = day + 3 * 3600, hours = Hours(22, 6), quietSince = day - 3600))
    }

    @Test
    fun waitsForDataThatHasntArrived() {
        // The last batch came in 20 minutes ago, before the window ended: steps may be missing
        assertFalse(move(dataAt = noon - 20 * min))
        assertTrue(move(dataAt = noon - 5 * min))
        // A late batch full of steps from the window turns it off
        assertFalse(move(dataAt = noon, steps = listOf(steps(noon - 40 * min, noon - 35 * min, 400))))
    }

    @Test
    fun theClockStartsWhenPutOnOrAfterExerciseOrABuzz() {
        assertFalse(move(quietSince = noon - 20 * min))
        assertFalse(move(exercise = Exercise(lastEnd = noon - 30 * min)))
        assertTrue(move(exercise = Exercise(lastEnd = noon - 51 * min)))
        assertFalse(move(exercise = Exercise(activeSince = noon - 10 * min)))
    }

    @Test
    fun theNextBuzzIsFiftyMinutesAfterTheLast() {
        val buzzed = noon
        assertFalse(move(now = buzzed + 49 * min, quietSince = buzzed))
        assertTrue(move(now = buzzed + 50 * min, quietSince = buzzed))
    }

    @Test
    fun noBuzzWhenSilenced() {
        assertFalse(move(sit = situation { it.copy(onWrist = false) }))
        assertFalse(move(sit = situation { it.copy(asleep = true) }))
        assertFalse(move(sit = situation { it.copy(doNotDisturb = true) }))
        assertFalse(move(sit = situation { it.copy(usingAndroid = true) }))
        assertFalse(move(sit = situation { it.copy(recording = false) }))
    }

    // Workout detected

    private fun ask(
        changedAt: Long = noon - 1 * min,
        sit: Situation = situation(),
        busy: Boolean = false,
        askedFor: Long = 0,
        askedAt: Long = 0
    ) = HealthAlerts.askToRecord(sit, changedAt, busy, askedFor, askedAt)

    @Test
    fun asksWhenExerciseJustBegan() {
        assertTrue(ask())
    }

    @Test
    fun doesntAskAboutOldNews() {
        assertTrue(ask(changedAt = noon - 5 * min))
        assertFalse(ask(changedAt = noon - 6 * min))
        assertFalse(ask(changedAt = noon + 5 * min))
    }

    @Test
    fun asksOnceForOneStretchOfExercise() {
        assertFalse(ask(changedAt = noon - 1 * min, askedFor = noon - 1 * min, askedAt = noon - 30))
        // Another stretch soon after: not again yet
        assertFalse(ask(askedFor = noon - 20 * min, askedAt = noon - 20 * min))
        assertTrue(ask(askedFor = noon - 40 * min, askedAt = noon - 31 * min))
    }

    @Test
    fun doesntAskWhenAWorkoutIsBeingRecorded() {
        assertFalse(ask(busy = true))
    }

    @Test
    fun doesntAskWhenSilenced() {
        assertFalse(ask(sit = situation { it.copy(onWrist = false) }))
        assertFalse(ask(sit = situation { it.copy(doNotDisturb = true) }))
        assertFalse(ask(sit = situation { it.copy(usingAndroid = true) }))
        assertFalse(ask(sit = situation { it.copy(recording = false) }))
    }

    @Test
    fun findsTheSport() {
        assertEquals(Sport.RUN, HealthAlerts.sportFor(ExerciseType.RUNNING.id))
        assertEquals(Sport.WALK, HealthAlerts.sportFor(ExerciseType.WALKING.id))
        assertEquals(Sport.YOGA, HealthAlerts.sportFor(ExerciseType.YOGA.id))
        // Not one we have: the Workout app opens on its list instead
        assertNull(HealthAlerts.sportFor(ExerciseType.UNKNOWN.id))
        assertNull(HealthAlerts.sportFor(ExerciseType.WORKOUT.id))
        assertNull(HealthAlerts.sportFor(null))
    }

    // What the watch can do

    @Test
    fun explainsWhatCantBeUsed() {
        val all = HealthAlerts.Support(heartRate = true, steps = true, exercise = true)
        for (feature in Feature.entries) {
            assertEquals(Availability.Ready, HealthAlerts.availability(feature, true, all))
            assertEquals(Availability.NeedsRecording, HealthAlerts.availability(feature, false, all))
            assertEquals(Availability.NeedsRecording, HealthAlerts.availability(feature, true, null))
        }
        val none = HealthAlerts.Support(heartRate = false, steps = false, exercise = false)
        assertTrue(HealthAlerts.availability(Feature.WORKOUT, true, none) is Availability.Unavailable)
        assertTrue(HealthAlerts.availability(Feature.HEART_RATE, true, none) is Availability.Unavailable)
        assertTrue(HealthAlerts.availability(Feature.MOVE, true, none) is Availability.Unavailable)
        assertEquals(Availability.Ready, HealthAlerts.availability(Feature.MOVE, true, none.copy(steps = true)))
    }
}
