package com.notwearable.app.phone

import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MusicSyncTest {
    private val gb = 1024L * 1024 * 1024
    private val mb = 1024L * 1024

    @Test
    fun namesKeepOnlyTheirLastPart() {
        assertEquals("Song.mp3", MusicRules.cleanName("Song.mp3"))
        assertEquals("passwd.mp3", MusicRules.cleanName("../../etc/passwd.mp3"))
        assertEquals("a.flac", MusicRules.cleanName("C:\\Music\\a.flac"))
        assertEquals("Café ☕.m4a", MusicRules.cleanName("Café ☕.m4a"))
        assertEquals("Song.mp3", MusicRules.cleanName("  ..Song.MP3.. "))
    }

    @Test
    fun namesWithoutAPlayableTrackAreRefused() {
        assertNull(MusicRules.cleanName(""))
        assertNull(MusicRules.cleanName(".."))
        assertNull(MusicRules.cleanName("../"))
        assertNull(MusicRules.cleanName(".mp3"))
        assertNull(MusicRules.cleanName("notes.txt"))
        assertNull(MusicRules.cleanName("song.mp3.apk"))
        assertNull(MusicRules.cleanName("\u0000\u0001.mp3"))
    }

    @Test
    fun odditiesAreStripped() {
        assertEquals("ab.mp3", MusicRules.cleanName("a\u0000b.mp3"))
        // A right-to-left override can make "mp3" read as something else
        assertEquals("abmp3.mp3", MusicRules.cleanName("ab\u202Emp3.mp3"))
        assertEquals("ab.mp3", MusicRules.cleanName("a<b>:|?*.mp3"))
    }

    @Test
    fun longNamesKeepTheirExtension() {
        val name = MusicRules.cleanName("x".repeat(500) + ".flac")!!
        assertTrue(name.length <= 120)
        assertTrue(name.endsWith(".flac"))
    }

    @Test
    fun idsArePlainLettersAndDigits() {
        assertTrue(MusicRules.isId("0f3a9c-AB_12"))
        assertFalse(MusicRules.isId(""))
        assertFalse(MusicRules.isId("../x"))
        assertFalse(MusicRules.isId("a".repeat(65)))
        assertEquals(listOf("abc", "d-e"), MusicRules.parseIds(JSONArray(listOf("abc", "../x", "d-e", ""))))
        assertEquals(emptyList<String>(), MusicRules.parseIds(null))
    }

    @Test
    fun refusesWhatDoesNotFit() {
        assertNull(MusicRules.refusal(5 * mb, 10 * gb, 80, false))
        assertEquals("size", MusicRules.refusal(0, 10 * gb, 80, false))
        assertEquals("size", MusicRules.refusal(Sharing.LARGEST_FILE + 1L, 10 * gb, 80, false))
        assertNull(MusicRules.refusal(Sharing.LARGEST_FILE.toLong(), 10 * gb, 80, false))
    }

    @Test
    fun stopsAtFifteenPercentUnlessCharging() {
        assertEquals("battery", MusicRules.refusal(mb, 10 * gb, 15, false))
        assertEquals("battery", MusicRules.refusal(mb, 10 * gb, 3, false))
        assertNull(MusicRules.refusal(mb, 10 * gb, 16, false))
        assertNull(MusicRules.refusal(mb, 10 * gb, 15, true))
        // Unknown level: the other rules still apply, the track is not turned away for it
        assertNull(MusicRules.refusal(mb, 10 * gb, null, false))
    }

    @Test
    fun keepsRoomOnTheWatch() {
        assertEquals("storage", MusicRules.refusal(5 * mb, 5 * mb + MusicRules.STORAGE_RESERVE - 1, 80, false))
        assertNull(MusicRules.refusal(5 * mb, 5 * mb + MusicRules.STORAGE_RESERVE, 80, false))
    }

    @Test
    fun tracksSurviveBeingSaved() {
        val tracks = listOf(MusicRules.Track("a1", "One.mp3", 123, "content://media/1"), MusicRules.Track("b2", "Two.m4a", 456, "content://media/2"))
        val back = MusicRules.parseTracks(MusicRules.tracksJson(tracks).toString())
        assertEquals(listOf("a1", "b2"), back.map { it.id })
        assertEquals(listOf("One.mp3", "Two.m4a"), back.map { it.name })
        assertEquals(456L, back[1].size)
        assertEquals("content://media/2", back[1].uri)
        assertEquals(emptyList<MusicRules.Track>(), MusicRules.parseTracks("not json"))
        assertEquals(emptyList<MusicRules.Track>(), MusicRules.parseTracks(null))
        // An entry with a bad id was not written by this feature
        assertEquals(listOf("ok"), MusicRules.parseTracks("""[{"id":"../x","name":"n"},{"id":"ok","name":"n"}]""").map { it.id })
    }

    @Test
    fun answersCarryTheWatchState() {
        val json = MusicRules.status("saved", 1000, 42, true) { put("id", "a1") }
        assertEquals("music", json.getString("t"))
        assertEquals("saved", json.getString("s"))
        assertEquals("a1", json.getString("id"))
        assertEquals(1000L, json.getLong("free"))
        assertEquals(42, json.getInt("bat"))
        assertTrue(json.getBoolean("chg"))
        assertEquals(Sharing.LARGEST_FILE, json.getInt("max"))
        assertEquals(1, json.getInt("v"))
    }

    @Test
    fun typesFollowTheExtension() {
        assertEquals("audio/mpeg", MusicRules.typeOf("a.mp3"))
        assertEquals("audio/mp4", MusicRules.typeOf("a.M4A"))
        assertEquals("audio/flac", MusicRules.typeOf("a.flac"))
    }
}
