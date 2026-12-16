package com.notwearable.app.settings

import org.json.JSONObject

internal enum class SettingsPage(val code: String) {
    DISPLAY("display"), BATTERY("battery"), BUTTONS("buttons")
}

internal enum class SettingsTable { SYSTEM, GLOBAL }

/** Only these keys can be written. See docs/watch-settings.md for how they were identified. */
internal enum class WatchSetting(
    val page: SettingsPage, val code: String, val table: SettingsTable, val key: String,
    private val allowed: IntArray = intArrayOf(0, 1)
) {
    // Android's public brightness range is 1..255. The other System values use the watch menu.
    BRIGHTNESS(SettingsPage.DISPLAY, "bri", SettingsTable.SYSTEM, "screen_brightness", (1..255).toList().toIntArray()),
    ADAPTIVE(SettingsPage.DISPLAY, "auto", SettingsTable.SYSTEM, "screen_brightness_mode"),
    AOD(SettingsPage.DISPLAY, "aod", SettingsTable.GLOBAL, "ambient_enabled"),
    WRIST(SettingsPage.DISPLAY, "wrist", SettingsTable.GLOBAL, "ambient_tilt_to_wake"),
    TOUCH(SettingsPage.DISPLAY, "touch", SettingsTable.GLOBAL, "ambient_touch_to_wake"),
    BEZEL(SettingsPage.DISPLAY, "bezel", SettingsTable.GLOBAL, "setting_wake_by_turning_bezel"),
    TIMEOUT(SettingsPage.DISPLAY, "time", SettingsTable.SYSTEM, "screen_off_timeout", intArrayOf(15000, 30000, 60000)),
    LAST_APP(SettingsPage.DISPLAY, "last", SettingsTable.GLOBAL, "setting_show_last_app_within_time", intArrayOf(0, 5)),
    PROTECTION(SettingsPage.BATTERY, "protect", SettingsTable.GLOBAL, "protect_battery"),
    AUTO_POWER(SettingsPage.BATTERY, "boot", SettingsTable.GLOBAL, "auto_boot_setting"),
    QUICK_START(SettingsPage.BUTTONS, "quick", SettingsTable.GLOBAL, "setting_action_button_start_method"),
    BACK_PRESS(SettingsPage.BUTTONS, "back", SettingsTable.GLOBAL, "setting_recent_key_short_press"),
    KNOCK(SettingsPage.BUTTONS, "knock", SettingsTable.GLOBAL, "setting_gesture_launch_on");

    fun accepts(value: Int) = value in allowed

    fun canRead(hasBezel: Boolean) = this != BEZEL || hasBezel

    fun known(raw: String?): Int? = raw?.toIntOrNull()?.takeIf { it.toString() == raw && accepts(it) }
}

internal object WatchSettingsProtocol {
    const val ASK = "watch-settings?"
    const val SET = "watch-setting"
    const val STATE = "watch-settings"
    const val OPEN = "watch-setting-open"

    data class Subscription(val page: SettingsPage, val session: Int)
    data class Ask(val subscription: Subscription, val on: Boolean)
    data class Edit(val setting: WatchSetting, val value: Int)
    data class Access(val system: Boolean, val secure: Boolean) {
        fun allows(setting: WatchSetting) = when (setting.table) {
            SettingsTable.SYSTEM -> system
            SettingsTable.GLOBAL -> secure
        }
    }

    fun session(json: JSONObject): Int? = (json.opt("session") as? Int)?.takeIf { it > 0 }
    fun editId(json: JSONObject): Int? = (json.opt("id") as? Int)?.takeIf { it > 0 }

    fun ask(json: JSONObject): Ask? {
        if (json.keys().asSequence().toSet() != setOf("t", "page", "session", "on") || json.opt("t") != ASK) return null
        val page = SettingsPage.entries.firstOrNull { it.code == json.opt("page") } ?: return null
        return Ask(Subscription(page, session(json) ?: return null), json.opt("on") as? Boolean ?: return null)
    }

    fun edit(json: JSONObject, subscription: Subscription): Edit? {
        if (json.keys().asSequence().toSet() != setOf("t", "session", "id", "setting", "value") || json.opt("t") != SET ||
            session(json) != subscription.session || editId(json) == null) return null
        val setting = WatchSetting.entries.firstOrNull {
            it.page == subscription.page && it.code == json.opt("setting")
        } ?: return null
        val value = (json.opt("value") as? Int)?.takeIf(setting::accepts) ?: return null
        return Edit(setting, value)
    }

    data class ReadBack(val value: Int?, val say: String? = null)

    /** Only run a write for a known current value. The read after it decides what to report. */
    fun change(
        edit: Edit, access: Access, hasBezel: Boolean, read: (WatchSetting) -> Int?,
        write: (WatchSetting, Int) -> Unit
    ): ReadBack {
        val (setting, value) = edit
        val before = if (setting.canRead(hasBezel)) read(setting)?.takeIf(setting::accepts) else null
        if (!setting.accepts(value)) return ReadBack(before, "The watch refused that value.")
        if (before == null) return ReadBack(null, "This watch doesn't report a supported value for that setting.")
        if (!access.allows(setting)) {
            return ReadBack(before, "Not Wearable is missing permission to change that setting. Set it on the watch.")
        }
        if (before == value) return ReadBack(before)
        runCatching { write(setting, value) }
        val after = read(setting)?.takeIf(setting::accepts)
        return ReadBack(after, if (after == value) null else "The watch didn't confirm the requested change.")
    }

    fun state(
        subscription: Subscription, access: Access, hasBezel: Boolean, values: Map<WatchSetting, Int>,
        id: Int? = null, say: String? = null
    ): JSONObject = JSONObject().put("t", STATE)
        .put("page", subscription.page.code).put("session", subscription.session)
        .put("system", access.system).put("secure", access.secure).put("bezel", hasBezel)
        .put("values", JSONObject().apply {
            for ((setting, value) in values) {
                if (setting.page == subscription.page && setting.canRead(hasBezel) && setting.accepts(value)) {
                    put(setting.code, value)
                }
            }
        })
        .apply {
            if (id != null) put("id", id)
            if (say != null) put("say", say)
        }

    // Samsung Classic variants with a physical rotating bezel. Touch bezels don't count.
    fun hasBezel(model: String): Boolean = listOf(
        "SM-L500", "SM-L505", "SM-R950", "SM-R955", "SM-R960", "SM-R965",
        "SM-R880", "SM-R885", "SM-R890", "SM-R895"
    ).any { model.startsWith(it, ignoreCase = true) }
}
