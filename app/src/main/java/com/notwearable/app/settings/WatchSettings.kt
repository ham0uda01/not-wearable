package com.notwearable.app.settings

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import com.notwearable.app.health.HealthGattServer
import com.notwearable.app.phone.PhoneLink
import com.notwearable.app.settings.WatchSettingsProtocol.Subscription
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import org.json.JSONObject

/** A page asks for the current watch state and receives updates while it is open. */
internal object WatchSettings {
    private val handler = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var subscription: Subscription? = null
    private var batteryUpdates: Job? = null
    private var observer: ContentObserver? = null
    private var refresh: Runnable? = null
    private var sendJob: Job? = null

    fun onAsk(app: Context, json: JSONObject) {
        val ask = WatchSettingsProtocol.ask(json) ?: return
        handler.post {
            if (!PhoneLink.connected.value) return@post
            if (ask.on) {
                stop(app)
                subscription = ask.subscription
                observe(app, ask.subscription)
                sendState(app, ask.subscription)
            } else if (subscription == ask.subscription) {
                stop(app)
            }
        }
    }

    fun onEdit(app: Context, json: JSONObject) {
        val session = WatchSettingsProtocol.session(json) ?: return
        val id = WatchSettingsProtocol.editId(json)
        handler.post {
            val active = subscription?.takeIf { it.session == session && PhoneLink.connected.value } ?: return@post
            val edit = WatchSettingsProtocol.edit(json, active)
            if (edit == null) {
                sendState(app, active, id, "The watch refused that setting or value.")
                return@post
            }
            val result = WatchSettingsProtocol.change(edit, access(app), hasBezel, { read(app, it) }) { setting, value ->
                write(app, setting, value)
            }
            sendState(app, active, id, result.say, edit.setting to result.value)
        }
    }

    fun disconnect(app: Context) {
        handler.post { stop(app) }
    }

    private fun access(app: Context) = WatchSettingsProtocol.Access(
        Settings.System.canWrite(app),
        app.checkSelfPermission(Manifest.permission.WRITE_SECURE_SETTINGS) == PackageManager.PERMISSION_GRANTED
    )

    private val hasBezel get() = WatchSettingsProtocol.hasBezel(Build.MODEL)

    private fun read(app: Context, setting: WatchSetting): Int? = runCatching {
        val resolver = app.contentResolver
        setting.known(when (setting.table) {
            SettingsTable.SYSTEM -> Settings.System.getString(resolver, setting.key)
            SettingsTable.GLOBAL -> Settings.Global.getString(resolver, setting.key)
        })
    }.getOrNull()

    private fun write(app: Context, setting: WatchSetting, value: Int) {
        val resolver = app.contentResolver
        when (setting.table) {
            SettingsTable.SYSTEM -> Settings.System.putInt(resolver, setting.key, value)
            SettingsTable.GLOBAL -> Settings.Global.putInt(resolver, setting.key, value)
        }
    }

    private fun sendState(
        app: Context, active: Subscription, id: Int? = null, say: String? = null,
        readBack: Pair<WatchSetting, Int?>? = null
    ) {
        val values = buildMap {
            for (setting in WatchSetting.entries) {
                if (setting.page != active.page || !setting.canRead(hasBezel)) continue
                val value = if (setting == readBack?.first) readBack.second else read(app, setting)
                if (value != null) put(setting, value)
            }
        }
        val state = WatchSettingsProtocol.state(active, access(app), hasBezel, values, id, say)
        val server = HealthGattServer.instance ?: return
        if (active.page == SettingsPage.BATTERY) {
            server.monitor.batteryHistory.snapshot(System.currentTimeMillis() / 1000)?.let { state.put("battery", it) }
        }
        val bytes = state.toString().toByteArray()
        val previous = sendJob
        sendJob = scope.launch {
            previous?.join()
            if (subscription === active && PhoneLink.connected.value) server.sendMessage(bytes)
        }
    }

    private fun observe(app: Context, active: Subscription) {
        val listener = object : ContentObserver(handler) {
            override fun onChange(selfChange: Boolean) {
                if (subscription === active) scheduleRefresh(app, active)
            }
        }
        observer = listener
        for (setting in WatchSetting.entries) {
            if (setting.page != active.page || !setting.canRead(hasBezel)) continue
            val uri = when (setting.table) {
                SettingsTable.SYSTEM -> Settings.System.getUriFor(setting.key)
                SettingsTable.GLOBAL -> Settings.Global.getUriFor(setting.key)
            }
            runCatching { app.contentResolver.registerContentObserver(uri, false, listener) }
        }
        if (active.page == SettingsPage.BATTERY) {
            val monitor = HealthGattServer.instance?.monitor ?: return
            batteryUpdates = scope.launch {
                monitor.state.map { it.battery to it.charging }.distinctUntilChanged().drop(1).collect {
                    scheduleRefresh(app, active)
                }
            }
        }
    }

    private fun scheduleRefresh(app: Context, active: Subscription) {
        refresh?.let(handler::removeCallbacks)
        refresh = Runnable { if (subscription === active) sendState(app, active) }.also {
            handler.postDelayed(it, 250)
        }
    }

    private fun stop(app: Context) {
        subscription = null
        batteryUpdates?.cancel()
        batteryUpdates = null
        refresh?.let(handler::removeCallbacks)
        refresh = null
        observer?.let { runCatching { app.contentResolver.unregisterContentObserver(it) } }
        observer = null
    }
}
