package com.notwearable.app.settings

import android.content.Context
import android.content.SharedPreferences
import com.notwearable.app.ancs.AncsConstants
import com.notwearable.app.notification.NotificationChannels
import com.notwearable.app.notification.NotificationSounds
import com.notwearable.app.notification.VibrationPattern
import com.notwearable.app.phone.PhoneLink
import com.notwearable.app.tile.ConnectionTileService
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Persisted app settings for notification filtering, vibration, and behavior.
 */
class SettingsManager(context: Context) {

    companion object {
        const val PREFS_NAME = "notwearable_settings"

        // Keys
        private const val KEY_ONBOARDING_COMPLETE = "onboarding_complete"
        private const val KEY_VIBRATION_ENABLED = "vibration_enabled"
        private const val KEY_VIBRATION_PATTERN = "vibration_pattern"
        private const val KEY_RESPECT_DND = "respect_dnd"
        private const val KEY_SHOW_PRE_EXISTING = "show_pre_existing"
        private const val KEY_SHOW_SILENT = "show_silent"
        private const val KEY_SHOW_PHONE_INFO = "show_phone_info"
        private const val KEY_CALLS_ON_WATCH = "calls_on_watch"
        private const val KEY_PHONE_BATTERY_ALERT = "phone_battery_alert"
        private const val KEY_CALL_PATTERN = "call_vibration_pattern"
        private const val KEY_NOTIFICATION_TONE = "notification_tone"
        private const val KEY_LEFT_BEHIND_MODE = "left_behind_mode"
        private const val KEY_LEFT_BEHIND_ALERT = "left_behind_alert"
        private const val KEY_CALL_PERMISSIONS_ASKED = "call_permissions_asked"
        private const val KEY_CATEGORY_PREFIX = "category_enabled_"

        fun savedNotificationTone(context: Context): String =
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getString(KEY_NOTIFICATION_TONE, NotificationSounds.DEFAULT) ?: NotificationSounds.DEFAULT
    }

    private val appContext = context.applicationContext
    private val prefs: SharedPreferences =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    // Observable state
    private val _vibrationEnabled = MutableStateFlow(prefs.getBoolean(KEY_VIBRATION_ENABLED, true))
    val vibrationEnabled: StateFlow<Boolean> = _vibrationEnabled.asStateFlow()

    private val _vibrationPattern = MutableStateFlow(VibrationPattern.of(prefs.getString(KEY_VIBRATION_PATTERN, null)))
    val vibrationPattern: StateFlow<VibrationPattern> = _vibrationPattern.asStateFlow()

    /** So a change from elsewhere (the iPhone, a restored backup) shows up in every instance. */
    private val changeListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        when (key) {
            KEY_VIBRATION_ENABLED -> _vibrationEnabled.value = isVibrationEnabled
            KEY_VIBRATION_PATTERN -> _vibrationPattern.value = currentVibrationPattern
            KEY_CALL_PATTERN -> _callPattern.value = currentCallPattern
            KEY_LEFT_BEHIND_MODE, KEY_LEFT_BEHIND_ALERT -> _leftBehindMode.value = leftBehindMode
        }
    }

    private val _respectDnd = MutableStateFlow(prefs.getBoolean(KEY_RESPECT_DND, true))
    val respectDnd: StateFlow<Boolean> = _respectDnd.asStateFlow()

    private val _showPreExisting = MutableStateFlow(prefs.getBoolean(KEY_SHOW_PRE_EXISTING, false))
    val showPreExisting: StateFlow<Boolean> = _showPreExisting.asStateFlow()

    private val _showSilent = MutableStateFlow(prefs.getBoolean(KEY_SHOW_SILENT, false))
    val showSilent: StateFlow<Boolean> = _showSilent.asStateFlow()

    private val _showPhoneInfo = MutableStateFlow(prefs.getBoolean(KEY_SHOW_PHONE_INFO, true))
    val showPhoneInfo: StateFlow<Boolean> = _showPhoneInfo.asStateFlow()

    /**
     * Phone name and battery on the connection tile. Read straight from SharedPreferences,
     * like [isVibrationEnabled], since the tile uses its own SettingsManager instance.
     */
    val isPhoneInfoShown: Boolean
        get() = prefs.getBoolean(KEY_SHOW_PHONE_INFO, true)

    val isOnboardingComplete: Boolean
        get() = prefs.getBoolean(KEY_ONBOARDING_COMPLETE, false)

    fun setOnboardingComplete() {
        prefs.edit().putBoolean(KEY_ONBOARDING_COMPLETE, true).apply()
    }

    /**
     * Read straight from SharedPreferences (shared by every SettingsManager instance), so a
     * change made from another instance is never missed when picking a notification channel.
     */
    val isVibrationEnabled: Boolean
        get() = prefs.getBoolean(KEY_VIBRATION_ENABLED, true)

    fun setVibrationEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_VIBRATION_ENABLED, enabled).apply()
        _vibrationEnabled.value = enabled
        createChannels()
    }

    /** Read straight from SharedPreferences, like [isVibrationEnabled]. */
    val currentVibrationPattern: VibrationPattern
        get() = VibrationPattern.of(prefs.getString(KEY_VIBRATION_PATTERN, null))

    /** How notifications buzz. It's part of the backup, so [createChannels] also runs after a restore. */
    fun setVibrationPattern(pattern: VibrationPattern) {
        if (pattern == currentVibrationPattern) return
        prefs.edit().putString(KEY_VIBRATION_PATTERN, pattern.code).apply()
        _vibrationPattern.value = pattern
        createChannels()
        PhoneLink.sendAlertRules()
    }

    val currentCallPattern: VibrationPattern
        get() = VibrationPattern.of(prefs.getString(KEY_CALL_PATTERN, null))

    private val _callPattern = MutableStateFlow(currentCallPattern)
    val callPattern = _callPattern.asStateFlow()

    fun setCallPattern(pattern: VibrationPattern) {
        if (pattern == currentCallPattern) return
        prefs.edit().putString(KEY_CALL_PATTERN, pattern.code).apply()
        createChannels()
    }

    val notificationTone: String get() = savedNotificationTone(appContext)

    fun setNotificationTone(id: String) {
        if (id == notificationTone || NotificationSounds.choices(appContext).none { it.id == id }) return
        prefs.edit().putString(KEY_NOTIFICATION_TONE, id).apply()
        NotificationSounds.prune(appContext)
    }

    /** Makes the notification channels for the saved vibration choices. */
    fun createChannels() {
        _vibrationEnabled.value = isVibrationEnabled
        _vibrationPattern.value = currentVibrationPattern
        NotificationChannels.createAll(appContext, isVibrationEnabled, currentVibrationPattern, currentCallPattern)
        NotificationSounds.prune(appContext)
    }

    fun setRespectDnd(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_RESPECT_DND, enabled).apply()
        _respectDnd.value = enabled
    }

    fun setShowPreExisting(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_SHOW_PRE_EXISTING, enabled).apply()
        _showPreExisting.value = enabled
    }

    fun setShowSilent(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_SHOW_SILENT, enabled).apply()
        _showSilent.value = enabled
    }

    private val _callsOnWatch = MutableStateFlow(prefs.getBoolean(KEY_CALLS_ON_WATCH, true))
    val callsOnWatch: StateFlow<Boolean> = _callsOnWatch.asStateFlow()

    /**
     * Answer calls on the watch (see WatchCalls). On by default, so a first pairing sets up
     * calls too; it only takes effect once the phone permissions are granted.
     * Read straight from SharedPreferences.
     */
    val isCallsOnWatchEnabled: Boolean
        get() = prefs.getBoolean(KEY_CALLS_ON_WATCH, true)

    /** The phone permissions for calls were asked for at startup once already (don't nag). */
    val callPermissionsAsked: Boolean
        get() = prefs.getBoolean(KEY_CALL_PERMISSIONS_ASKED, false)

    fun markCallPermissionsAsked() {
        prefs.edit().putBoolean(KEY_CALL_PERMISSIONS_ASKED, true).apply()
    }

    fun setCallsOnWatch(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_CALLS_ON_WATCH, enabled).apply()
        _callsOnWatch.value = enabled
    }

    private val _phoneBatteryAlert = MutableStateFlow(prefs.getBoolean(KEY_PHONE_BATTERY_ALERT, true))
    val phoneBatteryAlert: StateFlow<Boolean> = _phoneBatteryAlert.asStateFlow()

    /** Buzz the watch when the iPhone's battery drops low. Read straight from SharedPreferences. */
    val isPhoneBatteryAlertEnabled: Boolean
        get() = prefs.getBoolean(KEY_PHONE_BATTERY_ALERT, true)

    fun setPhoneBatteryAlert(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_PHONE_BATTERY_ALERT, enabled).apply()
        _phoneBatteryAlert.value = enabled
    }

    enum class LeftBehindMode(val code: String, val title: String, val vibrates: Boolean, val sounds: Boolean) {
        OFF("off", "Off", false, false),
        VIBRATION("vibration", "Vibration", true, false),
        SOUND("sound", "Sound", false, true),
        BOTH("both", "Sound and Vibration", true, true);

        val next get() = entries[(ordinal + 1) % entries.size]

        companion object {
            fun of(code: String?) = entries.firstOrNull { it.code == code }
        }
    }

    val leftBehindMode: LeftBehindMode
        get() = LeftBehindMode.of(prefs.getString(KEY_LEFT_BEHIND_MODE, null))
            ?: if (prefs.getBoolean(KEY_LEFT_BEHIND_ALERT, true)) LeftBehindMode.BOTH else LeftBehindMode.OFF

    private val _leftBehindMode = MutableStateFlow(leftBehindMode)
    val leftBehind = _leftBehindMode.asStateFlow()

    init {
        prefs.registerOnSharedPreferenceChangeListener(changeListener)
    }

    fun setLeftBehindMode(mode: LeftBehindMode) {
        // Keep the old boolean meaningful if an older app reads the same backup.
        prefs.edit().putString(KEY_LEFT_BEHIND_MODE, mode.code)
            .putBoolean(KEY_LEFT_BEHIND_ALERT, mode != LeftBehindMode.OFF).apply()
    }

    fun setShowPhoneInfo(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_SHOW_PHONE_INFO, enabled).apply()
        _showPhoneInfo.value = enabled
        ConnectionTileService.requestUpdate(appContext)
    }

    /**
     * Check if a given ANCS category is enabled for forwarding.
     * All categories are enabled by default.
     */
    fun isCategoryEnabled(categoryId: Byte): Boolean {
        return prefs.getBoolean(KEY_CATEGORY_PREFIX + categoryId, true)
    }

    fun setCategoryEnabled(categoryId: Byte, enabled: Boolean) {
        prefs.edit().putBoolean(KEY_CATEGORY_PREFIX + categoryId, enabled).apply()
    }

    /**
     * Get all category filter states as a map.
     */
    fun getAllCategoryFilters(): Map<Byte, Boolean> {
        val categories = listOf(
            AncsConstants.CATEGORY_OTHER,
            AncsConstants.CATEGORY_INCOMING_CALL,
            AncsConstants.CATEGORY_MISSED_CALL,
            AncsConstants.CATEGORY_VOICEMAIL,
            AncsConstants.CATEGORY_SOCIAL,
            AncsConstants.CATEGORY_SCHEDULE,
            AncsConstants.CATEGORY_EMAIL,
            AncsConstants.CATEGORY_NEWS,
            AncsConstants.CATEGORY_HEALTH_AND_FITNESS,
            AncsConstants.CATEGORY_BUSINESS_AND_FINANCE,
            AncsConstants.CATEGORY_LOCATION,
            AncsConstants.CATEGORY_ENTERTAINMENT
        )
        return categories.associateWith { isCategoryEnabled(it) }
    }
}
