package com.notwearable.app.ui.screens

import android.content.Intent
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.wear.compose.material.Icon
import androidx.compose.ui.text.style.TextAlign
import androidx.wear.compose.material.MaterialTheme
import androidx.wear.compose.material.Text
import com.notwearable.app.R
import com.notwearable.app.ams.AmsMediaManager
import com.notwearable.app.ble.BondManager
import com.notwearable.app.ble.ConnectionStateMachine.State
import com.notwearable.app.health.HealthStore
import com.notwearable.app.health.HealthSummary
import com.notwearable.app.phone.Agenda
import com.notwearable.app.phone.BudsRemote
import com.notwearable.app.phone.PhoneBattery
import com.notwearable.app.phone.PhoneLink
import com.notwearable.app.phone.Weather
import com.notwearable.app.service.PhoneSwitch
import com.notwearable.app.service.NotWearableService
import com.notwearable.app.service.switchToIphone
import com.notwearable.app.ui.CameraRemoteActivity
import com.notwearable.app.ui.FindPhoneActivity
import com.notwearable.app.ui.GlanceActivity
import com.notwearable.app.ui.WorkoutActivity
import com.notwearable.app.ui.components.CapsuleButton
import com.notwearable.app.ui.components.CircleButton
import com.notwearable.app.ui.components.NavigationRow
import com.notwearable.app.ui.components.Platter
import com.notwearable.app.ui.components.Ring
import com.notwearable.app.ui.components.Spinner
import com.notwearable.app.ui.components.WatchList
import com.notwearable.app.cycle.CycleStore
import com.notwearable.app.medication.MedicationStore
import com.notwearable.app.ui.theme.NumberStyle
import com.notwearable.app.ui.theme.SystemColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.withContext

/**
 * Like the Smart Stack of an Apple Watch: the iPhone, round buttons for what it can do, and
 * cards that show the thing itself instead of only its name.
 */
@Composable
fun HomeScreen(
    onNavigateToPairing: () -> Unit,
    onNavigateToSettings: () -> Unit,
    onNavigateToMedia: () -> Unit,
    onNavigateToHealth: () -> Unit,
    onNavigateToPhone: () -> Unit,
    onNavigateToShare: () -> Unit,
    onReconnect: () -> Unit,
    onTurnOnBluetooth: () -> Unit,
    onNavigateTo: (String) -> Unit = {}
) {
    val context = LocalContext.current
    val phone by PhoneSwitch.current(context).collectAsState()
    val noMedia = remember { MutableStateFlow(AmsMediaManager.MediaState()) }
    val media by (NotWearableService.mediaManager?.state ?: noMedia).collectAsState()
    val notStarted = remember { MutableStateFlow(State.IDLE) }
    val state by (NotWearableService.stateMachine?.state ?: notStarted).collectAsState()
    val unknown = remember { MutableStateFlow<PhoneBattery?>(null) }
    val battery by (NotWearableService.connectionManager?.phoneBattery ?: unknown).collectAsState()
    val weather by PhoneLink.weather.collectAsState()
    val agenda by PhoneLink.agenda.collectAsState()
    val buds by BudsRemote.view.collectAsState()
    val now = System.currentTimeMillis() / 1000
    val usingAndroid = phone == PhoneSwitch.Phone.ANDROID
    val store = remember { HealthStore.get(context) }
    val revision by store.revision.collectAsState()
    val phoneDay by PhoneLink.phoneDay.collectAsState()
    val health by produceState(HealthSummary(), revision, phoneDay) {
        value = withContext(Dispatchers.IO) { HealthSummary.read(store) }
    }
    val goal by PhoneLink.stepGoal.collectAsState()
    // Off until they're turned on in the iPhone app
    val medicationOn by MedicationStore.on.collectAsState()
    val cycleOn by CycleStore.on.collectAsState()
    fun open(activity: Class<*>) = context.startActivity(Intent(context, activity))

    val status = statusOf(state, usingAndroid)
    WatchList(null, status.color) {
        item { PhoneHeader(status, battery.takeIf { state == State.READY }) }

        if (usingAndroid) {
            item { CapsuleButton("Switch to iPhone", icon = R.drawable.ic_swap) { switchToIphone(context) } }
        } else when (state) {
            State.BLUETOOTH_OFF -> item {
                CapsuleButton("Turn On Bluetooth", icon = R.drawable.ic_bluetooth, onClick = onTurnOnBluetooth)
            }
            State.IDLE, State.FAILED -> item {
                // A phone paired before is reconnected directly; pairing is only for a first phone
                val paired = remember(state) { BondManager(context).hasPairedPhone() }
                CapsuleButton(
                    if (paired) "Reconnect" else "Pair iPhone", icon = R.drawable.ic_bluetooth,
                    onClick = if (paired) onReconnect else onNavigateToPairing
                )
            }
            State.DISCONNECTED, State.WAITING_TO_RECONNECT, State.WAITING_FOR_PHONE -> item {
                CapsuleButton("Reconnect", icon = R.drawable.ic_bluetooth, onClick = onReconnect)
            }
            State.NOT_SHARING -> item {
                Text(
                    "On the iPhone, open Settings > Bluetooth, tap ⓘ next to this watch and turn on " +
                        "Share System Notifications.",
                    style = MaterialTheme.typography.caption2,
                    color = SystemColors.SecondaryLabel,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp)
                )
            }
            else -> Unit
        }

        if (!usingAndroid) item {
            Row(
                Modifier.fillMaxWidth().padding(vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(9.dp, Alignment.CenterHorizontally)
            ) {
                CircleButton(R.drawable.ic_find, "Find iPhone", SystemColors.Green) {
                    open(FindPhoneActivity::class.java)
                }
                CircleButton(R.drawable.ic_camera, "Camera") { open(CameraRemoteActivity::class.java) }
                CircleButton(R.drawable.ic_swap, "Use with Android") {
                    PhoneSwitch.use(context, PhoneSwitch.Phone.ANDROID)
                }
            }
        }

        // Today's verse first: something to read at a glance, once a day
        if (!usingAndroid) item {
            val verse by PhoneLink.verse.collectAsState()
            verse?.let { VerseCard(it) { onNavigateTo("verse") } }
        }
        item { ActivityCard(health, goal, onNavigateToHealth) }
        item {
            Platter(
                brush = Brush.linearGradient(listOf(Color(0xFF1F5C2E), Color(0xFF12351B))),
                onClick = { open(WorkoutActivity::class.java) }
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(painterResource(R.drawable.ic_run), null, Modifier.size(30.dp), tint = SystemColors.Green)
                    Column(Modifier.padding(start = 10.dp)) {
                        Text("Workout", style = MaterialTheme.typography.title3)
                        Detail("Map, pace, heart rate")
                    }
                }
            }
        }

        if (!usingAndroid) {
            item {
                val book = remember { com.notwearable.app.classic.Phonebook.get(context) }
                val calls by book.calls.collectAsState()
                Platter(onClick = onNavigateToPhone) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(painterResource(R.drawable.ic_phone), null, Modifier.size(28.dp), tint = SystemColors.Green)
                        Column(Modifier.padding(start = 10.dp)) {
                            Text("Phone", style = MaterialTheme.typography.title3)
                            val last = calls.firstOrNull()
                            Detail(if (last != null) last.name.ifBlank { last.number } else "Contacts and calls")
                        }
                    }
                }
            }
            item {
                Platter(onClick = onNavigateToShare) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(painterResource(R.drawable.ic_swap), null, Modifier.size(28.dp), tint = SystemColors.Indigo)
                        Column(Modifier.padding(start = 10.dp)) {
                            Text("Share", style = MaterialTheme.typography.title3)
                            Detail("Clipboard and files")
                        }
                    }
                }
            }
            item {
                Platter(onClick = { onNavigateTo("voice") }) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(painterResource(R.drawable.ic_mic), null, Modifier.size(28.dp), tint = SystemColors.Orange)
                        Column(Modifier.padding(start = 10.dp)) {
                            Text("Voice", style = MaterialTheme.typography.title3)
                            Detail("Reminders and memos")
                        }
                    }
                }
            }
            item {
                Platter(onClick = { onNavigateTo("shortcuts") }) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(painterResource(R.drawable.ic_shortcuts), null, Modifier.size(28.dp), tint = SystemColors.Indigo)
                        Column(Modifier.padding(start = 10.dp)) {
                            Text("Shortcuts", style = MaterialTheme.typography.title3)
                            Detail("Run them on the iPhone")
                        }
                    }
                }
            }
            item {
                WeatherCard(weather, now) { context.startActivity(GlanceActivity.intent(context, calendar = false)) }
            }
            item {
                AgendaCard(agenda, now) { context.startActivity(GlanceActivity.intent(context, calendar = true)) }
            }
        }
        if (medicationOn) item {
            Platter(onClick = { onNavigateTo("medication") }) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(painterResource(R.drawable.ic_notif_schedule), null, Modifier.size(28.dp), tint = SystemColors.Teal)
                    Column(Modifier.padding(start = 10.dp)) {
                        Text("Medication", style = MaterialTheme.typography.title3)
                        Detail("Today's list")
                    }
                }
            }
        }
        if (cycleOn) item {
            Platter(onClick = { onNavigateTo("cycle") }) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(painterResource(R.drawable.ic_calendar), null, Modifier.size(28.dp), tint = SystemColors.Pink)
                    Column(Modifier.padding(start = 10.dp)) {
                        Text("Cycle", style = MaterialTheme.typography.title3)
                        Detail("Log and estimate")
                    }
                }
            }
        }
        buds.snapshot?.let { pair ->
            item {
                NavigationRow("Buds", R.drawable.ic_volume_up, SystemColors.Blue, detail = pair.name) {
                    onNavigateTo("buds")
                }
            }
        }
        item { MediaCard(media, onNavigateToMedia) }
        item { NavigationRow("Settings", R.drawable.ic_settings, SystemColors.Gray, onClick = onNavigateToSettings) }
    }
}

private class Status(val text: String, val detail: String?, val color: Color, val busy: Boolean = false)

private fun statusOf(state: State, usingAndroid: Boolean): Status {
    if (usingAndroid) return Status(
        "Using Android", if (state == State.READY) "Your iPhone is quiet" else "iPhone not connected", SystemColors.Gray
    )
    return when (state) {
        State.IDLE -> Status("Not Connected", null, SystemColors.Gray)
        State.ADVERTISING -> Status("Ready to Pair", null, SystemColors.Blue, busy = true)
        State.CONNECTING, State.CONNECTED, State.RECONNECTING ->
            Status("Connecting…", null, SystemColors.Blue, busy = true)
        State.READY -> Status("iPhone", "Connected", SystemColors.Green)
        State.NOT_SHARING -> Status("No Notifications", "The iPhone isn't sharing them", SystemColors.Orange)
        State.DISCONNECTED -> Status("Disconnected", null, SystemColors.Red)
        State.WAITING_TO_RECONNECT -> Status("Disconnected", "Trying again soon", SystemColors.Orange)
        State.WAITING_FOR_PHONE -> Status("Out of Reach", "Connects when it's near", SystemColors.Orange)
        State.BLUETOOTH_OFF -> Status("Bluetooth Off", null, SystemColors.Red)
        State.FAILED -> Status("Not Paired", null, SystemColors.Red)
    }
}

/** The iPhone with its battery around it, like the Batteries widget of iOS. */
@Composable
private fun PhoneHeader(status: Status, battery: PhoneBattery?) {
    Column(Modifier.fillMaxWidth().padding(top = 2.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        val color = when {
            battery == null -> status.color
            battery.isLow -> SystemColors.Red
            else -> SystemColors.Green
        }
        Box(
            if (battery == null) Modifier
            else Modifier.clearAndSetSemantics { contentDescription = battery.description },
            contentAlignment = Alignment.TopCenter
        ) {
            Ring((battery?.level ?: 0) / 100f, color, Modifier.size(60.dp), 6.dp) {
                if (status.busy) Spinner(size = 26.dp)
                else Icon(painterResource(R.drawable.ic_phone), null, Modifier.size(28.dp), tint = Color.White)
            }
            // On the ring, with the ring cut away around it
            if (battery?.isCharging == true) Box(
                Modifier.offset(y = (-5).dp).size(17.dp).background(Color.Black, CircleShape),
                contentAlignment = Alignment.Center
            ) { Icon(painterResource(R.drawable.ic_flash), null, Modifier.size(16.dp), tint = color) }
        }
        if (battery == null) {
            Text(status.text, style = MaterialTheme.typography.title2, modifier = Modifier.padding(top = 6.dp))
            if (status.detail != null) Detail(status.detail)
        } else {
            Text("${battery.level}%", style = NumberStyle, modifier = Modifier.padding(top = 5.dp))
            Detail("${status.text} · ${battery.status ?: status.detail}")
        }
    }
}

@Composable
private fun Detail(text: String) = Text(
    text, style = MaterialTheme.typography.caption1, color = MaterialTheme.colors.onSurfaceVariant,
    maxLines = 1, overflow = TextOverflow.Ellipsis
)

@Composable
private fun ActivityCard(health: HealthSummary, goal: Int, onClick: () -> Unit) = Platter(onClick = onClick) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Ring(health.steps.toFloat() / goal, SystemColors.Pink, Modifier.size(50.dp), 8.dp) {
            Icon(painterResource(R.drawable.ic_steps), null, Modifier.size(16.dp), tint = SystemColors.Pink)
        }
        Column(Modifier.padding(start = 12.dp)) {
            Text("%,d".format(health.steps), style = NumberStyle.copy(fontSize = 21.sp), color = SystemColors.Pink)
            Detail("of %,d steps".format(goal))
            if (health.bpm != null) Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(painterResource(R.drawable.ic_health), null, Modifier.size(12.dp), tint = SystemColors.Red)
                Text(
                    "${health.bpm} BPM", style = MaterialTheme.typography.caption1,
                    modifier = Modifier.padding(start = 4.dp)
                )
            }
        }
    }
}

@Composable
private fun WeatherCard(weather: Weather?, now: Long, onClick: () -> Unit) {
    val current = weather?.now(now)
    Platter(brush = skyOf(current?.second), onClick = onClick) {
        if (weather == null || current == null) {
            Text("Weather", style = MaterialTheme.typography.title3)
            Detail("Turn on in the iPhone app")
        } else Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(
                    weather.place, style = MaterialTheme.typography.caption1.copy(fontWeight = FontWeight.SemiBold),
                    maxLines = 1, overflow = TextOverflow.Ellipsis
                )
                Text("${current.first}°", style = MaterialTheme.typography.display3)
            }
            Column(horizontalAlignment = Alignment.End) {
                Image(painterResource(current.second.icon), current.second.title, Modifier.size(24.dp))
                Text("H:${weather.high}° L:${weather.low}°", style = MaterialTheme.typography.caption3)
            }
        }
    }
}

@Composable
private fun AgendaCard(agenda: Agenda?, now: Long, onClick: () -> Unit) = Platter(onClick = onClick) {
    val context = LocalContext.current
    val next = agenda?.next(now)
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier.size(width = 4.dp, height = 34.dp)
                .background(next?.let { Color(it.color) } ?: SystemColors.Red, CircleShape)
        )
        Column(Modifier.padding(start = 9.dp)) {
            Text(
                next?.title ?: if (agenda == null) "Calendar" else "No Upcoming Events",
                style = MaterialTheme.typography.title3, maxLines = 1, overflow = TextOverflow.Ellipsis
            )
            Detail(
                when {
                    next != null -> dayAndTime(context, next)
                    agenda == null -> "Turn on in the iPhone app"
                    agenda.reminders.isEmpty() -> "Nothing else either"
                    else -> "${agenda.reminders.size} reminder" + if (agenda.reminders.size == 1) "" else "s"
                }
            )
        }
    }
}

@Composable
private fun MediaCard(media: AmsMediaManager.MediaState, onClick: () -> Unit) = Platter(onClick = onClick) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier.size(38.dp).background(
                Brush.linearGradient(listOf(Color(0xFFFB5C74), Color(0xFFFA233B))), RoundedCornerShape(9.dp)
            ),
            contentAlignment = Alignment.Center
        ) { Icon(painterResource(R.drawable.ic_music_note), null, Modifier.size(20.dp), tint = Color.White) }
        Column(Modifier.padding(start = 10.dp)) {
            Text(
                media.title.ifEmpty { media.playerName.ifEmpty { "Now Playing" } },
                style = MaterialTheme.typography.title3, maxLines = 1, overflow = TextOverflow.Ellipsis
            )
            Detail(media.artist.ifEmpty { if (media.hasPlayer) media.playerName else "Not playing" })
        }
    }
}

/** Today's verse from the Quran, as the iPhone sends it each day. */
@Composable
private fun VerseCard(verse: com.notwearable.app.phone.Verse, onClick: () -> Unit) {
    Platter(
        brush = Brush.linearGradient(listOf(Color(0xFF1C3B36), Color(0xFF0F2420))),
        onClick = onClick
    ) {
        Column {
            Text("Today's Verse", style = MaterialTheme.typography.caption1, color = SystemColors.Teal)
            Text(
                verse.english, style = MaterialTheme.typography.body2, maxLines = 3,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis, modifier = Modifier.padding(top = 2.dp)
            )
            Detail(verse.reference)
        }
    }
}
