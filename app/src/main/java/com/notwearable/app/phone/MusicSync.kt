package com.notwearable.app.phone

import android.content.ContentValues
import android.content.Context
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Environment
import android.os.StatFs
import android.provider.MediaStore
import android.util.Log
import com.notwearable.app.health.HealthGattServer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

/**
 * The rules for music from the iPhone, and what each side may trust. Must match MusicSync.swift.
 *
 * The iPhone sends one track at a time as a file message with an extra "music" in its header (the
 * track's id), and waits for the watch's "music" answer before the next. The answers:
 *  - {"t":"music","s":"list","v":1,"tracks":[[id,name,size]],"free","bat","chg","max"}: what is here
 *  - {"t":"music","s":"saved","id",...}: the track is in Music (also when it already was)
 *  - {"t":"music","s":"refused","id","why",...}: "storage", "battery", "size", "name" or "failed"
 * Asked with {"t":"music?"}; tracks are removed with {"t":"music-rm","ids":[...]}.
 * An older watch app ignores all of it, and never answers: the iPhone then sends nothing.
 */
object MusicRules {
    const val VERSION = 1

    /** At this level or lower, and not charging, the watch takes no more tracks. */
    const val LOWEST_BATTERY = 15

    /** Space the watch keeps for itself. */
    const val STORAGE_RESERVE = 256L * 1024 * 1024

    /** What a Music app on the watch can play, by file extension. */
    private val TYPES = mapOf(
        "mp3" to "audio/mpeg", "m4a" to "audio/mp4", "aac" to "audio/aac", "flac" to "audio/flac",
        "wav" to "audio/x-wav", "ogg" to "audio/ogg", "oga" to "audio/ogg", "opus" to "audio/ogg"
    )
    private const val LONGEST_NAME = 120
    private val ID = Regex("[A-Za-z0-9_-]{1,64}")

    /** Ids come from the iPhone; one that isn't plain letters and digits is not used. */
    fun isId(id: String) = ID.matches(id)

    /**
     * A name from the link is untrusted: only its last part is kept, without anything that could
     * climb out of the folder, hide the file or confuse a reader. Null when nothing playable is left.
     */
    fun cleanName(raw: String): String? {
        val last = raw.substringAfterLast('/').substringAfterLast('\\')
        val kept = last.filter { it.code >= 0x20 && it.code != 0x7F && it !in "<>:\"|?*" && it !in BIDI }
        val name = kept.trim().trim('.').trim()
        if (name.isEmpty()) return null
        val extension = name.substringAfterLast('.', "").lowercase()
        if (extension !in TYPES) return null
        val base = name.dropLast(extension.length + 1).trim().trim('.')
        if (base.isEmpty()) return null
        return base.take(LONGEST_NAME - extension.length - 1).trimEnd() + "." + extension
    }

    private const val BIDI = "‪‫‬‭‮⁦⁧⁨⁩‎‏"

    /** The type for a cleaned name. */
    fun typeOf(name: String): String = TYPES[name.substringAfterLast('.').lowercase()] ?: "audio/mpeg"

    /** Why a track must not be taken now, or null. [battery] is a percent, or null when unknown. */
    fun refusal(size: Long, free: Long, battery: Int?, charging: Boolean): String? = when {
        size <= 0 || size > Sharing.LARGEST_FILE -> "size"
        battery != null && battery <= LOWEST_BATTERY && !charging -> "battery"
        free - size < STORAGE_RESERVE -> "storage"
        else -> null
    }

    class Track(val id: String, val name: String, val size: Long, val uri: String)

    fun tracksJson(tracks: List<Track>): JSONArray = JSONArray().also { array ->
        tracks.forEach { array.put(JSONObject().put("id", it.id).put("name", it.name).put("size", it.size).put("uri", it.uri)) }
    }

    fun parseTracks(json: String?): List<Track> {
        val array = runCatching { JSONArray(json) }.getOrNull() ?: return emptyList()
        return (0 until array.length()).mapNotNull { index ->
            val item = array.optJSONObject(index) ?: return@mapNotNull null
            val id = item.optString("id")
            if (!isId(id)) return@mapNotNull null
            Track(id, item.optString("name"), item.optLong("size"), item.optString("uri"))
        }
    }

    /** The ids the iPhone asked to remove: only well-formed ones. */
    fun parseIds(array: JSONArray?): List<String> =
        if (array == null) emptyList() else (0 until array.length()).mapNotNull { array.optString(it).takeIf(::isId) }

    /** Tells the iPhone what is here and how the watch is. [battery] is -1 when unknown. */
    fun status(kind: String, free: Long, battery: Int, charging: Boolean, fill: JSONObject.() -> Unit = {}): JSONObject =
        JSONObject().put("t", "music").put("s", kind).put("v", VERSION)
            .put("free", free).put("bat", battery).put("chg", charging).put("max", Sharing.LARGEST_FILE)
            .apply(fill)
}

/** Music from the iPhone: in the watch's Music folder, so its own music app finds it. */
object MusicSync {
    private const val TAG = "MusicSync"
    private const val PREFS = "music_sync"
    private const val KEY_TRACKS = "tracks"
    private const val FOLDER = "Not Wearable"

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Any()

    /** A track from the iPhone. Runs on its own thread; answers when done. */
    fun receive(context: Context, id: String, rawName: String, message: ByteArray, offset: Int, length: Int) {
        synchronized(lock) {
            val state = state(context)
            if (!MusicRules.isId(id)) return answer(context, "refused", id, "name")
            val name = MusicRules.cleanName(rawName) ?: return answer(context, "refused", id, "name")
            val known = tracks(context).firstOrNull { it.id == id }
            if (known != null && exists(context, known.uri)) return answer(context, "saved", id)
            MusicRules.refusal(length.toLong(), state.free, state.battery, state.charging)?.let { return answer(context, "refused", id, it) }
            val uri = save(context, name, message, offset, length) ?: return answer(context, "refused", id, "failed")
            val kept = tracks(context).filterNot { it.id == id } + MusicRules.Track(id, name, length.toLong(), uri)
            saveTracks(context, kept)
            Log.i(TAG, "Saved a track of $length bytes")
            answer(context, "saved", id)
        }
    }

    /** What is here, for the iPhone's page. Not on the link's thread: a track may be being saved. */
    fun sendList(context: Context) {
        scope.launch { synchronized(lock) { answer(context, "list") } }
    }

    /** Takes off the watch the tracks this feature put there, and only those. */
    fun remove(context: Context, json: JSONObject) {
        scope.launch { removeNow(context, json) }
    }

    private fun removeNow(context: Context, json: JSONObject) {
        synchronized(lock) {
            val ids = MusicRules.parseIds(json.optJSONArray("ids")).toSet()
            val mine = tracks(context)
            for (track in mine.filter { it.id in ids }) {
                runCatching { context.contentResolver.delete(android.net.Uri.parse(track.uri), null, null) }
                    .onFailure { Log.w(TAG, "Couldn't remove a track", it) }
            }
            saveTracks(context, mine.filterNot { it.id in ids })
            answer(context, "list")
        }
    }

    private class State(val free: Long, val battery: Int?, val charging: Boolean)

    private fun state(context: Context): State {
        val free = runCatching { StatFs(Environment.getDataDirectory().path).availableBytes }.getOrDefault(0L)
        val intent = context.registerReceiver(null, IntentFilter(android.content.Intent.ACTION_BATTERY_CHANGED))
        val level = intent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = intent?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
        val charging = (intent?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0) != 0
        return State(free, if (level >= 0 && scale > 0) level * 100 / scale else null, charging)
    }

    /** The answer for the iPhone: [why] for a refusal; the track list for "list". */
    private fun answer(context: Context, kind: String, id: String? = null, why: String? = null) {
        val state = state(context)
        val json = MusicRules.status(kind, state.free, state.battery ?: -1, state.charging) {
            if (id != null) put("id", id)
            if (why != null) put("why", why)
            if (kind == "list") {
                val live = tracks(context)
                put("tracks", JSONArray().also { array -> live.forEach { array.put(JSONArray().put(it.id).put(it.name).put(it.size)) } })
            }
        }
        scope.launch {
            if (HealthGattServer.instance?.sendMessage(json.toString().toByteArray()) != true) Log.i(TAG, "'$kind' not sent")
        }
    }

    /** The tracks this feature saved and that are still on the watch. */
    private fun tracks(context: Context): List<MusicRules.Track> {
        val saved = MusicRules.parseTracks(prefs(context).getString(KEY_TRACKS, null))
        val live = saved.filter { exists(context, it.uri) }
        if (live.size != saved.size) saveTracks(context, live)
        return live
    }

    private fun saveTracks(context: Context, tracks: List<MusicRules.Track>) {
        prefs(context).edit().putString(KEY_TRACKS, MusicRules.tracksJson(tracks).toString()).apply()
    }

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** False only when the watch's library says so: a look that failed must not forget a track. */
    private fun exists(context: Context, uri: String): Boolean = runCatching {
        context.contentResolver.query(android.net.Uri.parse(uri), arrayOf(MediaStore.MediaColumns._ID), null, null, null)
            ?.use { it.count > 0 } ?: true
    }.getOrDefault(true)

    private fun save(context: Context, name: String, bytes: ByteArray, offset: Int, length: Int): String? {
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, MusicRules.typeOf(name))
            put(MediaStore.MediaColumns.RELATIVE_PATH, "${Environment.DIRECTORY_MUSIC}/$FOLDER")
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val uri = runCatching { resolver.insert(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, values) }.getOrNull() ?: return null
        return runCatching {
            resolver.openOutputStream(uri)?.use { it.write(bytes, offset, length) } ?: error("No stream")
            resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
            uri.toString()
        }.onFailure {
            Log.w(TAG, "Couldn't save a track", it)
            // Not a half-written file left in Music
            runCatching { resolver.delete(uri, null, null) }
        }.getOrNull()
    }
}
