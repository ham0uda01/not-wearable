package com.notwearable.app.ui.screens

import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.wear.compose.material.MaterialTheme
import androidx.wear.compose.material.Text
import com.notwearable.app.phone.BudsMessage
import com.notwearable.app.phone.BudsRemote
import com.notwearable.app.phone.BudsTarget
import com.notwearable.app.ui.components.CapsuleButton
import com.notwearable.app.ui.components.Footnote
import com.notwearable.app.ui.components.Platter
import com.notwearable.app.ui.components.SectionHeader
import com.notwearable.app.ui.components.WatchList
import com.notwearable.app.ui.theme.SystemColors

@Composable
fun BudsScreen() {
    val remote by BudsRemote.view.collectAsState()
    val buds = remote.snapshot
    val context = LocalContext.current
    val feedback = remote.feedback
    LaunchedEffect(feedback) {
        if (feedback != null && remote.pending == null) Toast.makeText(context, feedback, Toast.LENGTH_SHORT).show()
    }
    WatchList(buds?.name ?: "Galaxy Buds") {
        item { Footnote(remote.status) }
        feedback?.takeIf { it != remote.status }?.let { message -> item { Footnote(message) } }
        if (buds != null) {
            item {
                Platter {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        BatteryReading("Left", buds.left, Modifier.weight(1f))
                        BatteryReading("Right", buds.right, Modifier.weight(1f))
                        BatteryReading("Case", buds.caseLevel, Modifier.weight(1f))
                    }
                }
            }
            if (buds.modes.isNotEmpty()) {
                item { SectionHeader("Noise control") }
                for (mode in buds.modes) {
                    item(key = mode.code) {
                        CapsuleButton(
                            mode.title, color = SystemColors.Blue.takeIf { buds.mode == mode },
                            enabled = remote.canSend
                        ) {
                            BudsRemote.request(remote.phoneSession, buds.session, BudsMessage.Change.Mode(mode.code))
                        }
                    }
                }
                val maximum = buds.ambientMax
                if (buds.mode == BudsMessage.Mode.AMBIENT && maximum != null) {
                    item { SectionHeader("Ambient level") }
                    for (levels in (1..maximum).chunked(3)) {
                        item {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                for (level in levels) {
                                    Box(Modifier.weight(1f)) {
                                        CapsuleButton(
                                            "$level", color = SystemColors.Blue.takeIf { buds.level == level },
                                            enabled = remote.canSend
                                        ) {
                                            BudsRemote.request(remote.phoneSession, buds.session, BudsMessage.Change.Level(level))
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                val last = buds.mode?.title?.let { mode ->
                    val level = buds.level?.takeIf { buds.mode == BudsMessage.Mode.AMBIENT }
                    if (level == null) mode else "$mode, level $level"
                }
                item { Footnote(last?.let { "Last sent · $it" } ?: "No noise mode sent yet") }
            }
            for (control in remote.target?.controls.orEmpty()) {
                if (control.id == BudsTarget.NOISE || control.id == BudsTarget.AMBIENT) continue
                item { SectionHeader(control.title) }
                if (control.isRing) {
                    item { RingButtons(control, remote.canSend) }
                    continue
                }
                // Short labels, such as levels, On and Off, share a row
                val perRow = if (control.options.all { it.title.length <= 3 }) 3 else 1
                for (options in control.options.withIndex().chunked(perRow)) {
                    item(key = "${control.id}${options.first().index}") {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            for ((index, option) in options) {
                                Box(Modifier.weight(1f)) {
                                    CapsuleButton(
                                        option.title, color = SystemColors.Blue.takeIf { control.on == index },
                                        enabled = remote.canSend
                                    ) { BudsRemote.choose(control, index) }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/** The sound is loud, so the first tap only asks. */
@Composable
private fun RingButtons(control: BudsTarget.Control, enabled: Boolean) {
    var asking by remember { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (asking) Footnote("It’s loud. Take both earbuds out of your ears first.")
        CapsuleButton(if (asking) "Ring Now" else "Ring Earbuds", enabled = enabled) {
            if (asking) BudsRemote.choose(control, 0)
            asking = !asking
        }
        CapsuleButton("Stop", enabled = enabled) { BudsRemote.choose(control, 1) }
    }
}

@Composable
private fun BatteryReading(label: String, value: Int?, modifier: Modifier) {
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(value?.let { "$it%" } ?: "–", textAlign = TextAlign.Center, style = MaterialTheme.typography.body1)
        Text(label, style = MaterialTheme.typography.caption2, color = SystemColors.SecondaryLabel)
    }
}
