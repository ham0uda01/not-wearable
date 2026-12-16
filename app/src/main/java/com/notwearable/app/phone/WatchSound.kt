package com.notwearable.app.phone

import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioManager
import android.os.Build
import android.os.SystemClock
import android.util.Log
import com.notwearable.app.health.HealthGattServer
import com.notwearable.app.personal.PrivateFile
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

/**
 * The watch's sound mode and volumes, for the Sound page in the iPhone app. The watch owns them:
 * the iPhone asks, and shows what is sent back. Must match WatchSound.swift.
 *
 * iPhone to watch: {"t":"sounds?","on":true} (send the state now, and again at every change until
 * "on" is false), {"t":"sound","mode":"vibrate"} and {"t":"sound","stream":"media","level":5}.
 * Watch to iPhone: {"t":"sounds","mode":"sound","allowed":true,"streams":[["media",5,0,15]],"say":"…"},
 * each stream as id, level, lowest and highest; "say" only when something wasn't done.
 */
object WatchSound {
    private const val TAG = "WatchSound"
    /** Volume changes come in bursts, one per step: send the last one only. */
    private const val SETTLE_MS = 200L
    /** No stream has more steps than this; anything else is a mistake. */
    private const val MOST_STEPS = 1000
    private const val VOLUME_CHANGED = "android.media.VOLUME_CHANGED_ACTION"

    enum class Mode(val code: String, val ringer: Int) {
        SOUND("sound", AudioManager.RINGER_MODE_NORMAL),
        VIBRATE("vibrate", AudioManager.RINGER_MODE_VIBRATE),
        MUTE("mute", AudioManager.RINGER_MODE_SILENT);

        companion object {
            fun of(code: String?) = values().firstOrNull { it.code == code }
            fun ofRinger(ringer: Int) = values().firstOrNull { it.ringer == ringer } ?: SOUND
        }
    }

    /** One volume: [level] is between [min] and [max], the stream's own steps. */
    data class Stream(val id: String, val level: Int, val min: Int, val max: Int) {
        val isUsable get() = min >= 0 && max > min && max <= MOST_STEPS && level in min..max
    }

    data class State(val mode: Mode, val modeAllowed: Boolean, val streams: List<Stream>)

    sealed interface Request {
        data class SetMode(val mode: Mode) : Request
        data class SetVolume(val id: String, val level: Int) : Request
    }

    /** The streams, by the name the iPhone knows them by. */
    private val streamIds = linkedMapOf(
        "media" to AudioManager.STREAM_MUSIC,
        // Ring and notifications are one level on most watches; see [ringStream]
        "ring" to AudioManager.STREAM_RING,
        "alarm" to AudioManager.STREAM_ALARM,
        "call" to AudioManager.STREAM_VOICE_CALL
    )

    // --- Pure logic ------------------------------------------------------------------------------

    /** Streams that exist and make sense, each once. */
    fun distinct(streams: List<Stream>): List<Stream> =
        streams.filter { it.isUsable && it.id in streamIds }.distinctBy { it.id }

    /** Going to or from Mute changes Do Not Disturb on many Android versions. */
    fun needsAccess(from: Mode, to: Mode) = from != to && (from == Mode.MUTE || to == Mode.MUTE)

    /** What the iPhone asked for, or null if it isn't something this watch understands. */
    fun parse(json: JSONObject): Request? {
        if (json.has("mode")) return Mode.of(json.optString("mode"))?.let { Request.SetMode(it) }
        val id = json.optString("stream").takeIf { it in streamIds } ?: return null
        val level = json.opt("level") as? Int ?: return null
        return Request.SetVolume(id, level)
    }

    /** Why the request can't be done, in words for the iPhone; null if it can. */
    fun refusal(request: Request, state: State, isRinging: Boolean): String? = when (request) {
        is Request.SetMode ->
            if (needsAccess(state.mode, request.mode) && !state.modeAllowed) NEEDS_ACCESS else null
        is Request.SetVolume -> {
            val stream = state.streams.firstOrNull { it.id == request.id }
            when {
                stream == null -> "This watch has no ${request.id} volume."
                request.level !in stream.min..stream.max -> "That volume is out of range."
                request.id == "alarm" && isRinging -> "The watch is ringing for Find My Watch."
                else -> null
            }
        }
    }

    const val NEEDS_ACCESS =
        "Allow Not Wearable under Do Not Disturb access on the watch, or run install-watch.ps1 again, to use Mute."

    fun message(state: State, say: String? = null): JSONObject = JSONObject().put("t", "sounds")
        .put("mode", state.mode.code)
        .put("allowed", state.modeAllowed)
        .put("streams", JSONArray().apply {
            for (s in state.streams) put(JSONArray().put(s.id).put(s.level).put(s.min).put(s.max))
        })
        .apply { if (say != null) put("say", say) }

    // --- The watch ---------------------------------------------------------------------------------

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var listener: BroadcastReceiver? = null
    private var settling: Job? = null
    /** What the alarm volume was before Find My Watch raised it: that is the watch's own. */
    private var alarmLevel: Stream? = null

    private var focus: FocusSound.Session? = null
    private lateinit var focusFile: PrivateFile
    private val focusRingerChanges = ArrayDeque<Pair<Mode, Long>>()

    fun initFocus(app: Context) {
        focusFile = PrivateFile(File(app.noBackupFilesDir, "focus-sound.json"))
        focus = focusFile.read()?.let { text ->
            runCatching {
                val saved = JSONObject(text)
                val previous = Mode.of(saved.optString("previous")) ?: return@runCatching null
                val applied = Mode.of(saved.optString("applied")) ?: return@runCatching null
                FocusSound.Session(previous, applied, saved.optBoolean("overridden"))
            }.getOrNull()
        }
        app.registerReceiver(object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                if (isInitialStickyBroadcast) return
                val ringer = intent.getIntExtra(AudioManager.EXTRA_RINGER_MODE, -1)
                Mode.entries.firstOrNull { it.ringer == ringer }?.let(::ringerChanged)
            }
        }, IntentFilter(AudioManager.RINGER_MODE_CHANGED_ACTION), Context.RECEIVER_NOT_EXPORTED)
    }

    private fun saveFocus(session: FocusSound.Session?) {
        if (session == focus) return
        if (session == null) focusFile.delete()
        else focusFile.write(JSONObject().put("previous", session.previous.code).put("applied", session.applied.code)
            .put("overridden", session.overridden).toString())
        focus = session
    }

    @Synchronized
    private fun ringerChanged(mode: Mode) {
        // Ignore the broadcasts from our Focus writes. Use the broadcast value for user
        // changes, so a change away and back still counts even if both arrive together.
        val now = SystemClock.elapsedRealtime()
        while (focusRingerChanges.firstOrNull()?.second?.let { it < now } == true) {
            focusRingerChanges.removeFirst()
        }
        val own = focusRingerChanges.indexOfFirst { it.first == mode }
        if (own >= 0) repeat(own + 1) { focusRingerChanges.removeFirst() }
        else saveFocus(focus?.observe(mode))
    }

    @Synchronized
    internal fun onFocus(context: Context, json: JSONObject): FocusSound.Reply? {
        val request = FocusSound.request(json) ?: return null
        val current = Mode.ofRinger(audio(context).ringerMode)
        val change = FocusSound.change(focus, current, request.mode)
        val reason = change.mode?.let { mode ->
            set(context, Request.SetMode(mode)) ?: if (Mode.ofRinger(audio(context).ringerMode) == mode) {
                focusRingerChanges.add(mode to (SystemClock.elapsedRealtime() + 2_000))
                null
            } else {
                "The watch kept its sound mode."
            }
        }
        if (reason == null) saveFocus(change.session)
        sendState(context, reason)
        return FocusSound.Reply(request.id, reason)
    }

    private fun audio(context: Context) = context.getSystemService(AudioManager::class.java)

    /** Ring and notifications share a level on most watches. If this one has no ring volume, its notification one. */
    private fun ringStream(audio: AudioManager) =
        if (audio.getStreamMaxVolume(AudioManager.STREAM_RING) > 0) AudioManager.STREAM_RING
        else AudioManager.STREAM_NOTIFICATION

    private fun streamOf(audio: AudioManager, id: String) =
        if (id == "ring") ringStream(audio) else streamIds.getValue(id)

    private fun lowest(audio: AudioManager, stream: Int) = when {
        Build.VERSION.SDK_INT >= 28 -> audio.getStreamMinVolume(stream)
        stream == AudioManager.STREAM_VOICE_CALL -> 1
        else -> 0
    }

    fun read(context: Context): State {
        val audio = audio(context)
        val streams = if (audio.isVolumeFixed) emptyList() else streamIds.keys.map { id ->
            val stream = streamOf(audio, id)
            Stream(id, audio.getStreamVolume(stream), lowest(audio, stream), audio.getStreamMaxVolume(stream))
        }.map { s ->
            when {
                s.id != "alarm" -> s
                // Find My Watch has the alarm up for a moment: not what anyone chose
                WatchRinger.ringing.value -> alarmLevel ?: s.copy(level = -1)
                else -> s.also { alarmLevel = it }
            }
        }
        return State(
            Mode.ofRinger(audio.ringerMode), DoNotDisturb.isAllowed(context), distinct(streams)
        )
    }

    /** The iPhone's Sound page is open, or closed. */
    fun onAsk(context: Context, on: Boolean) {
        if (on) {
            listen(context.applicationContext)
            sendState(context)
        } else {
            stopListening(context.applicationContext)
        }
    }

    /** Does what the iPhone asked, and answers with how things are now, and why if not. */
    @Synchronized
    fun onSet(context: Context, json: JSONObject) {
        val request = parse(json)
        if (request == null) {
            sendState(context, "The watch didn't understand that.")
            return
        }
        val result = set(context, request)
        if (request is Request.SetMode) saveFocus(focus?.observe(Mode.ofRinger(audio(context).ringerMode)))
        sendState(context, result)
    }

    /** Null when done, else why not. */
    private fun set(context: Context, request: Request): String? {
        val state = read(context)
        refusal(request, state, WatchRinger.ringing.value)?.let { return it }
        val audio = audio(context)
        // Do Not Disturb set on its own, as by the iPhone's Focus, stays as it was
        val keepQuiet = request is Request.SetMode && state.mode != Mode.MUTE && DoNotDisturb.isOn(context)
        return try {
            when (request) {
                is Request.SetMode -> {
                    audio.ringerMode = request.mode.ringer
                    if (keepQuiet) DoNotDisturb.set(context, true)
                }
                // No sound or buzz from the change itself
                is Request.SetVolume -> audio.setStreamVolume(streamOf(audio, request.id), request.level, 0)
            }
            null
        } catch (e: SecurityException) {
            Log.w(TAG, "Not allowed", e)
            if (request is Request.SetMode) NEEDS_ACCESS else "The watch doesn't allow that volume to be changed."
        } catch (e: RuntimeException) {
            Log.w(TAG, "Couldn't change it", e)
            "The watch couldn't do that."
        }
    }

    private fun sendState(context: Context, say: String? = null) {
        if (!PhoneLink.connected.value) return
        val bytes = message(read(context), say).toString().toByteArray()
        scope.launch {
            if (HealthGattServer.instance?.sendMessage(bytes) != true) Log.i(TAG, "Not sent")
        }
    }

    /** Changes made on the watch itself are sent on, without asking again. */
    private fun listen(app: Context) {
        if (listener != null) return
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                settling?.cancel()
                settling = scope.launch {
                    delay(SETTLE_MS)
                    sendState(app)
                }
            }
        }
        listener = receiver
        app.registerReceiver(
            receiver,
            IntentFilter(AudioManager.RINGER_MODE_CHANGED_ACTION).apply {
                addAction(VOLUME_CHANGED)
                addAction(NotificationManager.ACTION_NOTIFICATION_POLICY_ACCESS_GRANTED_CHANGED)
            },
            Context.RECEIVER_NOT_EXPORTED
        )
    }

    /** The page closed, or the iPhone went away. */
    fun stopListening(app: Context) {
        settling?.cancel()
        listener?.let { runCatching { app.unregisterReceiver(it) } }
        listener = null
    }
}
