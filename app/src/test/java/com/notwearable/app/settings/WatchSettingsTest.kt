package com.notwearable.app.settings

import com.notwearable.app.settings.WatchSettingsProtocol.Access
import com.notwearable.app.settings.WatchSettingsProtocol.Edit
import com.notwearable.app.settings.WatchSettingsProtocol.Subscription
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class WatchSettingsTest {
    private val display = Subscription(SettingsPage.DISPLAY, 17)
    private val access = Access(system = true, secure = true)

    @Test fun fixedListAndValues() {
        assertEquals(
            setOf(
                "screen_brightness", "screen_brightness_mode", "ambient_enabled", "ambient_tilt_to_wake",
                "ambient_touch_to_wake", "setting_wake_by_turning_bezel", "screen_off_timeout",
                "setting_show_last_app_within_time", "protect_battery", "auto_boot_setting",
                "setting_action_button_start_method", "setting_recent_key_short_press", "setting_gesture_launch_on"
            ), WatchSetting.entries.map { it.key }.toSet()
        )
        assertEquals(WatchSetting.entries.size, WatchSetting.entries.map { it.code }.distinct().size)
        assertEquals(setOf(WatchSetting.BRIGHTNESS, WatchSetting.ADAPTIVE, WatchSetting.TIMEOUT),
            WatchSetting.entries.filter { it.table == SettingsTable.SYSTEM }.toSet())
        assertEquals(1, WatchSetting.BRIGHTNESS.known("1"))
        assertEquals(255, WatchSetting.BRIGHTNESS.known("255"))
        assertNull(WatchSetting.BRIGHTNESS.known("0"))
        assertNull(WatchSetting.BRIGHTNESS.known("256"))
        assertEquals(listOf(15000, 30000, 60000), (0..60_001).filter(WatchSetting.TIMEOUT::accepts))
        assertEquals(listOf(0, 5), (-1..120).filter(WatchSetting.LAST_APP::accepts))
        val binary = WatchSetting.entries - setOf(WatchSetting.BRIGHTNESS, WatchSetting.TIMEOUT, WatchSetting.LAST_APP)
        for (setting in binary) {
            assertEquals(listOf(0, 1), (-1..3).filter(setting::accepts))
            assertNull(setting.known(null))
            assertNull(setting.known("invalid"))
        }
        assertTrue(WatchSettingsProtocol.hasBezel("SM-L505F"))
        assertTrue(WatchSettingsProtocol.hasBezel("SM-R960"))
        assertFalse(WatchSettingsProtocol.hasBezel("SM-L320"))
        assertFalse(WatchSettingsProtocol.hasBezel("Unknown"))
    }

    @Test fun readsPhoneRequestsAndRefusesOtherMessages() {
        val ask = JSONObject("""{"on":true,"page":"display","session":17,"t":"watch-settings?"}""")
        assertEquals(WatchSettingsProtocol.Ask(display, true), WatchSettingsProtocol.ask(ask))
        assertEquals(WatchSettingsProtocol.Ask(display, false), WatchSettingsProtocol.ask(ask.put("on", false)))
        assertNull(WatchSettingsProtocol.ask(ask.put("on", "true")))
        val valid = """{"id":4,"session":17,"setting":"aod","t":"watch-setting","value":1}"""
        assertEquals(Edit(WatchSetting.AOD, 1), WatchSettingsProtocol.edit(JSONObject(valid), display))
        for ((field, invalid) in listOf(
            "setting" to "ambient_enabled", "setting" to "protect", "setting" to "low_power",
            "setting" to "lockscreen.disabled", "value" to 2, "value" to "1", "value" to true,
            "value" to 1.0, "id" to 0, "session" to 16, "t" to "sound"
        )) {
            assertNull("Invalid $field=$invalid", WatchSettingsProtocol.edit(JSONObject(valid).put(field, invalid), display))
        }
        assertNull(WatchSettingsProtocol.edit(JSONObject(valid).put("table", "global"), display))
        assertNull(WatchSettingsProtocol.edit(JSONObject(valid).put("key", "sos_enabled"), display))
    }

    @Test fun refusesMissingPermissionUnknownValueAndNonBezelModel() {
        fun check(setting: WatchSetting, access: Access, hasBezel: Boolean, current: Int?) =
            WatchSettingsProtocol.change(Edit(setting, 1), access, hasBezel, { current }) { _, _ ->
                fail("A refused change called the writer")
            }

        val denied = check(WatchSetting.AOD, access.copy(secure = false), true, 0)
        assertEquals(0, denied.value)
        assertTrue(denied.say.orEmpty().contains("missing permission"))
        assertNotNull(check(WatchSetting.ADAPTIVE, access.copy(system = false), true, 0).say)
        assertNull(check(WatchSetting.AOD, access, true, 3).value)
        assertNull(check(WatchSetting.PROTECTION, access, true, null).value)
        assertNull(check(WatchSetting.BEZEL, access, false, 0).value)
    }

    @Test fun reportsReadBackAfterSuccessUnchangedValueOrFailure() {
        val edit = Edit(WatchSetting.AOD, 1)
        var value: Int? = 0
        val calls = mutableListOf<String>()
        val read: (WatchSetting) -> Int? = { calls.add("read"); value }
        val changed = WatchSettingsProtocol.change(edit, access, true, read) { setting, requested ->
            assertEquals(WatchSetting.AOD, setting)
            calls.add("write")
            value = requested
        }
        assertEquals(listOf("read", "write", "read"), calls)
        assertEquals(WatchSettingsProtocol.ReadBack(1), changed)

        value = 0
        val kept = WatchSettingsProtocol.change(edit, access, true, read) { _, _ -> }
        assertEquals(0, kept.value)
        assertNotNull(kept.say)

        calls.clear()
        val failed = WatchSettingsProtocol.change(edit, access, true, read) { _, _ ->
            calls.add("write")
            throw SecurityException()
        }
        assertEquals(listOf("read", "write", "read"), calls)
        assertEquals(0, failed.value)
        assertNotNull(failed.say)
    }

    @Test fun writesOnlyKnownValuesAndShortCodesForThePhone() {
        val state = WatchSettingsProtocol.state(
            display, access.copy(system = false), false,
            mapOf(WatchSetting.AOD to 0, WatchSetting.BRIGHTNESS to 8, WatchSetting.TIMEOUT to 9,
                WatchSetting.BEZEL to 1, WatchSetting.KNOCK to 1),
            id = 4, say = "The watch didn't confirm the requested change."
        )
        assertEquals("watch-settings", state.getString("t"))
        assertEquals("display", state.getString("page"))
        assertEquals(17, state.getInt("session"))
        assertEquals(4, state.getInt("id"))
        assertFalse(state.getBoolean("system"))
        assertTrue(state.getBoolean("secure"))
        assertFalse(state.getBoolean("bezel"))
        assertEquals(setOf("aod", "bri"), state.getJSONObject("values").keys().asSequence().toSet())
        assertEquals(0, state.getJSONObject("values").getInt("aod"))
        assertEquals(8, state.getJSONObject("values").getInt("bri"))
        assertEquals("The watch didn't confirm the requested change.", state.getString("say"))
    }
}
