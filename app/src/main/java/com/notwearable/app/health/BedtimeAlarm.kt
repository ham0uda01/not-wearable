package com.notwearable.app.health

import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.media.AudioAttributes
import android.os.Build
import android.os.VibrationEffect
import android.os.VibratorManager
import android.text.format.DateFormat
import androidx.core.app.NotificationCompat
import com.notwearable.app.MainActivity
import com.notwearable.app.R
import com.notwearable.app.settings.SettingsManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import java.time.DayOfWeek
import java.time.ZoneId
import java.util.Date
import kotlin.coroutines.resume

/** Keeps the bedtime settings on the watch and one alarm for the next reminder. No iPhone needed. */
object BedtimeAlarm {
    const val ACTION_REMIND = "com.notwearable.app.bedtime.REMIND"
    const val EXTRA_AT = "at"

    private const val KEY_ENABLED = "enabled"
    private const val KEY_MINUTE = "minute"
    /** Days as bits, Monday first. */
    private const val KEY_DAYS = "days"
    private const val KEY_AT = "at"
    private const val KEY_FIRED_DAY = "fired_day"
    private const val REQUEST_CODE = 4201
    // Below 1000: the iPhone's notifications have the numbers from there up
    private const val NOTIFICATION_ID = 52
    private const val CHANNEL_ID = "notwearable_bedtime"

    private fun prefs(context: Context) = context.getSharedPreferences("bedtime", Context.MODE_PRIVATE)

    fun load(context: Context): Bedtime {
        val prefs = prefs(context)
        val bits = prefs.getInt(KEY_DAYS, 0x7F)
        return Bedtime(
            prefs.getBoolean(KEY_ENABLED, false), prefs.getInt(KEY_MINUTE, Bedtime.DEFAULT_MINUTE),
            DayOfWeek.entries.filter { bits and (1 shl it.ordinal) != 0 }.toSet()
        )
    }

    /** A change by the user: it may ring again today. */
    fun save(context: Context, bedtime: Bedtime) {
        prefs(context).edit()
            .putBoolean(KEY_ENABLED, bedtime.enabled)
            .putInt(KEY_MINUTE, bedtime.minute)
            .putInt(KEY_DAYS, bedtime.days.fold(0) { bits, day -> bits or (1 shl day.ordinal) })
            .remove(KEY_FIRED_DAY)
            .apply()
        schedule(context)
    }

    fun firedDay(context: Context): Long? =
        prefs(context).let { if (it.contains(KEY_FIRED_DAY)) it.getLong(KEY_FIRED_DAY, 0) else null }

    fun markFired(context: Context, at: Long) =
        prefs(context).edit().putLong(KEY_FIRED_DAY, Bedtime.dayOf(at, ZoneId.systemDefault())).apply()

    /** When the app starts: an alarm that is due this moment is left to arrive. */
    fun ensure(context: Context) {
        val at = prefs(context).getLong(KEY_AT, 0)
        val now = System.currentTimeMillis() / 1000
        if (at <= now && Bedtime.isDue(at, now, ZoneId.systemDefault(), firedDay(context))) return
        schedule(context)
    }

    /** Sets the alarm for the next reminder, or takes it away when there is none. */
    fun schedule(context: Context) {
        val alarms = context.getSystemService(AlarmManager::class.java)
        val at = load(context).next(System.currentTimeMillis() / 1000, ZoneId.systemDefault(), firedDay(context))
        prefs(context).edit().putLong(KEY_AT, at ?: 0).apply()
        val intent = PendingIntent.getBroadcast(
            context, REQUEST_CODE,
            Intent(context, BedtimeReceiver::class.java).setAction(ACTION_REMIND).putExtra(EXTRA_AT, at ?: 0L),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        if (at == null) {
            alarms.cancel(intent)
        } else if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S || alarms.canScheduleExactAlarms()) {
            alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at * 1000, intent)
        } else {
            alarms.setWindow(AlarmManager.RTC_WAKEUP, at * 1000, 10 * 60_000L, intent)
        }
    }

    /** Two soft taps, and a quiet note to say what they were. */
    fun remind(context: Context, at: Long) {
        if (SettingsManager(context).isVibrationEnabled) {
            val vibrator = context.getSystemService(VibratorManager::class.java).defaultVibrator
            // As an alarm, or a buzz from the background may be dropped
            @Suppress("DEPRECATION")
            vibrator.vibrate(
                VibrationEffect.createWaveform(longArrayOf(0, 150, 250, 150), intArrayOf(0, 90, 0, 90), -1),
                AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).build()
            )
        }
        val notifications = context.getSystemService(NotificationManager::class.java)
        notifications.createNotificationChannel(
            // Low: the buzz above is the only one
            NotificationChannel(CHANNEL_ID, "Bedtime", NotificationManager.IMPORTANCE_LOW)
        )
        val open = PendingIntent.getActivity(
            context, NOTIFICATION_ID, Intent(context, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        notifications.notify(
            NOTIFICATION_ID,
            NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_w_moon)
                .setContentTitle("Bedtime")
                .setContentText("Time to wind down, ${DateFormat.getTimeFormat(context).format(Date(at * 1000))}")
                .setContentIntent(open)
                .setAutoCancel(true)
                .build()
        )
    }

    fun isAsleep(context: Context, now: Long): Boolean = HealthRecorder.isEnabled(context) && Bedtime.isAsleep(
        context.getSharedPreferences(HealthStore.PREFS_NAME, Context.MODE_PRIVATE)
            .getLong(PassiveHealthService.KEY_ASLEEP_SINCE, 0),
        now
    )

    /** Asks the off-wrist sensor once. Null if the watch has none or it doesn't answer. */
    suspend fun isOnWrist(context: Context): Boolean? {
        val sensors = context.getSystemService(SensorManager::class.java)
        val sensor = sensors.getDefaultSensor(Sensor.TYPE_LOW_LATENCY_OFFBODY_DETECT, true) ?: return null
        var listener: SensorEventListener? = null
        return try {
            withTimeoutOrNull(3000) {
                suspendCancellableCoroutine<Boolean?> { answer ->
                    val once = object : SensorEventListener {
                        override fun onSensorChanged(event: SensorEvent) {
                            if (answer.isActive) answer.resume(event.values[0] > 0.5f)
                        }

                        override fun onAccuracyChanged(sensor: Sensor, accuracy: Int) = Unit
                    }
                    listener = once
                    if (!sensors.registerListener(once, sensor, SensorManager.SENSOR_DELAY_NORMAL)) {
                        answer.resume(null)
                    }
                }
            }
        } finally {
            listener?.let(sensors::unregisterListener)
        }
    }
}

/**
 * The reminder's alarm, and the moments an alarm is lost or wrong: a restart, an update, and a
 * change of the clock or time zone. Separate from BootReceiver, which needs a paired iPhone.
 */
class BedtimeReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != BedtimeAlarm.ACTION_REMIND) {
            BedtimeAlarm.schedule(context)
            return
        }
        val app = context.applicationContext
        val at = intent.getLongExtra(BedtimeAlarm.EXTRA_AT, 0)
        val now = System.currentTimeMillis() / 1000
        val due = BedtimeAlarm.load(app).enabled &&
            Bedtime.isDue(at, now, ZoneId.systemDefault(), BedtimeAlarm.firedDay(app))
        if (due) BedtimeAlarm.markFired(app, at)
        BedtimeAlarm.schedule(app)
        if (!due) return

        val pending = goAsync()
        CoroutineScope(Dispatchers.Main).launch {
            try {
                val onWrist = runCatching { BedtimeAlarm.isOnWrist(app) }.getOrNull()
                if (Bedtime.shouldBuzz(onWrist, BedtimeAlarm.isAsleep(app, now))) BedtimeAlarm.remind(app, at)
            } finally {
                pending.finish()
            }
        }
    }
}
