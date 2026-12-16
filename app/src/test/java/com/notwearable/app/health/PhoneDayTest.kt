package com.notwearable.app.health

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate

class PhoneDayTest {
    private val today = LocalDate.of(2025, 12, 10)

    /** The same as in HealthCountsTests.swift: change both. */
    private val sent = PhoneDay.parse(JSONObject("""{"day":"2025-12-10","floors":2,"m":610,"steps":800,"t":"day"}"""))

    @Test
    fun addsWhatOnlyTheIPhoneCounted() {
        val day = HealthSummary(steps = 11_000, distanceM = 8000.0, floors = 5).plus(sent, today)
        assertEquals(11_800, day.steps)
        assertEquals(8610.0, day.distanceM, 0.01)
        assertEquals(7, day.floors)
        assertEquals(800, day.phoneSteps)
    }

    @Test
    fun startsOverWithTheDay() {
        val own = HealthSummary(steps = 40)
        assertEquals(own, own.plus(sent, today.plusDays(1)))
        assertEquals(own, own.plus(null, today))
    }

    @Test
    fun keepsIt() = assertEquals(sent, PhoneDay.parse(JSONObject(sent.toJson().toString())))
}
