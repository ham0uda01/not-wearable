package com.notwearable.app.notification

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow

/** App names learned from ANCS or supplied by the user, shared by the service and settings. */
class AppNameResolver(context: Context) {
    companion object {
        internal const val PREFS_NAME = "notwearable_app_names"
        private const val ICON_PREFIX = "icon:"

        // Keep no second copy of the names that could survive a removal or backup restore.
        private fun prefs(context: Context) =
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

        private val pendingRequests = mutableSetOf<String>()

        internal fun fallbackName(bundleId: String): String =
            bundleId.substringAfterLast('.').replace(Regex("([a-z])([A-Z])"), "$1 $2")

        fun knownApps(context: Context): List<Pair<String, String>> = prefs(context).all
            .mapNotNull { (id, name) ->
                if (id.startsWith(ICON_PREFIX) || name !is String) null else id to name
            }

        fun artwork(context: Context, bundleId: String): String? =
            prefs(context).getString(ICON_PREFIX + bundleId, null)

        fun names(context: Context): Flow<List<Pair<String, String>>> = callbackFlow {
            val prefs = prefs(context)
            val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ ->
                trySend(knownApps(context))
            }
            prefs.registerOnSharedPreferenceChangeListener(listener)
            trySend(knownApps(context))
            awaitClose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
        }

        @Synchronized
        fun saveChosen(context: Context, bundleId: String, name: String, artwork: String?) {
            pendingRequests.remove(bundleId)
            val editor = prefs(context).edit().putString(bundleId, name)
            if (artwork != null) editor.putString(ICON_PREFIX + bundleId, artwork)
            editor.apply()
        }

        @Synchronized
        fun forget(context: Context, bundleId: String) {
            pendingRequests.remove(bundleId)
            prefs(context).edit().remove(bundleId).remove(ICON_PREFIX + bundleId).apply()
        }

        @Synchronized
        fun clearPending() = pendingRequests.clear()
    }

    private val prefs = Companion.prefs(context)

    fun getDisplayName(bundleId: String): String =
        prefs.getString(bundleId, null) ?: fallbackName(bundleId)

    fun beginRequest(bundleId: String): Boolean = synchronized(Companion) {
        !prefs.contains(bundleId) && pendingRequests.add(bundleId)
    }

    /** Ignore an answer that arrived after the app was removed or added by hand. */
    fun finishRequest(bundleId: String, displayName: String?): Boolean = synchronized(Companion) {
        if (!pendingRequests.remove(bundleId) || displayName.isNullOrBlank()) return@synchronized false
        prefs.edit().putString(bundleId, displayName).apply()
        true
    }
}
