package com.notwearable.app.ui.screens

import android.app.Activity
import android.app.RemoteInput
import android.content.ActivityNotFoundException
import android.content.Intent
import android.speech.RecognizerIntent
import android.text.format.DateFormat
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.notwearable.app.R
import com.notwearable.app.phone.AgendaAction
import com.notwearable.app.phone.AgendaActions
import com.notwearable.app.phone.EventWords
import com.notwearable.app.phone.PhoneLink
import com.notwearable.app.ui.components.CapsuleButton
import com.notwearable.app.ui.components.Footnote
import com.notwearable.app.ui.components.SectionHeader
import com.notwearable.app.ui.components.WatchList
import com.notwearable.app.ui.theme.SystemColors
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

private const val REMOTE_INPUT = "android.support.wearable.input.action.REMOTE_INPUT"
private const val REMOTE_INPUTS = "android.support.wearable.input.extra.REMOTE_INPUTS"
private const val KEY_EVENT = "event"

private enum class Step { WORDS, DAY, HOUR, MINUTE, LENGTH, CONFIRM }

/**
 * A new event for the iPhone's calendar: its title by voice or keyboard, then day, time and
 * length, or all of it said at once. Nothing is sent before it has been shown.
 */
@Composable
fun NewEventScreen() {
    val context = LocalContext.current
    val connected by PhoneLink.connected.collectAsState()
    val outbox by AgendaActions.outbox.collectAsState()
    val notice by AgendaActions.notice.collectAsState()
    var step by remember { mutableStateOf(Step.WORDS) }
    var title by remember { mutableStateOf("") }
    var day by remember { mutableStateOf<LocalDate?>(null) }
    var time by remember { mutableStateOf<LocalTime?>(null) }
    var hour by remember { mutableStateOf(0) }
    var minutes by remember { mutableStateOf<Int?>(null) }
    DisposableEffect(Unit) {
        AgendaActions.clearNotice()
        onDispose { AgendaActions.clearNotice() }
    }

    /** The first thing still missing, or the look before sending. */
    fun next() {
        step = when {
            day == null -> Step.DAY
            time == null -> Step.HOUR
            minutes == null -> Step.LENGTH
            else -> Step.CONFIRM
        }
    }

    fun heard(text: String?) {
        val words = text?.trim().orEmpty()
        if (words.isEmpty()) return
        val now = LocalDateTime.now()
        val parsed = EventWords.parse(words, now.toLocalDate())
        if (parsed.title.isEmpty()) return
        title = parsed.title
        time = parsed.time
        day = parsed.day ?: parsed.time?.let { EventWords.dayFor(it, now) }
        // Said at once without a length: an hour, shown before sending
        minutes = parsed.minutes ?: if (day != null && time != null) 60 else null
        AgendaActions.clearNotice()
        next()
    }

    val keyboard = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            heard(result.data?.let { RemoteInput.getResultsFromIntent(it)?.getCharSequence(KEY_EVENT)?.toString() })
        }
    }
    val speech = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            heard(result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull())
        }
    }
    fun listen() {
        try {
            val input = RemoteInput.Builder(KEY_EVENT).setLabel("Event").build()
            keyboard.launch(Intent(REMOTE_INPUT).putExtra(REMOTE_INPUTS, arrayOf(input)))
        } catch (_: ActivityNotFoundException) {
            speech.launch(
                Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                    .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                    .putExtra(RecognizerIntent.EXTRA_PROMPT, "Event")
            )
        }
    }

    WatchList("New Event", SystemColors.Red) {
        when (step) {
            Step.WORDS -> {
                item { CapsuleButton("Say or Type", icon = R.drawable.ic_mic) { listen() } }
                notice?.let { item { Footnote(it, SystemColors.Orange) } }
                if (outbox.actions.any { it.kind == AgendaAction.Kind.EVENT }) item {
                    Footnote(if (connected) "Adding to the iPhone…" else "Waiting for the iPhone.", SystemColors.Orange)
                }
                item { Footnote("A title, or all of it: “lunch with Sam tomorrow at 1 pm for an hour”.") }
            }

            Step.DAY -> {
                item { SectionHeader("Day") }
                val today = LocalDate.now()
                for (offset in 0L..13L) item {
                    val date = today.plusDays(offset)
                    CapsuleButton(dayLabel(date, today), color = null) {
                        day = date
                        next()
                    }
                }
            }

            Step.HOUR -> {
                item { SectionHeader("Hour") }
                // The day's hours first, the night's at the end
                for (offset in 0..23) item {
                    val of = (offset + 7) % 24
                    CapsuleButton(clockLabel(context, LocalTime.of(of, 0)), color = null) {
                        hour = of
                        step = Step.MINUTE
                    }
                }
            }

            Step.MINUTE -> {
                item { SectionHeader("Time") }
                for (quarter in 0..3) item {
                    val at = LocalTime.of(hour, quarter * 15)
                    CapsuleButton(clockLabel(context, at), color = null) {
                        time = at
                        next()
                    }
                }
            }

            Step.LENGTH -> {
                item { SectionHeader("Length") }
                for (length in listOf(15, 30, 45, 60, 90, 120, 180)) item {
                    CapsuleButton(lengthLabel(length), color = null) {
                        minutes = length
                        next()
                    }
                }
            }

            Step.CONFIRM -> {
                val zone = ZoneId.systemDefault()
                val start = EventWords.start(day!!, time!!, zone)
                // As it will really be, also on the night the clocks change
                val shown = Instant.ofEpochSecond(start).atZone(zone)
                item { Footnote(title, SystemColors.Red) }
                // Each can be tapped to change it
                item {
                    CapsuleButton(dayLabel(shown.toLocalDate(), LocalDate.now()), color = null) { step = Step.DAY }
                }
                item { CapsuleButton(clockLabel(context, shown.toLocalTime()), color = null) { step = Step.HOUR } }
                item { CapsuleButton(lengthLabel(minutes!!), color = null) { step = Step.LENGTH } }
                item {
                    CapsuleButton("Add Event") {
                        AgendaActions.addEvent(title, start, minutes!!)
                        step = Step.WORDS
                    }
                }
                item { CapsuleButton("Cancel", color = null) { step = Step.WORDS } }
            }
        }
    }
}

private fun dayLabel(date: LocalDate, today: LocalDate): String = when (date) {
    today -> "Today"
    today.plusDays(1) -> "Tomorrow"
    else -> DateTimeFormatter
        .ofPattern(DateFormat.getBestDateTimePattern(Locale.getDefault(), "EEEdMMM"), Locale.getDefault())
        .format(date)
}

private fun clockLabel(context: android.content.Context, time: LocalTime): String = DateTimeFormatter
    .ofPattern(if (DateFormat.is24HourFormat(context)) "HH:mm" else "h:mm a", Locale.getDefault())
    .format(time)

private fun lengthLabel(minutes: Int): String {
    val hours = minutes / 60
    val rest = minutes % 60
    return when {
        hours == 0 -> "$rest min"
        rest == 0 -> "$hours h"
        else -> "$hours h $rest min"
    }
}
