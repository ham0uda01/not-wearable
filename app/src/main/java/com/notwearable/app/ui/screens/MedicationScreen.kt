package com.notwearable.app.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.wear.compose.material.MaterialTheme
import androidx.wear.compose.material.Text
import com.notwearable.app.medication.DoseState
import com.notwearable.app.medication.MedicationAlarms
import com.notwearable.app.medication.MedicationStore
import com.notwearable.app.medication.TodayDose
import com.notwearable.app.ui.components.CapsuleButton
import com.notwearable.app.ui.components.Footnote
import com.notwearable.app.ui.components.Platter
import com.notwearable.app.ui.components.WatchList
import com.notwearable.app.ui.theme.SystemColors
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

/** Today's medication, with what became of each reminder. Set up on the iPhone. */
@Composable
fun MedicationScreen() {
    val context = LocalContext.current
    val on by MedicationStore.on.collectAsState()
    val revision by MedicationStore.revision.collectAsState()
    // Brings the list up to date: a reminder may have come due while nothing was running
    LaunchedEffect(Unit) { MedicationAlarms.refresh(context) }
    val now = System.currentTimeMillis()
    val today = remember(revision) {
        MedicationStore.peek(context) { data ->
            data.ledger.today(data.config, now, ZoneId.systemDefault()).map { it to data.config.medicine(it.slot.medicine) }
        }
    }

    WatchList("Medication", SystemColors.Teal) {
        if (!on) {
            item { Footnote("Turn on Medication in the Not Wearable app on the iPhone.") }
            return@WatchList
        }
        if (today.isEmpty()) item { Footnote("Nothing to take today.") }
        for ((entry, medicine) in today) {
            item(key = entry.slot.key) {
                DoseCard(entry, medicine?.name.orEmpty(), medicine?.dose.orEmpty())
            }
        }
        item { Footnote("Reminders work without the iPhone. Not Wearable doesn't give medical advice.") }
    }
}

@Composable
private fun DoseCard(entry: TodayDose, name: String, dose: String) {
    val context = LocalContext.current
    val state = entry.dose?.state
    val time = LocalTime.of(entry.slot.minute / 60, entry.slot.minute % 60)
        .format(DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT))
    val (status, color) = when (state) {
        DoseState.TAKEN -> "Taken" to SystemColors.Green
        DoseState.SKIPPED -> "Skipped" to SystemColors.Gray
        DoseState.MISSED -> "Missed" to SystemColors.Orange
        DoseState.PENDING -> "Due now" to SystemColors.Teal
        DoseState.SNOOZED -> "Snoozed" to SystemColors.Teal
        null -> "" to SystemColors.Gray
    }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Platter {
            Row {
                Text(time, style = MaterialTheme.typography.title3)
                if (status.isNotEmpty()) Text(
                    status, color = color, style = MaterialTheme.typography.caption1,
                    modifier = Modifier.padding(start = 8.dp)
                )
            }
            Text(listOf(name, dose).filter { it.isNotBlank() }.joinToString(" · "), style = MaterialTheme.typography.body2)
        }
        // A dose that is due, snoozed or missed can still be answered
        if (state == DoseState.PENDING || state == DoseState.SNOOZED || state == DoseState.MISSED) {
            CapsuleButton("Taken", SystemColors.Green) { MedicationAlarms.answer(context, entry.slot, DoseState.TAKEN) }
            CapsuleButton("Skip", null) { MedicationAlarms.answer(context, entry.slot, DoseState.SKIPPED) }
            if (state == DoseState.PENDING) CapsuleButton("Snooze 10 min", null) {
                MedicationAlarms.snooze(context, entry.slot.key)
            }
        }
    }
}
