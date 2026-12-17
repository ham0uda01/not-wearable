package com.notwearable.app.phone

import android.content.SharedPreferences
import com.notwearable.app.notification.AppNameResolver
import com.notwearable.app.settings.SettingsManager
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.lang.reflect.Proxy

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
    fun appListRestoreReplacesForgottenNamesAndChoices() {
        val settings = SettingsManager.PREFS_NAME
        val names = AppNameResolver.PREFS_NAME
        val keep = "com.example.shop"
        val forget = "com.example.chat"
        val icon = "https://is1-ssl.mzstatic.com/shop.png"
        assertTrue(travels(names, keep))
        assertTrue(travels(names, "icon:$keep"))

        val watch = mutableMapOf(
            names to mutableMapOf<String, Any>(forget to "Chat", "icon:$forget" to "old"),
            settings to mutableMapOf<String, Any>(
                "muted_apps" to setOf(forget), "read_apps" to setOf(forget), "new_apps" to "off", "other" to true
            )
        )
        val saved = JSONObject()
            .put(settings, JSONObject()
                .put("seen_apps", JSONArray().put("set").put(JSONArray().put(keep)))
                .put("silent_apps", JSONArray().put("set").put(JSONArray().put(keep))))
            .put(names, JSONObject()
                .put(keep, JSONArray().put("s").put("Shop"))
                .put("icon:$keep", JSONArray().put("s").put(icon)))

        assertEquals(4, Backup.restore(saved) { file -> editor(watch.getValue(file)) })
        assertEquals(mapOf(keep to "Shop", "icon:$keep" to icon), watch[names])
        assertEquals(mapOf("seen_apps" to setOf(keep), "silent_apps" to setOf(keep), "other" to true), watch[settings])

        // Older backups had app choices but no app names.
        saved.remove(names)
        Backup.restore(saved) { file -> editor(watch.getValue(file)) }
        assertEquals("Shop", watch[names]?.get(keep))

        val empty = JSONObject().put(settings, JSONObject()).put(names, JSONObject())
        Backup.restore(empty) { file -> editor(watch.getValue(file)) }
        assertTrue(watch.getValue(names).isEmpty())
        assertEquals(mapOf("other" to true), watch[settings])
    }

    /** The editor methods used by these backup fixtures. */
    private fun editor(values: MutableMap<String, Any>): SharedPreferences.Editor {
        val type = SharedPreferences.Editor::class.java
        return type.cast(Proxy.newProxyInstance(type.classLoader, arrayOf(type)) { proxy, method, args ->
            when (method.name) {
                "putString", "putStringSet" -> { values[args[0] as String] = args[1]; proxy }
                "remove" -> { values.remove(args[0] as String); proxy }
                "clear" -> { values.clear(); proxy }
                "apply" -> null
                else -> error("Unexpected editor call: ${method.name}")
            }
        })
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
