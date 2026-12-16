package com.notwearable.app.notification

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VibrationPatternTest {
    private val social = "ancs_social_v3"

    @Test
    fun `there are about five patterns with their own codes`() {
        assertEquals(5, VibrationPattern.entries.size)
        assertEquals(VibrationPattern.entries.size, VibrationPattern.entries.map { it.code }.toSet().size)
        assertTrue(VibrationPattern.entries.none { it.code == "quiet" || it.code.contains('_') })
    }

    @Test
    fun `the default is the old fixed pattern`() {
        assertEquals("classic", VibrationPattern.DEFAULT.code)
        assertArrayEquals(longArrayOf(0, 200, 100, 200), VibrationPattern.DEFAULT.timings)
    }

    @Test
    fun `every pattern starts with a pause and buzzes`() {
        for (pattern in VibrationPattern.entries) {
            assertEquals(0L, pattern.timings.first())
            assertTrue(pattern.timings.size >= 2)
            assertTrue(pattern.timings.all { it >= 0 })
            // Off, on, off, on...: an even number of values ends with a buzz
            assertTrue(pattern.timings.size % 2 == 0)
        }
    }

    @Test
    fun `codes are found, anything else is the default`() {
        for (pattern in VibrationPattern.entries) assertEquals(pattern, VibrationPattern.of(pattern.code))
        assertEquals(VibrationPattern.DEFAULT, VibrationPattern.of(null))
        assertEquals(VibrationPattern.DEFAULT, VibrationPattern.of("from-a-newer-app"))
        assertNull(VibrationPattern.ofOrNull("from-a-newer-app"))
        assertNull(VibrationPattern.ofOrNull(null))
    }

    @Test
    fun `next goes round`() {
        var pattern = VibrationPattern.DEFAULT
        val seen = mutableSetOf<VibrationPattern>()
        repeat(VibrationPattern.entries.size) { seen += pattern; pattern = pattern.next }
        assertEquals(VibrationPattern.entries.toSet(), seen)
        assertEquals(VibrationPattern.DEFAULT, pattern)
    }

    @Test
    fun `the default pattern keeps the channel ids from before`() {
        assertEquals(social, VibrationPattern.alertChannelId(social, true, VibrationPattern.DEFAULT))
        assertEquals(social + "_quiet", VibrationPattern.alertChannelId(social, false, VibrationPattern.DEFAULT))
    }

    @Test
    fun `other patterns have ids of their own`() {
        assertEquals("ancs_social_v3_triple", VibrationPattern.alertChannelId(social, true, VibrationPattern.TRIPLE))
        val ids = VibrationPattern.entries.map { VibrationPattern.alertChannelId(social, true, it) }
        assertEquals(ids.size, ids.toSet().size)
    }

    @Test
    fun `without vibration the pattern doesn't matter`() {
        val ids = VibrationPattern.entries.map { VibrationPattern.alertChannelId(social, false, it) }.toSet()
        assertEquals(setOf(social + "_quiet"), ids)
    }

    @Test
    fun `all ids cover every channel that can exist`() {
        val all = VibrationPattern.allAlertChannelIds(social)
        assertEquals(all.size, all.toSet().size)
        assertEquals(VibrationPattern.entries.size + 1, all.size)
        for (pattern in VibrationPattern.entries) {
            assertTrue(VibrationPattern.alertChannelId(social, true, pattern) in all)
            assertTrue(VibrationPattern.alertChannelId(social, false, pattern) in all)
        }
        // A category's ids never run into another's
        val email = VibrationPattern.allAlertChannelIds("ancs_email_v3")
        assertFalse(all.any { it in email })
    }
}
