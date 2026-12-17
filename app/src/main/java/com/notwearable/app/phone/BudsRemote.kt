package com.notwearable.app.phone

import android.content.Context
import android.os.SystemClock
import com.notwearable.app.complication.Complications
import com.notwearable.app.health.HealthGattServer
import com.notwearable.app.tile.BudsTileService
import com.notwearable.app.tile.MediaTileService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.util.UUID

/**
 * The Buds selected on the iPhone, and the watch's controls for them. While the iPhone has their settings
 * link a tap goes through it. Otherwise the watch sends it straight to the Buds, also without the iPhone.
 */
internal object BudsRemote {
    private const val KEY = "buds"
    private const val KEY_TARGET = "buds_target"
    private const val KEY_UNREPORTED = "buds_unreported"
    private const val SEND_WINDOW_MS = 2_000L
    private const val REPLY_TIMEOUT_MS = 5_000L

    data class ViewState(
        val snapshot: BudsMessage.Snapshot? = null,
        val target: BudsTarget? = null,
        val phoneConnected: Boolean = false,
        val phoneSession: Long = 0,
        val fresh: Boolean = false,
        val pending: String? = null,
        val feedback: String? = null
    ) {
        private val viaPhone: Boolean
            get() = phoneConnected && fresh && snapshot?.connected == true && snapshot.controls

        /** Straight from the watch to the Buds. */
        val isDirect: Boolean get() = snapshot != null && target != null && !viaPhone

        val status: String
            get() = when {
                isDirect -> "Ready"
                !phoneConnected -> "iPhone not connected"
                !fresh -> "Waiting for iPhone"
                snapshot == null -> "Choose Buds on iPhone"
                !snapshot.connected -> "Buds not connected"
                !snapshot.controls -> "Noise controls unavailable"
                else -> "Connected via iPhone"
            }

        val canSend: Boolean
            get() = (viaPhone || isDirect) && pending == null
    }

    private lateinit var app: Context
    private val prefs get() = app.getSharedPreferences("phone_link", Context.MODE_PRIVATE)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val state = MutableStateFlow(ViewState())
    val view = state.asStateFlow()

    fun init(context: Context) {
        app = context.applicationContext
        BudsDirect.init(app)
        val saved = savedJson(KEY)
        state.value = ViewState(
            snapshot = (saved?.let(BudsMessage::parse) as? BudsMessage.State)?.snapshot,
            target = savedJson(KEY_TARGET)?.let(BudsTarget::parse)
        )
    }

    private fun savedJson(key: String) =
        prefs.getString(key, null)?.let { text -> runCatching { JSONObject(text) }.getOrNull() }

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
    fun phoneHasNoBudsSupport() {
        setTarget(null)
        setSnapshot(null)
    }

    /** What the watch changed by itself while the iPhone was away. */
    fun report() {
        val waiting = synchronized(this) { unreported() }
        if (waiting.isEmpty()) return
        scope.launch {
            for ((control, option) in waiting) {
                val message = JSONObject().put("control", control).put("option", option).put("t", "buds-sent")
                if (HealthGattServer.instance?.sendMessage(message.toString().toByteArray()) != true) return@launch
                synchronized(this@BudsRemote) {
                    val now = unreported()
                    if (now[control] == option) saveUnreported(now - control)
                }
            }
        }
    }

    /** A setting from the iPhone app, for the watch to pass on to the Buds. */
    fun relay(json: JSONObject) {
        val id = json.optString("id").ifEmpty { return }
        val pair = json.optString("pair")
        val frames = BudsFrames.parse(json.optJSONArray("frames"))
        scope.launch {
            val result = if (frames == null || !BudsTarget.isPair(pair)) BudsDirect.Result.REFUSED
            else BudsDirect.send(pair, json.opt("color") as? Int, json.optString("slot"), frames)
            PhoneLink.send("buds-relay-result") { put("id", id).put("result", result.code) }
        }
    }

    @Synchronized
    fun receive(json: JSONObject) {
        if (!state.value.phoneConnected) return
        if (json.optString("t") == "buds-direct") {
            // Often only what is on has changed
            val on = json.optJSONObject("on")
            setTarget(if (on == null) json.optJSONObject("target")?.let(BudsTarget::parse) else state.value.target?.selecting(on))
            return
        }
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
        if (current.isDirect) {
            when (change) {
                is BudsMessage.Change.Mode ->
                    sendDirect(BudsTarget.NOISE, snapshot.modes.indexOfFirst { it.code == change.code })
                is BudsMessage.Change.Level -> sendDirect(BudsTarget.AMBIENT, change.level - 1)
            }
            return
        }
        val id = UUID.randomUUID().toString()
        askPhone(id, session, BudsMessage.Request(id, session, change).bytes())
    }

    /** From noise cancelling to ambient sound and back, as a long press on the earbuds does. */
    @Synchronized
    fun nextMode() {
        val current = state.value
        val buds = current.snapshot ?: return
        val modes = listOf(BudsMessage.Mode.ANC, BudsMessage.Mode.AMBIENT).filter { it in buds.modes }
            .ifEmpty { return }.let { if (it.size == 1) it + BudsMessage.Mode.OFF else it }
        val next = modes[(modes.indexOf(buds.mode) + 1) % modes.size]
        request(current.phoneSession, buds.session, BudsMessage.Change.Mode(next.code))
    }

    /** Any other setting the iPhone app offers for this model. */
    @Synchronized
    fun choose(control: BudsTarget.Control, option: Int) {
        val current = state.value
        val session = current.snapshot?.session ?: return
        if (!current.canSend || current.target?.control(control.id)?.options?.getOrNull(option) == null) return
        if (current.isDirect) return sendDirect(control.id, option)
        val id = UUID.randomUUID().toString()
        askPhone(id, session, JSONObject().put("control", control.id).put("id", id).put("option", option)
            .put("t", "buds-do").toString().toByteArray())
    }

    private fun sendDirect(id: String, option: Int) {
        val current = state.value
        val target = current.target ?: return
        val frames = target.control(id)?.options?.getOrNull(option)?.frames ?: return
        val tap = UUID.randomUUID().toString()
        update(current.copy(pending = tap, feedback = "Sending…"))
        scope.launch {
            val result = BudsDirect.send(target.pair, target.color, id, frames)
            synchronized(this@BudsRemote) {
                if (result == BudsDirect.Result.SENT && id != BudsTarget.RING && state.value.target?.pair == target.pair) {
                    saveUnreported(unreported() + (id to option))
                    setTarget(state.value.target)
                    setSnapshot(state.value.snapshot, fresh = state.value.fresh)
                }
                complete(tap, result.say)
            }
            report()
        }
    }

    private fun askPhone(id: String, session: String, bytes: ByteArray) {
        val server = HealthGattServer.instance ?: return
        val current = state.value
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

    private fun unreported(): Map<String, Int> = savedJson(KEY_UNREPORTED)
        ?.let { json -> json.keys().asSequence().associateWith { json.optInt(it) } }.orEmpty()

    private fun saveUnreported(changes: Map<String, Int>) =
        prefs.edit().putString(KEY_UNREPORTED, JSONObject(changes).toString()).apply()

    /** What the iPhone says, with the watch's own newer changes on top. */
    @Synchronized
    private fun setTarget(new: BudsTarget?) {
        val old = state.value.target
        if (new?.pair != old?.pair) {
            saveUnreported(emptyMap())
            BudsDirect.forget(keeping = new?.pair)
        }
        val target = unreported().entries.fold(new) { target, (id, option) -> target?.with(id, option) }
        if (target == old) return
        prefs.edit().putString(KEY_TARGET, target?.toJson()?.toString()).apply()
        update(state.value.copy(target = target))
    }

    private fun setSnapshot(new: BudsMessage.Snapshot?, fresh: Boolean = true) {
        val old = state.value
        val changes = unreported()
        val snapshot = new?.copy(
            mode = changes[BudsTarget.NOISE]?.let(new.modes::getOrNull) ?: new.mode,
            level = changes[BudsTarget.AMBIENT]?.plus(1) ?: new.level
        )
        if (snapshot != old.snapshot) {
            prefs.edit().putString(KEY, snapshot?.let { BudsMessage.State(it).toJson().toString() }).apply()
        }
        update(old.copy(
            snapshot = snapshot, fresh = fresh,
            feedback = old.feedback.takeIf { old.snapshot?.session == snapshot?.session || old.pending != null }
        ))
    }

    @Synchronized
    private fun complete(id: String, feedback: String) {
        val current = state.value
        if (current.pending == id) update(current.copy(pending = null, feedback = feedback))
    }

    private fun update(new: ViewState) {
        val old = state.value
        if (new == old) return
        state.value = new
        BudsTileService.requestUpdate(app)
        MediaTileService.requestUpdate(app)
        fun face(view: ViewState) = view.snapshot?.let { listOf(it.name, it.left, it.right) }
        if (face(new) != face(old)) Complications.updateBuds(app)
    }
}
