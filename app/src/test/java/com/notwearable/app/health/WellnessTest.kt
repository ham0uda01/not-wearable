package com.notwearable.app.health

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.Locale

/** The JSON is what WellnessTests (Swift) checks that the iPhone app reads and answers: change both. */
class WellnessTest {
    private val zone = ZoneId.of("Asia/Dubai")
    private fun at(day: Int, hour: Int, minute: Int = 0) =
        ZonedDateTime.of(2025, 3, day, hour, minute, 0, 0, zone).toEpochSecond()

    private val day = Day.of(at(10, 12), zone)
    private val goals = WellGoals(2000, 2200)

    private fun WellLog.water(at: Long, ml: Int = 250, now: Long = at * 1000) =
        add(WellKind.WATER, at, ml, null, now)

    @Test
    fun daysFollowTheLocalCalendar() {
        // 23:30 and 00:30 are a day apart, though in UTC they are on the same day
        assertEquals(at(11, 0), day.end)
        assertEquals(at(10, 0), day.start)
        assertTrue(at(10, 23, 30) in day)
        assertFalse(at(11, 0, 30) in day)
        assertFalse(at(9, 23, 59) in day)
    }

    @Test
    fun daysAcrossAClockChange() {
        val newYork = ZoneId.of("America/New_York")
        val spring = ZonedDateTime.of(2025, 3, 9, 12, 0, 0, 0, newYork).toEpochSecond()
        assertEquals(23 * 3600L, Day.of(spring, newYork).let { it.end - it.start })
    }

    @Test
    fun totals() {
        val log = WellLog()
            .water(at(10, 8)).water(at(10, 13), 330).water(at(9, 22)).water(at(11, 0, 5))
            .add(WellKind.FOOD, at(10, 9), 400, Meal.BREAKFAST, 5)
        assertEquals(580, log.total(WellKind.WATER, day))
        assertEquals(400, log.total(WellKind.FOOD, day))
        assertEquals(0, log.total(WellKind.BREATH, day))
    }

    @Test
    fun idsOnlyGoUp() {
        // Two at the same millisecond, and one with the clock gone back
        val log = WellLog().water(1, now = 5000).water(2, now = 5000).water(3, now = 100)
        assertEquals(listOf(5000L, 5001L, 5002L), log.entries.map { it.id })
        assertEquals(5002L, log.lastId)
        // Also after everything was undone and let go of
        val empty = log.copy(entries = emptyList())
        assertEquals(5003L, empty.water(4, now = 10).entries.single().id)
    }

    @Test
    fun undoTakesBackTheLastOfTheDay() {
        val log = WellLog().water(at(10, 8)).water(at(10, 9), 330).water(at(9, 20), 500)
        val (after, taken) = log.undo(WellKind.WATER, day)!!
        assertEquals(330, taken.value)
        assertEquals(250, after.total(WellKind.WATER, day))
        // Yesterday's glass is not today's to take back
        val (again, _) = after.undo(WellKind.WATER, day)!!
        assertNull(again.undo(WellKind.WATER, day))
        assertNull(WellLog().undo(WellKind.FOOD, day))
    }

    @Test
    fun undoOfSomethingNeverSentLeavesNoTrace() {
        val (after, _) = WellLog().water(at(10, 8)).undo(WellKind.WATER, day)!!
        assertTrue(after.entries.isEmpty())
        assertTrue(after.batch(goals).isEmpty)
    }

    @Test
    fun undoOfSomethingSentIsToldToTheIphoneUntilItAnswers() {
        val log = WellLog().water(at(10, 8))
        val id = log.entries.single().id
        val sent = log.markSent(listOf(id))
        val (undone, _) = sent.undo(WellKind.WATER, day)!!
        assertEquals(0, undone.total(WellKind.WATER, day))
        // Not counted, not sent as an entry, but its removal is
        assertEquals(emptyList<WellEntry>(), undone.waiting())
        assertEquals(listOf(id), undone.batch(goals).removals)
        // The answer about the entry itself, arriving late, doesn't end the removal
        val late = undone.acknowledge(listOf(id), emptyList())
        assertEquals(listOf(id), late.removals())
        // Resent while there is no answer; not while it is on its way
        assertEquals(listOf(id), late.batch(goals).removals)
        assertTrue(late.batch(goals, removalsInFlight = setOf(id)).isEmpty)
        // Removed
        assertTrue(late.acknowledge(emptyList(), listOf(id)).entries.isEmpty())
    }

    @Test
    fun undoAfterTheIphoneConfirmedAlsoRemovesIt() {
        val log = WellLog().water(at(10, 8))
        val id = log.entries.single().id
        val confirmed = log.markSent(listOf(id)).acknowledge(listOf(id), emptyList())
        assertTrue(confirmed.batch(goals).isEmpty)
        val (undone, _) = confirmed.undo(WellKind.WATER, day)!!
        assertEquals(listOf(id), undone.batch(goals).removals)
    }

    @Test
    fun entriesWaitUntilConfirmed() {
        val log = WellLog().water(at(10, 8)).water(at(10, 9))
        val (first, second) = log.entries.map { it.id }
        assertEquals(listOf(first, second), log.batch(goals).adds.map { it.id })
        // On its way: not sent again over this connection
        assertEquals(listOf(second), log.batch(goals, addsInFlight = setOf(first)).adds.map { it.id })
        // No answer came: still there for the next connection
        assertEquals(2, log.markSent(listOf(first, second)).batch(goals).adds.size)
        // The answer, twice
        val done = log.acknowledge(listOf(first), emptyList()).acknowledge(listOf(first), emptyList())
        assertEquals(listOf(second), done.batch(goals).adds.map { it.id })
        // An answer for something unknown changes nothing
        assertEquals(done, done.acknowledge(listOf(42L), listOf(43L)))
    }

    @Test
    fun oldConfirmedEntriesAreLetGoOfButWaitingOnesAreNot() {
        val log = WellLog().water(at(1, 8)).water(at(2, 8)).water(at(10, 8))
        val oldest = log.entries.first().id
        val pruned = log.acknowledge(listOf(oldest), emptyList()).prune(at(10, 12))
        assertEquals(2, pruned.entries.size)
        // Old but unconfirmed: kept
        assertEquals(3, log.prune(at(10, 12)).entries.size)
    }

    @Test
    fun savedAndRead() {
        val log = WellLog().water(at(10, 8)).add(WellKind.FOOD, at(10, 9), 420, Meal.LUNCH, 7)
            .let { it.markSent(listOf(it.entries[0].id)) }
            .let { it.acknowledge(listOf(it.entries[0].id), emptyList()) }
        val (undone, _) = log.undo(WellKind.WATER, day)!!
        assertEquals(undone, WellLog.parse(undone.toJson().toString()))
        assertEquals(WellLog(), WellLog.parse(null))
        assertEquals(WellLog(), WellLog.parse("not json"))
        assertEquals(WellLog(), WellLog.parse("""{"last":3,"e":[[1,"x",5,5,"",0]]}""").copy(lastId = 0))
    }

    @Test
    fun messageToTheIphone() {
        val log = WellLog().add(WellKind.WATER, 1000, 250, null, 11)
            .add(WellKind.FOOD, 1010, 520, Meal.DINNER, 12)
            .add(WellKind.BREATH, 1020, 60, null, 13)
        val json = log.batch(WellGoals(2500, 1800)).toJson()
        val expected = JSONObject(
            """{"t":"well","add":[[11,"w",1000,250,""],[12,"f",1010,520,"d"],[13,"b",1020,60,""]],"del":[],"goal":{"w":2500,"f":1800}}"""
        )
        assertTrue(expected.similar(json))
    }

    @Test
    fun answerFromTheIphone() {
        val ack = JSONObject("""{"t":"wellack","add":[1,2],"del":[3]}""")
        assertEquals(listOf(1L, 2L) to listOf(3L), WellLog.parseAck(ack))
        assertEquals(emptyList<Long>() to emptyList<Long>(), WellLog.parseAck(JSONObject("""{"t":"wellack"}""")))
    }

    @Test
    fun volumeUnits() {
        assertEquals("1,250 ml", VolumeUnit.MILLILITRES.format(1250))
        assertEquals("8 fl oz", VolumeUnit.FLUID_OUNCES.format(237))
        assertEquals("8.5 fl oz", VolumeUnit.FLUID_OUNCES.format(251))
        assertEquals(237, VolumeUnit.FLUID_OUNCES.defaultCup)
        assertEquals(VolumeUnit.FLUID_OUNCES, VolumeUnit.ofRegion(Locale.forLanguageTag("en-US")))
        assertEquals(VolumeUnit.MILLILITRES, VolumeUnit.ofRegion(Locale.forLanguageTag("en-GB")))
        assertEquals(VolumeUnit.MILLILITRES, VolumeUnit.ofRegion(Locale.forLanguageTag("ar-AE")))
    }

    @Test
    fun glassSizes() {
        val ml = VolumeUnit.MILLILITRES
        assertEquals(330, ml.nextCup(250, 1))
        assertEquals(200, ml.nextCup(250, -1))
        assertEquals(150, ml.nextCup(150, -1))
        assertEquals(500, ml.nextCup(500, 1))
        // Not one of the sizes: the next one that way
        assertEquals(330, ml.nextCup(300, 1))
        assertEquals(250, ml.nextCup(300, -1))
        assertEquals(355, VolumeUnit.FLUID_OUNCES.nextCup(237, 1))
    }

    @Test
    fun mealByHour() {
        assertEquals(Meal.BREAKFAST, Meal.at(8))
        assertEquals(Meal.LUNCH, Meal.at(13))
        assertEquals(Meal.SNACK, Meal.at(16))
        assertEquals(Meal.DINNER, Meal.at(19))
        assertEquals(Meal.SNACK, Meal.at(2))
    }

    @Test
    fun breathingFollowsTheClock() {
        val pattern = Breathing(cycles = 2, inhale = 4, exhale = 6)
        assertEquals(20_000, pattern.totalMs)
        assertEquals(Breathing.Moment(Breathing.Phase.IN, 0f, 1), pattern.at(0))
        assertEquals(Breathing.Moment(Breathing.Phase.IN, 0.5f, 1), pattern.at(2000))
        assertEquals(Breathing.Moment(Breathing.Phase.OUT, 0f, 1), pattern.at(4000))
        assertEquals(Breathing.Moment(Breathing.Phase.OUT, 0.5f, 2), pattern.at(17000))
        assertEquals(Breathing.Phase.DONE, pattern.at(20_000).phase)
        assertEquals(Breathing.Phase.DONE, pattern.at(99_000).phase)
    }

    @Test
    fun onlyWholeBreathsAreLogged() {
        val pattern = Breathing(cycles = 3)
        assertEquals(0, pattern.seconds(9_999))
        assertEquals(10, pattern.seconds(10_000))
        assertEquals(10, pattern.seconds(19_999))
        assertEquals(30, pattern.seconds(30_000))
        // Late timers don't log more than was planned
        assertEquals(30, pattern.seconds(45_000))
        assertEquals(0, pattern.seconds(-5))
    }
}
