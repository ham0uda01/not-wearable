package com.notwearable.app.phone

import android.content.Context
import android.os.SystemClock
import com.notwearable.app.health.HealthGattServer
import com.notwearable.app.tile.BudsTileService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.util.UUID

/** The watch's view of the iPhone's selected Buds. A tap is never kept for reconnection. */
internal object BudsRemote {
    private const val KEY = "buds"
    private const val SEND_WINDOW_MS = 2_000L
    private const val REPLY_TIMEOUT_MS = 5_000L

    data class ViewState(
        val snapshot: BudsMessage.Snapshot? = null,
        val phoneConnected: Boolean = false,
        val phoneSession: Long = 0,
        val fresh: Boolean = false,
        val pending: String? = null,
        val feedback: String? = null
    ) {
        val status: String
            get() = when {
                !phoneConnected -> "iPhone not connected"
                !fresh -> "Waiting for iPhone"
                snapshot == null -> "Choose Buds on iPhone"
                !snapshot.connected -> "Buds not connected"
                !snapshot.controls -> "Noise controls unavailable"
                else -> "Connected via iPhone"
            }

        val canSend: Boolean
            get() = phoneConnected && fresh && snapshot?.connected == true && snapshot.controls && pending == null
    }

    private lateinit var app: Context
    private val prefs get() = app.getSharedPreferences("phone_link", Context.MODE_PRIVATE)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val state = MutableStateFlow(ViewState())
    val view = state.asStateFlow()

    fun init(context: Context) {
        app = context.applicationContext
        val saved = prefs.getString(KEY, null)?.let { text -> runCatching { JSONObject(text) }.getOrNull() }
        state.value = ViewState(snapshot = (saved?.let(BudsMessage::parse) as? BudsMessage.State)?.snapshot)
    }

    @Synchronized
    fun onConnected(connected: Boolean) {
        val old = state.value
        update(old.copy(
            phoneConnected = connected, phoneSession = old.phoneSession + 1,
            fresh = false, pending = null, feedback = null
        ))
    }

    /** An older iPhone app cannot supply a new snapshot. Drop any cache from a previous install. */
    @Synchronized
    fun phoneHasNoBudsSupport() = setSnapshot(null)

    @Synchronized
    fun receive(json: JSONObject) {
        if (!state.value.phoneConnected) return
        when (val message = BudsMessage.parse(json)) {
            is BudsMessage.State -> setSnapshot(message.snapshot)
            is BudsMessage.Reply -> complete(message.id, when (message.result) {
                BudsMessage.Result.SENT -> "Sent"
                BudsMessage.Result.NOT_CONNECTED -> "Buds not connected"
                BudsMessage.Result.UNSUPPORTED -> if (message.busy) "Bluetooth busy. Try again." else "Unsupported"
            })
            else -> Unit
        }
    }

    @Synchronized
    fun request(phoneSession: Long, session: String, change: BudsMessage.Change) {
        val current = state.value
        val snapshot = current.snapshot ?: return
        if (!current.canSend || current.phoneSession != phoneSession || snapshot.session != session) return
        val supported = when (change) {
            is BudsMessage.Change.Mode -> BudsMessage.Mode.of(change.code) in snapshot.modes
            is BudsMessage.Change.Level -> snapshot.mode == BudsMessage.Mode.AMBIENT &&
                change.level in 1..(snapshot.ambientMax ?: 0)
        }
        if (!supported) return
        val server = HealthGattServer.instance ?: return
        val id = UUID.randomUUID().toString()
        val bytes = BudsMessage.Request(id, session, change).bytes()
        val deadline = SystemClock.elapsedRealtime() + SEND_WINDOW_MS
        update(current.copy(pending = id, feedback = "Sending…"))
        scope.launch {
            val sent = server.sendMessageNow(bytes) {
                val latest = state.value
                SystemClock.elapsedRealtime() < deadline &&
                    latest.pending == id && latest.phoneConnected && latest.fresh &&
                    latest.snapshot?.let { it.session == session && it.connected && it.controls } == true
            }
            if (sent) {
                delay(REPLY_TIMEOUT_MS)
                complete(id, "No reply from iPhone")
            } else {
                complete(id, "Couldn’t send. Try again.")
            }
        }
    }

    private fun setSnapshot(snapshot: BudsMessage.Snapshot?) {
        val old = state.value
        if (snapshot != old.snapshot) {
            prefs.edit().putString(KEY, snapshot?.let { BudsMessage.State(it).toJson().toString() }).apply()
        }
        update(old.copy(
            snapshot = snapshot, fresh = true,
            feedback = old.feedback.takeIf { old.snapshot?.session == snapshot?.session || old.pending != null }
        ))
    }

    @Synchronized
    private fun complete(id: String, feedback: String) {
        val current = state.value
        if (current.pending == id) update(current.copy(pending = null, feedback = feedback))
    }

    private fun update(new: ViewState) {
        if (new == state.value) return
        state.value = new
        BudsTileService.requestUpdate(app)
    }
}
