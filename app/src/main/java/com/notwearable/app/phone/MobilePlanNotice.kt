package com.notwearable.app.phone

import com.notwearable.app.notification.NotificationSounds
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.notwearable.app.R
import com.notwearable.app.ancs.AncsConstants
import com.notwearable.app.notification.NotificationChannels
import com.notwearable.app.settings.SettingsManager

/**
 * The iPhone asked for the watch's mobile plan screen. Android doesn't let an app in the
 * background open a screen, so a notification is shown, and a tap on it opens it.
 */
object MobilePlanNotice {
    // Below 1000: the iPhone's notifications have the numbers from there up
    private const val NOTIFICATION_ID = 51

    /** "tap" when the notification is waiting, "failed" when it couldn't be shown; [say] is for the iPhone. */
    data class Answer(val result: String, val say: String)

    fun show(context: Context): Answer {
        if (!MobilePlan.read(context).lte) return Answer("failed", "This watch has no LTE.")
        val found = MobilePlan.intents(context)
        val screen = MobilePlan.pick(found.keys) ?: return Answer("failed", MobilePlan.MANUAL)
        if (!NotificationManagerCompat.from(context).areNotificationsEnabled()) {
            return Answer("failed", "Notifications are off for Not Wearable on the watch. ${MobilePlan.MANUAL}")
        }
        val open = PendingIntent.getActivity(
            context, NOTIFICATION_ID, found.getValue(screen),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val text = "Tap to continue. ${screen.hint}"
        // Only the channels of the current Vibration setting exist
        val settings = SettingsManager(context)
        val channel = NotificationChannels.channelForCategory(
            AncsConstants.CATEGORY_OTHER, settings.isVibrationEnabled, settings.currentVibrationPattern
        )
        val notification = NotificationCompat.Builder(context, NotificationSounds.channel(context, channel))
            .setSmallIcon(R.drawable.ic_notwearable)
            .setContentTitle("Mobile Plan")
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        context.getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, notification)
        return Answer("tap", "Tap the notification on your watch. ${screen.hint}")
    }
}
