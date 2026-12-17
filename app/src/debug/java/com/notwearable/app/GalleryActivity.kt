package com.notwearable.app

import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.IntentFilter
import android.os.Bundle
import android.os.SystemClock
import android.view.WindowInsets
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.wear.tiles.manager.TileUiClient
import com.notwearable.app.ams.AmsMediaManager
import com.notwearable.app.ble.BleConnectionManager
import com.notwearable.app.ble.BondManager
import com.notwearable.app.ble.ConnectionStateMachine
import com.notwearable.app.phone.BudsFrames
import com.notwearable.app.phone.BudsMessage
import com.notwearable.app.phone.BudsRemote
import com.notwearable.app.phone.BudsTarget
import com.notwearable.app.phone.PhoneBattery
import com.notwearable.app.service.NotWearableService
import com.notwearable.app.settings.SettingsManager
import com.notwearable.app.ui.screens.BudsScreen
import com.notwearable.app.ui.screens.HealthScreen
import com.notwearable.app.ui.screens.HomeScreen
import com.notwearable.app.ui.screens.LiveWorkoutScreen
import com.notwearable.app.ui.screens.NowPlayingScreen
import com.notwearable.app.ui.screens.OnboardingScreen
import com.notwearable.app.ui.screens.PairingScreen
import com.notwearable.app.ui.screens.ReadyScreen
import com.notwearable.app.ui.screens.SettingsScreen
import com.notwearable.app.ui.screens.WeatherScreen
import com.notwearable.app.ui.screens.WorkoutSummaryScreen
import com.notwearable.app.ui.theme.NotWearableTheme
import com.notwearable.app.workout.Sport
import com.notwearable.app.workout.Units
import com.notwearable.app.workout.WorkoutRecorder
import com.notwearable.app.workout.WorkoutStore
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONObject

/**
 * Debug builds only: any screen or tile, as it looks with an iPhone connected.
 * `adb shell am start -n com.notwearable.app.debug/com.notwearable.app.GalleryActivity --es show home`
 * Add `--ei battery 15 --ez charging true` for another iPhone battery.
 */
class GalleryActivity : ComponentActivity() {
    private var tile: TileUiClient? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val show = intent.getStringExtra("show") ?: "home"
        if (intent.getBooleanExtra("connected", true)) pretendConnected()
        pretendBuds()
        if (show.endsWith("TileService")) return showTile(show)
        setContent { NotWearableTheme { Shown(show) } }
    }

    /** Out of reach, so a tap here sends nothing. */
    private fun pretendBuds() {
        val modes = listOf(BudsMessage.Mode.OFF, BudsMessage.Mode.AMBIENT, BudsMessage.Mode.ADAPTIVE, BudsMessage.Mode.ANC)
        fun options(vararg titles: String) = titles.mapIndexed { index, title ->
            BudsTarget.Option(title, listOf(BudsFrames.hex(BudsFrames.build(0x78, index))))
        }
        BudsRemote.onConnected(true)
        BudsRemote.receive(BudsMessage.State(BudsMessage.Snapshot(
            "demo", "Galaxy Buds4 Pro", false, false, 91, 91, 76, modes, BudsMessage.Mode.AMBIENT, 3, 5
        )).toJson())
        BudsRemote.receive(JSONObject().put("t", "buds-direct").put("target", BudsTarget("000000000000", 0, listOf(
            BudsTarget.Control("ancLevel", "Noise cancelling strength", options("1", "2", "3", "4", "5"), 4),
            BudsTarget.Control("equalizer", "Equalizer", options("Balanced", "Bass Boost", "Smooth", "Dynamic", "Clear", "Treble Boost"), 0),
            BudsTarget.Control("siren", "Siren Detection", options("Off", "On"), 1),
            BudsTarget.Control("find", "Find my earbuds", options("Ring", "Stop"), null)
        )).toJson()))
    }

    private fun showTile(name: String) {
        val frame = FrameLayout(this).apply { setBackgroundColor(0xFF000000.toInt()) }
        setContentView(frame)
        val service = ComponentName(this, "com.notwearable.app.tile.$name")
        // Its receiver doesn't say who may reach it, which newer versions of Android insist on
        val context = object : ContextWrapper(this) {
            override fun getApplicationContext(): Context = this
            override fun registerReceiver(receiver: BroadcastReceiver?, filter: IntentFilter): Intent? =
                registerReceiver(receiver, filter, Context.RECEIVER_EXPORTED)
        }
        tile = TileUiClient(context, service, frame).also { it.connect() }
    }

    /** A phone-sized emulator has bars that a watch doesn't. */
    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        window.setDecorFitsSystemWindows(false)
        window.insetsController?.hide(WindowInsets.Type.systemBars())
    }

    override fun onDestroy() {
        super.onDestroy()
        tile?.close()
    }

    @Composable
    private fun Shown(name: String) {
        val store = WorkoutStore.get(this)
        val workout = store.ids().firstNotNullOfOrNull { id -> store.load(id)?.takeIf { it.distance > 100 } }
        val live = WorkoutRecorder.Live(
            WorkoutRecorder.Phase.ACTIVE, Sport.RUN, Units.KILOMETRES, 0, 1_573_000, SystemClock.elapsedRealtime(),
            4870.0, 148, 312.0, 24.0, 3.1, WorkoutRecorder.Gps.READY, route = workout?.points.orEmpty()
        )
        when (name) {
            "home" -> HomeScreen({}, {}, {}, {}, {}, {}, {}, {})
            "share" -> com.notwearable.app.ui.screens.ShareScreen()
            "phone" -> com.notwearable.app.ui.screens.PhoneScreen()
            "voice" -> com.notwearable.app.ui.screens.VoiceScreen()
            "shortcuts" -> com.notwearable.app.ui.screens.ShortcutsScreen()
            "welcome" -> OnboardingScreen { }
            "weather" -> WeatherScreen()
            "buds" -> BudsScreen()
            "pair" -> PairingScreen({}, {}, {})
            "settings" -> SettingsScreen(SettingsManager(this))
            "health" -> HealthScreen()
            "music" -> NowPlayingScreen(NotWearableService.mediaManager)
            "ready" -> ReadyScreen(live, Sport.RUN, false, {}, {})
            "live" -> LiveWorkoutScreen(live, {}, {}, {})
            "paused" -> LiveWorkoutScreen(live.copy(phase = WorkoutRecorder.Phase.PAUSED), {}, {}, {})
            "summary" -> workout?.let { WorkoutSummaryScreen(it.start) {} }
        }
    }

    private fun pretendConnected() {
        val connection = BleConnectionManager(this)
        connection.flow<PhoneBattery?>("_phoneBattery").value =
            PhoneBattery(intent.getIntExtra("battery", 82), intent.getBooleanExtra("charging", false))
        val media = AmsMediaManager(connection)
        media.flow<AmsMediaManager.MediaState>("_state").value = AmsMediaManager.MediaState(
            available = true, playerName = "Music", isPlaying = true, playbackRate = 1f, elapsedSeconds = 74f,
            elapsedReportedAt = SystemClock.elapsedRealtime(), volume = 0.6f, title = "Morning Light",
            artist = "The Examples", durationSeconds = 214f
        )
        val machine = ConnectionStateMachine(connection, BondManager(this))
        machine.flow<ConnectionStateMachine.State>("_state").value = ConnectionStateMachine.State.READY
        val service = NotWearableService::class.java
        service.getDeclaredField("connectionManager").apply { isAccessible = true }.set(null, connection)
        for ((name, value) in mapOf("stateMachine" to machine, "mediaManager" to media)) {
            @Suppress("UNCHECKED_CAST")
            val state = service.getDeclaredField("$name\$delegate").apply { isAccessible = true }.get(null)
                as MutableState<Any?>
            state.value = value
        }
    }

    @Suppress("UNCHECKED_CAST")
    private fun <T> Any.flow(name: String): MutableStateFlow<T> =
        javaClass.getDeclaredField(name).apply { isAccessible = true }.get(this) as MutableStateFlow<T>
}
