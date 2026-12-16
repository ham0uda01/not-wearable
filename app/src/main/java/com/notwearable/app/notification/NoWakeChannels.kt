package com.notwearable.app.notification

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context

/**
 * One channel for notifications that must not turn the screen on: silent ones, and all of them
 * when "Turn On Screen" is off. An app can't tell the system "don't wake the screen" for a single
 * notification: what wakes it is a heads-up notification, which only high-importance channels
 * get. So these go to a channel with default importance: it still buzzes (unless the notification
 * is silent), but doesn't pop up.
 *
 * Like the alert channels, there's one for each vibration pattern and one without vibration, as
 * that can't be changed afterwards.
 */
object NoWakeChannels {
    private const val ID = "ancs_no_wake_v1"

    /** Makes sure the channel exists and returns its id. */
    fun idFor(context: Context, vibrate: Boolean, pattern: VibrationPattern): String {
        val nm = context.getSystemService(NotificationManager::class.java)
        val id = VibrationPattern.alertChannelId(ID, vibrate, pattern)
        if (nm.getNotificationChannel(id) == null) {
            // The settings changed. A channel that still has a notification showing stays until the next time.
            val showing = runCatching { nm.activeNotifications.mapNotNull { it.notification.channelId }.toSet() }.getOrNull()
            if (showing != null) {
                VibrationPattern.allAlertChannelIds(ID).filter { it != id && showing.none { channel -> channel == it || channel.startsWith(it + "_tone_") } }
                    .forEach { nm.deleteNotificationChannel(it) }
            }
            nm.createNotificationChannel(
                NotificationChannel(id, "Without Screen Wake", NotificationManager.IMPORTANCE_DEFAULT).apply {
                    description = "Silent notifications, and all of them when Turn On Screen is off"
                    enableVibration(vibrate)
                    vibrationPattern = if (vibrate) pattern.timings else null
                }
            )
        }
        return id
    }
}
