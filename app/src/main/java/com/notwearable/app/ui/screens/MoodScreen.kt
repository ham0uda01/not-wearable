package com.notwearable.app.ui.screens

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.notwearable.app.health.GoalSettings
import com.notwearable.app.health.Mood
import com.notwearable.app.health.MoodReason
import com.notwearable.app.health.WellKind
import com.notwearable.app.health.WellnessStore
import com.notwearable.app.phone.PhoneLink
import com.notwearable.app.ui.components.CapsuleButton
import com.notwearable.app.ui.components.Footnote
import com.notwearable.app.ui.components.WatchList
import com.notwearable.app.ui.theme.SystemColors

/** The check-in: how you feel, then what it has to do with, if you like. */
@Composable
fun MoodScreen() {
    val context = LocalContext.current
    val store = WellnessStore.get(context)
    val revision by store.revision.collectAsState()
    val connected by PhoneLink.connected.collectAsState()
    var picked by remember { mutableStateOf<Mood?>(null) }
    var saved by remember { mutableStateOf(false) }
    val last = remember(revision, saved) { store.entries(WellKind.MOOD).maxByOrNull { it.id } }
    val mood = picked

    fun save(reason: MoodReason?) {
        store.addMood(mood ?: return, reason)
        picked = null
        saved = true
    }

    if (mood != null) {
        WatchList("Why? (optional)", SystemColors.Indigo) {
            item { CapsuleButton("Skip", SystemColors.Indigo) { save(null) } }
            MoodReason.entries.forEach { reason ->
                item { CapsuleButton(reason.title, null) { save(reason) } }
            }
        }
        return
    }
    WatchList("How do you feel?", SystemColors.Indigo) {
        if (saved) item { Footnote("Saved.") }
        // Best first
        Mood.entries.reversed().forEach { choice ->
            item {
                CapsuleButton(choice.title, null) {
                    saved = false
                    picked = choice
                }
            }
        }
        if (last != null) item {
            val title = Mood.entries.find { it.value == last.value }?.title ?: "check-in"
            CapsuleButton("Undo $title", null) {
                store.undo(WellKind.MOOD)
                saved = false
            }
        }
        item {
            Footnote(
                // An older iPhone app can't read these yet
                if (connected && !GoalSettings.phoneTakesMoods(context)) "Update Not Wearable on your iPhone to see your history."
                else "Your history is in Not Wearable on your iPhone."
            )
        }
    }
}
