package com.notwearable.app.cycle

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class CycleMathTest {
    private fun day(text: String) = LocalDate.parse(text)
    private var count = 0
    private fun entry(date: String, kind: EntryKind, value: String? = null, time: Long = 0) =
        CycleEntry("e${count++}", day(date), kind, value, time)

    private fun starts(vararg dates: String) = dates.map { entry(it, EntryKind.START) }

    @Test
    fun `periods logged twice within a fortnight are one`() {
        val entries = starts("2026-01-01", "2026-01-04", "2026-01-01", "2026-01-29")
        assertEquals(listOf(day("2026-01-01"), day("2026-01-29")), CycleMath.starts(entries))
        // 15 days is a cycle, 14 isn't
        assertEquals(2, CycleMath.starts(starts("2026-01-01", "2026-01-16")).size)
        assertEquals(1, CycleMath.starts(starts("2026-01-01", "2026-01-15")).size)
    }

    @Test
    fun `lengths leave out the gaps that are too long`() {
        val starts = listOf("2026-01-01", "2026-01-29", "2026-06-01", "2026-06-30").map(::day)
        assertEquals(listOf(28, 29), CycleMath.lengths(starts))
    }

    @Test
    fun `the day of the cycle`() {
        val entries = starts("2026-01-01", "2026-01-29", "2026-02-27")
        assertEquals(12, CycleMath.dayOfCycle(entries, day("2026-03-10")))
        assertEquals(1, CycleMath.dayOfCycle(entries, day("2026-02-27")))
        // Before the first, and a long time after the last
        assertNull(CycleMath.dayOfCycle(entries, day("2025-12-31")))
        assertEquals(90, CycleMath.dayOfCycle(entries, day("2026-05-27")))
        assertNull(CycleMath.dayOfCycle(entries, day("2026-05-28")))
        assertNull(CycleMath.dayOfCycle(emptyList(), day("2026-03-10")))
    }

    @Test
    fun `no estimate before two past cycles`() {
        assertNull(CycleMath.estimate(emptyList(), day("2026-03-10")))
        assertNull(CycleMath.estimate(starts("2026-01-01"), day("2026-03-10")))
        // One past cycle: two starts
        assertNull(CycleMath.estimate(starts("2026-01-01", "2026-01-29"), day("2026-03-10")))
    }

    @Test
    fun `the estimate is the last start plus the average, rounded`() {
        val estimate = CycleMath.estimate(starts("2026-01-01", "2026-01-29", "2026-02-27"), day("2026-03-10"))!!
        assertEquals(2, estimate.cycles)
        assertEquals(29, estimate.averageLength)
        assertEquals(day("2026-03-28"), estimate.nextStart)
    }

    @Test
    fun `the estimate uses the last six cycles`() {
        // Seven cycles: the first, of 40 days, is out; the others are 28
        var date = day("2025-01-01")
        val dates = mutableListOf(date)
        for (length in listOf(40) + List(6) { 28 }) {
            date = date.plusDays(length.toLong())
            dates.add(date)
        }
        val estimate = CycleMath.estimate(dates.map { entry(it.toString(), EntryKind.START) }, date.plusDays(1))!!
        assertEquals(6, estimate.cycles)
        assertEquals(28, estimate.averageLength)
        assertEquals(date.plusDays(28), estimate.nextStart)
    }

    @Test
    fun `starts in the future are not used`() {
        val entries = starts("2026-01-01", "2026-01-29", "2026-02-27", "2026-03-28")
        assertEquals(day("2026-03-28"), CycleMath.estimate(entries, day("2026-03-10"))!!.nextStart)
        assertNull(CycleMath.estimate(entries.take(3), day("2026-02-01")))
    }

    @Test
    fun `periods pair each start with its end, newest first`() {
        val entries = starts("2026-01-01", "2026-01-29") + listOf(
            entry("2026-01-05", EntryKind.END), entry("2026-02-03", EntryKind.END), entry("2026-02-20", EntryKind.END)
        )
        assertEquals(
            listOf(Period(day("2026-01-29"), day("2026-02-03")), Period(day("2026-01-01"), day("2026-01-05"))),
            CycleMath.periods(entries)
        )
        assertEquals(listOf(Period(day("2026-01-01"), null)), CycleMath.periods(starts("2026-01-01")))
    }

    @Test
    fun `the newest flow of a day, and the symptoms`() {
        val entries = listOf(
            entry("2026-01-02", EntryKind.FLOW, "light", 10), entry("2026-01-02", EntryKind.FLOW, "heavy", 20),
            entry("2026-01-03", EntryKind.FLOW, "medium", 5),
            entry("2026-01-02", EntryKind.SYMPTOM, "cramps"), entry("2026-01-02", EntryKind.SYMPTOM, "tired")
        )
        assertEquals(Flow.HEAVY, CycleMath.flow(entries, day("2026-01-02")))
        assertNull(CycleMath.flow(entries, day("2026-01-04")))
        assertEquals(setOf(Symptom.CRAMPS, Symptom.TIRED), CycleMath.symptoms(entries, day("2026-01-02")))
    }

    @Test
    fun `entries are read as they are written`() {
        val original = entry("2026-01-02", EntryKind.FLOW, "medium", 1_765_324_800)
        assertEquals(original, CycleEntry.parse(JSONObject(original.toJson().toString())))
        val start = entry("2026-01-02", EntryKind.START, null, 7)
        assertEquals(start, CycleEntry.parse(start.toJson()))
    }

    @Test
    fun `what isn't an entry is left out`() {
        fun json(vararg pairs: Pair<String, Any>) = JSONObject(mapOf(*pairs))
        val good = arrayOf("id" to "x", "d" to "2026-01-02", "k" to "flow", "v" to "light")
        assertTrue(CycleEntry.parse(json(*good)) != null)
        assertNull(CycleEntry.parse(json("id" to "x", "d" to "2026-01-02", "k" to "flow", "v" to "bucket")))
        assertNull(CycleEntry.parse(json("id" to "x", "d" to "2026-01-02", "k" to "symptom", "v" to "made up")))
        assertNull(CycleEntry.parse(json("id" to "x", "d" to "2026-13-02", "k" to "start")))
        assertNull(CycleEntry.parse(json("id" to "x", "d" to "2026-01-02", "k" to "other")))
        assertNull(CycleEntry.parse(json("d" to "2026-01-02", "k" to "start")))
        // A value on a start means nothing
        assertNull(CycleEntry.parse(json("id" to "x", "d" to "2026-01-02", "k" to "start", "v" to "light"))!!.value)
    }
}
