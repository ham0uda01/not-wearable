package com.notwearable.app.ui.screens

import android.content.Context
import androidx.wear.compose.foundation.lazy.ScalingLazyListScope
import com.notwearable.app.R
import com.notwearable.app.health.HealthAlertConfig
import com.notwearable.app.health.HealthAlertSettings
import com.notwearable.app.health.HealthAlerts
import com.notwearable.app.health.HealthAlerts.Availability
import com.notwearable.app.health.HealthAlerts.Feature
import com.notwearable.app.health.HealthRecorder
import com.notwearable.app.ui.components.Footnote
import com.notwearable.app.ui.components.NavigationRow
import com.notwearable.app.ui.components.SectionHeader
import com.notwearable.app.ui.components.SwitchRow
import com.notwearable.app.ui.theme.SystemColors

/** The next choice in the list after this one, starting over at the end. */
private fun <T> List<T>.after(current: T): T = getOrElse(indexOf(current) + 1) { first() }

/** The three health alerts under Settings > Alerts: only what this watch can do is offered. */
fun ScalingLazyListScope.healthAlertItems(context: Context, config: HealthAlertConfig) {
    val recording = HealthRecorder.isEnabled(context)
    val support = HealthAlertSettings.support(context)
    fun change(update: (HealthAlertConfig) -> HealthAlertConfig) = HealthAlertSettings.update(context, update)

    item { SectionHeader("Health") }
    if (!recording) item { Footnote("Turn on Record health, under Health, to use these alerts") }

    when (val heart = HealthAlerts.availability(Feature.HEART_RATE, recording, support)) {
        Availability.Ready -> {
            item {
                SwitchRow("Heart Rate", config.heartRate, "When it stays high or low while you rest") {
                    change { c -> c.copy(heartRate = it) }
                }
            }
            if (config.heartRate) {
                item {
                    NavigationRow("Above", R.drawable.ic_notif_health, SystemColors.Red, "${config.high} bpm") {
                        change { it.copy(high = HealthAlertSettings.HIGH_CHOICES.after(it.high)) }
                    }
                }
                item {
                    NavigationRow("Below", R.drawable.ic_notif_health, SystemColors.Blue, config.low?.let { "$it bpm" } ?: "Off") {
                        change { it.copy(low = HealthAlertSettings.LOW_CHOICES.after(it.low)) }
                    }
                }
                item {
                    Footnote(
                        "Needs several readings over some minutes, so it can come late. " +
                            "Not a medical device: it doesn't diagnose anything."
                    )
                }
            }
        }
        is Availability.Unavailable -> item { Footnote("Heart rate alert: ${heart.reason}") }
        Availability.NeedsRecording -> Unit
    }

    when (val move = HealthAlerts.availability(Feature.MOVE, recording, support)) {
        Availability.Ready -> {
            item {
                SwitchRow("Time to Move", config.move, "A buzz after about 50 minutes without enough steps") {
                    change { c -> c.copy(move = it) }
                }
            }
            if (config.move) {
                item {
                    NavigationRow("From", R.drawable.ic_steps, SystemColors.Orange, "${config.moveFrom}:00") {
                        change { it.copy(moveFrom = (it.moveFrom + 1) % 24) }
                    }
                }
                item {
                    NavigationRow("Until", R.drawable.ic_steps, SystemColors.Orange, "${config.moveTo}:00") {
                        change { it.copy(moveTo = (it.moveTo + 1) % 24) }
                    }
                }
                for (day in java.time.DayOfWeek.entries) item {
                    SwitchRow(
                        day.getDisplayName(java.time.format.TextStyle.FULL, java.util.Locale.getDefault()),
                        config.hours.includes(day), "Time to Move"
                    ) { on ->
                        val bit = 1 shl day.ordinal
                        change { it.copy(moveDays = if (on) it.moveDays or bit else it.moveDays and bit.inv()) }
                    }
                }
                item { Footnote("Steps reach the watch's records a few minutes late, so the buzz does too") }
            }
        }
        is Availability.Unavailable -> item { Footnote("Time to move: ${move.reason}") }
        Availability.NeedsRecording -> Unit
    }

    when (val workout = HealthAlerts.availability(Feature.WORKOUT, recording, support)) {
        Availability.Ready -> item {
            SwitchRow("Workout Detected", config.workout, "Asks to record when the watch notices exercise") {
                change { c -> c.copy(workout = it) }
            }
        }
        is Availability.Unavailable -> item { Footnote("Workout detected: ${workout.reason}") }
        Availability.NeedsRecording -> Unit
    }

    item { Footnote("Set Samsung Health’s own measurements in Samsung Health") }

    if (recording) item {
        Footnote("None of these alert in Do Not Disturb, asleep, off the wrist, or while using an Android phone")
    }
}
