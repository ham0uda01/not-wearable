package com.notwearable.app.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class WatchDisplayTest {
    @Test
    fun `codes round trip and unknown ones are null`() {
        DisplaySetting.entries.forEach { assertEquals(it, DisplaySetting.of(it.code)) }
        assertNull(DisplaySetting.of("nope"))
        assertNull(DisplaySetting.of(null))
    }

    @Test
    fun `falls back to Settings when there is no display page`() {
        val onlySettings = WatchDisplay.pick(DisplaySetting.ALWAYS_ON) { it == "android.settings.SETTINGS" }
        assertEquals("android.settings.SETTINGS" to false, onlySettings)
        assertEquals("android.settings.DISPLAY_SETTINGS" to true, WatchDisplay.pick(DisplaySetting.ALWAYS_ON) { true })
        assertNull(WatchDisplay.pick(DisplaySetting.BUTTONS) { false })
    }

    @Test
    fun `plain Settings is never called the setting's own page`() {
        val found = WatchDisplay.pick(DisplaySetting.BUTTONS) { true }
        assertEquals(
            "Tap the notification on the watch, then go to ${DisplaySetting.BUTTONS.where}.",
            WatchDisplay.answer(DisplaySetting.BUTTONS, found, notified = true)
        )
    }

    @Test
    fun `the answer says where to tap when nothing can be opened`() {
        val say = WatchDisplay.answer(DisplaySetting.BUTTONS, null, notified = false)
        assertEquals("Open ${DisplaySetting.BUTTONS.where} on the watch.", say)
    }
}
