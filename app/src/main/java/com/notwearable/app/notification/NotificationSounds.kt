package com.notwearable.app.notification

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.net.Uri
import android.os.SystemClock
import com.notwearable.app.settings.SettingsManager
import java.security.MessageDigest

/** Notification tones already available to the watch. IDs use titles so a backup can match another watch. */
object NotificationSounds {
    const val DEFAULT = "default"
    private const val PREFIX = "watch:"
    private const val SUFFIX = "_tone_"

    data class Tone(val id: String, val title: String, val uri: Uri?)

    private var lastScan = -60_000L
    private var catalog = emptyList<Tone>()

    @Synchronized
    fun choices(context: Context): List<Tone> {
        val now = SystemClock.elapsedRealtime()
        if (now - lastScan < 60_000L) return catalog
        val default = Tone(DEFAULT, "Watch Default", null)
        val tones = runCatching {
            val manager = RingtoneManager(context).apply { setType(RingtoneManager.TYPE_NOTIFICATION) }
            manager.cursor.use { cursor ->
                buildList {
                    while (cursor.moveToNext() && size < 150) {
                        val title = cursor.getString(RingtoneManager.TITLE_COLUMN_INDEX)
                        val uri = manager.getRingtoneUri(cursor.position) ?: continue
                        if (!title.isNullOrBlank() && title.length <= 120) add(Tone(PREFIX + title, title, uri))
                    }
                }
            }
        }.getOrDefault(emptyList())
        catalog = listOf(default) + tones.distinctBy { it.id }.sortedBy { it.title }
        lastScan = now
        return catalog
    }

    private fun suffix(uri: Uri): String = SUFFIX + MessageDigest.getInstance("SHA-256")
        .digest(uri.toString().toByteArray()).take(12).joinToString("") { "%02x".format(it) }

    private fun selected(context: Context): Uri? {
        val id = SettingsManager.savedNotificationTone(context)
        return if (id == DEFAULT) null else choices(context).firstOrNull { it.id == id }?.uri
    }

    /** Each sound has a distinct ID because Android seals a channel's sound on creation. */
    fun channel(context: Context, baseId: String): String {
        val uri = selected(context) ?: return baseId
        val manager = context.getSystemService(NotificationManager::class.java)
        val base = manager.getNotificationChannel(baseId) ?: return baseId
        return create(manager, base, uri)
    }

    private fun create(manager: NotificationManager, base: NotificationChannel, uri: Uri): String {
        val id = base.id + suffix(uri)
        if (manager.getNotificationChannel(id) == null) {
            manager.createNotificationChannel(NotificationChannel(id, base.name, base.importance).apply {
                description = base.description
                setShowBadge(base.canShowBadge())
                lockscreenVisibility = base.lockscreenVisibility
                setBypassDnd(base.canBypassDnd())
                vibrationPattern = base.vibrationPattern
                enableVibration(base.shouldVibrate())
                setSound(uri, base.audioAttributes ?: AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_NOTIFICATION).build())
            })
        }
        return id
    }

    /** Preserve channels with visible notifications, as deleting them also dismisses the alerts. */
    fun prune(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java)
        val showing = runCatching { manager.activeNotifications.map { it.notification.channelId }.toSet() }
            .getOrNull() ?: return
        val keep = selected(context)?.let(::suffix)
        manager.notificationChannels.filter { channel ->
            SUFFIX in channel.id && channel.id !in showing &&
                (keep == null || !channel.id.endsWith(keep) || manager.getNotificationChannel(channel.id.substringBeforeLast(SUFFIX)) == null)
        }.forEach { manager.deleteNotificationChannel(it.id) }
    }

    fun leftBehindChannel(context: Context, mode: SettingsManager.LeftBehindMode): String {
        val baseId = com.notwearable.app.NotWearableApp.LEFT_BEHIND_CHANNEL_ID
        val id = if (mode == SettingsManager.LeftBehindMode.BOTH) baseId else "${baseId}_${mode.code}"
        val manager = context.getSystemService(NotificationManager::class.java)
        if (manager.getNotificationChannel(id) == null) {
            manager.createNotificationChannel(NotificationChannel(id, "iPhone left behind", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "When the iPhone stays out of reach"
                setShowBadge(false)
                vibrationPattern = if (mode.vibrates) longArrayOf(0, 300, 150, 300) else null
                enableVibration(mode.vibrates)
                if (!mode.sounds) setSound(null, null)
            })
        }
        return if (mode.sounds) channel(context, id) else id
    }
}
