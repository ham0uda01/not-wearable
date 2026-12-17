package com.notwearable.app.health

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HealthMeasurementTest {
    @Test
    fun automaticIsTheDefaultAndDoesNotStartTheSensor() {
        val defaults = HealthMeasurement()
        assertEquals(HeartRateMode.AUTOMATIC, defaults.mode)
        assertFalse(defaults.usesSensor)
        assertTrue(defaults.stepsDistance && defaults.floors && defaults.heartRate && defaults.sleep)
        val continuous = defaults.copy(mode = HeartRateMode.CONTINUOUS)
        assertTrue(continuous.usesSensor)
        assertFalse(continuous.copy(heartRate = false).usesSensor)
    }

    @Test
    fun timedModesStartNowThenFollowTheirIntervalWithoutCatchingUp() {
        val start = 120_000L
        val timed = mapOf(HeartRateMode.EVERY_5 to 5, HeartRateMode.EVERY_10 to 10, HeartRateMode.EVERY_30 to 30)
        for ((mode, minutes) in timed) {
            val due = start + minutes * 60_000
            assertEquals(start, HeartRateSchedule.nextAt(mode, null, start))
            assertEquals(due, HeartRateSchedule.nextAt(mode, start, start + HeartRateSchedule.READING_MS))
            assertEquals(due + 20_000L, HeartRateSchedule.nextAt(mode, start, due + 20_000))
            assertTrue(mode.intervalMs!! > HealthThinning.HEART_RATE_SPACING_S * 1_000)
        }
        assertEquals(start, HeartRateSchedule.nextAt(HeartRateMode.CONTINUOUS, start - 1L, start))
        assertTrue(HeartRateSchedule.READING_MS < HealthThinning.HEART_RATE_SPACING_S * 1_000)
    }

    @Test
    fun pausesOffWristOnTheChargerInBatterySaverAndDuringAWorkout() {
        assertNull(HeartRateSchedule.pause(true, charging = false, batterySaver = false, workout = false))
        assertEquals(HeartRateSchedule.Pause.OFF_WRIST, HeartRateSchedule.pause(false, false, false, false))
        assertEquals(HeartRateSchedule.Pause.WRIST_UNKNOWN, HeartRateSchedule.pause(null, false, false, false))
        assertEquals(HeartRateSchedule.Pause.CHARGING, HeartRateSchedule.pause(true, true, false, false))
        assertEquals(HeartRateSchedule.Pause.BATTERY_SAVER, HeartRateSchedule.pause(true, false, true, false))
        assertEquals(HeartRateSchedule.Pause.WORKOUT, HeartRateSchedule.pause(true, false, false, true))
    }

    @Test
    fun readsSparseEditsAndRejectsWrongWireTypes() {
        val current = HealthMeasurement()
        fun edit(field: String, value: Any): HealthMeasurement? {
            val json = JSONObject().put("field", field).put("value", value)
            return current.edit(json.getString("field"), json.opt("value"))
        }
        assertEquals(current.copy(mode = HeartRateMode.EVERY_10), edit("mode", "10"))
        assertEquals(current.copy(stepsDistance = false), edit("stepsDistance", false))
        assertEquals(current.copy(floors = false), edit("floors", false))
        assertEquals(current.copy(heartRate = false), edit("heartRate", false))
        assertEquals(current.copy(sleep = false), edit("sleep", false))
        assertNull(edit("mode", 10))
        assertNull(edit("mode", "future"))
        assertNull(edit("stepsDistance", "false"))
        assertNull(edit("samsungHeartRate", false))
    }
}
