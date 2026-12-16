package com.notwearable.app.cycle

import android.content.Context
import com.notwearable.app.personal.AckQueue
import com.notwearable.app.personal.PrivateFile
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.time.LocalDate
import java.util.UUID

/**
 * What the watch knows about the cycle: what the iPhone has, and what was logged here that it
 * hasn't confirmed yet. The iPhone's list is the truth; this only keeps a copy to show.
 */
class CycleData(
    var on: Boolean = false,
    var confirmed: List<CycleEntry> = emptyList(),
    val outbox: AckQueue = AckQueue()
) {
    val isEmpty get() = !on && confirmed.isEmpty() && outbox.size == 0

    /** Both together. */
    fun entries(): List<CycleEntry> =
        (confirmed + CycleEntry.parseAll(JSONArray(outbox.all()))).distinctBy { it.id }

    /** The iPhone has these: they move from the queue to the list. */
    fun confirm(ids: Collection<String>) {
        val done = CycleEntry.parseAll(JSONArray(outbox.all().filter { it.getString("id") in ids }))
        confirmed = (confirmed + done).distinctBy { it.id }
        outbox.confirm(ids)
    }

    fun toJson(): JSONObject = JSONObject().put("on", on).put("list", JSONArray(confirmed.map { it.toJson() }))
        .put("out", outbox.toJson())

    companion object {
        fun parse(json: JSONObject) = CycleData(
            json.optBoolean("on"), CycleEntry.parseAll(json.optJSONArray("list")), AckQueue.parse(json.optJSONArray("out"))
        )
    }
}

/** The file behind [CycleData], kept like [com.notwearable.app.medication.MedicationStore]'s: in the no-backup folder, and not in the settings backup. */
object CycleStore {
    private const val FILE = "cycle.json"
    private var data: CycleData? = null
    private var file: PrivateFile? = null

    private val _on = MutableStateFlow(false)
    val on: StateFlow<Boolean> = _on.asStateFlow()

    private val _revision = MutableStateFlow(0)
    val revision: StateFlow<Int> = _revision.asStateFlow()

    @Synchronized
    fun <T> use(context: Context, block: (CycleData) -> T): T {
        val current = data ?: read(context).also { data = it }
        val result = block(current)
        val saved = file(context)
        if (current.isEmpty) saved.delete() else saved.write(current.toJson().toString())
        _on.value = current.on
        _revision.value++
        return result
    }

    /** Reads without changing or saving anything, for a screen. */
    @Synchronized
    fun <T> peek(context: Context, block: (CycleData) -> T): T {
        val current = data ?: read(context).also {
            data = it
            _on.value = it.on
        }
        return block(current)
    }

    /** Reads the file, so [on] is right from the start. */
    fun load(context: Context) = peek(context) {}

    @Synchronized
    fun wipe(context: Context) {
        data = CycleData()
        file(context).delete()
        _on.value = false
        _revision.value++
    }

    /**
     * Logs something on the watch. A period that starts on a day that already has a start, and a
     * symptom already logged that day, aren't logged twice. Returns whether it was logged.
     */
    fun log(context: Context, kind: EntryKind, value: String? = null, day: LocalDate = LocalDate.now()): Boolean =
        use(context) { data ->
            if (!data.on) return@use false
            val same = data.entries().filter { it.date == day && it.kind == kind }
            if (kind == EntryKind.START && same.isNotEmpty()) return@use false
            if (kind == EntryKind.SYMPTOM && same.any { it.value == value }) return@use false
            val entry = CycleEntry(UUID.randomUUID().toString(), day, kind, value, System.currentTimeMillis() / 1000)
            data.outbox.add(entry.toJson())
            true
        }

    private fun read(context: Context): CycleData =
        file(context).read()?.let { text -> runCatching { CycleData.parse(JSONObject(text)) }.getOrNull() } ?: CycleData()

    private fun file(context: Context): PrivateFile =
        file ?: PrivateFile(File(context.applicationContext.noBackupFilesDir, FILE)).also { file = it }
}
