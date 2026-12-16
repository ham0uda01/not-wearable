package com.notwearable.app.medication

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.json.JSONObject

class MedicationLedgerTest {
    private val daily = config(480)
    private val key = "a|2026-06-10|480"

    @Test
    fun `a reminder is given once, however often it is processed`() {
        val ledger = MedicationLedger(at("2026-06-10T07:00"))
        assertTrue(ledger.process(daily, at("2026-06-10T07:59"), NEW_YORK).notify.isEmpty())
        val outcome = ledger.process(daily, at("2026-06-10T08:00"), NEW_YORK)
        assertEquals(listOf(key), outcome.notify.map { it.key })
        assertEquals(DoseState.PENDING, ledger.dose(key)!!.state)
        for (time in listOf("08:00", "08:01", "08:30")) {
            assertTrue(ledger.process(daily, at("2026-06-10T$time"), NEW_YORK).notify.isEmpty())
        }
    }

    @Test
    fun `a reminder that comes a little late is still given`() {
        val ledger = MedicationLedger(at("2026-06-10T07:00"))
        val outcome = ledger.process(daily, at("2026-06-10T08:20"), NEW_YORK)
        assertEquals(1, outcome.notify.size)
        assertTrue(outcome.events.isEmpty())
    }

    @Test
    fun `after the watch was off for hours the dose shows as missed, without a reminder`() {
        val ledger = MedicationLedger(at("2026-06-10T07:00"))
        val outcome = ledger.process(daily, at("2026-06-10T13:00"), NEW_YORK)
        assertTrue(outcome.notify.isEmpty())
        assertEquals(DoseState.MISSED, ledger.dose(key)!!.state)
        assertEquals(listOf(DoseState.MISSED), outcome.events.map { it.state })
    }

    @Test
    fun `a reminder nobody answers becomes missed after an hour, and is closed`() {
        val ledger = MedicationLedger(at("2026-06-10T07:00"))
        ledger.process(daily, at("2026-06-10T08:00"), NEW_YORK)
        assertTrue(ledger.process(daily, at("2026-06-10T08:59"), NEW_YORK).closed.isEmpty())
        val outcome = ledger.process(daily, at("2026-06-10T09:00"), NEW_YORK)
        assertEquals(listOf(key), outcome.closed.map { it.key })
        assertEquals(DoseState.MISSED, ledger.dose(key)!!.state)
        assertEquals(1, outcome.events.size)
        // and is not missed twice
        assertTrue(ledger.process(daily, at("2026-06-10T10:00"), NEW_YORK).events.isEmpty())
    }

    @Test
    fun `taken, skipped, and a missed one answered later`() {
        val ledger = MedicationLedger(at("2026-06-10T07:00"))
        ledger.process(daily, at("2026-06-10T08:00"), NEW_YORK)
        val taken = ledger.answer(key, "a", at("2026-06-10T08:00"), DoseState.TAKEN, at("2026-06-10T08:05"))!!
        assertEquals(DoseState.TAKEN, taken.state)
        assertNull(ledger.answer(key, "a", at("2026-06-10T08:00"), DoseState.TAKEN, at("2026-06-10T08:06")))
        // Answered, so there's nothing to miss
        assertTrue(ledger.process(daily, at("2026-06-10T10:00"), NEW_YORK).events.isEmpty())
        assertEquals(DoseState.TAKEN, ledger.dose(key)!!.state)

        val late = MedicationLedger(at("2026-06-10T07:00"))
        late.process(daily, at("2026-06-10T13:00"), NEW_YORK)
        assertNotNull(late.answer(key, "a", at("2026-06-10T08:00"), DoseState.TAKEN, at("2026-06-10T13:05")))
        assertEquals(DoseState.TAKEN, late.dose(key)!!.state)
    }

    @Test
    fun `answering a dose before its time stops its reminder`() {
        val ledger = MedicationLedger(at("2026-06-10T07:00"))
        ledger.answer(key, "a", at("2026-06-10T08:00"), DoseState.TAKEN, at("2026-06-10T07:30"))
        assertTrue(ledger.process(daily, at("2026-06-10T08:00"), NEW_YORK).notify.isEmpty())
    }

    @Test
    fun `only taken and skipped are answers`() {
        assertNull(MedicationLedger().answer(key, "a", 0, DoseState.MISSED, 0))
        assertNull(MedicationLedger().answer(key, "a", 0, DoseState.PENDING, 0))
    }

    @Test
    fun `snooze reminds again in ten minutes, once`() {
        val ledger = MedicationLedger(at("2026-06-10T07:00"))
        ledger.process(daily, at("2026-06-10T08:00"), NEW_YORK)
        assertTrue(ledger.snooze(key, at("2026-06-10T08:05")))
        assertEquals(at("2026-06-10T08:15"), ledger.dose(key)!!.until)
        // Not twice while snoozed
        assertFalse(ledger.snooze(key, at("2026-06-10T08:06")))
        assertEquals(at("2026-06-10T08:15"), ledger.nextWake(daily, at("2026-06-10T08:06"), NEW_YORK))
        assertTrue(ledger.process(daily, at("2026-06-10T08:14"), NEW_YORK).notify.isEmpty())
        val again = ledger.process(daily, at("2026-06-10T08:15"), NEW_YORK)
        assertEquals(listOf(key), again.notify.map { it.key })
        assertEquals(DoseState.PENDING, ledger.dose(key)!!.state)
    }

    @Test
    fun `a snooze can't go past the hour`() {
        val ledger = MedicationLedger(at("2026-06-10T07:00"))
        ledger.process(daily, at("2026-06-10T08:00"), NEW_YORK)
        assertFalse(ledger.snooze(key, at("2026-06-10T08:50")))
        assertEquals(DoseState.PENDING, ledger.dose(key)!!.state)
    }

    @Test
    fun `the next wake is the next slot, or a sooner end of snooze or hour`() {
        val ledger = MedicationLedger(at("2026-06-10T07:00"))
        assertEquals(at("2026-06-10T08:00"), ledger.nextWake(daily, at("2026-06-10T07:00"), NEW_YORK))
        ledger.process(daily, at("2026-06-10T08:00"), NEW_YORK)
        // The hour ends before tomorrow's slot
        assertEquals(at("2026-06-10T09:00"), ledger.nextWake(daily, at("2026-06-10T08:00"), NEW_YORK))
        ledger.answer(key, "a", at("2026-06-10T08:00"), DoseState.TAKEN, at("2026-06-10T08:01"))
        assertEquals(at("2026-06-11T08:00"), ledger.nextWake(daily, at("2026-06-10T08:01"), NEW_YORK))
        assertNull(ledger.nextWake(MedicationConfig(), 0, NEW_YORK))
    }

    @Test
    fun `off, nothing happens`() {
        val ledger = MedicationLedger(at("2026-06-10T07:00"))
        val outcome = ledger.process(MedicationConfig(), at("2026-06-10T08:00"), NEW_YORK)
        assertTrue(outcome.notify.isEmpty() && outcome.events.isEmpty())
        assertTrue(ledger.doses.isEmpty())
    }

    @Test
    fun `a change of time zone doesn't remind twice`() {
        val ledger = MedicationLedger(at("2026-06-10T07:00"))
        ledger.process(daily, at("2026-06-10T08:00"), NEW_YORK)
        // Now three hours earlier on the clock: 8:00 comes again, but it was done
        val later = at("2026-06-10T08:01")
        assertTrue(ledger.process(daily, later, LOS_ANGELES).notify.isEmpty())
        val laterStill = at("2026-06-10T11:00")
        assertTrue(ledger.process(daily, laterStill, LOS_ANGELES).notify.isEmpty())
        // The next one is tomorrow's
        assertEquals(at("2026-06-11T08:00", LOS_ANGELES), ledger.nextWake(daily, laterStill, LOS_ANGELES))
    }

    @Test
    fun `a change of time zone to later doesn't remind for what is past`() {
        val ledger = MedicationLedger(at("2026-06-10T07:00", LOS_ANGELES))
        ledger.process(daily, at("2026-06-10T08:00", LOS_ANGELES), LOS_ANGELES)
        assertTrue(ledger.process(daily, at("2026-06-10T11:01"), NEW_YORK).notify.isEmpty())
    }

    @Test
    fun `setting the clock back doesn't remind twice`() {
        val ledger = MedicationLedger(at("2026-06-10T07:00"))
        ledger.process(daily, at("2026-06-10T08:00"), NEW_YORK)
        assertTrue(ledger.process(daily, at("2026-06-10T06:00"), NEW_YORK).notify.isEmpty())
        // 8:00 comes again, and is the same slot
        assertTrue(ledger.process(daily, at("2026-06-10T08:00"), NEW_YORK).notify.isEmpty())
        assertEquals(1, ledger.doses.size)
    }

    @Test
    fun `an hour that happens twice reminds once`() {
        val ledger = MedicationLedger(at("2026-11-01T00:00"))
        val config = config(90)
        val first = at("2026-11-01T01:30")
        assertEquals(1, ledger.process(config, first + 60_000, NEW_YORK).notify.size)
        // An hour later it's 1:31 on the clock again
        assertTrue(ledger.process(config, first + 60 * 60_000 + 60_000, NEW_YORK).notify.isEmpty())
        assertEquals(1, ledger.doses.size)
    }

    @Test
    fun `the clock jump forward still gives the reminder`() {
        val ledger = MedicationLedger(at("2026-03-08T00:00"))
        val config = config(150)
        assertTrue(ledger.process(config, at("2026-03-08T03:29"), NEW_YORK).notify.isEmpty())
        assertEquals(1, ledger.process(config, at("2026-03-08T03:30"), NEW_YORK).notify.size)
    }

    @Test
    fun `today lists every slot with what became of it`() {
        val config = config(480, 1200)
        val ledger = MedicationLedger(at("2026-06-10T07:00"))
        ledger.process(config, at("2026-06-10T08:00"), NEW_YORK)
        ledger.answer("a|2026-06-10|480", "a", at("2026-06-10T08:00"), DoseState.SKIPPED, at("2026-06-10T08:01"))
        val today = ledger.today(config, at("2026-06-10T09:00"), NEW_YORK)
        assertEquals(listOf(480, 1200), today.map { it.slot.minute })
        assertEquals(DoseState.SKIPPED, today[0].dose!!.state)
        assertNull(today[1].dose)
    }

    @Test
    fun `a medicine taken out of the setup is forgotten`() {
        val ledger = MedicationLedger(at("2026-06-10T07:00"))
        ledger.process(daily, at("2026-06-10T08:00"), NEW_YORK)
        ledger.forget(MedicationConfig(true))
        assertTrue(ledger.doses.isEmpty())
    }

    @Test
    fun `old ones are dropped after three days`() {
        val ledger = MedicationLedger(at("2026-06-10T07:00"))
        ledger.process(daily, at("2026-06-10T08:00"), NEW_YORK)
        ledger.prune(at("2026-06-12T08:00"))
        assertEquals(1, ledger.doses.size)
        ledger.prune(at("2026-06-14T08:00"))
        assertTrue(ledger.doses.isEmpty())
    }

    @Test
    fun `the ids of events are the same every time, and differ for a different answer`() {
        val a = DoseEvent("a", 1_000_000, DoseState.TAKEN, 2_000_000)
        assertEquals(a.id, DoseEvent("a", 1_000_000, DoseState.TAKEN, 2_000_000).id)
        assertFalse(a.id == DoseEvent("a", 1_000_000, DoseState.SKIPPED, 2_000_000).id)
        val json = a.toJson()
        assertEquals(1000L, json.getLong("at"))
        assertEquals(2000L, json.getLong("ts"))
        assertEquals("taken", json.getString("s"))
    }

    @Test
    fun `survives being saved`() {
        val ledger = MedicationLedger(at("2026-06-10T07:00"))
        ledger.process(daily, at("2026-06-10T08:00"), NEW_YORK)
        ledger.snooze(key, at("2026-06-10T08:05"))
        val copy = MedicationLedger.parse(JSONObject(ledger.toJson().toString()))
        assertEquals(ledger.cursor, copy.cursor)
        assertEquals(ledger.doses, copy.doses)
    }
}
