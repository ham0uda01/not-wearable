package com.notwearable.app.ui.screens

import android.content.ActivityNotFoundException
import android.content.Intent
import android.text.format.DateUtils
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import com.notwearable.app.R
import com.notwearable.app.health.HealthMeasurementSettings
import com.notwearable.app.health.HealthRecord
import com.notwearable.app.health.HealthRecorder
import com.notwearable.app.health.HealthStore
import com.notwearable.app.health.HealthType
import com.notwearable.app.health.HeartRateMode
import com.notwearable.app.health.HeartRateService
import com.notwearable.app.health.StressCapture
import com.notwearable.app.health.StressEstimate
import com.notwearable.app.ui.components.CapsuleButton
import com.notwearable.app.ui.components.Footnote
import com.notwearable.app.ui.components.MetricCard
import com.notwearable.app.ui.components.NavigationRow
import com.notwearable.app.ui.components.SwitchRow
import com.notwearable.app.ui.components.WatchList
import com.notwearable.app.ui.theme.SystemColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

@Composable
fun StressScreen(onBreathing: () -> Unit) {
    val context = LocalContext.current
    val status by StressCapture.status.collectAsState()
    val measuring by StressCapture.measuring.collectAsState()
    val scheduled by StressCapture.scheduled.collectAsState()
    val settings by HealthMeasurementSettings.state.collectAsState()
    val recording by HealthRecorder.enabled.collectAsState()
    val store = remember { HealthStore.get(context) }
    val revision by store.revision.collectAsState()
    val last by produceState<Pair<HealthRecord?, HealthRecord?>>(null to null, revision) {
        value = withContext(Dispatchers.IO) { store.latest(HealthType.STRESS) to store.latest(HealthType.HRV_SDNN) }
    }
    val score = last.first
    val hrv = last.second
    val problem = if (recording == false) "Turn on Record Health on the watch." else StressCapture.problem(context)
    WatchList("Stress", SystemColors.Teal) {
        if (score != null) item {
            val value = score.value.roundToInt()
            val age = DateUtils.getRelativeTimeSpanString(score.end * 1_000).toString()
            MetricCard("Stress estimate", R.drawable.ic_yoga, SystemColors.Teal, value.toString(), "/100",
                "${StressEstimate.level(value).title} · $age")
        } else if (hrv != null) item { Footnote("Learning your normal") }
        if (hrv != null) item { Footnote("Last measured SDNN ${hrv.value.roundToInt()} ms") }
        val note = problem ?: status
        if (note != null) item { Footnote(note) }
        item {
            CapsuleButton(if (measuring) "Measuring…" else "Measure Now", SystemColors.Teal,
                enabled = !measuring && problem == null) { HeartRateService.measureStress(context) }
        }
        if (StressCapture.available) {
            item {
                SwitchRow("Scheduled Stress", scheduled, "Uses your heart rate schedule") { StressCapture.setScheduled(context, it) }
            }
            if (scheduled && settings.mode == HeartRateMode.AUTOMATIC) {
                item { Footnote("Choose a timed or Continuous heart rate schedule for background readings.") }
            } else if (scheduled && !settings.heartRate) {
                item { Footnote("Turn on Heart Rate in Health Measurement for background readings.") }
            }
        }
        item { NavigationRow("Breathing", R.drawable.ic_yoga, SystemColors.Indigo, onClick = onBreathing) }
        item {
            NavigationRow("Measure in Samsung Health", R.drawable.ic_health, SystemColors.Blue) {
                val intent = Intent("com.samsung.android.wear.shealth.intent.action.START_STRESS_MEASURE")
                    .setPackage("com.samsung.android.wear.shealth")
                try {
                    context.startActivity(intent)
                } catch (_: ActivityNotFoundException) {
                    StressCapture.explain("Samsung Health stress measurement isn't available.")
                } catch (_: SecurityException) {
                    StressCapture.explain("Samsung Health didn't allow the shortcut.")
                }
            }
        }
        item { Footnote("Stress estimate. This isn't Samsung's score or medical advice.") }
    }
}
