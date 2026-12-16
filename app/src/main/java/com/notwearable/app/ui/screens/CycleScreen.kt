package com.notwearable.app.ui.screens

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.wear.compose.material.MaterialTheme
import androidx.wear.compose.material.Text
import com.notwearable.app.cycle.CycleMath
import com.notwearable.app.cycle.CycleStore
import com.notwearable.app.cycle.EntryKind
import com.notwearable.app.cycle.Flow
import com.notwearable.app.cycle.Symptom
import com.notwearable.app.phone.PersonalLink
import com.notwearable.app.ui.components.CapsuleButton
import com.notwearable.app.ui.components.Footnote
import com.notwearable.app.ui.components.Platter
import com.notwearable.app.ui.components.WatchList
import com.notwearable.app.ui.theme.SystemColors
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

/** Log the period, flow and symptoms; see the day of the cycle and an estimate of the next period. */
@Composable
fun CycleScreen() {
    val context = LocalContext.current
    val on by CycleStore.on.collectAsState()
    val revision by CycleStore.revision.collectAsState()
    val today = LocalDate.now()
    val entries = remember(revision) { CycleStore.peek(context) { it.entries() } }
    val date = DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM)

    fun log(kind: EntryKind, value: String? = null) {
        if (CycleStore.log(context, kind, value)) PersonalLink.sendCycle()
    }

    WatchList("Cycle", SystemColors.Pink) {
        if (!on) {
            item { Footnote("Turn on Cycle Tracking in the Not Wearable app on the iPhone.") }
            return@WatchList
        }
        item {
            Platter {
                val day = CycleMath.dayOfCycle(entries, today)
                Text(if (day != null) "Day $day" else "No recent period", style = MaterialTheme.typography.title2)
                val flow = CycleMath.flow(entries, today)
                if (flow != null) Text("Flow today: ${flow.title}", style = MaterialTheme.typography.caption1)
            }
        }
        item {
            val estimate = CycleMath.estimate(entries, today)
            Platter {
                if (estimate != null) {
                    Text("Next period, estimated", style = MaterialTheme.typography.caption1)
                    Text("About ${estimate.nextStart.format(date)}", style = MaterialTheme.typography.title3)
                    Text(
                        "From your last ${estimate.cycles} cycles, about ${estimate.averageLength} days each.",
                        style = MaterialTheme.typography.caption2
                    )
                } else {
                    Text(
                        "An estimate shows after ${CycleMath.CYCLES_NEEDED} past cycles.",
                        style = MaterialTheme.typography.caption1
                    )
                }
            }
        }
        item { Footnote("Only an estimate. Not for contraception or diagnosis.") }

        item { CapsuleButton("Period Started", SystemColors.Pink) { log(EntryKind.START) } }
        item { CapsuleButton("Period Ended", null) { log(EntryKind.END) } }
        item { Footnote("Flow today", SystemColors.Pink) }
        for (flow in Flow.entries) item(key = flow.code) {
            CapsuleButton(flow.title, null) { log(EntryKind.FLOW, flow.code) }
        }
        item { Footnote("Symptoms today", SystemColors.Pink) }
        val logged = CycleMath.symptoms(entries, today)
        for (symptom in Symptom.entries) item(key = symptom.code) {
            CapsuleButton(if (symptom in logged) "${symptom.title} ✓" else symptom.title, null, enabled = symptom !in logged) {
                log(EntryKind.SYMPTOM, symptom.code)
            }
        }
        item {
            Footnote("Kept on this watch and your iPhone only. What you log here reaches the iPhone when it's near.")
        }
    }
}
