package com.notwearable.app.notification

import android.content.Context
import android.content.SharedPreferences
import com.notwearable.app.settings.SettingsManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** What an iPhone app's notifications do on the watch. The codes are saved and sent: don't rename them. */
enum class AppMode(val code: String, val title: String) {
    BUZZ("buzz", "Buzz"),
    /** Shown without a buzz. */
    SILENT("silent", "Silent"),
    OFF("off", "Off");

    val next: AppMode get() = entries[(ordinal + 1) % entries.size]

    companion object {
        fun of(code: String?): AppMode? = entries.find { it.code == code }
    }
}

/**
 * Which iPhone apps reach the wrist, and how. Set on the watch or in the iPhone app; kept in the
 * settings file, so they're part of the backup. One for the whole process.
 */
object AppAlerts {
    private const val KEY_OFF = "muted_apps"
    private const val KEY_SILENT = "silent_apps"
    private const val KEY_SEEN = "seen_apps"
    private const val KEY_NEW_APPS = "new_apps"
    private const val KEY_QUIET_WHILE_UNLOCKED = "quiet_while_unlocked"
    private const val KEY_TURN_ON_SCREEN = "alert_turn_on_screen"
    private const val KEY_FULL_TEXT = "alert_full_text"
    private const val KEY_HIDE_DETAILS = "alert_hide_details"

    data class Rules(
        val off: Set<String> = emptySet(),
        val silent: Set<String> = emptySet(),
        /** Apps that have sent something before: [newApps] doesn't apply to them. */
        val seen: Set<String> = emptySet(),
        val newApps: AppMode = AppMode.BUZZ,
        val quietWhileUnlocked: Boolean = false,
        /** Whether a notification that arrives turns the screen on. */
        val turnOnScreen: Boolean = true,
        /** The whole message, or a short version of it. */
        val fullText: Boolean = true,
        /** Only the app's name and "New notification", until the user taps it. */
        val hideDetails: Boolean = false
    ) {
        /** Silent notifications never wake the screen. */
        fun wakesScreen(silent: Boolean): Boolean = turnOnScreen && !silent

        fun modeOf(app: String): AppMode = when (app) {
            in off -> AppMode.OFF
            in silent -> AppMode.SILENT
            else -> AppMode.BUZZ
        }

        fun with(app: String, mode: AppMode) = copy(
            off = if (mode == AppMode.OFF) off + app else off - app,
            silent = if (mode == AppMode.SILENT) silent + app else silent - app,
            seen = seen + app
        )

        /** [app] sent something: the first time, it gets the mode for new apps. */
        fun meeting(app: String): Rules = when {
            app in seen -> this
            // Chosen before the app was counted as seen
            app in off || app in silent -> copy(seen = seen + app)
            else -> with(app, newApps)
        }
    }

    private lateinit var prefs: SharedPreferences
    private val _rules = MutableStateFlow(Rules())
    val rules: StateFlow<Rules> = _rules.asStateFlow()

    /** Also when a backup is put back. Held here, as preferences only keep a weak reference. */
    private val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> reload() }

    /** Called once, when the app's process starts. */
    fun init(context: Context) {
        prefs = context.getSharedPreferences(SettingsManager.PREFS_NAME, Context.MODE_PRIVATE)
        reload()
        // From before apps were counted as seen
        val known = AppNameResolver.knownApps(context).map { it.first }
        change { it.copy(seen = it.seen + known) }
        prefs.registerOnSharedPreferenceChangeListener(listener)
    }

    /** For a notification from [app] that just arrived. */
    fun meet(app: String): AppMode = change { it.meeting(app) }.modeOf(app)

    fun setMode(app: String, mode: AppMode) = change { it.with(app, mode) }
    fun setNewApps(mode: AppMode) = change { it.copy(newApps = mode) }
    fun setQuietWhileUnlocked(on: Boolean) = change { it.copy(quietWhileUnlocked = on) }
    fun setTurnOnScreen(on: Boolean) = change { it.copy(turnOnScreen = on) }
    fun setFullText(on: Boolean) = change { it.copy(fullText = on) }
    fun setHideDetails(on: Boolean) = change { it.copy(hideDetails = on) }

    @Synchronized
    private fun change(edit: (Rules) -> Rules): Rules {
        val old = _rules.value
        val new = edit(old)
        if (new == old) return old
        _rules.value = new
        prefs.edit()
            .putStringSet(KEY_OFF, new.off)
            .putStringSet(KEY_SILENT, new.silent)
            .putStringSet(KEY_SEEN, new.seen)
            .putString(KEY_NEW_APPS, new.newApps.code)
            .putBoolean(KEY_QUIET_WHILE_UNLOCKED, new.quietWhileUnlocked)
            .putBoolean(KEY_TURN_ON_SCREEN, new.turnOnScreen)
            .putBoolean(KEY_FULL_TEXT, new.fullText)
            .putBoolean(KEY_HIDE_DETAILS, new.hideDetails)
            .apply()
        return new
    }

    @Synchronized
    private fun reload() {
        fun apps(key: String) = prefs.getStringSet(key, null).orEmpty().toSet()
        _rules.value = Rules(
            apps(KEY_OFF), apps(KEY_SILENT), apps(KEY_SEEN),
            AppMode.of(prefs.getString(KEY_NEW_APPS, null)) ?: AppMode.BUZZ,
            prefs.getBoolean(KEY_QUIET_WHILE_UNLOCKED, false),
            prefs.getBoolean(KEY_TURN_ON_SCREEN, true),
            prefs.getBoolean(KEY_FULL_TEXT, true),
            prefs.getBoolean(KEY_HIDE_DETAILS, false)
        )
    }
}
