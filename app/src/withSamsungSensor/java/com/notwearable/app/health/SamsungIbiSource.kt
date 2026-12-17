package com.notwearable.app.health

import android.content.Context
import android.os.Handler
import android.os.Looper
import com.samsung.android.service.health.tracking.ConnectionListener
import com.samsung.android.service.health.tracking.HealthTracker
import com.samsung.android.service.health.tracking.HealthTrackerException
import com.samsung.android.service.health.tracking.HealthTrackingService
import com.samsung.android.service.health.tracking.data.DataPoint
import com.samsung.android.service.health.tracking.data.HealthTrackerType
import com.samsung.android.service.health.tracking.data.ValueKey.HeartRateSet

internal object SamsungIbiSource {
    const val available = true

    fun connect(context: Context, deliver: (IbiEvent) -> Unit): IbiConnection =
        Session(context.applicationContext, deliver).also { it.open() }

    private class Session(context: Context, private val deliver: (IbiEvent) -> Unit) : IbiConnection {
        private val main = Handler(Looper.getMainLooper())
        private var tracker: HealthTracker? = null
        private var closed = false
        private val type = HealthTrackerType.HEART_RATE_CONTINUOUS
        private val events = object : HealthTracker.TrackerEventListener {
            override fun onDataReceived(data: List<DataPoint>) = post {
                val points = data.map { point ->
                    val status = point.getValue(HeartRateSet.HEART_RATE_STATUS)
                    val rates = point.getValue(HeartRateSet.IBI_LIST).orEmpty()
                    val validity = point.getValue(HeartRateSet.IBI_STATUS_LIST).orEmpty()
                    IbiPoint(
                        point.timestamp, point.getValue(HeartRateSet.HEART_RATE)?.takeIf { status == 1 && it > 0 },
                        status in listOf(-2, -8, -10),
                        rates.mapIndexed { index, value -> value.takeIf { validity.getOrNull(index) == 0 } }
                    )
                }
                deliver(IbiEvent.Batch(points))
            }

            override fun onFlushCompleted() = post { deliver(IbiEvent.Flushed) }

            override fun onError(error: HealthTracker.TrackerError) =
                post { deliver(IbiEvent.Failed(IbiProblem.trackerError(error.name))) }
        }
        private val listener = object : ConnectionListener {
            override fun onConnectionSuccess() = post { start() }
            override fun onConnectionEnded() = post { deliver(IbiEvent.Failed(IbiProblem.CONNECTION)) }
            override fun onConnectionFailed(error: HealthTrackerException) = post {
                val problem = when (error.errorCode) {
                    HealthTrackerException.OLD_PLATFORM_VERSION -> IbiProblem.SERVICE_OLD
                    HealthTrackerException.PACKAGE_NOT_INSTALLED -> IbiProblem.SERVICE_MISSING
                    else -> IbiProblem.CONNECTION
                }
                deliver(IbiEvent.Failed(problem))
            }
        }
        private val service = HealthTrackingService(listener, context)

        private fun post(action: () -> Unit) {
            main.post { if (!closed) action() }
        }

        fun open() {
            try {
                service.connectService()
            } catch (_: SecurityException) {
                deliver(IbiEvent.Failed(IbiProblem.PERMISSION))
            } catch (_: RuntimeException) {
                deliver(IbiEvent.Failed(IbiProblem.CONNECTION))
            }
        }

        private fun start() {
            try {
                if (type !in service.trackingCapability.supportHealthTrackerTypes) {
                    deliver(IbiEvent.Failed(IbiProblem.UNSUPPORTED))
                    return
                }
                tracker = service.getHealthTracker(type)
                tracker?.setEventListener(events)
                deliver(IbiEvent.Ready)
            } catch (_: SecurityException) {
                deliver(IbiEvent.Failed(IbiProblem.PERMISSION))
            } catch (_: RuntimeException) {
                deliver(IbiEvent.Failed(IbiProblem.CONNECTION))
            }
        }

        override fun flush() {
            runCatching { tracker?.flush() }.onFailure { deliver(IbiEvent.Failed(IbiProblem.CONNECTION)) }
        }

        override fun close() {
            closed = true
            runCatching { tracker?.unsetEventListener() }
            runCatching { service.disconnectService() }
        }
    }
}
