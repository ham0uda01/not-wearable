package com.notwearable.app.phone

import android.content.Context
import android.content.SharedPreferences
import com.notwearable.app.notification.AppAlerts
import com.notwearable.app.notification.AppNameResolver
import com.notwearable.app.settings.SettingsManager
import org.json.JSONArray
import org.json.JSONObject

/**
 * The watch's settings, kept on the iPhone, so a reset or a new watch gets them back. Health
 * data and workouts are on the iPhone already (in Health and in Not Wearable), so only the choices
 * made on the watch travel: alerts, muted apps, notifications, goals, bedtime. Sent only when
 * they changed.
 */
object Backup {
    private const val PREFS = "backup"
    private const val KEY_ASKED = "asked"
    private const val KEY_SENT = "sent"

    /** Which keys of a settings file travel. */
    internal class Keys(private val only: Set<String>? = null, private val skip: Set<String> = emptySet()) {
        operator fun contains(key: String) = (only == null || key in only) && key !in skip
    }

    /** Settings files that are backed up, without what belongs to this watch or this day only. */
    internal val FILES = mapOf(
        SettingsManager.PREFS_NAME to Keys(skip = setOf("onboarding_complete", "call_permissions_asked")),
        AppNameResolver.PREFS_NAME to Keys(),
        "morning" to Keys(skip = setOf("shown_day")),
        "notwearable_health_alerts" to
            Keys(only = setOf("heart_rate", "high", "low", "move", "move_from", "move_to", "move_days", "workout")),
        "bedtime" to Keys(only = setOf("enabled", "minute", "days")),
        "health_goals" to Keys(only = setOf("burn_kcal", "active_minutes")),
        // The rest of this file is what was logged, mood among it: that never goes into a backup
        "wellness" to Keys(only = setOf("water_goal", "kcal_goal", "cup", "cycles"))
    )

    /** Each value as [type, value], so it comes back as what it was. */
    fun snapshot(context: Context): JSONObject = JSONObject().apply {
        for ((file, keys) in FILES) {
            val values = JSONObject()
            for ((key, value) in context.getSharedPreferences(file, Context.MODE_PRIVATE).all) {
                if (key !in keys || value == null) continue
                values.put(key, when (value) {
                    is Boolean -> JSONArray().put("b").put(value)
                    is Int -> JSONArray().put("i").put(value)
                    is Long -> JSONArray().put("l").put(value)
                    is Float -> JSONArray().put("f").put(value.toDouble())
                    is String -> JSONArray().put("s").put(value)
                    is Set<*> -> JSONArray().put("set").put(JSONArray(value.map { it.toString() }))
                    else -> continue
                })
            }
            put(file, values)
        }
    }

    /** Puts saved settings back. Returns how many there were. */
    fun restore(context: Context, saved: JSONObject): Int =
        restore(saved) { context.getSharedPreferences(it, Context.MODE_PRIVATE).edit() }

    internal fun restore(saved: JSONObject, editFile: (String) -> SharedPreferences.Editor): Int {
        var count = 0
        val hasAppList = saved.optJSONObject(AppNameResolver.PREFS_NAME) != null
        for ((file, keys) in FILES) {
            val values = saved.optJSONObject(file) ?: continue
            val editor = editFile(file)
            // If supplied, the saved app list replaces this one, including an empty list.
            if (file == AppNameResolver.PREFS_NAME) editor.clear()
            if (hasAppList && file == SettingsManager.PREFS_NAME) {
                AppAlerts.appListSettings.filterNot(values::has).forEach { editor.remove(it) }
            }
            for (key in values.keys()) {
                if (key !in keys) continue
                val entry = values.optJSONArray(key) ?: continue
                if (put(editor, key, entry)) count++
            }
            editor.apply()
        }
        return count
    }

    private fun put(editor: SharedPreferences.Editor, key: String, entry: JSONArray): Boolean {
        when (entry.optString(0)) {
            "b" -> editor.putBoolean(key, entry.getBoolean(1))
            "i" -> editor.putInt(key, entry.getInt(1))
            "l" -> editor.putLong(key, entry.getLong(1))
            "f" -> editor.putFloat(key, entry.getDouble(1).toFloat())
            "s" -> editor.putString(key, entry.getString(1))
            "set" -> {
                val items = entry.getJSONArray(1)
                editor.putStringSet(key, List(items.length()) { items.getString(it) }.toSet())
            }
            else -> return false
        }
        return true
    }

    /** Asked the iPhone for a backup once, the first time this install met it. */
    fun hasAsked(context: Context) = prefs(context).getBoolean(KEY_ASKED, false)

    fun markAsked(context: Context) = prefs(context).edit().putBoolean(KEY_ASKED, true).apply()

    /** The snapshot when it differs from what the iPhone has, else null. */
    fun changed(context: Context): JSONObject? {
        val snapshot = snapshot(context)
        val text = snapshot.toString()
        return if (prefs(context).getString(KEY_SENT, null) == text) null else snapshot
    }

    fun markSent(context: Context, snapshot: JSONObject) =
        prefs(context).edit().putString(KEY_SENT, snapshot.toString()).apply()

    /** A new iPhone app has none: send it again. */
    fun forgetSent(context: Context) = prefs(context).edit().remove(KEY_SENT).apply()

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}
