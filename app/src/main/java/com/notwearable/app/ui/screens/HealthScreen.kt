package com.notwearable.app.ui.screens

import android.Manifest
import android.text.format.DateUtils
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.wear.compose.material.Icon
import androidx.wear.compose.material.MaterialTheme
import androidx.wear.compose.material.Text
import com.notwearable.app.R
import com.notwearable.app.health.HealthRecorder
import com.notwearable.app.health.HealthMeasurementSettings
import com.notwearable.app.health.HeartRateMode
import com.notwearable.app.health.HeartRateService
import com.notwearable.app.health.SamsungHealthSettings
import com.notwearable.app.health.HealthStore
import com.notwearable.app.health.HealthSummary
import com.notwearable.app.phone.PhoneLink
import com.notwearable.app.ui.components.Footnote
import com.notwearable.app.ui.components.MetricCard
import com.notwearable.app.ui.components.NavigationRow
import com.notwearable.app.ui.components.Ring
import com.notwearable.app.ui.components.SwitchRow
import com.notwearable.app.ui.components.WatchList
import com.notwearable.app.ui.theme.NumberStyle
import com.notwearable.app.ui.theme.SystemColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private fun ago(seconds: Long): String = DateUtils.getRelativeTimeSpanString(
    seconds * 1000, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS
).toString()

@Composable
fun HealthScreen(onOpen: (String) -> Unit = {}) {
    val context = LocalContext.current
    val store = remember { HealthStore.get(context) }
    val revision by store.revision.collectAsState()
    val phoneDay by PhoneLink.phoneDay.collectAsState()
    val medicalCard by com.notwearable.app.medical.MedicalCardStore.fields.collectAsState()
    val health by produceState(HealthSummary(), revision, phoneDay) {
        value = withContext(Dispatchers.IO) { HealthSummary.read(store) }
    }
    val problem by HealthRecorder.problem.collectAsState()
    val units by PhoneLink.units.collectAsState()
    val goal by PhoneLink.stepGoal.collectAsState()
    val setting by HealthRecorder.enabled.collectAsState()
    val initialSetting = remember { HealthRecorder.isEnabled(context) }
    val enabled = setting ?: initialSetting

    fun missingForeground() = HealthRecorder.PERMISSIONS.filterNot { HealthRecorder.isGranted(context, it) }
    var missing by remember { mutableStateOf(missingForeground()) }
    fun backgroundGranted() =
        HealthRecorder.BACKGROUND_PERMISSION?.let { HealthRecorder.isGranted(context, it) } ?: true
    var inBackground by remember { mutableStateOf(backgroundGranted()) }

    fun setRecording(on: Boolean) {
        HealthRecorder.setEnabled(context, on)
        HealthRecorder.reapply(context)
    }

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        missing = missingForeground()
        inBackground = backgroundGranted()
        if (HealthRecorder.isEnabled(context) && HealthRecorder.currentProblem(context) != null) {
            HealthRecorder.reapply(context)
        }
    }

    val backgroundLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        inBackground = backgroundGranted()
        if (enabled) setRecording(true)
    }
    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        missing = missingForeground()
        if (enabled || results.values.any { it }) setRecording(true)
        // Android only lets an app ask for background access after the normal one.
        if (Manifest.permission.BODY_SENSORS !in missing && !backgroundGranted()) {
            backgroundLauncher.launch(HealthRecorder.BACKGROUND_PERMISSION!!)
        }
    }

    WatchList(if (enabled) null else "Health", SystemColors.Pink) {
        if (enabled) {
            if (health.steps > 0) item { StepRing(health.steps, goal) }
            else item { Footnote("No steps recorded today") }
            if (health.phoneSteps > 0) item { Footnote("%,d counted by your iPhone".format(health.phoneSteps)) }
            item {
                MetricCard(
                    "Heart Rate", R.drawable.ic_health, SystemColors.Red, health.bpm?.toString() ?: "--", "BPM",
                    when {
                        health.bpm == null -> "Wear the watch to measure"
                        health.range != null -> "${ago(health.bpmAt)} · ${health.range!!.first}–${health.range!!.last} today"
                        else -> ago(health.bpmAt)
                    }
                )
            }
            item {
                MetricCard(
                    "Distance", R.drawable.ic_distance, SystemColors.Teal,
                    if (health.distanceM > 0) units.distance(health.distanceM) else "--", units.code
                )
            }
            if (health.floors > 0) item {
                MetricCard("Floors", R.drawable.ic_hike, SystemColors.Green, health.floors.toString(), "climbed")
            }
        }
        item {
            SwitchRow("Record Health", enabled, "Steps, distance, heart rate and sleep") { on ->
                when {
                    !on -> setRecording(false)
                    missing.isNotEmpty() -> permissionLauncher.launch(missing.toTypedArray())
                    else -> {
                        setRecording(true)
                        if (!backgroundGranted()) backgroundLauncher.launch(HealthRecorder.BACKGROUND_PERMISSION!!)
                    }
                }
            }
        }
        if (enabled && missing.isNotEmpty()) item {
            NavigationRow("Allow Health Access", R.drawable.ic_health, SystemColors.Blue) {
                permissionLauncher.launch(missing.toTypedArray())
            }
        }
        if (enabled && Manifest.permission.BODY_SENSORS !in missing && !inBackground) item {
            NavigationRow(
                "Allow All the Time", R.drawable.ic_health, SystemColors.Blue, "For heart rate in the background"
            ) { backgroundLauncher.launch(HealthRecorder.BACKGROUND_PERMISSION!!) }
        }
        item {
            NavigationRow("Health Measurement", R.drawable.ic_health, SystemColors.Pink) {
                onOpen("healthMeasurement")
            }
        }
        item {
            NavigationRow("Stress", R.drawable.ic_yoga, SystemColors.Teal) { onOpen("stress") }
        }
        item {
            NavigationRow(
                "Water, Food, Breathing", R.drawable.ic_water, SystemColors.Teal, "Log meals and drinks, breathe"
            ) { onOpen(WELLNESS_ROUTE) }
        }
        item {
            NavigationRow("Daily Goals", R.drawable.ic_flash, SystemColors.Orange, "Energy and active minutes") {
                onOpen(GOALS_ROUTE)
            }
        }
        item {
            NavigationRow("This Week", R.drawable.ic_strength, SystemColors.Green, "Workouts and last week") {
                onOpen(WEEK_ROUTE)
            }
        }
        item {
            NavigationRow("Bedtime", R.drawable.ic_w_moon, SystemColors.Indigo, "A reminder to wind down") {
                onOpen(BEDTIME_ROUTE)
            }
        }
        if (medicalCard != null) item {
            NavigationRow("Medical Info", R.drawable.ic_health, SystemColors.Pink, "Open your card") {
                context.startActivity(android.content.Intent(context, com.notwearable.app.ui.MedicalCardActivity::class.java))
            }
        }
        item {
            Footnote(
                problem ?: when {
                    !enabled -> "Stays on your watch until the Not Wearable app on your iPhone collects it."
                    health.syncedAt == 0L -> "Not sent to an iPhone yet"
                    health.waiting > 0 -> "Last sent ${ago(health.syncedAt)}, ${health.waiting} waiting"
                    else -> "Up to date on your iPhone, ${ago(health.syncedAt)}"
                },
                if (problem != null) SystemColors.Orange else MaterialTheme.colors.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun StepRing(steps: Int, goal: Int) {
    Ring(
        steps.toFloat() / goal, SystemColors.Pink, Modifier.padding(top = 4.dp, bottom = 6.dp).size(124.dp), 15.dp
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(painterResource(R.drawable.ic_steps), null, Modifier.size(16.dp), tint = SystemColors.Pink)
            Text("%,d".format(steps), style = NumberStyle.copy(fontSize = 23.sp))
            Text(
                if (steps >= goal) "Goal reached" else "of %,d".format(goal),
                style = MaterialTheme.typography.caption3, color = MaterialTheme.colors.onSurfaceVariant
            )
        }
    }
}


@Composable
fun HealthMeasurementScreen(onChooseMode: () -> Unit) {
    val context = LocalContext.current
    val settings by HealthMeasurementSettings.state.collectAsState()
    val status by HeartRateService.status.collectAsState()
    val recording by HealthRecorder.enabled.collectAsState()
    fun set(field: String, on: Boolean) = HealthMeasurementSettings.edit(context, field, on)

    WatchList("Health Measurement", SystemColors.Pink) {
        item { NavigationRow("Heart Rate Schedule", R.drawable.ic_health, SystemColors.Pink, settings.mode.title, onChooseMode) }
        item { Footnote("More frequent readings use more battery. Continuous uses the most.") }
        val reason = if (!(recording ?: HealthRecorder.isEnabled(context))) {
            "Turn on Record Health to use these settings."
        } else status
        if (reason != null) item { Footnote(reason) }
        item { SwitchRow("Steps and Distance", settings.stepsDistance, "Counted throughout the day") { set("stepsDistance", it) } }
        item { SwitchRow("Floors", settings.floors) { set("floors", it) } }
        item { SwitchRow("Heart Rate", settings.heartRate) { set("heartRate", it) } }
        item { SwitchRow("Sleep", settings.sleep) { set("sleep", it) } }
        item {
            NavigationRow("Open Samsung Health Settings", R.drawable.ic_health, SystemColors.Blue) {
                SamsungHealthSettings.open(context)
            }
        }
        item { Footnote("These controls apply to Not Wearable.") }
    }
}

@Composable
fun HeartRateModeScreen(onSelected: () -> Unit) {
    val context = LocalContext.current
    val settings by HealthMeasurementSettings.state.collectAsState()
    WatchList("Heart Rate Schedule", SystemColors.Pink) {
        for (mode in HeartRateMode.entries) item {
            val detail = when {
                mode == settings.mode -> "Selected"
                mode == HeartRateMode.AUTOMATIC -> "Use the watch's usual readings"
                else -> null
            }
            NavigationRow(mode.title, R.drawable.ic_health, SystemColors.Pink, detail) {
                HealthMeasurementSettings.edit(context, "mode", mode.code)
                onSelected()
            }
        }
    }
}
