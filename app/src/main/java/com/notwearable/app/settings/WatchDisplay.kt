package com.notwearable.app.settings

import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.provider.Settings
import androidx.core.app.NotificationCompat
import com.notwearable.app.R
import com.notwearable.app.ancs.AncsConstants
import com.notwearable.app.notification.NotificationChannels

/** The closest settings page to offer for a row that is set on the watch. */
enum class DisplaySetting(
    val code: String, val title: String, val actions: List<String>, val where: String, val legacy: Boolean = true
) {
    ALWAYS_ON(
        "aod", "Always-on Display", listOf(Settings.ACTION_DISPLAY_SETTINGS, Settings.ACTION_SETTINGS),
        "Settings → Display → Always On Display"
    ),
    RAISE_TO_WAKE(
        "wake", "Raise Wrist to Wake", listOf(Settings.ACTION_DISPLAY_SETTINGS, Settings.ACTION_SETTINGS),
        "Settings → Display, then look for Raise wrist to wake"
    ),
    BUTTONS(
        "buttons", "Buttons", listOf(Settings.ACTION_SETTINGS),
        "Settings → Buttons and gestures (on some watches, Advanced features → Customize buttons)"
    ),
    DISPLAY(
        "display", "Display", listOf(Settings.ACTION_DISPLAY_SETTINGS, Settings.ACTION_SETTINGS),
        "Settings → Display", legacy = false
    ),
    BATTERY(
        "battery", "Battery", listOf(Intent.ACTION_POWER_USAGE_SUMMARY, Settings.ACTION_SETTINGS),
        "Settings → Battery", legacy = false
    ),
    POWER_SAVING(
        "power", "Power saving", listOf(Settings.ACTION_BATTERY_SAVER_SETTINGS, Settings.ACTION_SETTINGS),
        "Settings → Battery → Power saving", legacy = false
    );

    companion object {
        fun of(code: String?): DisplaySetting? = entries.firstOrNull { it.code == code }
    }
}

object WatchDisplay {
    const val UNKNOWN_STATE = "Set on the watch"

    /** The first action [resolves] says some app handles, and whether it's more than all of Settings. */
    fun pick(setting: DisplaySetting, resolves: (String) -> Boolean): Pair<String, Boolean>? {
        val index = setting.actions.indexOfFirst(resolves)
        return if (index < 0) null else setting.actions[index].let { it to (it != Settings.ACTION_SETTINGS) }
    }

    // Below 1000: the iPhone's notifications have the numbers from there up
    private const val NOTIFICATION_ID = 50

    /** The closest page that exists on this watch, and whether it's the one asked for. */
    private fun find(context: Context, setting: DisplaySetting): Pair<String, Boolean>? =
        pick(setting) { context.packageManager.resolveActivity(Intent(it), 0) != null }

    private fun page(action: String) = Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    /** From a tap on the watch: opens the page. False when the watch has none to open. */
    fun open(context: Context, setting: DisplaySetting): Boolean {
        val (action, _) = find(context, setting) ?: return false
        return try {
            context.startActivity(page(action))
            true
        } catch (e: ActivityNotFoundException) {
            false
        } catch (e: SecurityException) {
            false
        }
    }

    /**
     * From the iPhone. Android doesn't let an app in the background put a screen up, so the
     * watch shows a notification and the tap on it opens the page. Returns what to tell the iPhone.
     */
    fun openFromPhone(context: Context, code: String, legacy: Boolean = true): String {
        val setting = DisplaySetting.of(code)?.takeIf { it.legacy == legacy }
            ?: return answer(null, null, notified = false)
        val found = find(context, setting)
        val manager = context.getSystemService(NotificationManager::class.java)
        // Only the channels of the current Vibration setting exist
        val settings = SettingsManager(context)
        val channel = NotificationChannels.channelForCategory(
            AncsConstants.CATEGORY_OTHER, settings.isVibrationEnabled, settings.currentVibrationPattern
        )
        val notified = found != null && manager.areNotificationsEnabled() &&
            manager.getNotificationChannel(channel).let { it != null && it.importance != NotificationManager.IMPORTANCE_NONE }
        if (found != null && notified) {
            val tap = PendingIntent.getActivity(
                context, setting.ordinal, page(found.first),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val text = if (found.second) "Tap to open it." else "Tap, then go to ${setting.where}."
            manager.notify(
                NOTIFICATION_ID,
                NotificationCompat.Builder(context, channel)
                    .setSmallIcon(R.drawable.ic_notwearable)
                    .setContentTitle(setting.title)
                    .setContentText(text)
                    .setStyle(NotificationCompat.BigTextStyle().bigText(text))
                    .setContentIntent(tap)
                    .setAutoCancel(true)
                    .build()
            )
        }
        return answer(setting, found, notified)
    }

    /** What the watch tells the iPhone after being asked to open [setting]. */
    fun answer(setting: DisplaySetting?, found: Pair<String, Boolean>?, notified: Boolean): String = when {
        setting == null -> "The watch doesn't know that setting."
        found == null || !notified -> "Open ${setting.where} on the watch."
        found.second -> "Tap the notification on the watch to open ${setting.title}."
        else -> "Tap the notification on the watch, then go to ${setting.where}."
    }
}
