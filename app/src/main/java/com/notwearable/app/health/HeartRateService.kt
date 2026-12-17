package com.notwearable.app.health

import android.Manifest
import android.app.AlarmManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.BatteryManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.notwearable.app.MainActivity
import com.notwearable.app.NotWearableApp
import com.notwearable.app.R
import com.notwearable.app.workout.WorkoutRecorder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Short sensor sessions for timed modes, or one wake-up listener for Continuous. */
class HeartRateService : Service(), SensorEventListener {
    companion object {
        private const val TAG = "HeartRateService"
        private const val NOTIFICATION_ID = 57
        private const val WAKE_ID = 57
        private const val ACTION_WAKE = "com.notwearable.app.HEART_RATE_WAKE"
        private const val ACTION_STRESS = "com.notwearable.app.MEASURE_STRESS"
        private const val CONTINUOUS_STRESS_MS = 5 * 60_000L
        private val _status = MutableStateFlow<String?>(null)
        val status = _status.asStateFlow()
        private val exercise = MutableStateFlow(false)

        fun activityChanged(exercising: Boolean) { exercise.value = exercising }

        @Volatile private var running: HeartRateService? = null

        private fun wanted(context: Context) =
            HealthRecorder.isEnabled(context) && HealthMeasurementSettings.state.value.usesSensor

        fun hasAccess(context: Context) =
            HealthRecorder.isGranted(context, Manifest.permission.BODY_SENSORS) &&
                (HealthRecorder.BACKGROUND_PERMISSION?.let { HealthRecorder.isGranted(context, it) } ?: true)

        fun ensure(context: Context) {
            val app = context.applicationContext
            val intent = Intent(app, HeartRateService::class.java)
            if (!wanted(app) || !hasAccess(app)) {
                app.getSystemService(AlarmManager::class.java).cancel(wakeIntent(app))
                _status.value = if (wanted(app)) "Allow background heart rate access on the watch." else null
                return
            }
            if (running != null || runCatching { app.startForegroundService(intent) }.isSuccess) return
            // A tap on the iPhone can arrive while Android forbids starting a foreground service.
            // An exact alarm for that user request may start the service when the watch is asleep.
            if (wakeAt(app, SystemClock.elapsedRealtime() + 1_000L)) {
                _status.value = "Starting heart rate measurement…"
            } else {
                _status.value = "Open Not Wearable on the watch to start heart rate measurement."
            }
        }

        fun measureStress(context: Context) {
            val problem = StressCapture.problem(context)
            if (problem != null) {
                StressCapture.explain(problem)
                return
            }
            StressCapture.explain("Starting measurement…")
            val intent = Intent(context, HeartRateService::class.java).setAction(ACTION_STRESS)
            try {
                context.startForegroundService(intent)
            } catch (_: RuntimeException) {
                StressCapture.explain("Open Stress on the watch to start a reading.")
            }
        }

        private fun wakeIntent(context: Context) = PendingIntent.getForegroundService(
            context, WAKE_ID, Intent(context, HeartRateService::class.java).setAction(ACTION_WAKE),
            PendingIntent.FLAG_IMMUTABLE
        )

        private fun wakeAt(context: Context, elapsed: Long): Boolean {
            val alarms = context.getSystemService(AlarmManager::class.java)
            if (!alarms.canScheduleExactAlarms()) return false
            return runCatching {
                alarms.setExactAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, elapsed, wakeIntent(context))
            }.isSuccess
        }

        /** Release this listener before a workout or a return to passive measurement. */
        suspend fun releaseSensor(forWorkout: Boolean = true) = withContext(Dispatchers.Main.immediate) {
            val service = running ?: return@withContext
            if (!forWorkout && service.manualStress) return@withContext
            val capture = service.stressJob
            service.pause()
            if (StressCapture.measuring.value) capture?.join()
        }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val sensors by lazy { getSystemService(SensorManager::class.java) }
    private val power by lazy { getSystemService(PowerManager::class.java) }
    private val alarm by lazy { getSystemService(AlarmManager::class.java) }
    private var wrist: Boolean? = null
    private var canDetectWrist = false
    private var charging = false
    private var mode: HeartRateMode? = null
    private var startAt: Long? = null
    private var lastAttempt: Long? = null
    private var listening: Sensor? = null
    private var listenSince = 0L
    private var lastSample = 0L
    private var next: Job? = null
    private var timeout: Job? = null
    private var workoutCheck: Job? = null
    private var workoutRetry: Job? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var promoted = false
    private var receiverRegistered = false
    private var spotIssue: String? = null
    private var manualStress = false
    private var stressJob: Job? = null
    private var nextStressAt = 0L
    private val powerChanges = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == Intent.ACTION_BATTERY_CHANGED) {
                charging = intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0
            }
            update()
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STRESS && stressJob == null) {
            manualStress = true
            pause()
        }
        if (!hasAccess(this)) {
            if (manualStress) StressCapture.explain(IbiProblem.PERMISSION.message)
            if (wanted(this)) _status.value = "Allow background heart rate access on the watch."
            stopWork()
            return START_NOT_STICKY
        }
        if (!promoted) {
            if (!promote()) return START_NOT_STICKY
            if (!wanted(this) && !manualStress) {
                stopWork()
                return START_NOT_STICKY
            }
            running = this
            val wristSensor = sensors.getDefaultSensor(Sensor.TYPE_LOW_LATENCY_OFFBODY_DETECT, true)
            canDetectWrist = wristSensor?.let { sensors.registerListener(this, it, SensorManager.SENSOR_DELAY_NORMAL) } == true
            ContextCompat.registerReceiver(this, powerChanges, IntentFilter(Intent.ACTION_BATTERY_CHANGED).apply {
                addAction(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED)
            }, ContextCompat.RECEIVER_NOT_EXPORTED)?.let {
                charging = it.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0
            }
            receiverRegistered = true
            HealthRecorder.scheduleRestore(this)
            scope.launch {
                combine(
                    HealthMeasurementSettings.state, HealthRecorder.enabled, HealthRecorder.activeHeartReady,
                    WorkoutRecorder.live.map { it.phase != WorkoutRecorder.Phase.IDLE }.distinctUntilChanged()
                ) { _, _, _, _ -> Unit }.collect { update() }
            }
            scope.launch {
                StressCapture.scheduled.drop(1).collect { on ->
                    if (!on && !manualStress) stressJob?.cancel()
                    nextStressAt = 0L
                    update()
                }
            }
            scope.launch {
                exercise.drop(1).collect {
                    workoutRetry?.cancel()
                    workoutRetry = null
                    if (listening == null && stressJob == null) {
                        update()
                    } else {
                        checkWorkout { busy -> if (busy != false) waitForWorkout(busy) }
                    }
                }
            }
        }
        if (intent?.action == ACTION_WAKE) startAt = null
        update()
        return START_STICKY
    }

    private fun promote(): Boolean {
        val open = PendingIntent.getActivity(
            this, NOTIFICATION_ID, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
        )
        val notice = NotificationCompat.Builder(this, NotWearableApp.SERVICE_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_health)
            .setContentTitle("Heart Rate Measurement")
            .setContentText("Not Wearable is following your heart rate schedule.")
            .setContentIntent(open)
            .setOngoing(true)
            .setSilent(true)
            .build()
        try {
            val type = if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_HEALTH else 0
            ServiceCompat.startForeground(this, NOTIFICATION_ID, notice, type)
        } catch (e: RuntimeException) {
            Log.w(TAG, "Couldn't start heart rate measurement", e)
            _status.value = "The watch couldn't start background heart rate measurement."
            if (manualStress) StressCapture.explain(_status.value)
            stopWork()
            return false
        }
        promoted = true
        return true
    }

    private fun update() {
        if (!promoted) return
        val current = HealthMeasurementSettings.state.value.mode
        if (current != mode) {
            pause()
            spotIssue = null
            mode = current
        }
        if ((!wanted(this) && !manualStress) || !hasAccess(this) || !HealthRecorder.isEnabled(this)) {
            _status.value = if (wanted(this)) "Allow background heart rate access on the watch." else null
            if (manualStress) StressCapture.explain(StressCapture.problem(this))
            stopWork()
            return
        }
        val reason = readingPause()
        if (reason != null) {
            spotIssue = null
            pause()
            _status.value = reason
            if (manualStress) {
                StressCapture.explain(reason)
                if (wrist != null || !canDetectWrist) {
                    manualStress = false
                    if (!wanted(this)) stopSelf()
                }
            }
            return
        }
        if (stressJob != null || workoutRetry != null) return
        val now = SystemClock.elapsedRealtime()
        val continuous = current == HeartRateMode.CONTINUOUS
        val backgroundStress = StressCapture.available && StressCapture.scheduled.value
        val due = HeartRateSchedule.nextAt(current, lastAttempt, now)
        if (listening != null && !manualStress) {
            if (!continuous || !backgroundStress) return
            if (nextStressAt > now) {
                schedule(nextStressAt)
                return
            }
        }
        if (!manualStress && due > now) {
            schedule(due)
            return
        }
        val measureStress = manualStress || (backgroundStress && (!continuous || now >= nextStressAt))
        if (measureStress) stopReading()
        cancelWake()
        checkWorkout { busy ->
            val localWorkout = WorkoutRecorder.live.value.phase != WorkoutRecorder.Phase.IDLE
            when {
                localWorkout -> waitForWorkout(true)
                busy != false -> waitForWorkout(busy)
                measureStress -> beginStress(current)
                else -> beginReading(current, SystemClock.elapsedRealtime())
            }
        }
    }

    private fun beginStress(current: HeartRateMode) {
        val now = SystemClock.elapsedRealtime()
        lastAttempt = now
        nextStressAt = now + CONTINUOUS_STRESS_MS
        val manual = manualStress
        var hasHeartRate = false
        val capture = scope.launch(Dispatchers.Main, start = CoroutineStart.LAZY) {
            StressCapture.measure(applicationContext) { time, rate ->
                if (current != HeartRateMode.AUTOMATIC) {
                    hasHeartRate = true
                    HealthRecorder.saveActiveHeartRate(applicationContext, current, time, rate.toDouble())
                }
            }
        }
        stressJob = capture
        capture.invokeOnCompletion { failure ->
            scope.launch(Dispatchers.Main) {
                if (stressJob !== capture) return@launch
                stressJob = null
                if (manual) manualStress = false
                if (failure == null && current == mode && current.intervalMs != null && !hasHeartRate &&
                    wanted(this@HeartRateService) && readingPause() == null &&
                    WorkoutRecorder.live.value.phase == WorkoutRecorder.Phase.IDLE) {
                    beginReading(current, now)
                } else {
                    update()
                }
            }
        }
        capture.start()
    }

    private fun readingPause(): String? = when {
        !manualStress && !HealthRecorder.activeHeartReady.value -> "Waiting for the health recorder."
        !canDetectWrist -> "This watch can't detect when it's being worn."
        else -> HeartRateSchedule.pause(
            wrist, charging, power.isPowerSaveMode, WorkoutRecorder.live.value.phase != WorkoutRecorder.Phase.IDLE
        )?.text
    }

    private fun checkWorkout(result: (Boolean?) -> Unit) {
        if (workoutCheck != null) return
        // Dispatch even on the main thread so the job is stored before a synchronous result.
        workoutCheck = scope.launch(Dispatchers.Main) {
            val busy = HealthAlertRunner.trackedWorkout(this@HeartRateService)
            workoutCheck = null
            result(busy)
        }
    }

    private fun waitForWorkout(busy: Boolean?) {
        stopReading()
        stressJob?.cancel()
        lastAttempt = null
        val message = if (busy == true) "Paused during a workout." else "Waiting to check for a workout."
        _status.value = message
        if (manualStress || StressCapture.measuring.value) StressCapture.explain(message)
        manualStress = false
        if (!wanted(this)) {
            stopWork()
            return
        }
        workoutRetry?.cancel()
        workoutRetry = scope.launch {
            delay(60_000L)
            workoutRetry = null
            update()
        }
    }

    private fun beginReading(current: HeartRateMode, now: Long) {
        val continuous = current == HeartRateMode.CONTINUOUS
        val sensor = sensors.getDefaultSensor(Sensor.TYPE_HEART_RATE, true)
            ?: if (continuous) null else sensors.getDefaultSensor(Sensor.TYPE_HEART_RATE)
        if (sensor == null) {
            _status.value = if (continuous) "Continuous needs a wake-up heart rate sensor." else "Heart rate sensor unavailable."
            if (continuous && StressCapture.available && StressCapture.scheduled.value) schedule(nextStressAt)
            return
        }
        lastAttempt = now
        listenSince = SystemClock.elapsedRealtimeNanos()
        val started = runCatching { sensors.registerListener(this, sensor, SensorManager.SENSOR_DELAY_NORMAL) }.getOrDefault(false)
        if (!started) {
            spotIssue = "Couldn't start the heart rate sensor."
            _status.value = spotIssue
            current.intervalMs?.let { schedule(now + it) }
            if (continuous && StressCapture.available && StressCapture.scheduled.value) schedule(nextStressAt)
            return
        }
        listening = sensor
        Log.i(TAG, "Started ${current.code} heart rate measurement")
        if (continuous) {
            if (StressCapture.available && StressCapture.scheduled.value) schedule(nextStressAt)
            _status.value = null
            timeout = scope.launch {
                delay(HeartRateSchedule.READING_MS)
                _status.value = "No reliable heart rate reading."
            }
            return
        }
        wakeLock = power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "NotWearable::HeartRate").apply {
            acquire(HeartRateSchedule.READING_MS + 1_000L)
        }
        timeout = scope.launch {
            delay(HeartRateSchedule.READING_MS)
            spotIssue = "No reliable heart rate reading."
            Log.i(TAG, "Timed out waiting for a valid reading")
            stopReading()
            update()
        }
    }

    override fun onSensorChanged(event: SensorEvent) {
        if (event.sensor.type == Sensor.TYPE_LOW_LATENCY_OFFBODY_DETECT) {
            wrist = event.values[0] > 0.5f
            update()
            return
        }
        if (event.sensor != listening || event.timestamp < listenSince ||
            event.accuracy <= SensorManager.SENSOR_STATUS_UNRELIABLE) return
        val bpm = event.values[0].toDouble()
        if (!bpm.isFinite() || bpm <= 0) return
        val sampledMode = mode ?: return
        val elapsed = event.timestamp / 1_000_000
        if (lastSample == 0L || elapsed - lastSample >= HealthThinning.HEART_RATE_SPACING_S * 1_000) {
            lastSample = elapsed
            val at = (System.currentTimeMillis() - SystemClock.elapsedRealtime() + elapsed) / 1_000
            HealthRecorder.saveActiveHeartRate(applicationContext, sampledMode, at, bpm)
        }
        if (sampledMode == HeartRateMode.CONTINUOUS) {
            timeout?.cancel()
            timeout = null
            _status.value = null
        } else {
            spotIssue = null
            stopReading()
            update()
        }
    }

    override fun onAccuracyChanged(sensor: Sensor, accuracy: Int) = Unit

    private fun schedule(due: Long) {
        if (startAt == due) return
        cancelWake()
        startAt = due
        val scheduled = wakeAt(this, due)
        _status.value = spotIssue ?: if (scheduled) null else "The watch may delay readings while asleep."
        // Also run on time while the CPU is awake. Android may defer wake-up alarms in deep idle.
        next = scope.launch {
            delay((due - SystemClock.elapsedRealtime()).coerceAtLeast(0))
            startAt = null
            update()
        }
    }

    private fun cancelWake() {
        next?.cancel()
        next = null
        startAt = null
        alarm.cancel(wakeIntent(this))
    }

    private fun stopReading() {
        listening?.let { sensors.unregisterListener(this, it) }
        listening = null
        timeout?.cancel()
        timeout = null
        wakeLock?.takeIf { it.isHeld }?.release()
        wakeLock = null
    }

    private fun pause() {
        if (stressJob?.isActive == true) {
            StressCapture.explain("The reading was paused. Try again when you're still.")
            stressJob?.cancel()
        }
        workoutCheck?.cancel()
        workoutCheck = null
        workoutRetry?.cancel()
        workoutRetry = null
        stopReading()
        cancelWake()
        lastAttempt = null
    }

    private fun stopWork() {
        pause()
        stopSelf()
    }

    override fun onDestroy() {
        pause()
        sensors.unregisterListener(this)
        if (receiverRegistered) unregisterReceiver(powerChanges)
        if (running === this) running = null
        scope.cancel()
        super.onDestroy()
    }
}
