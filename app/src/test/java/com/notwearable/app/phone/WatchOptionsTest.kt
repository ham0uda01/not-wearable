package com.notwearable.app.phone

import com.notwearable.app.health.HealthAlertConfig
import com.notwearable.app.notification.NotificationSpeech
import com.notwearable.app.medical.MedicalCard
import com.notwearable.app.phone.WatchSound.Mode
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class WatchOptionsTest {
    @Test
    fun focusRestoresTheOriginalModeOnlyWhileItStillOwnsTheChange() {
        val start = FocusSound.change(null, Mode.SOUND, Mode.VIBRATE)
        assertEquals(Mode.VIBRATE, start.mode)
        val session = requireNotNull(start.session)
        assertEquals(Mode.SOUND, FocusSound.change(session, Mode.VIBRATE, null).mode)
        assertNull(FocusSound.change(session, Mode.MUTE, null).mode)
        val manual = session.observe(Mode.MUTE).observe(Mode.VIBRATE)
        assertNull(FocusSound.change(manual, Mode.VIBRATE, null).mode)
        assertNull(FocusSound.change(manual, Mode.VIBRATE, Mode.VIBRATE).mode)
        val next = FocusSound.change(session, Mode.VIBRATE, Mode.MUTE)
        assertEquals(Mode.SOUND, FocusSound.change(next.session, Mode.MUTE, null).mode)
        assertNull(FocusSound.change(null, Mode.SOUND, null).mode)
    }

    @Test
    fun acceptsFocusModesAndExitAndIgnoresUnknownCodes() {
        fun read(mode: Any) = FocusSound.request(JSONObject().put("id", "test").put("mode", mode))
        assertEquals(FocusSound.Request("test", Mode.VIBRATE), read("vibrate"))
        assertEquals(FocusSound.Request("test", null), read("end"))
        assertNull(read("future"))
        assertNull(read(3))
        assertNull(FocusSound.request(JSONObject().put("mode", "mute")))
    }

    @Test
    fun speechRequiresOptInAndStopsForEveryPrivacyCondition() {
        val defaults = NotificationSpeech.Settings()
        val enabled = defaults.copy(on = true, apps = setOf("chat"))
        assertFalse(defaults.permits("chat", false, false, false, false, true))
        assertTrue(enabled.headphonesOnly)
        assertTrue(enabled.permits("chat", false, false, false, false, true))
        assertFalse(enabled.permits("other", false, false, false, false, true))
        assertFalse(enabled.permits("chat", true, false, false, false, true))
        assertFalse(enabled.permits("chat", false, true, false, false, true))
        assertFalse(enabled.permits("chat", false, false, true, false, true))
        assertFalse(enabled.permits("chat", false, false, false, true, true))
        assertFalse(enabled.permits("chat", false, false, false, false, false))
        assertTrue(enabled.copy(headphonesOnly = false).permits("chat", false, false, false, false, false))
    }

    @Test
    fun healthMessageValidatesSparseEditsAndEncodesWatchState() {
        val old = HealthAlertConfig()
        val weekdays = requireNotNull(WatchOptions.editHealth(old, "days", 31))
        assertEquals(old.copy(moveDays = 31), weekdays)
        assertEquals(127, WatchOptions.health(old).getInt("days"))
        assertEquals(31, WatchOptions.health(weekdays).getInt("days"))
        assertEquals(0, WatchOptions.health(WatchOptions.editHealth(old, "low", 0)!!).getInt("low"))
        assertEquals(old.copy(workout = true), WatchOptions.editHealth(old, "workout", true))
        assertNull(WatchOptions.editHealth(old, "workout", "true"))
        assertNull(WatchOptions.editHealth(old, "days", 128))
        assertNull(WatchOptions.editHealth(old, "from", -1))
        assertNull(WatchOptions.editHealth(old, "high", 119))
        assertNull(WatchOptions.editHealth(old, "future", false))
    }

    @Test
    fun medicalMessagesRequireOptInAndRejectMalformedFields() {
        fun message(on: Any, card: JSONObject) = JSONObject().put("id", "test").put("on", on).put("card", card)
        val card = JSONObject().put("name", "Test person").put("blood", "A+").put("future", "ignored")
        assertEquals(mapOf(MedicalCard.Field.NAME to "Test person", MedicalCard.Field.BLOOD to "A+"),
            MedicalCard.parse(message(true, card))?.fields)
        assertEquals(MedicalCard.Packet("test", null), MedicalCard.parse(message(false, card)))
        assertNull(MedicalCard.parse(message("false", card)))
        assertNull(MedicalCard.parse(message(true, JSONObject())))
        assertNull(MedicalCard.parse(message(true, card.put("contacts", "x".repeat(241)))))
    }
}
