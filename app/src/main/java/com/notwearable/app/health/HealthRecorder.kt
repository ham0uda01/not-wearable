package com.notwearable.app.health

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.database.sqlite.SQLiteException
import android.os.Build
import android.os.SystemClock
import android.util.Log
import androidx.concurrent.futures.await
import androidx.core.content.ContextCompat
import androidx.health.services.client.HealthServices
import androidx.health.services.client.PassiveListenerService
import androidx.health.services.client.data.DataPointContainer
import androidx.health.services.client.data.DataType
import androidx.health.services.client.data.IntervalDataPoint
import androidx.health.services.client.data.PassiveListenerConfig
import androidx.health.services.client.data.UserActivityInfo
import androidx.health.services.client.data.UserActivityState
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.notwearable.app.complication.Complications
import com.notwearable.app.tile.ActivityTileService
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import java.time.Instant

/**
 * Records steps, distance, floors, calories, heart rate and sleep with Wear OS Health Services.
 * Passive monitoring reuses what the watch measures anyway, so it costs little battery.
 */
object HealthRecorder {

    private const val TAG = "HealthRecorder"
    private const val KEY_ENABLED = "enabled"
    private const val KEY_PROBLEM = "problem"
    private const val SETUP_TIMEOUT_MS = 25_000L
    private const val PERMISSION_LOST = "Health access was lost. Open Health on the watch."
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val registration = Mutex()
    private var permissionLost = false
    private val _enabled = MutableStateFlow<Boolean?>(null)
    val enabled: StateFlow<Boolean?> = _enabled.asStateFlow()
    private val _activeHeartReady = MutableStateFlow(false)
    val activeHeartReady = _activeHeartReady.asStateFlow()

    /** Asked for together, first. */
    val PERMISSIONS = arrayOf(Manifest.permission.ACTIVITY_RECOGNITION, Manifest.permission.BODY_SENSORS)

    /** Heart rate while the app isn't open; Android only allows asking for it afterwards. */
    val BACKGROUND_PERMISSION: String? =
        if (Build.VERSION.SDK_INT >= 33) Manifest.permission.BODY_SENSORS_BACKGROUND else null

    /** Why recording doesn't work, or null. */
    private val _problem = MutableStateFlow<String?>(null)
    val problem: StateFlow<String?> = _problem.asStateFlow()

    private fun prefs(context: Context) =
        context.getSharedPreferences(HealthStore.PREFS_NAME, Context.MODE_PRIVATE)

    fun isEnabled(context: Context): Boolean = prefs(context).getBoolean(KEY_ENABLED, false)

    fun setEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_ENABLED, enabled).apply()
        _enabled.value = enabled
        if (!enabled) {
            _activeHeartReady.value = false
            clearSleep(context)
        }
        HealthGattServer.instance?.monitor?.refreshRecording()
        HeartRateService.ensure(context)
    }

    fun clearSleep(context: Context) = prefs(context).edit().remove(PassiveHealthService.KEY_ASLEEP_SINCE).apply()

    fun isGranted(context: Context, permission: String): Boolean =
        ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED

    fun missingPermissions(context: Context): List<String> =
        (PERMISSIONS.toList() + listOfNotNull(BACKGROUND_PERMISSION)).filterNot { isGranted(context, it) }

    fun currentProblem(context: Context): String? =
        if (isEnabled(context)) prefs(context).getString(KEY_PROBLEM, null) else null

    private fun reportProblem(context: Context, problem: String?) {
        prefs(context).edit().putString(KEY_PROBLEM, problem).apply()
        _problem.value = problem
    }

    fun scheduleRestore(context: Context) {
        if (!isEnabled(context)) return
        WorkManager.getInstance(context).enqueueUniqueWork(
            "restore_health_recording", ExistingWorkPolicy.KEEP, OneTimeWorkRequestBuilder<RestoreHealthRecording>().build()
        )
    }

    fun reapply(context: Context) {
        val app = context.applicationContext
        scope.launch { apply(app) }
    }

    fun onPermissionLost(context: Context) {
        val app = context.applicationContext
        scope.launch {
            registration.withLock {
                if (!isEnabled(app)) return@withLock
                reportProblem(app, PERMISSION_LOST)
                if (permissionLost) return@withLock
                permissionLost = true
                // Try once with the access still available. Missing heart rate access can leave motion working.
                configure(app, afterPermissionLoss = true)
            }
        }
    }

    fun receivedData(context: Context) {
        if (_problem.value != PERMISSION_LOST || missingPermissions(context).isNotEmpty()) return
        val app = context.applicationContext
        scope.launch {
            registration.withLock {
                if (_problem.value == PERMISSION_LOST && missingPermissions(app).isEmpty()) {
                    reportProblem(app, null)
                }
            }
        }
    }

    /** Start or stop the passive service to match the saved setting. */
    suspend fun apply(context: Context) = registration.withLock {
        permissionLost = false
        configure(context)
    }

    private suspend fun configure(context: Context, afterPermissionLoss: Boolean = false): Boolean = try {
        val ready = withTimeoutOrNull(SETUP_TIMEOUT_MS) { register(context, afterPermissionLoss) } != null
        if (!ready) {
            Log.w(TAG, "Health Services did not respond")
            reportProblem(context, "The watch health service did not respond.")
        }
        ready
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Log.w(TAG, "Couldn't set up recording", e)
        reportProblem(context, "The watch health service refused: ${e.message ?: "unknown error"}")
        false
    }

    private suspend fun register(context: Context, afterPermissionLoss: Boolean) {
        val settings = HealthMeasurementSettings.state.value
        if (!settings.usesSensor) {
            _activeHeartReady.value = false
            HeartRateService.releaseSensor(forWorkout = false)
        }
        val client = HealthServices.getClient(context).passiveMonitoringClient
        if (!isEnabled(context)) {
            client.clearPassiveListenerServiceAsync().await()
            reportProblem(context, null)
            Log.i(TAG, "Recording is off")
            return
        }

        val missing = missingPermissions(context).filter { permission ->
            permission == Manifest.permission.ACTIVITY_RECOGNITION || settings.heartRate
        }
        val activity = Manifest.permission.ACTIVITY_RECOGNITION !in missing
        val heart = Manifest.permission.BODY_SENSORS !in missing &&
            (BACKGROUND_PERMISSION?.let { it !in missing } ?: true)
        val capabilities = client.getCapabilitiesAsync().await()
        val supported = capabilities.supportedDataTypesPassiveMonitoring
        Log.i(TAG, "Supported: ${supported.map { it.name }}, states ${capabilities.supportedUserActivityStates}")

        val types = buildSet {
            if (activity) {
                if (settings.stepsDistance) addAll(listOf(DataType.STEPS, DataType.DISTANCE))
                if (settings.floors) add(DataType.FLOORS)
                add(DataType.CALORIES)
            }
            if (heart && settings.heartRate && !settings.usesSensor) add(DataType.HEART_RATE_BPM)
        }.intersect(supported)
        val sleep = activity &&
            UserActivityState.USER_ACTIVITY_ASLEEP in capabilities.supportedUserActivityStates
        val exercise = activity &&
            UserActivityState.USER_ACTIVITY_EXERCISE in capabilities.supportedUserActivityStates
        HealthAlertSettings.saveSupport(
            context,
            HealthAlerts.Support(
                DataType.HEART_RATE_BPM in types || (settings.usesSensor && heart),
                DataType.STEPS in types, exercise
            )
        )
        val problem = when {
            afterPermissionLoss -> PERMISSION_LOST
            missing.isNotEmpty() -> "Allow the missing permissions on the watch."
            types.isEmpty() && !sleep && !exercise && !settings.usesSensor ->
                "This watch doesn't report passive health data."
            else -> null
        }
        if (types.isEmpty() && !sleep && !exercise) {
            client.clearPassiveListenerServiceAsync().await()
        } else {
            client.setPassiveListenerServiceAsync(
                PassiveHealthService::class.java,
                PassiveListenerConfig.builder()
                    .setDataTypes(types)
                    .setShouldUserActivityInfoBeRequested(sleep || exercise)
                    .build()
            ).await()
            Log.i(TAG, "Recording ${types.map { it.name }}, sleep=$sleep")
        }
        _activeHeartReady.value = settings.usesSensor && heart && isEnabled(context) &&
            HealthMeasurementSettings.state.value.usesSensor
        reportProblem(context, problem)
    }

    private val heartWrites = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))

    fun saveActiveHeartRate(context: Context, mode: HeartRateMode, at: Long, bpm: Double) {
        val app = context.applicationContext
        heartWrites.launch {
            val settings = HealthMeasurementSettings.state.value
            if (!isEnabled(app) || !settings.usesSensor || settings.mode != mode) return@launch
            val store = HealthStore.get(app)
            val record = HealthRecord(HealthType.HEART_RATE, at, at, bpm)
            try {
                if (!store.addHeartRate(record)) return@launch
            } catch (e: SQLiteException) {
                store.writeProblem = "The watch couldn't save health readings."
                Log.w(TAG, "Couldn't save heart rate", e)
                return@launch
            }
            Log.i(TAG, "Saved a ${mode.code} heart rate reading")
            receivedData(app)
            PassiveHealthService.refreshGlances(app)
            HealthAlertRunner.onData(app)
            HealthGattServer.instance?.sendHeartRate(record)
        }
    }
}

/** Health Services can take several seconds to come up after a reboot. */
class RestoreHealthRecording(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        if (!HealthRecorder.isEnabled(applicationContext) || HealthRecorder.apply(applicationContext)) {
            return Result.success()
        }
        return if (runAttemptCount < 2) Result.retry() else Result.failure()
    }
}

/** Called by Health Services with new data, also while Not Wearable isn't running. */
class PassiveHealthService : PassiveListenerService() {

    companion object {
        private const val TAG = "PassiveHealthService"
        const val KEY_ASLEEP_SINCE = "asleep_since"
        private const val MIN_SLEEP_S = 10 * 60L

        /** Drawing the tile and the watch face anew costs battery. */
        private const val GLANCES_EVERY_MS = 5 * 60_000L
        private var glancesAt = -GLANCES_EVERY_MS

        @Synchronized
        internal fun refreshGlances(context: Context) {
            val now = SystemClock.elapsedRealtime()
            if (now - glancesAt < GLANCES_EVERY_MS) return
            glancesAt = now
            ActivityTileService.requestUpdate(context)
            Complications.updateHealth(context)
        }
    }

    override fun onNewDataPointsReceived(dataPoints: DataPointContainer) {
        if (!HealthRecorder.isEnabled(this)) return
        // Data points are timed from boot
        val boot = Instant.ofEpochMilli(System.currentTimeMillis() - SystemClock.elapsedRealtime())

        fun <T : Number> interval(type: HealthType, point: IntervalDataPoint<T>) = HealthRecord(
            type,
            point.getStartInstant(boot).epochSecond,
            point.getEndInstant(boot).epochSecond,
            point.value.toDouble()
        )

        val settings = HealthMeasurementSettings.state.value
        val intervals = buildList {
            if (settings.stepsDistance) {
                addAll(dataPoints.getData(DataType.STEPS).map { interval(HealthType.STEPS, it) })
                addAll(dataPoints.getData(DataType.DISTANCE).map { interval(HealthType.DISTANCE, it) })
            }
            if (settings.floors) addAll(dataPoints.getData(DataType.FLOORS).map { interval(HealthType.FLOORS, it) })
            addAll(dataPoints.getData(DataType.CALORIES).map { interval(HealthType.CALORIES, it) })
        }
        val heartRates = if (settings.heartRate && settings.mode == HeartRateMode.AUTOMATIC) {
            dataPoints.getData(DataType.HEART_RATE_BPM).map {
                val time = it.getTimeInstant(boot).epochSecond
                HealthRecord(HealthType.HEART_RATE, time, time, it.value)
            }
        } else emptyList()

        val store = HealthStore.get(this)
        val kept = writeRecords(store) {
            HealthThinning.mergeIntervals(intervals) +
                HealthThinning.spaceHeartRates(heartRates, store.newestStart(HealthType.HEART_RATE))
        } ?: return
        if (kept.isNotEmpty()) HealthRecorder.receivedData(this)
        refreshGlances(this)
        HealthAlertRunner.onData(this)
        Log.i(TAG, "Received ${intervals.size} intervals, ${heartRates.size} heart rates; kept ${kept.size}")

        heartRates.maxByOrNull { it.start }?.let { HealthGattServer.instance?.sendHeartRate(it) }
    }

    override fun onUserActivityInfoReceived(info: UserActivityInfo) {
        if (!HealthRecorder.isEnabled(this)) return
        HealthAlertRunner.onActivityInfo(this, info)
        HeartRateService.activityChanged(info.userActivityState == UserActivityState.USER_ACTIVITY_EXERCISE)
        if (!HealthMeasurementSettings.state.value.sleep) return
        val prefs = getSharedPreferences(HealthStore.PREFS_NAME, MODE_PRIVATE)
        val changed = info.stateChangeTime.epochSecond
        val asleepSince = prefs.getLong(KEY_ASLEEP_SINCE, 0)
        Log.i(TAG, "Activity state ${info.userActivityState}")

        if (info.userActivityState == UserActivityState.USER_ACTIVITY_ASLEEP) {
            if (asleepSince == 0L) prefs.edit().putLong(KEY_ASLEEP_SINCE, changed).apply()
        } else if (asleepSince != 0L) {
            prefs.edit().remove(KEY_ASLEEP_SINCE).apply()
            if (changed - asleepSince in MIN_SLEEP_S..HealthProtocol.MAX_DURATION_S) {
                writeRecords(HealthStore.get(this)) {
                    listOf(HealthRecord(HealthType.SLEEP, asleepSince, changed, 1.0))
                }
            }
        }
    }

    private fun writeRecords(store: HealthStore, create: () -> List<HealthRecord>): List<HealthRecord>? =
        try {
            create().also(store::add)
        } catch (e: SQLiteException) {
            store.writeProblem = "The watch couldn't save health readings."
            Log.w(TAG, "Couldn't save health records", e)
            null
        }

    override fun onPermissionLost() {
        Log.w(TAG, "A health permission was taken away")
        HealthRecorder.onPermissionLost(this)
    }
}
