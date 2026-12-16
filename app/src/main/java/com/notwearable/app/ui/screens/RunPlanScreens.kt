package com.notwearable.app.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.sp
import androidx.wear.compose.material.MaterialTheme
import androidx.wear.compose.material.Text
import com.notwearable.app.R
import com.notwearable.app.phone.PhoneLink
import com.notwearable.app.ui.components.CapsuleButton
import com.notwearable.app.ui.components.Footnote
import com.notwearable.app.ui.components.NavigationRow
import com.notwearable.app.ui.components.Platter
import com.notwearable.app.ui.components.WatchList
import com.notwearable.app.ui.components.screenBackground
import com.notwearable.app.ui.theme.NumberStyle
import com.notwearable.app.ui.theme.SystemColors
import com.notwearable.app.workout.RunPlanStore
import com.notwearable.app.workout.Sport
import com.notwearable.app.workout.Step
import com.notwearable.app.workout.Units
import com.notwearable.app.workout.formatAmount
import com.notwearable.app.workout.remaining

/** The row above the sports, shown while there is a plan. */
@Composable
fun RunPlanRow(current: RunPlanStore.Current, onClick: () -> Unit) {
    val plan = current.plan ?: return
    NavigationRow(plan.name, R.drawable.ic_run, SystemColors.Orange, plan.title(current.progress.done), onClick)
}

/** The next session, with what can be done with the plan. */
@Composable
fun RunPlanScreen(onStart: (Sport) -> Unit, onClose: () -> Unit) {
    val context = LocalContext.current
    val store = remember { RunPlanStore.get(context) }
    val current by store.current.collectAsState()
    val units by PhoneLink.units.collectAsState()
    var leaving by remember { mutableStateOf(false) }
    val plan = current.plan
    if (plan == null) {
        // The iPhone ended the plan while this was open
        LaunchedEffect(Unit) { onClose() }
        return
    }
    val done = current.progress.done
    val session = plan.next(done)
    fun change(action: () -> Unit) {
        action()
        PhoneLink.sendPlanProgress()
    }
    WatchList(plan.name, SystemColors.Orange) {
        item { Footnote(plan.title(done)) }
        if (session != null) {
            item {
                Platter {
                    for (step in session.steps) {
                        Text(describe(step, units), style = MaterialTheme.typography.body2)
                    }
                }
            }
            item { CapsuleButton("Start outdoors", SystemColors.Green) { onStart(Sport.RUN) } }
            item { CapsuleButton("Start indoors", null) { onStart(Sport.TREADMILL) } }
            if (!plan.repeats) item { CapsuleButton("Skip session", null) { change(store::skip) } }
        }
        if (!plan.repeats && done > 0) item { CapsuleButton("Repeat last session", null) { change(store::back) } }
        item {
            CapsuleButton(if (leaving) "Tap again to leave" else "Leave plan", null) {
                if (leaving) {
                    change(store::leave)
                    onClose()
                } else leaving = true
            }
        }
        item { Footnote("With a health condition, ask a doctor before training.") }
    }
}

private fun describe(step: Step, units: Units) =
    "${step.kind.title} ${formatAmount(step.amount, step.byDistance, units)}"

/** "Run · 01:12", or that the session is over. */
fun guideLine(active: RunPlanStore.Active, seconds: Int, distance: Double, units: Units): String {
    val step = active.step ?: return "Session done"
    val left = remaining(active.session.steps, active.state, seconds, distance)
    return "${step.kind.title} · ${formatAmount(left, step.byDistance, units)}"
}

/** Fills the screen for a moment at each change of step. */
@Composable
fun StepBanner(active: RunPlanStore.Active, units: Units) {
    val step = active.step
    Column(
        Modifier.fillMaxSize().screenBackground(SystemColors.Orange),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center
    ) {
        Text(step?.kind?.title ?: "Session done", style = MaterialTheme.typography.title2)
        if (step != null) Text(
            formatAmount(step.amount, step.byDistance, units),
            style = NumberStyle.copy(fontSize = 38.sp), color = WorkoutYellow
        ) else Text(
            "Keep going or end", style = MaterialTheme.typography.caption1,
            color = MaterialTheme.colors.onSurfaceVariant
        )
    }
}
