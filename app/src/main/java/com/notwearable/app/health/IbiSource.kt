package com.notwearable.app.health

internal enum class IbiProblem(val message: String) {
    SDK_MISSING("This watch build has no Samsung Sensor SDK."),
    POLICY("Samsung blocked beat interval access (SDK policy error)."),
    PERMISSION("Allow Sensors for Not Wearable on the watch."),
    SERVICE_MISSING("Health Sensor Service is missing."),
    SERVICE_OLD("Update Health Sensor Service on the watch."),
    UNSUPPORTED("This watch doesn't offer beat intervals."),
    CONNECTION("Couldn't connect to Health Sensor Service."),
    NO_INTERVALS("The watch didn't return beat intervals."),
    MOTION("Movement spoiled the reading. Sit still and try again."),
    MOTION_UNAVAILABLE("The watch couldn't check for movement."),
    TOO_FEW("Too few good beats. Wear the watch snugly and try again.");

    companion object {
        fun availability(hasSdk: Boolean, recording: Boolean, hasPermission: Boolean): String? = when {
            !hasSdk -> SDK_MISSING.message
            !recording -> "Turn on Record Health on the watch."
            !hasPermission -> "Allow background heart rate access on the watch."
            else -> null
        }

        fun trackerError(code: String): IbiProblem = when (code) {
            "SDK_POLICY_ERROR" -> POLICY
            "PERMISSION_ERROR" -> PERMISSION
            else -> CONNECTION
        }
    }
}

internal sealed interface IbiEvent {
    data object Ready : IbiEvent
    data object Flushed : IbiEvent
    data class Batch(val points: List<IbiPoint>) : IbiEvent
    data class Failed(val problem: IbiProblem) : IbiEvent
}

internal data class IbiPoint(
    val timestampMs: Long, val heartRate: Int?, val moved: Boolean, val intervals: List<Int?>
)

internal interface IbiConnection : AutoCloseable {
    fun flush()
}
