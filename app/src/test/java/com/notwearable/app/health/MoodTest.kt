package com.notwearable.app.health

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The JSON is what MoodTests (Swift) checks that the iPhone app reads: change both. */
class MoodTest {
    private val log = WellLog()
        .add(WellKind.MOOD, 1000, Mood.GOOD.value, null, 11, MoodReason.FRIENDS)
        .add(WellKind.MOOD, 1010, Mood.BAD.value, null, 12)
    private val goals = WellGoals(2000, 2200, burnKcal = 2400, activeMinutes = 45, phoneTakesMoods = true)

    @Test
    fun messageToTheIphone() {
        val expected = JSONObject(
            """{"t":"well","add":[[11,"m",1000,4,"friends"],[12,"m",1010,2,""]],"del":[],"goal":{"w":2000,"f":2200,"e":2400,"a":45}}"""
        )
        assertTrue(expected.similar(log.batch(goals).toJson()))
    }

    @Test
    fun moodsWaitForAnIphoneThatReadsThem() {
        val old = goals.copy(phoneTakesMoods = false)
        val mixed = log.add(WellKind.WATER, 1020, 250, null, 13)
        assertEquals(listOf(13L), mixed.batch(old).adds.map { it.id })
        assertEquals(listOf(11L, 12L, 13L), mixed.batch(goals).adds.map { it.id })
    }

    @Test
    fun keptOnTheWatch() {
        assertEquals(log, WellLog.parse(log.toJson().toString()))
    }
}
