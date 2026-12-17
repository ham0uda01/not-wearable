package com.notwearable.app.health

import com.notwearable.app.notification.NotificationSounds
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import android.text.format.DateFormat
import android.util.Log
import androidx.concurrent.futures.await
import androidx.core.app.NotificationCompat
import androidx.health.services.client.HealthServices
import androidx.health.services.client.data.ExerciseTrackedStatus
import androidx.health.services.client.data.UserActivityInfo
import androidx.health.services.client.data.UserActivityState
import com.notwearable.app.R
import com.notwearable.app.health.HealthAlerts.Exercise
import com.notwearable.app.health.HealthAlerts.Situation
import com.notwearable.app.phone.DoNotDisturb
import com.notwearable.app.service.PhoneSwitch
import com.notwearable.app.ui.WorkoutActivity
import com.notwearable.app.workout.Sport
import com.notwearable.app.workout.WorkoutRecorder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.time.ZoneId
import java.util.Date

/**
 * Gathers what [HealthAlerts] needs, keeps the little it must remember, and shows the alerts.
 * It never measures anything itself: it only looks at data Health Services already delivered,
 * and costs a few small database reads when a batch arrives.
 */
object HealthAlertRunner {

    private const val TAG = "HealthAlertRunner"

    const val HEART_RATE_CHANNEL_ID = "notwearable_alert_heart_rate"
    const val MOVE_CHANNEL_ID = "notwearable_alert_move"
    const val WORKOUT_CHANNEL_ID = "notwearable_alert_workout"
    // Below 1000: the iPhone's notifications have the numbers from there up
    private const val HEART_RATE_NOTIFICATION_ID = 53
    private const val MOVE_NOTIFICATION_ID = 54
    private const val WORKOUT_NOTIFICATION_ID = 55

    /** The Workout app opens on this sport (its code) when it is given. */
    const val EXTRA_SPORT = "com.notwearable.app.workout.SPORT"

    /** How often to see whether it is time to move. The timer doesn't wake the watch. */
    private const val MOVE_CHECK_MS = 5 * 60_000L
    /** A state we never heard the end of, e.g. because the app was stopped, doesn't last forever. */
    private const val STALE_EXERCISE_S = 4 * 3600L
    private const val STALE_SLEEP_S = 14 * 3600L
    /** How far back stored records are read; more than any rule looks. */
    private const val READ_BACK_S = 2 * 3600L
    private const val EXERCISE_CHECK_MS = 5_000L
    /** The question isn't worth asking later: the workout is over or half done. */
    private const val WORKOUT_PROMPT_MS = 10 * 60_000L

    private const val KEY_HR_ALERT_AT = "hr_alert_at"
    private const val KEY_MOVE_ALERT_AT = "move_alert_at"
    private const val KEY_DATA_AT = "data_at"
    private const val KEY_EXERCISE_SINCE = "exercise_since"
    private const val KEY_EXERCISE_END = "exercise_end"
    private const val KEY_WORKOUT_END = "workout_end"
    private const val KEY_ASLEEP_SINCE = "asleep_since"
    private const val KEY_ASLEEP_END = "asleep_end"
    private const val KEY_STATE_AT = "state_at"
    private const val KEY_WRIST_ON = "wrist_on"
    private const val KEY_WORN_SINCE = "worn_since"
    private const val KEY_ASKED_FOR = "asked_for"
    private const val KEY_ASKED_AT = "asked_at"

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private fun nowS() = System.currentTimeMillis() / 1000

    /** Start of this boot: nothing before it was observed. */
    private fun bootS() = nowS() - SystemClock.elapsedRealtime() / 1000

    fun createChannels(context: Context) {
        val nm = context.getSystemService(NotificationManager::class.java)
        fun channel(id: String, name: String, description: String, pattern: LongArray) =
            NotificationChannel(id, name, NotificationManager.IMPORTANCE_HIGH).apply {
                this.description = description
                setShowBadge(false)
                enableVibration(true)
                vibrationPattern = pattern
            }
        nm.createNotificationChannels(
            listOf(
                channel(HEART_RATE_CHANNEL_ID, "Heart rate", "A heart rate that stayed high or low while resting", longArrayOf(0, 300, 150, 300)),
                channel(MOVE_CHANNEL_ID, "Time to move", "A reminder after a long time without steps", longArrayOf(0, 200, 100, 200)),
                channel(WORKOUT_CHANNEL_ID, "Workout detected", "Asks whether to record a workout the watch noticed", longArrayOf(0, 200, 100, 200))
            )
        )
    }

    // What the watch is doing

    private fun situation(context: Context, now: Long): Situation {
        val prefs = HealthAlertSettings.prefs(context)
        val state = HealthGattServer.instance?.monitor?.state?.value
        val asleepSince = prefs.getLong(KEY_ASLEEP_SINCE, 0)
        return Situation(
            now = now,
            onWrist = state?.onWrist,
            charging = state?.charging == true,
            asleep = asleepSince != 0L && now - asleepSince < STALE_SLEEP_S,
            doNotDisturb = DoNotDisturb.isOn(context),
            usingAndroid = PhoneSwitch.isAndroid(context),
            recording = HealthRecorder.isEnabled(context)
        )
    }

    private fun exercise(context: Context, now: Long): Exercise {
        val prefs = HealthAlertSettings.prefs(context)
        val live = WorkoutRecorder.live.value
        val since = prefs.getLong(KEY_EXERCISE_SINCE, 0).takeIf { it != 0L && now - it < STALE_EXERCISE_S } ?: 0L
        val workoutActive = live.isRunning || live.phase == WorkoutRecorder.Phase.ENDING
        return Exercise(
            activeSince = if (workoutActive) live.startedAt.coerceAtLeast(1) else since,
            lastEnd = maxOf(prefs.getLong(KEY_EXERCISE_END, 0), prefs.getLong(KEY_WORKOUT_END, 0))
        )
    }

    /** Lives as long as the service: follows the wrist and workouts, and checks for time to move. */
    suspend fun run(context: Context, monitor: WatchMonitor) = coroutineScope {
        launch {
            monitor.state.map { it.onWrist }.distinctUntilChanged().collect { onWristChanged(context, it) }
        }
        launch {
            var wasRunning = false
            WorkoutRecorder.live.map { it.isRunning || it.phase == WorkoutRecorder.Phase.ENDING }
                .distinctUntilChanged().collect { running ->
                    if (wasRunning && !running) {
                        HealthAlertSettings.prefs(context).edit().putLong(KEY_WORKOUT_END, nowS()).apply()
                    }
                    wasRunning = running
                }
        }
        launch {
            while (true) {
                delay(MOVE_CHECK_MS)
                checkMove(context)
            }
        }
    }

    private fun onWristChanged(context: Context, onWrist: Boolean?) {
        val prefs = HealthAlertSettings.prefs(context)
        val known = if (prefs.contains(KEY_WRIST_ON)) prefs.getBoolean(KEY_WRIST_ON, false) else null
        if (onWrist == null || onWrist == known) return
        // Only a real change starts the clock: the first report after a restart isn't one
        val edit = prefs.edit().putBoolean(KEY_WRIST_ON, onWrist)
        if (onWrist) edit.putLong(KEY_WORN_SINCE, nowS())
        edit.apply()
    }

    // Data arrived

    /** Called after a batch was stored; the data points carry the times they were measured at. */
    fun onData(context: Context) {
        // Alerts must never get in the way of recording
        runCatching { checkAfterData(context) }.onFailure { Log.w(TAG, "Alert check failed", it) }
    }

    private fun checkAfterData(context: Context) {
        val config = HealthAlertSettings.current(context)
        if (!config.heartRate && !config.move) return
        val now = nowS()
        HealthAlertSettings.prefs(context).edit().putLong(KEY_DATA_AT, now).apply()
        if (config.heartRate) checkHeartRate(context, config, now)
        if (config.move) checkMove(context)
    }

    @Synchronized
    private fun checkHeartRate(context: Context, config: HealthAlertConfig, now: Long) {
        val prefs = HealthAlertSettings.prefs(context)
        val store = HealthStore.get(context)
        val since = now - READ_BACK_S
        val alert = HealthAlerts.heartRateAlert(
            config.limits, situation(context, now), exercise(context, now),
            store.recent(HealthType.HEART_RATE, since), store.recent(HealthType.STEPS, since),
            store.recent(HealthType.SLEEP, since), prefs.getLong(KEY_HR_ALERT_AT, 0)
        ) ?: return
        prefs.edit().putLong(KEY_HR_ALERT_AT, now).apply()
        Log.i(TAG, "Heart rate alert: ${alert.direction} ${alert.limit}")
        val time = DateFormat.getTimeFormat(context)
        notify(
            context, HEART_RATE_NOTIFICATION_ID,
            NotificationCompat.Builder(context, NotificationSounds.channel(context, HEART_RATE_CHANNEL_ID))
                .setSmallIcon(R.drawable.ic_notif_health)
                .setContentTitle("Heart rate")
                .setContentText(alert.text)
                .setStyle(
                    NotificationCompat.BigTextStyle().bigText(
                        alert.text + ", from ${time.format(Date(alert.from * 1000))} " +
                            "to ${time.format(Date(alert.to * 1000))}. Not a medical device."
                    )
                )
                .setWhen(alert.to * 1000)
                .setShowWhen(true)
                .setAutoCancel(true)
                .setCategory(NotificationCompat.CATEGORY_STATUS)
        )
    }

    /** Also called every few minutes by [run], since a still wrist delivers few steps to react to. */
    @Synchronized
    fun checkMove(context: Context) {
        val config = HealthAlertSettings.current(context)
        if (!config.move) return
        val now = nowS()
        val prefs = HealthAlertSettings.prefs(context)
        val situation = situation(context, now)
        if (situation.silenced) return
        val exercise = exercise(context, now)
        // Put on, or unknown: only what was seen since this boot counts
        val wornSince = if (situation.onWrist == true) prefs.getLong(KEY_WORN_SINCE, 0) else 0L
        val quietSince = maxOf(
            wornSince, bootS(), prefs.getLong(KEY_ASLEEP_END, 0), prefs.getLong(KEY_MOVE_ALERT_AT, 0)
        )
        val steps = HealthStore.get(context).recent(HealthType.STEPS, now - READ_BACK_S)
        if (!HealthAlerts.timeToMove(
                config.hours, ZoneId.systemDefault(), situation, exercise, steps, quietSince,
                prefs.getLong(KEY_DATA_AT, 0)
            )
        ) return
        prefs.edit().putLong(KEY_MOVE_ALERT_AT, now).apply()
        Log.i(TAG, "Time to move")
        notify(
            context, MOVE_NOTIFICATION_ID,
            NotificationCompat.Builder(context, NotificationSounds.channel(context, MOVE_CHANNEL_ID))
                .setSmallIcon(R.drawable.ic_steps)
                .setContentTitle("Time to move")
                .setContentText("Few steps for about 50 minutes")
                .setAutoCancel(true)
                .setCategory(NotificationCompat.CATEGORY_REMINDER)
        )
    }

    // The watch says it is exercising

    /**
     * Called for every activity state Health Services reports; each carries the time the state
     * began. Repeats and old states change nothing.
     */
    fun onActivityInfo(context: Context, info: UserActivityInfo) {
        val prefs = HealthAlertSettings.prefs(context)
        val changedAt = info.stateChangeTime.epochSecond
        val state = info.userActivityState
        val exerciseType = info.exerciseInfo?.exerciseType?.id
        synchronized(this) {
            if (changedAt < prefs.getLong(KEY_STATE_AT, 0)) return
            val edit = prefs.edit().putLong(KEY_STATE_AT, changedAt)
            when {
                state == UserActivityState.USER_ACTIVITY_EXERCISE -> {
                    if (prefs.getLong(KEY_EXERCISE_SINCE, 0) == 0L) edit.putLong(KEY_EXERCISE_SINCE, changedAt)
                }
                prefs.getLong(KEY_EXERCISE_SINCE, 0) != 0L -> {
                    edit.putLong(KEY_EXERCISE_END, changedAt).remove(KEY_EXERCISE_SINCE)
                    context.getSystemService(NotificationManager::class.java).cancel(WORKOUT_NOTIFICATION_ID)
                }
            }
            when {
                state == UserActivityState.USER_ACTIVITY_ASLEEP -> {
                    if (prefs.getLong(KEY_ASLEEP_SINCE, 0) == 0L) edit.putLong(KEY_ASLEEP_SINCE, changedAt)
                }
                prefs.getLong(KEY_ASLEEP_SINCE, 0) != 0L -> edit.putLong(KEY_ASLEEP_END, changedAt).remove(KEY_ASLEEP_SINCE)
            }
            edit.apply()
        }
        if (state == UserActivityState.USER_ACTIVITY_EXERCISE && HealthAlertSettings.current(context).workout) {
            val app = context.applicationContext
            scope.launch { askToRecord(app, changedAt, HealthAlerts.sportFor(exerciseType)) }
        }
    }

    /** Null when Health Services can't tell whether an exercise is running. */
    internal suspend fun trackedWorkout(context: Context): Boolean? {
        if (WorkoutRecorder.live.value.phase != WorkoutRecorder.Phase.IDLE) return true
        return withTimeoutOrNull(EXERCISE_CHECK_MS) {
            try {
                HealthServices.getClient(context).exerciseClient.getCurrentExerciseInfoAsync().await()
                    .exerciseTrackedStatus != ExerciseTrackedStatus.NO_EXERCISE_IN_PROGRESS
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
        }
    }

    private suspend fun askToRecord(context: Context, changedAt: Long, sport: Sport?) {
        val busy = trackedWorkout(context) != false
        val prefs = HealthAlertSettings.prefs(context)
        synchronized(this) {
            val now = nowS()
            if (!HealthAlerts.askToRecord(
                    situation(context, now), changedAt, busy, prefs.getLong(KEY_ASKED_FOR, 0), prefs.getLong(KEY_ASKED_AT, 0)
                )
            ) return
            prefs.edit().putLong(KEY_ASKED_FOR, changedAt).putLong(KEY_ASKED_AT, now).apply()
        }
        Log.i(TAG, "Asking to record, sport ${sport?.title}")
        // The Workout app opens on the sport; it still waits for a tap on Start
        val open = PendingIntent.getActivity(
            context, 0,
            Intent(context, WorkoutActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                .apply { if (sport != null) putExtra(EXTRA_SPORT, sport.code) },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        notify(
            context, WORKOUT_NOTIFICATION_ID,
            NotificationCompat.Builder(context, NotificationSounds.channel(context, WORKOUT_CHANNEL_ID))
                .setSmallIcon(sport?.icon ?: R.drawable.ic_run)
                .setContentTitle("Start recording?")
                .setContentText(if (sport != null) "Looks like ${sport.title.lowercase()}" else "Looks like a workout")
                .setContentIntent(open)
                .addAction(R.drawable.ic_run, "Record", open)
                .setAutoCancel(true)
                .setTimeoutAfter(WORKOUT_PROMPT_MS)
                .setCategory(NotificationCompat.CATEGORY_RECOMMENDATION)
        )
    }

    private fun notify(context: Context, id: Int, builder: NotificationCompat.Builder) {
        runCatching {
            context.getSystemService(NotificationManager::class.java).notify(id, builder.build())
        }.onFailure { Log.w(TAG, "Couldn't show the alert", it) }
    }
}
