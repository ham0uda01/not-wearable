package com.notwearable.app.notification

import android.app.NotificationManager
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.telecom.TelecomManager
import com.notwearable.app.settings.SettingsManager
import java.util.Locale

/** Reads new, audible iPhone notifications using an installed offline voice on the watch. */
object NotificationSpeech {
    private const val KEY_ON = "read_notifications"
    private const val KEY_HEADPHONES = "read_headphones_only"
    private const val KEY_LANGUAGE = "read_language"
    private const val KEY_SPEED = "read_speed"
    internal const val KEY_APPS = "read_apps"
    private const val ROUTE_CHECK_MS = 150L
    private const val MAX_PENDING_AGE_MS = 5_000L

    data class Settings(
        val on: Boolean = false,
        val headphonesOnly: Boolean = true,
        val language: String = "",
        val speed: Int = 100,
        val apps: Set<String> = emptySet()
    ) {
        fun permits(app: String, silent: Boolean, dnd: Boolean, inCall: Boolean, hidden: Boolean, headphones: Boolean) =
            on && app in apps && !silent && !dnd && !inCall && !hidden && (!headphonesOnly || headphones)
    }

    private fun prefs(context: Context) =
        context.getSharedPreferences(SettingsManager.PREFS_NAME, Context.MODE_PRIVATE)

    fun settings(context: Context) = prefs(context).let {
        Settings(it.getBoolean(KEY_ON, false), it.getBoolean(KEY_HEADPHONES, true),
            it.getString(KEY_LANGUAGE, "").orEmpty(), it.getInt(KEY_SPEED, 100).coerceIn(50, 200),
            it.getStringSet(KEY_APPS, null).orEmpty().toSet())
    }

    @Synchronized
    fun edit(context: Context, field: String, value: Any?, application: String?) {
        val prefs = prefs(context)
        val edit = prefs.edit()
        when (field) {
            "on" -> edit.putBoolean(KEY_ON, value as? Boolean ?: return)
            "headphones" -> edit.putBoolean(KEY_HEADPHONES, value as? Boolean ?: return)
            "language" -> edit.putString(KEY_LANGUAGE, (value as? String)?.takeIf { tag ->
                tag.isEmpty() || (tag.length <= 35 && Locale.forLanguageTag(tag).language.isNotEmpty())
            } ?: return)
            "speed" -> edit.putInt(KEY_SPEED, (value as? Int)?.takeIf { it in 50..200 } ?: return)
            "app" -> {
                val id = application?.takeIf { it.length in 1..255 } ?: return
                val apps = prefs.getStringSet(KEY_APPS, null).orEmpty()
                edit.putStringSet(KEY_APPS, if (value as? Boolean ?: return) apps + id else apps - id)
            }
            else -> return
        }
        edit.apply()
        conditionsChanged()
    }

    private data class Speech(val app: String, val text: String, val time: Long = SystemClock.elapsedRealtime())
    private val attributes = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
        .setAllowedCapturePolicy(AudioAttributes.ALLOW_CAPTURE_BY_NONE).build()

    private val main = Handler(Looper.getMainLooper())
    private lateinit var context: Context
    private lateinit var audio: AudioManager
    private var engine: TextToSpeech? = null
    private var ready = false
    private var pending: Speech? = null
    private var speaking: String? = null
    private var utterance = 0
    @Volatile private var bridgedCall = false

    private val check = object : Runnable {
        override fun run() {
            val app = speaking ?: return
            if (canRead(app, settings(context))) main.postDelayed(this, ROUTE_CHECK_MS)
            else stop()
        }
    }

    fun init(context: Context) {
        this.context = context.applicationContext
        audio = context.getSystemService(AudioManager::class.java)
        audio.registerAudioDeviceCallback(object : AudioDeviceCallback() {
            override fun onAudioDevicesAdded(devices: Array<out AudioDeviceInfo>) = conditionsChanged()
            override fun onAudioDevicesRemoved(devices: Array<out AudioDeviceInfo>) = conditionsChanged()
        }, main)
        audio.addOnModeChangedListener(context.mainExecutor) { conditionsChanged() }
    }

    fun callChanged(inCall: Boolean) {
        bridgedCall = inCall
        conditionsChanged()
    }

    fun onDisconnected() {
        bridgedCall = false
        main.post { stop() }
    }

    fun conditionsChanged() {
        main.post {
            val app = speaking ?: pending?.app ?: return@post
            if (!canRead(app, settings(context))) stop()
        }
    }

    fun read(app: String, title: String?, body: String?, silent: Boolean) {
        if (silent) return
        main.post {
            val settings = settings(context)
            if (!canRead(app, settings)) return@post
            val text = listOfNotNull(title, body).map(String::trim).filter(String::isNotEmpty)
                .distinct().joinToString(". ").take(500)
            if (text.isEmpty()) return@post
            val speech = Speech(app, text)
            if (ready) speak(speech, settings)
            else {
                pending = speech
                if (engine == null) initializeEngine()
            }
        }
    }

    private fun initializeEngine() {
        engine = TextToSpeech(context) { result ->
            main.post {
                ready = result == TextToSpeech.SUCCESS
                val speech = pending
                pending = null
                if (!ready) {
                    engine?.shutdown()
                    engine = null
                    return@post
                }
                val tts = engine ?: return@post
                tts.setAudioAttributes(attributes)
                tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(id: String) = Unit
                    override fun onDone(id: String) = finish(id)
                    @Deprecated("Uses the same cleanup as onDone")
                    override fun onError(id: String) = finish(id)
                    override fun onStop(id: String, interrupted: Boolean) = finish(id)
                })
                if (speech != null && SystemClock.elapsedRealtime() - speech.time < MAX_PENDING_AGE_MS) {
                    speak(speech, settings(context))
                }
            }
        }
    }

    private fun finish(id: String) {
        main.post {
            if (id == utterance.toString()) {
                speaking = null
                main.removeCallbacks(check)
            }
        }
    }

    private fun speak(speech: Speech, settings: Settings) {
        val tts = engine ?: return
        if (!canRead(speech.app, settings)) return
        val locale = if (settings.language.isEmpty()) Locale.getDefault() else Locale.forLanguageTag(settings.language)
        val voice = runCatching {
            tts.voices.filter {
                !it.isNetworkConnectionRequired && it.locale.language == locale.language &&
                    TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED !in it.features.orEmpty()
            }.maxWithOrNull(compareBy({ it.locale == locale }, { it.quality }))
        }.getOrNull() ?: return
        if (tts.setVoice(voice) != TextToSpeech.SUCCESS || tts.setSpeechRate(settings.speed / 100f) != TextToSpeech.SUCCESS) return
        // Keep one utterance, rather than reading a backlog after the settings or route changed.
        main.removeCallbacks(check)
        speaking = speech.app
        if (tts.speak(speech.text, TextToSpeech.QUEUE_FLUSH, null, (++utterance).toString()) == TextToSpeech.SUCCESS) {
            main.postDelayed(check, ROUTE_CHECK_MS)
        } else stop()
    }

    private fun stop() {
        pending = null
        speaking = null
        main.removeCallbacks(check)
        engine?.stop()
    }

    private fun canRead(app: String, settings: Settings): Boolean {
        if (!settings.on || app !in settings.apps) return false
        val rules = AppAlerts.rules.value
        val filter = context.getSystemService(NotificationManager::class.java).currentInterruptionFilter
        val inCall = bridgedCall || audio.mode != AudioManager.MODE_NORMAL ||
            runCatching { context.getSystemService(TelecomManager::class.java).isInCall }.getOrDefault(false)
        return settings.permits(app, rules.modeOf(app) != AppMode.BUZZ,
            filter != NotificationManager.INTERRUPTION_FILTER_ALL, inCall, rules.hideDetails,
            !settings.headphonesOnly || routesToHeadphones())
    }

    private fun routesToHeadphones(): Boolean {
        // A connected device alone doesn't establish that speech would be sent to it.
        if (Build.VERSION.SDK_INT < 33) return false
        val routes = runCatching { audio.getAudioDevicesForAttributes(attributes) }.getOrDefault(emptyList())
        return routes.isNotEmpty() && routes.all {
            when (it.type) {
                AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_WIRED_HEADSET,
                AudioDeviceInfo.TYPE_USB_HEADSET, AudioDeviceInfo.TYPE_BLE_HEADSET -> true
                AudioDeviceInfo.TYPE_BLUETOOTH_A2DP -> isBluetoothHeadset(it.address)
                else -> false
            }
        }
    }

    /** A2DP also covers speakers and cars. Verify the device class before announcing to it. */
    private fun isBluetoothHeadset(address: String): Boolean = runCatching {
        val adapter = context.getSystemService(android.bluetooth.BluetoothManager::class.java).adapter
        when (adapter.getRemoteDevice(address).bluetoothClass?.deviceClass) {
            android.bluetooth.BluetoothClass.Device.AUDIO_VIDEO_HEADPHONES,
            android.bluetooth.BluetoothClass.Device.AUDIO_VIDEO_WEARABLE_HEADSET -> true
            else -> false
        }
    }.getOrDefault(false)
}
