package com.notwearable.app.ui.screens

import android.text.format.DateFormat
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.navigation.NavGraphBuilder
import androidx.wear.compose.navigation.composable
import com.notwearable.app.R
import com.notwearable.app.health.Bedtime
import com.notwearable.app.health.BedtimeAlarm
import com.notwearable.app.health.GoalProgress
import com.notwearable.app.health.GoalSettings
import com.notwearable.app.health.HealthRecorder
import com.notwearable.app.health.HealthStore
import com.notwearable.app.phone.PhoneLink
import com.notwearable.app.ui.components.Footnote
import com.notwearable.app.ui.components.MetricCard
import com.notwearable.app.ui.components.SwitchRow
import com.notwearable.app.ui.components.WatchList
import com.notwearable.app.ui.theme.SystemColors
import com.notwearable.app.workout.WeekSummary
import com.notwearable.app.workout.WorkoutStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.TextStyle
import java.util.Locale
import kotlin.math.roundToInt

/** Opened from the Health screen. */
const val GOALS_ROUTE = "goals"
const val WEEK_ROUTE = "week"
const val BEDTIME_ROUTE = "bedtime"

fun NavGraphBuilder.goalScreens() {
    composable(GOALS_ROUTE) { GoalsScreen() }
    composable(WEEK_ROUTE) { WeekScreen() }
    composable(BEDTIME_ROUTE) { BedtimeScreen() }
}

// --- Daily goals -----------------------------------------------------------------------------

@Composable
private fun GoalsScreen() {
    val context = LocalContext.current
    val store = remember { HealthStore.get(context) }
    val revision by store.revision.collectAsState()
    val today by produceState(GoalProgress(), revision) {
        value = withContext(Dispatchers.IO) { GoalProgress.read(store) }
    }
    var kcalGoal by remember { mutableIntStateOf(GoalSettings.kcal(context)) }
    var minutesGoal by remember { mutableIntStateOf(GoalSettings.minutes(context)) }
    WatchList("Daily Goals", SystemColors.Orange) {
        item {
            MetricCard(
                "Energy Burned", R.drawable.ic_flash, SystemColors.Orange, "%,d".format(today.kcal), "kcal",
                if (today.kcal >= kcalGoal) "Goal reached" else "of %,d".format(kcalGoal)
            )
        }
        item {
            MetricCard(
                "Active Minutes", R.drawable.ic_run, SystemColors.Green, today.activeMinutes.toString(), "min",
                if (today.activeMinutes >= minutesGoal) "Goal reached" else "of $minutesGoal"
            )
        }
        item {
            Stepper(
                "Energy goal", "%,d kcal".format(kcalGoal), SystemColors.Orange,
                {
                    GoalSettings.setKcal(context, kcalGoal - GoalSettings.KCAL_STEP)
                    kcalGoal = GoalSettings.kcal(context)
                },
                {
                    GoalSettings.setKcal(context, kcalGoal + GoalSettings.KCAL_STEP)
                    kcalGoal = GoalSettings.kcal(context)
                }
            )
        }
        item {
            Stepper(
                "Active goal", "$minutesGoal min", SystemColors.Green,
                {
                    GoalSettings.setMinutes(context, minutesGoal - GoalSettings.MINUTES_STEP)
                    minutesGoal = GoalSettings.minutes(context)
                },
                {
                    GoalSettings.setMinutes(context, minutesGoal + GoalSettings.MINUTES_STEP)
                    minutesGoal = GoalSettings.minutes(context)
                }
            )
        }
        item { Footnote("Energy includes what your body uses at rest.") }
        item {
            Footnote("Active minutes: walking or running at 100 steps a minute or more. Cycling and strength don't count.")
        }
        if (!HealthRecorder.isEnabled(context)) item { Footnote("Turn on Record Health to count.", SystemColors.Orange) }
    }
}

// --- This week -------------------------------------------------------------------------------

private fun duration(seconds: Int): String {
    val minutes = (seconds + 30) / 60
    return if (minutes < 60) "$minutes min" else "${minutes / 60} h ${minutes % 60} min"
}

@Composable
private fun WeekScreen() {
    val context = LocalContext.current
    val store = remember { WorkoutStore.get(context) }
    val revision by store.revision.collectAsState()
    val units by PhoneLink.units.collectAsState()
    val week by produceState<WeekSummary?>(null, revision) {
        value = withContext(Dispatchers.IO) { WeekSummary.read(store, GoalSettings.firstDay(context)) }
    }
    WatchList("This Week", SystemColors.Green) {
        val summary = week ?: return@WatchList
        val now = summary.current
        val before = summary.previous
        item {
            MetricCard(
                "Workouts", R.drawable.ic_strength, SystemColors.Green, now.count.toString(), "",
                "Last week ${before.count}"
            )
        }
        item {
            MetricCard(
                "Time", R.drawable.ic_timer, SystemColors.Teal, duration(now.seconds), "",
                "Last week ${duration(before.seconds)}"
            )
        }
        item {
            MetricCard(
                "Distance", R.drawable.ic_distance, SystemColors.Blue, units.distance(now.metres), units.code,
                "Last week ${units.distance(before.metres)} ${units.code}"
            )
        }
        item {
            MetricCard(
                "Energy", R.drawable.ic_flash, SystemColors.Orange, "%,d".format(now.kcal.roundToInt()), "kcal",
                "Last week %,d".format(before.kcal.roundToInt())
            )
        }
        item { Footnote("Workouts recorded on this watch. Energy includes what your body uses at rest.") }
    }
}

// --- Bedtime ---------------------------------------------------------------------------------

@Composable
private fun BedtimeScreen() {
    val context = LocalContext.current
    var bedtime by remember { mutableStateOf(BedtimeAlarm.load(context)) }

    fun change(next: Bedtime) {
        bedtime = next
        BedtimeAlarm.save(context, next)
    }

    fun shift(minutes: Int) = change(bedtime.copy(minute = (bedtime.minute + minutes + 24 * 60) % (24 * 60)))

    val time = LocalTime.of(bedtime.minute / 60, bedtime.minute % 60)
    val shown = DateFormat.getTimeFormat(context)
        .format(java.util.Date.from(time.atDate(java.time.LocalDate.now()).atZone(ZoneId.systemDefault()).toInstant()))
    val firstDay = GoalSettings.firstDay(context)

    WatchList("Bedtime", SystemColors.Indigo) {
        item {
            SwitchRow("Bedtime Reminder", bedtime.enabled, "A gentle buzz on your watch") {
                change(bedtime.copy(enabled = it))
            }
        }
        if (bedtime.enabled) {
            item { Stepper("Hour", shown, SystemColors.Indigo, { shift(-60) }, { shift(60) }) }
            item { Stepper("Minutes", shown, SystemColors.Indigo, { shift(-5) }, { shift(5) }) }
            (0L until 7L).forEach { offset ->
                val day = firstDay.plus(offset)
                item {
                    SwitchRow(day.getDisplayName(TextStyle.FULL, Locale.getDefault()), day in bedtime.days) { on ->
                        change(bedtime.copy(days = if (on) bedtime.days + day else bedtime.days - day))
                    }
                }
            }
        }
        item {
            Footnote("No buzz while the watch is off your wrist, or if you're asleep already. Works without your iPhone.")
        }
        if (bedtime.enabled && !HealthRecorder.isEnabled(context)) item {
            Footnote("Turn on Record Health so the watch knows when you're asleep.")
        }
    }
}
