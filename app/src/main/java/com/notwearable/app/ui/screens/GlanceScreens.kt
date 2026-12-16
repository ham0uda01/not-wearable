package com.notwearable.app.ui.screens

import android.content.Context
import android.text.format.DateFormat
import android.text.format.DateUtils
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.wear.compose.foundation.lazy.items
import androidx.wear.compose.foundation.lazy.itemsIndexed
import androidx.wear.compose.material.MaterialTheme
import androidx.wear.compose.material.Text
import com.notwearable.app.phone.Agenda
import com.notwearable.app.phone.AgendaAction
import com.notwearable.app.phone.AgendaActions
import com.notwearable.app.phone.Condition
import com.notwearable.app.phone.PhoneLink
import com.notwearable.app.phone.Weather
import com.notwearable.app.ui.components.Footnote
import com.notwearable.app.ui.components.Platter
import com.notwearable.app.ui.components.SectionHeader
import com.notwearable.app.ui.components.WatchList
import com.notwearable.app.ui.components.pressable
import com.notwearable.app.ui.theme.NumberStyle
import com.notwearable.app.ui.theme.SystemColors
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale

private fun seconds() = System.currentTimeMillis() / 1000

fun timeOfDay(context: Context, seconds: Long): String =
    DateFormat.getTimeFormat(context).format(java.util.Date(seconds * 1000))

/** In the time zone of a city, or the watch's own. */
private fun dayName(seconds: Long, zone: ZoneId? = null): String {
    if (zone == null && DateUtils.isToday(seconds * 1000)) return "Today"
    val day = Instant.ofEpochSecond(seconds).atZone(zone ?: ZoneId.systemDefault())
    if (zone != null && day.toLocalDate() == LocalDate.now(zone)) return "Today"
    return day.dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.getDefault())
}

fun dayAndTime(context: Context, event: Agenda.Event): String =
    dayName(event.start) + if (event.allDay) "" else " " + timeOfDay(context, event.start)

/** The sky as it looks now, from top to bottom. */
private fun skyColors(condition: Condition?): List<Color> = when (condition) {
    Condition.SUNNY -> listOf(Color(0xFF2F7FD6), Color(0xFF5FA8E8))
    Condition.CLEAR, null -> listOf(Color(0xFF0B1A3E), Color(0xFF2A3C70))
    Condition.PARTLY_CLOUDY -> listOf(Color(0xFF33699F), Color(0xFF6E97BD))
    Condition.CLOUDY, Condition.FOG -> listOf(Color(0xFF46566A), Color(0xFF6B7B8E))
    Condition.RAIN -> listOf(Color(0xFF2C3E55), Color(0xFF4A617A))
    Condition.SNOW -> listOf(Color(0xFF5B7490), Color(0xFF8CA3BA))
    Condition.STORM -> listOf(Color(0xFF23243A), Color(0xFF464869))
}

fun skyOf(condition: Condition?): Brush = Brush.verticalGradient(skyColors(condition))

@Composable
fun WeatherScreen() {
    val weather by PhoneLink.weather.collectAsState()
    val cities by PhoneLink.cities.collectAsState()
    val connected by PhoneLink.connected.collectAsState()
    val time = seconds()
    // Where the iPhone is, then the cities in the order chosen there
    val places = listOfNotNull(weather) + cities
    // The iPhone app answers with a fresh forecast, if it can
    LaunchedEffect(connected) {
        if (connected && (places.isEmpty() || places.any { time - it.at > 1800 })) PhoneLink.refreshWeather()
    }
    var chosen by remember { mutableStateOf(0) }
    val index = chosen.coerceIn(0, (places.size - 1).coerceAtLeast(0))
    val now = places.getOrNull(index)
    WatchList(if (now == null) "Weather" else null, skyColors(now?.now(time)?.second).last()) {
        if (now == null) {
            item { Footnote("Turn on Weather in the Not Wearable app on your iPhone, under Watch.") }
        } else {
            if (places.size > 1) item {
                PlaceSwitcher(index, places.size) { chosen = Math.floorMod(index + it, places.size) }
            }
            item { CurrentWeather(now, time) }
            val zone = now.zoneId
            val hours = now.hours.filter { it.time > time }.take(8)
            if (hours.isNotEmpty()) item {
                Platter {
                    hours.chunked(4).forEachIndexed { row, hoursInRow ->
                        Row(
                            Modifier.fillMaxWidth().padding(top = if (row > 0) 8.dp else 0.dp),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) { hoursInRow.forEach { HourColumn(it, zone) } }
                    }
                }
            }
            item {
                Platter {
                    val lowest = now.days.minOf { it.low }
                    val highest = now.days.maxOf { it.high }
                    now.days.forEach { DayRow(it, lowest, highest, zone) }
                }
            }
            item {
                Footnote(
                    "Updated " + DateUtils.getRelativeTimeSpanString(
                        now.at * 1000, time * 1000, DateUtils.MINUTE_IN_MILLIS
                    ) + "\nWeather data by Open-Meteo.com"
                )
            }
        }
    }
}

/** Arrows and dots to go to the place before or after: the current location, then the cities. */
@Composable
private fun PlaceSwitcher(index: Int, count: Int, move: (Int) -> Unit) {
    val arrow = MaterialTheme.typography.title2
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
        Text("‹", style = arrow, modifier = Modifier.pressable(label = "Previous place") { move(-1) }.padding(horizontal = 16.dp, vertical = 2.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
            repeat(count) {
                val color = MaterialTheme.colors.onSurface
                Box(Modifier.size(6.dp).background(if (it == index) color else color.copy(alpha = 0.3f), CircleShape))
            }
        }
        Text("›", style = arrow, modifier = Modifier.pressable(label = "Next place") { move(1) }.padding(horizontal = 16.dp, vertical = 2.dp))
    }
}

@Composable
private fun CurrentWeather(weather: Weather, time: Long) {
    val (temperature, condition) = weather.now(time)
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            weather.place, style = MaterialTheme.typography.title3, maxLines = 1,
            overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(horizontal = 24.dp)
        )
        // Two cities can have the same name
        if (weather.detail.isNotBlank()) Text(
            weather.detail, style = MaterialTheme.typography.caption3, maxLines = 1, overflow = TextOverflow.Ellipsis,
            color = MaterialTheme.colors.onSurfaceVariant, modifier = Modifier.padding(horizontal = 24.dp)
        )
        Text("$temperature°", style = NumberStyle.copy(fontSize = 54.sp), modifier = Modifier.padding(start = 12.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Image(painterResource(condition.icon), null, Modifier.size(20.dp))
            Text(condition.title, style = MaterialTheme.typography.body2, modifier = Modifier.padding(start = 5.dp))
        }
        Text(
            "H:${weather.high}°  L:${weather.low}°  Feels ${weather.feelsLike}°",
            style = MaterialTheme.typography.caption1, modifier = Modifier.padding(bottom = 4.dp)
        )
    }
}

@Composable
private fun HourColumn(hour: Weather.Hour, zone: ZoneId?) {
    val context = LocalContext.current
    val pattern = if (DateFormat.is24HourFormat(context)) "HH" else "ha"
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            // A city's hours are its own, not the watch's
            if (zone == null) DateFormat.format(pattern, hour.time * 1000).toString() else
                DateTimeFormatter.ofPattern(pattern, Locale.getDefault()).withZone(zone).format(Instant.ofEpochSecond(hour.time)),
            style = MaterialTheme.typography.caption3, color = MaterialTheme.colors.onSurfaceVariant
        )
        Image(painterResource(hour.condition.icon), hour.condition.title, Modifier.padding(vertical = 2.dp).size(20.dp))
        Text("${hour.temperature}°", style = MaterialTheme.typography.title3)
    }
}

/** The day's range, as a bar within that of the whole week. */
@Composable
private fun DayRow(day: Weather.Day, lowest: Int, highest: Int, zone: ZoneId?) {
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        val name = MaterialTheme.typography.caption1.copy(fontWeight = FontWeight.SemiBold)
        Text(dayName(day.time, zone), style = name, maxLines = 1, modifier = Modifier.width(44.dp))
        Image(painterResource(day.condition.icon), day.condition.title, Modifier.size(18.dp))
        Text(
            "${day.low}°", style = name, textAlign = TextAlign.End, maxLines = 1,
            color = MaterialTheme.colors.onSurfaceVariant, modifier = Modifier.width(32.dp)
        )
        Canvas(Modifier.weight(1f).height(5.dp).padding(horizontal = 5.dp)) {
            val span = (highest - lowest).coerceAtLeast(1).toFloat()
            fun x(temperature: Int) = size.width * (temperature - lowest) / span
            val line = size.height
            drawLine(SystemColors.Platter, Offset(0f, line / 2), Offset(size.width, line / 2), line, StrokeCap.Round)
            drawLine(
                Brush.horizontalGradient(listOf(SystemColors.Teal, SystemColors.Yellow, SystemColors.Orange)),
                Offset(x(day.low), line / 2), Offset(x(day.high), line / 2), line, StrokeCap.Round
            )
        }
        Text("${day.high}°", style = name, textAlign = TextAlign.End, maxLines = 1, modifier = Modifier.width(30.dp))
    }
}

@Composable
fun CalendarScreen() {
    val agenda by PhoneLink.agenda.collectAsState()
    val context = LocalContext.current
    val time = seconds()
    val outbox by AgendaActions.outbox.collectAsState()
    val notice by AgendaActions.notice.collectAsState()
    DisposableEffect(Unit) { onDispose { AgendaActions.clearNotice() } }
    WatchList("Up Next", SystemColors.Red) {
        notice?.let { item { Footnote(it, SystemColors.Orange) } }
        items(outbox.actions, key = { it.aid }) { PendingRow(it, context) }
        val shown = agenda
        if (shown == null) {
            item { Footnote("Turn on Calendar and Reminders in the Not Wearable app on your iPhone, under Watch.") }
            return@WatchList
        }
        val events = shown.upcoming(time)
        // Ticked ones are above, until the iPhone has them
        val reminders = shown.reminders.filterNot { it.canTick && it.id in outbox.tickedIds }
        if (events.isEmpty() && reminders.isEmpty()) item { Footnote("Nothing coming up") }
        items(events) { EventRow(it, context) }
        if (reminders.isNotEmpty()) {
            item { SectionHeader("Reminders") }
            itemsIndexed(reminders, key = { index, it -> it.id.ifBlank { "no-id-$index" } }) { _, it ->
                ReminderRow(it, context)
            }
        }
    }
}

@Composable
private fun EventRow(event: Agenda.Event, context: Context) = Platter {
    Row(Modifier.height(IntrinsicSize.Min), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.width(4.dp).fillMaxHeight().background(Color(event.color), CircleShape))
        Column(Modifier.padding(start = 9.dp)) {
            Text(event.title, style = MaterialTheme.typography.title3, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(
                dayAndTime(context, event), style = MaterialTheme.typography.caption1,
                color = MaterialTheme.colors.onSurfaceVariant, maxLines = 1
            )
            if (event.place.isNotEmpty()) Text(
                event.place, style = MaterialTheme.typography.caption1,
                color = MaterialTheme.colors.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis
            )
        }
    }
}

/** A ring to tap when it's done, as in Reminders. */
@Composable
private fun ReminderRow(reminder: Agenda.Reminder, context: Context) {
    Platter(padding = PaddingValues(start = 6.dp, end = 14.dp, top = 6.dp, bottom = 6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            // Also without the iPhone: the tick waits on the watch
            Box(
                Modifier.size(38.dp).pressable(reminder.canTick, "Complete") { AgendaActions.tick(reminder) },
                contentAlignment = Alignment.Center
            ) {
                Box(Modifier.size(22.dp).border(2.dp, Color(reminder.color), CircleShape))
            }
            Column(Modifier.padding(start = 4.dp)) {
                Text(reminder.title, style = MaterialTheme.typography.body2, maxLines = 2, overflow = TextOverflow.Ellipsis)
                reminder.due?.let { due ->
                    Text(
                        dayName(due) + " " + timeOfDay(context, due), style = MaterialTheme.typography.caption2,
                        color = if (due < seconds()) SystemColors.Red else MaterialTheme.colors.onSurfaceVariant
                    )
                }
            }
        }
    }
}

/** A tick or a new event the iPhone hasn't confirmed, with a way back while it isn't sent. */
@Composable
private fun PendingRow(action: AgendaAction, context: Context) {
    val connected by PhoneLink.connected.collectAsState()
    val isTick = action.kind == AgendaAction.Kind.TICK
    Platter(onClick = if (action.canUndo) ({ AgendaActions.undo(action.aid) }) else null) {
        Text(action.title, style = MaterialTheme.typography.body2, maxLines = 2, overflow = TextOverflow.Ellipsis)
        if (!isTick) Text(
            dayName(action.start) + " " + timeOfDay(context, action.start),
            style = MaterialTheme.typography.caption2, color = MaterialTheme.colors.onSurfaceVariant
        )
        val state = when {
            !connected -> "Waiting for the iPhone"
            isTick -> "Completing…"
            else -> "Adding…"
        }
        Text(
            if (action.canUndo) "$state · " + (if (isTick) "Undo" else "Cancel") else state,
            style = MaterialTheme.typography.caption2, color = SystemColors.Orange
        )
    }
}
