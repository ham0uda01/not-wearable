package com.notwearable.app.ui.screens

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.notwearable.app.R
import com.notwearable.app.phone.MobilePlan
import com.notwearable.app.ui.components.CapsuleButton
import com.notwearable.app.ui.components.Footnote
import com.notwearable.app.ui.components.SectionHeader
import com.notwearable.app.ui.components.WatchList

/** Settings > Mobile Plan: what the watch has, a way to its own plan screen, and how to add one. */
@Composable
fun MobilePlanSettings(title: String) {
    val context = LocalContext.current
    var info by remember { mutableStateOf(MobilePlan.read(context)) }
    var screen by remember { mutableStateOf(MobilePlan.pick(MobilePlan.intents(context).keys)) }
    var failed by remember { mutableStateOf(false) }
    // Back from the plan screen: it may have changed
    LifecycleResumeEffect(Unit) {
        info = MobilePlan.read(context)
        screen = MobilePlan.pick(MobilePlan.intents(context).keys)
        onPauseOrDispose { }
    }

    WatchList(title) {
        if (!info.lte) {
            item { Footnote("This watch has no LTE, so it can't have a mobile plan.") }
            return@WatchList
        }
        item {
            Footnote(
                when (info.plan) {
                    MobilePlan.Plan.ESIM -> "LTE watch. An eSIM plan is active."
                    MobilePlan.Plan.ACTIVE -> "LTE watch. A plan is active."
                    MobilePlan.Plan.NONE -> "LTE watch. No plan is active."
                    MobilePlan.Plan.UNKNOWN -> "LTE watch. Couldn't tell whether a plan is active."
                }
            )
        }
        info.carrier?.let { item { Footnote("Carrier: $it") } }
        val target = screen
        if (target != null) {
            item {
                CapsuleButton("Open Mobile Plan", icon = R.drawable.ic_phone) { failed = MobilePlan.open(context) == null }
            }
            item { Footnote(target.hint) }
        }
        if (target == null || failed) item { Footnote(MobilePlan.MANUAL) }
        item { SectionHeader("Add a Plan") }
        MobilePlan.STEPS.forEach { step -> item { Footnote(step) } }
    }
}
