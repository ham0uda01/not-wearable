package com.notwearable.app.phone

import com.notwearable.app.phone.WatchSound.Mode
import com.notwearable.app.phone.WatchSound.Request
import com.notwearable.app.phone.WatchSound.State
import com.notwearable.app.phone.WatchSound.Stream
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The JSON is what WatchSoundTests (Swift) reads: change both. */
class WatchSoundTest {
    private val media = Stream("media", 5, 0, 15)
    private val alarm = Stream("alarm", 3, 1, 7)
    private val state = State(Mode.VIBRATE, false, listOf(media, alarm))

    @Test
    fun `the report`() {
        val json = WatchSound.message(state)
        assertEquals("sounds", json.getString("t"))
        assertEquals("vibrate", json.getString("mode"))
        assertFalse(json.getBoolean("allowed"))
        assertEquals("""[["media",5,0,15],["alarm",3,1,7]]""", json.getJSONArray("streams").toString())
        assertFalse(json.has("say"))
        assertEquals("No.", WatchSound.message(state, "No.").getString("say"))
    }

    @Test
    fun `missing and repeated streams are left out`() {
        assertEquals(
            listOf(media, alarm),
            WatchSound.distinct(listOf(media, Stream("ring", 0, 0, 0), alarm, media, Stream("call", -1, 1, 5)))
        )
    }

    @Test
    fun requests() {
        fun parse(text: String) = WatchSound.parse(JSONObject(text))
        assertEquals(Request.SetMode(Mode.MUTE), parse("""{"mode":"mute"}"""))
        assertEquals(Request.SetVolume("media", 4), parse("""{"stream":"media","level":4}"""))
        assertNull(parse("""{"mode":"loud"}"""))
        assertNull(parse("""{"stream":"tv","level":4}"""))
        assertNull(parse("""{"stream":"media","level":"4"}"""))
        assertNull(parse("""{"stream":"media"}"""))
    }

    @Test
    fun refusals() {
        fun refusal(request: Request, ringing: Boolean = false) = WatchSound.refusal(request, state, ringing)
        assertEquals(WatchSound.NEEDS_ACCESS, refusal(Request.SetMode(Mode.MUTE)))
        assertNull(refusal(Request.SetMode(Mode.SOUND)))
        assertNull(refusal(Request.SetVolume("media", 15)))
        assertTrue(refusal(Request.SetVolume("media", 16)) != null)
        assertTrue(refusal(Request.SetVolume("alarm", 0)) != null)
        assertTrue(refusal(Request.SetVolume("ring", 1)) != null)
        assertTrue(refusal(Request.SetVolume("alarm", 2), ringing = true) != null)
    }
}
