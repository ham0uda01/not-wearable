package com.notwearable.app

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import com.notwearable.app.health.BedtimeAlarm
import com.notwearable.app.health.HealthAlertRunner
import com.notwearable.app.health.StressCapture
import com.notwearable.app.notification.AppAlerts
import com.notwearable.app.notification.NotificationChannels
import com.notwearable.app.phone.PhoneLink
import com.notwearable.app.settings.SettingsManager
import com.notwearable.app.workout.WorkoutRecorder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class NotWearableApp : Application() {

    companion object {
        const val SERVICE_CHANNEL_ID = "notwearable_service"
        const val CONNECTION_ALERTS_CHANNEL_ID = "notwearable_connection_alerts"
        const val MEDIA_CHANNEL_ID = "notwearable_media"
        const val PHONE_BATTERY_CHANNEL_ID = "notwearable_phone_battery"
        const val REST_TIMER_CHANNEL_ID = "notwearable_rest_timer"
        const val LEFT_BEHIND_CHANNEL_ID = "notwearable_left_behind"
        const val FIND_WATCH_CHANNEL_ID = "notwearable_find_watch"
    }

    override fun onCreate() {
        super.onCreate()
        AppAlerts.init(this)
        StressCapture.init(this)
        PhoneLink.init(this)
        // In case the bedtime alarm was lost when the app was ended
        BedtimeAlarm.ensure(this)
        createServiceChannel()
        SettingsManager(this).createChannels()
        HealthAlertRunner.createChannels(this)
        // A workout that was cut off when Android ended the app
        CoroutineScope(Dispatchers.Default).launch {
            if (WorkoutRecorder.recover(this@NotWearableApp) != null) PhoneLink.sendWorkouts()
        }
    }

    private fun createServiceChannel() {
        val channel = NotificationChannel(
            SERVICE_CHANNEL_ID,
            getString(R.string.notification_channel_service),
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "Keeps BLE connection alive"
            setShowBadge(false)
        }

        val alerts = NotificationChannel(
            CONNECTION_ALERTS_CHANNEL_ID,
            "Connection alerts",
            NotificationManager.IMPORTANCE_DEFAULT
        ).apply {
            description = "Problems that stop phone notifications, like Bluetooth being off"
            setShowBadge(false)
        }

        val media = NotificationChannel(
            MEDIA_CHANNEL_ID,
            "Now playing",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "Music playing on your phone, with playback controls"
            setShowBadge(false)
        }

        val phoneBattery = NotificationChannel(
            PHONE_BATTERY_CHANNEL_ID,
            "Phone battery",
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "Alert when the phone's battery runs low"
            setShowBadge(false)
            enableVibration(true)
            vibrationPattern = longArrayOf(0, 200, 100, 200)
        }

        val restTimer = NotificationChannel(
            REST_TIMER_CHANNEL_ID,
            "Rest timer",
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "Rest timer finished"
            setShowBadge(false)
            enableVibration(true)
            // Long, insistent: has to be felt mid-workout with the arm in motion
            vibrationPattern = longArrayOf(0, 400, 150, 400, 150, 600)
        }

        // Silent: WatchRinger plays the sound and vibrates itself
        val findWatch = NotificationChannel(
            FIND_WATCH_CHANNEL_ID,
            "Find my watch",
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "When the iPhone is looking for the watch"
            setShowBadge(false)
            setSound(null, null)
            enableVibration(false)
        }

        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannels(
            listOf(channel, alerts, media, phoneBattery, restTimer, findWatch)
        )
    }
}
