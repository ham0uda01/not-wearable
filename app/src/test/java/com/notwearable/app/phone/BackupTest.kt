package com.notwearable.app.phone

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BackupTest {
    private fun travels(file: String, key: String) = Backup.FILES[file]?.contains(key) == true

    @Test
    fun goalsAndRemindersTravel() {
        assertTrue(travels("notwearable_health_alerts", "high"))
        assertTrue(travels("notwearable_health_alerts", "move_days"))
        assertTrue(travels("notwearable_settings", "notification_tone"))
        assertTrue(travels("notwearable_settings", "call_vibration_pattern"))
        assertTrue(travels("notwearable_settings", "left_behind_mode"))
        assertTrue(travels("notwearable_settings", "read_apps"))
        assertTrue(travels("bedtime", "minute"))
        assertTrue(travels("health_goals", "active_minutes"))
        assertTrue(travels("wellness", "water_goal"))
        assertTrue(travels("notwearable_settings", "anything_new"))
    }

    @Test
    fun whatWasLoggedStays() {
        assertFalse(travels("wellness", "log"))
        assertFalse(travels("notwearable_health_alerts", "support_hr"))
        assertFalse(travels("bedtime", "fired_day"))
        assertFalse(travels("notwearable_settings", "onboarding_complete"))
        // Personal, and never in a backup
        assertEquals(emptyList<String>(), Backup.FILES.keys.filter { "med" in it || "cycle" in it })
    }
}
