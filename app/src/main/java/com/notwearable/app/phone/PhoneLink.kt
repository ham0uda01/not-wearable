package com.notwearable.app.phone

import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Handler
import android.os.Looper
import android.util.Log
import com.notwearable.app.complication.Complications
import com.notwearable.app.health.BedtimeAlarm
import com.notwearable.app.health.GoalSettings
import com.notwearable.app.health.HealthAlertSettings
import com.notwearable.app.MainActivity
import com.notwearable.app.health.HealthGattServer
import com.notwearable.app.health.HealthMeasurementSettings
import com.notwearable.app.health.HeartRateService
import com.notwearable.app.health.SamsungHealthSettings
import com.notwearable.app.health.StressCapture
import com.notwearable.app.health.HealthRecorder
import com.notwearable.app.health.HealthStore
import com.notwearable.app.health.PhoneDay
import com.notwearable.app.health.WellnessStore
import com.notwearable.app.health.WellnessSync
import com.notwearable.app.notification.AppAlerts
import com.notwearable.app.notification.AppMode
import com.notwearable.app.notification.AppNameResolver
import com.notwearable.app.notification.NotificationSpeech
import com.notwearable.app.notification.VibrationPattern
import com.notwearable.app.notification.VibrationPreview
import com.notwearable.app.settings.SettingsManager
import com.notwearable.app.service.NotWearableService
import com.notwearable.app.settings.WatchDisplay
import com.notwearable.app.settings.WatchSettings
import com.notwearable.app.settings.WatchSettingsProtocol
import com.notwearable.app.tile.ActivityTileService
import com.notwearable.app.tile.TodayTileService
import com.notwearable.app.workout.RunPlanStore
import com.notwearable.app.workout.WorkoutFormat
import com.notwearable.app.workout.Units
import com.notwearable.app.workout.WorkoutStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicLong

/**
 * Talks with the Not Wearable app on the iPhone, over [HealthGattServer]'s message channel.
 * A message is JSON with its kind in "t", or starts with a letter for something larger:
 * W for a workout, M for a workout's map, P for a camera picture. Must match Messages.swift.
 */
object PhoneLink {
    private const val TAG = "PhoneLink"
    private const val PREFS_NAME = "phone_link"
    private const val KEY_WEATHER = "weather"
    private const val KEY_CITIES = "cities"
    private const val KEY_AGENDA = "agenda"
    private const val LEGACY_VERSE = "verse"
    private const val KEY_REMOVED_VERSE = "removed_verse"
    private const val KEY_SHORTCUTS = "shortcuts"
    private const val KEY_MAX_HEART_RATE = "max_heart_rate"
    private const val DEFAULT_MAX_HEART_RATE = 190
    private const val KEY_UNITS = "units"
    private const val KEY_STEP_GOAL = "step_goal"
    private const val KEY_PHONE_DAY = "phone_day"
    private const val DEFAULT_STEP_GOAL = 8000
    private const val LARGEST_MESSAGE = Sharing.LARGEST_FILE + 64 * 1024
    private const val LARGE_MESSAGE_PIECES = 40
    /** How long a notification waits to hear whether the iPhone is in use. */
    private const val UNLOCKED_WAIT_MS = 1000L

    enum class Camera {
        OFF, WAITING,
        /** The app isn't on the iPhone's screen: there's a notification to tap. */
        TAP_PHONE,
        /** The iPhone app may not use the camera. */
        NOT_ALLOWED, ON
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val joiner = Framing.Joiner(LARGEST_MESSAGE)
    private val sendingWorkouts = Mutex()
    private val sendingBackup = Mutex()
    private val backupHandler = Handler(Looper.getMainLooper())
    private val backupSoon = Runnable(::sendBackup)
    private val backupListeners = Backup.FILES.mapValues { (_, keys) ->
        SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == null || key in keys) {
                backupHandler.removeCallbacks(backupSoon)
                backupHandler.postDelayed(backupSoon, 600)
            }
        }
    }
    private lateinit var app: Context
    private val prefs get() = app.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val _connected = MutableStateFlow(false)
    /** The iPhone app is listening. */
    val connected: StateFlow<Boolean> = _connected.asStateFlow()

    private val _weather = MutableStateFlow<Weather?>(null)
    val weather: StateFlow<Weather?> = _weather.asStateFlow()

    private val _cities = MutableStateFlow<List<Weather>>(emptyList())
    /** The weather of the cities chosen on the iPhone, in its order: after where the iPhone is. */
    val cities: StateFlow<List<Weather>> = _cities.asStateFlow()

    private val _agenda = MutableStateFlow<Agenda?>(null)
    val agenda: StateFlow<Agenda?> = _agenda.asStateFlow()

    private val _maxHeartRate = MutableStateFlow(DEFAULT_MAX_HEART_RATE)
    val maxHeartRate: StateFlow<Int> = _maxHeartRate.asStateFlow()

    private val _units = MutableStateFlow(Units.KILOMETRES)
    /** As on the iPhone, or as the watch's region has it until that's known. */
    val units: StateFlow<Units> = _units.asStateFlow()

    private val _stepGoal = MutableStateFlow(DEFAULT_STEP_GOAL)
    /** Steps a day, as set on the iPhone. */
    val stepGoal: StateFlow<Int> = _stepGoal.asStateFlow()

    private val _phoneDay = MutableStateFlow<PhoneDay?>(null)
    /** What only the iPhone counted, on the day it says. */
    val phoneDay: StateFlow<PhoneDay?> = _phoneDay.asStateFlow()

    private val _phoneRinging = MutableStateFlow(false)
    val phoneRinging: StateFlow<Boolean> = _phoneRinging.asStateFlow()

    private val _camera = MutableStateFlow(Camera.OFF)
    val camera: StateFlow<Camera> = _camera.asStateFlow()

    private val _transferring = MutableStateFlow(false)
    /** A file or another large message is on its way, either way: worth the fast pace. */
    val transferring: StateFlow<Boolean> = _transferring.asStateFlow()
    private var piecesInMessage = 0

    private val _reminderAnswer = MutableStateFlow<String?>(null)
    /** What the iPhone said about the last reminder sent to it. */
    val reminderAnswer: StateFlow<String?> = _reminderAnswer.asStateFlow()

    private val _shortcuts = MutableStateFlow<List<String>>(emptyList())
    /** The iPhone's shortcuts chosen in its app, to run from the watch. */
    val shortcuts: StateFlow<List<String>> = _shortcuts.asStateFlow()

    private val _shortcutAnswer = MutableStateFlow<String?>(null)
    /** What the iPhone said about the last shortcut asked for. */
    val shortcutAnswer: StateFlow<String?> = _shortcutAnswer.asStateFlow()

    private val _preview = MutableStateFlow<Bitmap?>(null)
    val preview: StateFlow<Bitmap?> = _preview.asStateFlow()

    /** Called once, when the app's process starts. */
    fun init(context: Context) {
        app = context.applicationContext
        BudsRemote.init(app)
        HealthMeasurementSettings.init(app)
        _maxHeartRate.value = prefs.getInt(KEY_MAX_HEART_RATE, DEFAULT_MAX_HEART_RATE)
        _stepGoal.value = prefs.getInt(KEY_STEP_GOAL, DEFAULT_STEP_GOAL)
        _units.value = Units.of(prefs.getString(KEY_UNITS, null)) ?: Units.default(app)
        _phoneDay.value = saved(KEY_PHONE_DAY, PhoneDay::parse)
        _weather.value = saved(KEY_WEATHER, Weather::parse)
        _cities.value = saved(KEY_CITIES, Weather::parseCities).orEmpty()
        _agenda.value = saved(KEY_AGENDA, Agenda::parse)
        if (!prefs.getBoolean(KEY_REMOVED_VERSE, false) || prefs.contains(LEGACY_VERSE)) {
            // An already posted Morning Summary may still contain the old text.
            Morning.clearNotification(app)
            prefs.edit().remove(LEGACY_VERSE).putBoolean(KEY_REMOVED_VERSE, true).apply()
        }
        _shortcuts.value = saved(KEY_SHORTCUTS, ::shortcutNames).orEmpty()
        AgendaActions.init(app, ::sendAction)
        val quiet = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                sendState()
                NotificationSpeech.conditionsChanged()
            }
        }
        app.registerReceiver(
            quiet,
            IntentFilter(NotificationManager.ACTION_INTERRUPTION_FILTER_CHANGED).apply {
                addAction(NotificationManager.ACTION_NOTIFICATION_POLICY_ACCESS_GRANTED_CHANGED)
            },
            Context.RECEIVER_NOT_EXPORTED
        )
        scope.launch {
            AppAlerts.rules.drop(1).collect {
                sendAlertRules()
                NotificationSpeech.conditionsChanged()
            }
        }
        scope.launch {
            combine(HealthMeasurementSettings.state, HeartRateService.status, HealthRecorder.enabled) { settings, status, enabled ->
                Triple(settings, status, enabled)
            }.drop(1).collect {
                if (measurementPhone && connected.value) sendWatchOptions()
            }
        }
        PersonalLink.init(app)
        WatchSound.initFocus(app)
        NotificationSpeech.init(app)
        backupListeners.forEach { (file, listener) ->
            app.getSharedPreferences(file, Context.MODE_PRIVATE)
                .registerOnSharedPreferenceChangeListener(listener)
        }
    }

    private fun <T> saved(key: String, parse: (JSONObject) -> T): T? = prefs.getString(key, null)?.let {
        runCatching { parse(JSONObject(it)) }.getOrNull()
    }

    // --- Sending -------------------------------------------------------------------------------

    internal fun send(kind: String, fill: JSONObject.() -> Unit = {}) {
        val message = JSONObject().put("t", kind).apply(fill).toString().toByteArray()
        scope.launch {
            if (HealthGattServer.instance?.sendMessage(message) != true && !PersonalLink.owns(kind)) Log.i(TAG, "'$kind' not sent")
        }
    }

    fun findPhone(on: Boolean) {
        _phoneRinging.value = on && connected.value
        send("find") { put("on", on) }
    }

    /** Text for the iPhone's clipboard. */
    fun sendText(text: String): Boolean {
        if (!connected.value) return false
        send("clip") { put("text", text) }
        return true
    }

    /** A file for the iPhone: photos go to its Photos, the rest to Files. Returns once sent. */
    suspend fun sendFile(name: String, type: String, bytes: ByteArray): Boolean {
        if (!connected.value) return false
        _transferring.value = true
        return try {
            HealthGattServer.instance?.sendMessage(Sharing.fileMessage(name, type, bytes)) == true
        } finally {
            _transferring.value = false
        }
    }

    /** Words for the iPhone's Reminders; it finds the date and time in them. */
    fun addReminder(text: String): Boolean {
        if (!connected.value) return false
        _reminderAnswer.value = null
        send("remind") { put("text", text) }
        return true
    }

    fun clearReminderAnswer() {
        _reminderAnswer.value = null
    }

    /** Runs one of the iPhone's shortcuts, by its name in the Shortcuts app. */
    fun runShortcut(name: String): Boolean {
        if (!connected.value) return false
        _shortcutAnswer.value = null
        send("run") { put("name", name) }
        return true
    }

    fun clearShortcutAnswer() {
        _shortcutAnswer.value = null
    }

    private fun shortcutNames(json: JSONObject): List<String> {
        val names = json.optJSONArray("names") ?: return emptyList()
        return (0 until names.length()).map { names.getString(it) }
    }

    fun refreshWeather() = send("weather")

    /** Is the iPhone charging? Answered at once, also when its app is closed. */
    fun askBattery() {
        if (connected.value) send("battery")
    }

    private val unlocked = PhoneQuestion(UNLOCKED_WAIT_MS) { send("unlocked?") }

    /** Is the iPhone unlocked, so most likely in someone's hands? False when it doesn't say. */
    suspend fun isPhoneUnlocked(): Boolean = connected.value && unlocked.ask() == true

    private val alertsRevision = AtomicLong()

    /** Which apps buzz, for the iPhone's settings. */
    fun sendAlertRules(edit: Int? = null, ok: Boolean = true) {
        if (!connected.value) return
        val apps = JSONArray()
        val icons = JSONObject()
        val revision: Long
        val rules = synchronized(AppAlerts) {
            revision = alertsRevision.incrementAndGet()
            val current = AppAlerts.rules.value
            for (item in AppAlerts.listedApps(current, AppNameResolver.knownApps(app))) {
                apps.put(JSONArray().put(item.id).put(item.name).put(item.mode.code))
                AppNameResolver.artwork(app, item.id)?.let { icons.put(item.id, it) }
            }
            current
        }
        send("alerts") {
            put("apps", apps)
            put("new", rules.newApps.code)
            put("unlocked", rules.quietWhileUnlocked)
            put("screen", rules.turnOnScreen)
            put("full", rules.fullText)
            put("hide", rules.hideDetails)
            put("pattern", SettingsManager(app).currentVibrationPattern.code)
            put(AppAlerts.MANAGE_APPS, true)
            put("revision", revision)
            if (icons.length() > 0) put("icons", icons)
            if (edit != null) {
                put("edit", edit)
                put("ok", ok)
            }
        }
    }

    @Volatile private var measurementPhone = false
    private val optionsRevision = AtomicLong()
    private fun sendWatchOptions(id: Int? = null) = send(WatchOptions.STATE) {
        put("revision", optionsRevision.incrementAndGet())
        if (id != null) put("id", id)
        WatchOptions.fill(app, this)
    }

    private fun sendAction(action: AgendaAction) {
        if (!AgendaActions.isPhoneOld) return send(action.kind.message) { action.fill(this) }
        if (action.kind == AgendaAction.Kind.TICK) {
            send("done") { put("id", action.reminderId) }
            _agenda.value = _agenda.value?.let {
                it.copy(reminders = it.reminders.filterNot { todo -> todo.id == action.reminderId })
            }
        }
        AgendaActions.giveUp(action)
    }

    fun openCamera() {
        _preview.value = null
        _camera.value = Camera.WAITING
        send("cam") { put("do", "open") }
    }

    fun takePhoto() = send("cam") { put("do", "shot") }

    private val _recording = MutableStateFlow(false)
    /** The iPhone is recording a video for the watch. */
    val recording: StateFlow<Boolean> = _recording.asStateFlow()

    fun recordVideo(on: Boolean) = send("cam") { put("do", if (on) "rec" else "stop") }
    fun flipCamera() = send("cam") { put("do", "flip") }

    fun closeCamera() {
        if (_camera.value == Camera.OFF) return
        _camera.value = Camera.OFF
        _recording.value = false
        _preview.value = null
        send("cam") { put("do", "close") }
    }

    /** What the iPhone's switches show. */
    fun sendState() {
        if (!connected.value) return
        val quiet = DoNotDisturb.isOn(app)
        val allowed = DoNotDisturb.isAllowed(app)
        send("state") {
            put("dnd", quiet)
            put("dndAllowed", allowed)
            put("medicalCard", true)
            // This watch can pass settings on to the Buds
            put("budsRelay", true)
        }
    }

    /** The watch's settings, when they changed since the iPhone last got them. */
    fun sendBackup() {
        if (!connected.value || !Backup.hasAsked(app)) return
        scope.launch {
            sendingBackup.withLock {
                val snapshot = synchronized(AppAlerts) { Backup.changed(app) } ?: return@withLock
                val message = JSONObject().put("t", "backup").put("prefs", snapshot).toString().toByteArray()
                if (HealthGattServer.instance?.sendMessage(message) == true) Backup.markSent(app, snapshot)
            }
        }
    }

    /** How far the running plan is. A message of its own; the iPhone keeps the newer one. */
    fun sendPlanProgress() {
        if (!connected.value) return
        val progress = RunPlanStore.get(app).current.value.progress
        if (progress.rev == 0L) return
        send("planat") {
            put("id", progress.id)
            put("done", progress.done)
            put("rev", progress.rev)
        }
    }

    /** Sends finished workouts the iPhone doesn't have yet. It confirms each one. */
    fun sendWorkouts() {
        scope.launch {
            if (!connected.value || !sendingWorkouts.tryLock()) return@launch
            try {
                val store = WorkoutStore.get(app)
                for (id in store.waiting()) {
                    val bytes = store.bytes(id) ?: continue
                    if (HealthGattServer.instance?.sendMessage(bytes) != true) break
                    Log.i(TAG, "Sent the workout $id, ${bytes.size} bytes")
                }
            } finally {
                sendingWorkouts.unlock()
            }
        }
    }

    // --- Receiving -----------------------------------------------------------------------------

    /** From the GATT server: the iPhone app started or stopped listening. */
    fun onConnected(on: Boolean) {
        if (_connected.value == on) return
        _connected.value = on
        BudsRemote.onConnected(on)
        Log.i(TAG, "iPhone app ${if (on) "listening" else "gone"}")
        if (!on) {
            measurementPhone = false
            joiner.reset()
            _transferring.value = false
            _phoneRinging.value = false
            PersonalLink.connectionLost()
            WatchSound.stopListening(app)
            WatchSettings.disconnect(app)
            AgendaActions.onDisconnected()
            if (_camera.value != Camera.OFF) _camera.value = Camera.WAITING
        } else if (_camera.value != Camera.OFF) {
            openCamera()
        }
    }

    /** One piece of a message; called on one thread, in order. */
    fun receive(piece: ByteArray) {
        // Many pieces in: a large message, so the link speeds up until it's complete
        val flags = piece.firstOrNull()?.toInt() ?: 0
        if (flags and 1 != 0) piecesInMessage = 0
        if (++piecesInMessage == LARGE_MESSAGE_PIECES) _transferring.value = true
        if (flags and 2 != 0) _transferring.value = false
        val message = joiner.add(piece) ?: return
        runCatching {
            when (message.firstOrNull()) {
                '{'.code.toByte() -> handle(JSONObject(String(message)))
                'M'.code.toByte() -> {
                    val id = ByteBuffer.wrap(message, 1, 4).order(ByteOrder.LITTLE_ENDIAN).int.toLong() and 0xFFFFFFFFL
                    WorkoutStore.get(app).saveMap(id, message.copyOfRange(5, message.size))
                }
                'F'.code.toByte() -> Sharing.receiveFile(app, message)
                'P'.code.toByte() -> if (_camera.value != Camera.OFF) {
                    _camera.value = Camera.ON
                    BitmapFactory.decodeByteArray(message, 1, message.size - 1)?.let { _preview.value = it }
                }
                else -> Log.w(TAG, "Unknown message")
            }
        }.onFailure { Log.w(TAG, "Couldn't read a message") }
    }

    private fun handle(json: JSONObject) {
        val kind = json.getString("t")
        if (kind == LEGACY_VERSE) return
        // Personal health messages are excluded from logging.
        if (kind != "cam" && !PersonalLink.owns(kind)) Log.i(TAG, "Received '$kind'")
        if (PersonalLink.handle(kind, json)) return
        when (kind) {
            HealthSyncMessage.REQUEST -> HealthSyncMessage.parse(json)?.let(::healthSync)
            "hello" -> {
                if (json.optBoolean("buds")) BudsRemote.report() else BudsRemote.phoneHasNoBudsSupport()
                json.optInt("maxHR").takeIf { it in 100..230 }?.let {
                    _maxHeartRate.value = it
                    prefs.edit().putInt(KEY_MAX_HEART_RATE, it).apply()
                }
                Units.of(json.optString("units"))?.let {
                    _units.value = it
                    prefs.edit().putString(KEY_UNITS, it.code).apply()
                }
                json.optInt("goal").takeIf { it in 500..100_000 }?.let {
                    _stepGoal.value = it
                    prefs.edit().putInt(KEY_STEP_GOAL, it).apply()
                    ActivityTileService.requestUpdate(app)
                    Complications.updateHealth(app)
                }
                // A newly installed iPhone app has none of them: send them all again
                if (json.optBoolean("fresh")) {
                    WorkoutStore.get(app).forgetSynced()
                    Backup.forgetSent(app)
                }
                // The first time: the iPhone may have this watch's settings from before a reset
                if (!Backup.hasAsked(app)) send("restore?") else sendBackup()
                sendState()
                sendWorkouts()
                GoalSettings.hello(app, json)
                WellnessSync.connected(app)
                PersonalLink.flush()
                AgendaActions.setPhoneActs(json.optBoolean("acts"))
                AgendaActions.flush()
                sendPlanProgress()
            }
            "day" -> {
                val day = PhoneDay.parse(json)
                if (day != _phoneDay.value) {
                    _phoneDay.value = day
                    prefs.edit().putString(KEY_PHONE_DAY, day.toJson().toString()).apply()
                    ActivityTileService.requestUpdate(app)
                    Complications.updateHealth(app)
                }
            }
            "buds", "buds-result", "buds-direct" -> BudsRemote.receive(json)
            "buds-relay" -> BudsRemote.relay(json)
            "wellack" -> WellnessSync.acknowledge(app, json)
            "acted" -> AgendaActions.answered(json)
            "plan", "planat" -> if (RunPlanStore.get(app).receive(json)) sendPlanProgress()
            "ack" -> WorkoutStore.get(app).markSynced(json.getLong("id"))
            "restore" -> {
                Backup.markAsked(app)
                json.optJSONObject("prefs")?.let { saved ->
                    val count = synchronized(AppAlerts) {
                        if (saved.has(AppNameResolver.PREFS_NAME)) AppNameResolver.clearPending()
                        Backup.restore(app, saved).also { AppAlerts.reload() }
                    }
                    Log.i(TAG, "Restored $count settings from the iPhone")
                    sendAlertRules()
                    if (count > 0) {
                        // The vibration choices may be among them
                        SettingsManager(app).createChannels()
                        HealthAlertSettings.reload(app)
                        BedtimeAlarm.schedule(app)
                        WellnessStore.get(app).reload()
                        Sharing.notifyRestored(app)
                    }
                }
                sendBackup()
            }
            "reminded" -> _reminderAnswer.value = json.optString("say").ifBlank { null }
            "ran" -> _shortcutAnswer.value = json.optString("say").ifBlank { null }
            "shortcuts" -> {
                _shortcuts.value = shortcutNames(json)
                prefs.edit().putString(KEY_SHORTCUTS, json.toString()).apply()
            }
            // The iPhone owns the quick replies; it asks for ours only after a fresh install
            "replies" -> com.notwearable.app.notification.QuickReplies.receive(app, json)
            "replies?" -> com.notwearable.app.notification.QuickReplies.saved(app)?.let { list ->
                send("myreplies") { put("list", JSONArray(list)) }
            }
            "unlocked" -> unlocked.answer(json.getBoolean("on"))
            "music?" -> MusicSync.sendList(app)
            "music-rm" -> MusicSync.remove(app, json)
            "alerts?" -> sendAlertRules()
            "plan?" -> send("plan") { MobilePlan.fill(this, MobilePlan.read(app)) }
            "planopen" -> {
                val answer = MobilePlanNotice.show(app)
                send("planopened") { put("result", answer.result); put("say", answer.say) }
            }

            "display" -> {
                val say = WatchDisplay.openFromPhone(app, json.optString("open"))
                send("displayed") { put("say", say) }
            }
            WatchSettingsProtocol.ASK -> WatchSettings.onAsk(app, json)
            WatchSettingsProtocol.SET -> WatchSettings.onEdit(app, json)
            WatchSettingsProtocol.OPEN -> {
                val say = WatchDisplay.openFromPhone(app, json.optString("open"), legacy = false)
                send("displayed") { put("say", say) }
            }
            WatchOptions.ASK -> {
                measurementPhone = json.opt("measurement") == true
                sendWatchOptions()
            }
            SamsungHealthSettings.OPEN -> send(SamsungHealthSettings.RESULT) {
                put("say", SamsungHealthSettings.notifyWatch(app))
            }
            WatchOptions.SET -> {
                WatchOptions.apply(app, json)
                sendWatchOptions(json.opt("id") as? Int)
            }
            FocusSound.KIND -> WatchSound.onFocus(app, json)?.let { reply ->
                send(FocusSound.ACK) {
                    put("id", reply.id)
                    put("ok", reply.reason == null)
                }
            }
            "sounds?" -> WatchSound.onAsk(app, json.optBoolean("on", true))
            "sound" -> WatchSound.onSet(app, json)
            // One of them was changed on the iPhone
            "alert" -> {
                if (json.has("action")) {
                    val edit = AppAlerts.AppEdit.parse(json)
                    if (edit != null) {
                        AppAlerts.editApp(app, edit)
                        if (edit is AppAlerts.AppEdit.Remove) sendWatchOptions()
                    }
                    sendAlertRules(json.opt("edit") as? Int, ok = edit != null)
                    return
                }
                val mode = AppMode.of(json.optString("mode"))
                if (json.has("app") && mode != null) AppAlerts.setMode(json.getString("app"), mode)
                AppMode.of(json.optString("new"))?.let(AppAlerts::setNewApps)
                if (json.has("unlocked")) AppAlerts.setQuietWhileUnlocked(json.getBoolean("unlocked"))
                if (json.has("screen")) AppAlerts.setTurnOnScreen(json.getBoolean("screen"))
                if (json.has("full")) AppAlerts.setFullText(json.getBoolean("full"))
                if (json.has("hide")) AppAlerts.setHideDetails(json.getBoolean("hide"))
                // Buzzes once, so the pattern can be tried from the iPhone too
                VibrationPattern.ofOrNull(json.optString("pattern"))?.takeIf { it != SettingsManager(app).currentVibrationPattern }
                    ?.let { SettingsManager(app).setVibrationPattern(it); VibrationPreview.play(app, it) }
            }
            "clip" -> Sharing.receiveText(app, json.getString("text"))
            "find" -> if (json.getBoolean("on")) WatchRinger.start(app) else WatchRinger.stop(app)
            "ringing" -> _phoneRinging.value = json.getBoolean("on")
            "battery" -> NotWearableService.connectionManager?.setPhoneCharging(json.getBoolean("charging"))
            "dnd" -> {
                DoNotDisturb.set(app, json.getBoolean("on"))
                sendState()
            }
            "weather" -> {
                _weather.value = Weather.parse(json)
                prefs.edit().putString(KEY_WEATHER, json.toString()).apply()
                updateGlances()
            }
            "cities" -> {
                _cities.value = Weather.parseCities(json)
                prefs.edit().putString(KEY_CITIES, json.toString()).apply()
            }
            "agenda" -> {
                _agenda.value = Agenda.parse(json)
                prefs.edit().putString(KEY_AGENDA, json.toString()).apply()
                updateGlances()
                // Also the moment to try again what got no answer
                AgendaActions.flush()
            }
            // Turned off on the iPhone: don't keep showing what it was
            "forget" -> {
                val what = json.getString("what")
                if (what == LEGACY_VERSE) return
                prefs.edit().remove(what).apply()
                if (what == KEY_WEATHER) _weather.value = null
                if (what == KEY_CITIES) _cities.value = emptyList()
                if (what == KEY_AGENDA) _agenda.value = null
                updateGlances()
            }
            "cam" -> if (_camera.value != Camera.OFF) {
                _recording.value = json.optBoolean("rec")
                _camera.value = when (json.getString("s")) {
                    "on" -> Camera.ON
                    "tap" -> Camera.TAP_PHONE
                    "denied" -> Camera.NOT_ALLOWED
                    else -> Camera.WAITING
                }
            }
        }
    }

    private fun healthSync(request: HealthSyncMessage.Request) {
        scope.launch {
            var finishOnWatch: String? = null
            if (request.turnOn) {
                if (HealthRecorder.missingPermissions(app).isEmpty()) {
                    HealthRecorder.setEnabled(app, true)
                    HealthRecorder.apply(app)
                    ActivityTileService.requestUpdate(app)
                    Complications.updateHealth(app)
                } else {
                    finishOnWatch = withContext(Dispatchers.Main) { MainActivity.openHealthFromPhone(app) }
                }
            }
            val store = HealthStore.get(app)
            val status = runCatching { store.syncStatus() }.getOrElse {
                Log.w(TAG, "Couldn't read the health store", it)
                null
            }
            send(HealthSyncMessage.STATUS) {
                put("id", request.id)
                put("store", store.storeId)
                put("recording", HealthRecorder.isEnabled(app))
                put("missing", JSONArray(HealthRecorder.missingPermissions(app)))
                put("problem", HealthRecorder.currentProblem(app))
                put("finish", finishOnWatch)
                put("stress", JSONObject().put("available", StressCapture.available)
                    .put("status", StressCapture.problem(app) ?: StressCapture.status.value))
                if (status == null) {
                    put("storeProblem", "The watch couldn't read its health records.")
                } else {
                    put("storeProblem", store.writeProblem)
                    put("waiting", status.waiting)
                    if (status.ackedAt > 0) put("synced", status.ackedAt)
                    put("latest", JSONObject().apply {
                        for ((type, time) in status.latest) put(type.code.toString(), time)
                    })
                }
            }
        }
    }

    /** The tile and the watch face. */
    private fun updateGlances() {
        TodayTileService.requestUpdate(app)
        Complications.update(app)
    }
}
