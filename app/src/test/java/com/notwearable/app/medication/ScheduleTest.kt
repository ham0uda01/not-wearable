package com.notwearable.app.medication

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

internal val NEW_YORK: ZoneId = ZoneId.of("America/New_York")
internal val LOS_ANGELES: ZoneId = ZoneId.of("America/Los_Angeles")

/** Milliseconds of a time on the clock of a zone. */
internal fun at(text: String, zone: ZoneId = NEW_YORK): Long =
    LocalDateTime.parse(text).atZone(zone).toInstant().toEpochMilli()

internal fun config(vararg times: Int, names: Boolean = false) =
    MedicationConfig(true, names, listOf(Medicine("a", "Name", "1 tablet", times.toList())))

class ScheduleTest {
    @Test
    fun `the next time later today`() {
        val slot = Schedule.next(config(480, 1200), at("2026-06-10T09:00"), NEW_YORK)!!
        assertEquals(at("2026-06-10T20:00"), slot.at)
        assertEquals("a|2026-06-10|1200", slot.key)
    }

    @Test
    fun `after the last time it's tomorrow's first, across midnight`() {
        val slot = Schedule.next(config(480, 1200), at("2026-06-10T23:30"), NEW_YORK)!!
        assertEquals(at("2026-06-11T08:00"), slot.at)
    }

    @Test
    fun `a time just after midnight is the next day's`() {
        val slot = Schedule.next(config(30), at("2026-06-10T23:50"), NEW_YORK)!!
        assertEquals(at("2026-06-11T00:30"), slot.at)
        assertEquals(LocalDate.of(2026, 6, 11), slot.date)
    }

    @Test
    fun `exactly at a time is not after it`() {
        val slot = Schedule.next(config(480), at("2026-06-10T08:00"), NEW_YORK)!!
        assertEquals(at("2026-06-11T08:00"), slot.at)
    }

    @Test
    fun `a time that the clock skips happens when the jump ends`() {
        // 2:30 doesn't exist on 8 March 2026 in New York
        val slot = Schedule.next(config(150), at("2026-03-07T12:00"), NEW_YORK)!!
        assertEquals(LocalDate.of(2026, 3, 8), slot.date)
        assertEquals(at("2026-03-08T03:30"), slot.at)
        assertEquals(at("2026-03-09T02:30"), Schedule.next(config(150), slot.at, NEW_YORK)!!.at)
    }

    @Test
    fun `a time that happens twice is the first of them, and only once`() {
        // 1:30 is there twice on 1 November 2026 in New York
        val first = Schedule.next(config(90), at("2026-11-01T00:00"), NEW_YORK)!!
        assertEquals(1_793_511_000_000L, first.at)
        assertEquals(LocalDate.of(2026, 11, 1), first.date)
        val after = Schedule.next(config(90), first.at, NEW_YORK)!!
        assertEquals(LocalDate.of(2026, 11, 2), after.date)
        assertEquals(at("2026-11-02T01:30"), after.at)
    }

    @Test
    fun `a day with the clock changed is still one slot a day`() {
        val slots = Schedule.between(config(480), at("2026-03-07T00:00"), at("2026-03-10T00:00"), NEW_YORK)
        assertEquals(listOf("2026-03-07", "2026-03-08", "2026-03-09"), slots.map { it.date.toString() })
    }

    @Test
    fun `slots in a range are in order, and the start is left out`() {
        val config = MedicationConfig(
            true, false, listOf(Medicine("a", "", "", listOf(480, 1200)), Medicine("b", "", "", listOf(720)))
        )
        val slots = Schedule.between(config, at("2026-06-10T08:00"), at("2026-06-11T08:00"), NEW_YORK)
        assertEquals(listOf("b|2026-06-10|720", "a|2026-06-10|1200", "a|2026-06-11|480"), slots.map { it.key })
    }

    @Test
    fun `nothing set up, nothing next`() {
        assertNull(Schedule.next(MedicationConfig(true), 0, NEW_YORK))
        assertTrue(Schedule.between(MedicationConfig(true), 0, 10_000_000_000, NEW_YORK).isEmpty())
    }

    @Test
    fun `a slot that is skipped isn't next`() {
        val slot = Schedule.next(config(480), at("2026-06-10T07:00"), NEW_YORK) { it.date == LocalDate.of(2026, 6, 10) }!!
        assertEquals(LocalDate.of(2026, 6, 11), slot.date)
    }
}

class MedicationConfigTest {
    private fun message(on: Boolean, names: Boolean? = null, vararg items: JSONArray): JSONObject =
        JSONObject().put("t", "medcfg").put("on", on).apply { if (names != null) put("names", names) }
            .put("items", JSONArray(items.toList()))

    private fun item(id: String, name: String, dose: String, vararg times: Int) =
        JSONArray().put(id).put(name).put(dose).put(JSONArray(times.toList()))

    @Test
    fun `off, or nothing said, is off with nothing in it`() {
        assertEquals(MedicationConfig(), MedicationConfig.parse(message(false, true, item("a", "N", "1", 480))))
        assertEquals(MedicationConfig(), MedicationConfig.parse(JSONObject().put("t", "medcfg")))
    }

    @Test
    fun `names are off unless the iPhone says they're on`() {
        assertFalse(MedicationConfig.parse(message(true, null, item("a", "N", "1", 480))).showNames)
        assertTrue(MedicationConfig.parse(message(true, true, item("a", "N", "1", 480))).showNames)
    }

    @Test
    fun `reads the medicines`() {
        val parsed = MedicationConfig.parse(message(true, false, item("a", " Name ", "5 mg", 1200, 480, 480)))
        assertEquals(listOf(Medicine("a", "Name", "5 mg", listOf(480, 1200))), parsed.medicines)
    }

    @Test
    fun `leaves out what makes no sense`() {
        val parsed = MedicationConfig.parse(
            message(
                true, false, item("", "No id", "", 480), item("b", "No times", ""), item("c", "Bad time", "", 1440, -1),
                item("d|e", "Good", "", 0, 1439), item("d|e", "Twice", "", 60)
            )
        )
        // "|" is replaced, so a key can be taken apart; the first with an id is the one kept
        assertEquals(listOf(Medicine("d_e", "Good", "", listOf(0, 1439))), parsed.medicines)
    }

    @Test
    fun `survives being saved`() {
        val original = config(480, 1200, names = true)
        assertEquals(original, MedicationConfig.parse(original.toJson()))
    }
}
