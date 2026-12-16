package com.notwearable.app.notification

/**
 * How a notification buzzes. The codes are saved, backed up and sent to the iPhone: don't rename
 * them. [CLASSIC] is what every notification did before there was a choice, so its channels keep
 * their old ids.
 */
enum class VibrationPattern(val code: String, val title: String, val timings: LongArray) {
    CLASSIC("classic", "Classic", longArrayOf(0, 200, 100, 200)),
    SHORT("short", "Short", longArrayOf(0, 120)),
    LONG("long", "Long", longArrayOf(0, 600)),
    TRIPLE("triple", "Triple", longArrayOf(0, 120, 80, 120, 80, 120)),
    HEARTBEAT("heartbeat", "Heartbeat", longArrayOf(0, 100, 80, 100, 400, 100, 80, 100));

    val next: VibrationPattern get() = entries[(ordinal + 1) % entries.size]

    companion object {
        val DEFAULT = CLASSIC

        /** The pattern with this code; the default for a missing or unknown one. */
        fun of(code: String?): VibrationPattern = entries.find { it.code == code } ?: DEFAULT

        /** Like [of], but null for a code that isn't one: a message from a newer app. */
        fun ofOrNull(code: String?): VibrationPattern? = entries.find { it.code == code }

        private const val QUIET_SUFFIX = "_quiet"

        /**
         * The channel for an alert category. A channel's vibration can't be changed once it's made,
         * so each pattern has its own ids; the ones without vibration end in "_quiet".
         */
        fun alertChannelId(baseId: String, vibrate: Boolean, pattern: VibrationPattern): String = when {
            !vibrate -> baseId + QUIET_SUFFIX
            pattern == DEFAULT -> baseId
            else -> baseId + "_" + pattern.code
        }

        /** Every id the category's channel has had, for cleaning up the ones that aren't in use. */
        fun allAlertChannelIds(baseId: String): List<String> =
            listOf(alertChannelId(baseId, false, DEFAULT)) + entries.map { alertChannelId(baseId, true, it) }
    }
}
