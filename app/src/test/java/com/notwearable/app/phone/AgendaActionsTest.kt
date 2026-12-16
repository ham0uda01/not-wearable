package com.notwearable.app.phone

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId

class AgendaActionsTest {
    private val tick = AgendaAction(
        "t1", AgendaAction.Kind.TICK, "Milk", reminderId = "a1", due = 5000, sendAfter = 100
    )

    @Test
    fun waitsSendsAndIsFinishedByTheAnswer() {
        var box = AgendaOutbox().add(tick).add(tick.copy(aid = "t2"))
        assertEquals(listOf("t1"), box.actions.map { it.aid })
        assertTrue(box.due(99).isEmpty())
        assertEquals(listOf("t1"), box.due(100).map { it.aid })
        box = box.sent("t1", 100)
        assertTrue(box.due(101).isEmpty())
        // Too late to take back
        assertEquals(box, box.undo("t1"))
        assertEquals(1, box.due(100 + AgendaOutbox.RETRY_MS).size)
        // A dropped connection: straight away again, still not undoable
        assertEquals(1, box.resendAll().due(101).size)
        assertEquals(1, box.resendAll().undo("t1").actions.size)
        assertTrue(box.finish("t1").actions.isEmpty())
    }

    @Test
    fun undoBeforeSending() {
        assertTrue(AgendaOutbox().add(tick).undo("t1").actions.isEmpty())
    }

    @Test
    fun survivesARestart() {
        val event = AgendaAction("e1", AgendaAction.Kind.EVENT, "Gym", start = 9000, minutes = 45, zone = "Europe/London")
        val box = AgendaOutbox(listOf(tick, event)).sent("t1", 7)
        assertEquals(box, AgendaOutbox.parse(box.toJson()))
        assertTrue(AgendaOutbox.parse("nonsense").actions.isEmpty())
        val message = event.fill(JSONObject())
        assertEquals("e1", message.getString("aid"))
        assertEquals(45, message.getInt("mins"))
        assertEquals("Europe/London", message.getString("tz"))
    }

    @Test
    fun answers() {
        val answer = AgendaAnswer.parse(JSONObject("""{"t":"acted","aid":"t1","ok":false,"why":"access"}"""))
        assertFalse(answer.ok)
        assertTrue(answer.say(tick).contains("Reminders"))
    }

    @Test
    fun olderAndNewerReminders() {
        val agenda = Agenda.parse(
            JSONObject("""{"events":[],"todos":[["","No id",0,255],["b","Bins",0,255,1]]}""")
        )
        assertFalse(agenda.reminders[0].canTick)
        assertTrue(agenda.reminders[1].repeats)
    }
}

class EventWordsTest {
    // A Wednesday
    private val today = LocalDate.of(2026, 12, 16)

    private fun parse(words: String) = EventWords.parse(words, today)

    @Test
    fun allAtOnce() {
        assertEquals(
            EventWords.Parsed("Lunch with Sam", today.plusDays(1), LocalTime.of(13, 0), 60),
            parse("lunch with Sam tomorrow at 1 pm for an hour")
        )
        assertEquals(
            EventWords.Parsed("Dentist", today.plusDays(5), LocalTime.of(9, 30), 30),
            parse("add an event dentist on Monday at 9:30 for half an hour")
        )
        assertEquals(
            EventWords.Parsed("Film", today, LocalTime.of(20, 0), 150),
            parse("film tonight at 8 for 2 hours and a half")
        )
    }

    @Test
    fun whatIsNotSaid() {
        assertEquals(EventWords.Parsed("Team meeting", null, null, null), parse("team meeting"))
        assertEquals(EventWords.Parsed("Gym", null, LocalTime.of(17, 0), null), parse("gym at 5"))
        assertEquals(EventWords.Parsed("Morning run", today.plusDays(7), null, null), parse("morning run on Wednesday"))
        assertEquals(LocalDate.of(2027, 1, 5), parse("party on 5 January").day)
    }

    @Test
    fun theNextDayAndTheClocks() {
        val now = LocalDateTime.of(2026, 12, 16, 23, 30)
        assertEquals(today.plusDays(1), EventWords.dayFor(LocalTime.of(9, 0), now))
        assertEquals(today, EventWords.dayFor(LocalTime.of(23, 45), now))
        val london = ZoneId.of("Europe/London")
        // 01:30 doesn't exist on 28 March 2027, and happens twice on 25 October 2026
        assertEquals(1_806_197_400L, EventWords.start(LocalDate.of(2027, 3, 28), LocalTime.of(1, 30), london))
        assertEquals(1_792_888_200L, EventWords.start(LocalDate.of(2026, 10, 25), LocalTime.of(1, 30), london))
    }
}
