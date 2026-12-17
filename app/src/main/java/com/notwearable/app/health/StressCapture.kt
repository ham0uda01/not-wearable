package com.notwearable.app.health

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.time.Instant
import java.time.ZoneId
import kotlin.math.sqrt

internal object StressCapture {
    private const val PREFS = "stress"
    private const val SCHEDULED = "scheduled"
    private const val TAG = "StressCapture"
    private val _status = MutableStateFlow<String?>(null)
    val status = _status.asStateFlow()
    private val _measuring = MutableStateFlow(false)
    val measuring = _measuring.asStateFlow()
    private val _scheduled = MutableStateFlow(false)
    val scheduled = _scheduled.asStateFlow()

    val available get() = SamsungIbiSource.available

    fun init(context: Context) {
        _scheduled.value = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(SCHEDULED, false)
    }

    fun setScheduled(context: Context, on: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(SCHEDULED, on).apply()
        _scheduled.value = on
    }

    fun explain(reason: String?) { _status.value = reason }

    fun problem(context: Context): String? = IbiProblem.availability(
        available, HealthRecorder.isEnabled(context), HeartRateService.hasAccess(context)
    )

    suspend fun measure(context: Context, onRate: (Long, Int) -> Unit) {
        val blocking = problem(context)
        if (blocking != null) {
            explain(blocking)
            return
        }
        try {
            val reading = collect(context, onRate) ?: return
            val score = withContext(Dispatchers.IO) { save(context, reading.start, reading.variability) }
            explain(when {
                reading.variability.rmssdMs <= 0.0 -> "No variation between beats. Try another reading."
                score == null -> "Learning your normal"
                else -> null
            })
        } catch (e: CancellationException) {
            throw e
        } catch (_: SecurityException) {
            explain(IbiProblem.PERMISSION.message)
        } catch (e: android.database.sqlite.SQLiteException) {
            Log.w(TAG, "Couldn't save stress reading", e)
            explain("The watch couldn't save the reading.")
        } catch (e: RuntimeException) {
            Log.w(TAG, "Couldn't collect beat intervals", e)
            explain(IbiProblem.CONNECTION.message)
        }
    }

    private data class Reading(val start: Long, val variability: StressEstimate.Variability)

    private suspend fun collect(context: Context, onRate: (Long, Int) -> Unit): Reading? {
        _measuring.value = true
        explain("Sit still for one minute.")
        val sensorManager = context.getSystemService(SensorManager::class.java)
        val motion = Motion()
        val accelerometer = sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
        val power = context.getSystemService(PowerManager::class.java)
        val wake = power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "NotWearable::Stress")
        val events = Channel<IbiEvent>(Channel.UNLIMITED)
        var connection: IbiConnection? = null
        try {
            wake.acquire(StressEstimate.WINDOW_MS + 17_000L)
            connection = SamsungIbiSource.connect(context) { events.trySend(it) }
            when (val ready = withTimeoutOrNull(10_000L) { events.receive() }) {
                IbiEvent.Ready -> Unit
                is IbiEvent.Failed -> return failed(ready.problem)
                else -> return failed(IbiProblem.CONNECTION)
            }
            if (accelerometer == null || !sensorManager.registerListener(
                    motion, accelerometer, SensorManager.SENSOR_DELAY_NORMAL
                )) return failed(IbiProblem.MOTION_UNAVAILABLE)

            val startEpoch = System.currentTimeMillis()
            val startElapsed = SystemClock.elapsedRealtime()
            val startUptime = SystemClock.uptimeMillis()
            val until = startElapsed + StressEstimate.WINDOW_MS
            val points = mutableListOf<IbiPoint>()
            while (SystemClock.elapsedRealtime() < until && !motion.moved) {
                val left = (until - SystemClock.elapsedRealtime()).coerceAtLeast(1)
                when (val event = withTimeoutOrNull(left) { events.receive() }) {
                    is IbiEvent.Batch -> points += event.points
                    is IbiEvent.Failed -> return failed(event.problem)
                    else -> Unit
                }
            }
            if (motion.moved) return failed(IbiProblem.MOTION)
            connection?.flush()
            val flushProblem = withTimeoutOrNull(5_000L) {
                var event = events.receive()
                while (event is IbiEvent.Batch || event == IbiEvent.Ready) {
                    if (event is IbiEvent.Batch) points += event.points
                    event = events.receive()
                }
                (event as? IbiEvent.Failed)?.problem
            }
            if (flushProblem != null) return failed(flushProblem)
            if (motion.moved) return failed(IbiProblem.MOTION)
            if (!motion.coveredWindow) return failed(IbiProblem.MOTION_UNAVAILABLE)
            val lastEpoch = startEpoch + StressEstimate.WINDOW_MS + 5_000
            val timestamps = listOf(startEpoch, startElapsed, startUptime)
            // Select the SDK's clock once for the whole window. Mixing clocks can duplicate beats.
            val origin = timestamps.firstOrNull { origin ->
                points.any { it.timestampMs in origin..origin + StressEstimate.WINDOW_MS + 5_000 }
            } ?: return failed(IbiProblem.NO_INTERVALS)
            fun time(point: IbiPoint) = startEpoch + (point.timestampMs - origin)
            val ordered = points.distinctBy { it.timestampMs }
                .filter { time(it) in startEpoch..lastEpoch }.sortedBy(::time)
            if (ordered.any { it.moved }) return failed(IbiProblem.MOTION)
            val intervals = buildList {
                var previous: Long? = null
                for (point in ordered) {
                    val timestamp = time(point)
                    previous?.let { if (timestamp - it > 3_000) add(null) }
                    addAll(point.intervals)
                    previous = timestamp
                }
            }
            ordered.lastOrNull { it.heartRate != null }?.let { onRate(time(it) / 1_000, it.heartRate!!) }
            if (intervals.none { it != null }) return failed(IbiProblem.NO_INTERVALS)
            val variability = StressEstimate.measure(intervals, moved = false) ?: return failed(IbiProblem.TOO_FEW)
            return Reading(startEpoch / 1_000, variability)
        } finally {
            sensorManager.unregisterListener(motion)
            connection?.close()
            events.close()
            if (wake.isHeld) wake.release()
            _measuring.value = false
        }
    }

    private fun failed(problem: IbiProblem): Nothing? {
        explain(problem.message)
        return null
    }

    private fun save(context: Context, start: Long, variability: StressEstimate.Variability): Int? {
        val store = HealthStore.get(context)
        val zone = ZoneId.systemDefault()
        fun day(seconds: Long) = Instant.ofEpochSecond(seconds).atZone(zone).toLocalDate().toEpochDay()
        val today = day(start)
        val earliest = Instant.ofEpochSecond(start).atZone(zone).toLocalDate()
            .minusDays(14).atStartOfDay(zone).toEpochSecond()
        val reference = store.recent(HealthType.HRV_RMSSD, earliest).map {
            StressEstimate.Reference(day(it.start), it.value)
        }
        val baseline = StressEstimate.baseline(reference, today)
        val score = baseline?.let { StressEstimate.score(variability.rmssdMs, it) }
        val end = start + StressEstimate.WINDOW_MS / 1_000
        store.add(buildList {
            add(HealthRecord(HealthType.HRV_RMSSD, start, end, variability.rmssdMs))
            add(HealthRecord(HealthType.HRV_SDNN, start, end, variability.sdnnMs))
            if (score != null) add(HealthRecord(HealthType.STRESS, start, end, score.toDouble()))
        })
        return score
    }

    private class Motion : SensorEventListener {
        private var previous: FloatArray? = null
        private var first = 0L
        private var latest = 0L
        private var gaps = false
        var moved = false
            private set
        val coveredWindow get() = !gaps && latest - first >= 57_000_000_000L

        override fun onSensorChanged(event: SensorEvent) {
            if (first == 0L) first = event.timestamp
            if (latest != 0L && event.timestamp - latest > 2_000_000_000L) gaps = true
            latest = event.timestamp
            val x = event.values[0]
            val y = event.values[1]
            val z = event.values[2]
            val gravity = sqrt(x * x + y * y + z * z)
            if (gravity !in 8.3f..11.3f) moved = true
            previous?.let {
                val dx = x - it[0]
                val dy = y - it[1]
                val dz = z - it[2]
                if (dx * dx + dy * dy + dz * dz > 1.2f * 1.2f) moved = true
            }
            previous = floatArrayOf(x, y, z)
        }

        override fun onAccuracyChanged(sensor: Sensor, accuracy: Int) = Unit
    }
}
