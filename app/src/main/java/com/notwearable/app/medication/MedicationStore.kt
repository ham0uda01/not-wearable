package com.notwearable.app.medication

import android.content.Context
import com.notwearable.app.personal.AckQueue
import com.notwearable.app.personal.PrivateFile
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject
import java.io.File

/** Everything the watch keeps about medication: the setup, what became of each reminder, and what the iPhone doesn't have yet. */
class MedicationData(
    var config: MedicationConfig = MedicationConfig(),
    val ledger: MedicationLedger = MedicationLedger(),
    val outbox: AckQueue = AckQueue()
) {
    val isEmpty get() = !config.on && ledger.doses.isEmpty() && outbox.size == 0

    fun toJson(): JSONObject = JSONObject().put("cfg", config.toJson()).put("ledger", ledger.toJson()).put("out", outbox.toJson())

    companion object {
        fun parse(json: JSONObject) = MedicationData(
            MedicationConfig.parse(json.optJSONObject("cfg") ?: JSONObject()),
            MedicationLedger.parse(json.optJSONObject("ledger")),
            AckQueue.parse(json.optJSONArray("out"))
        )
    }
}

/**
 * The file behind [MedicationData], in the app's no-backup folder: it never leaves the watch,
 * not even in a cloud backup, and it isn't part of [com.notwearable.app.phone.Backup]. Only touched
 * through [use], one caller at a time.
 */
object MedicationStore {
    private const val FILE = "medication.json"
    private var data: MedicationData? = null
    private var file: PrivateFile? = null

    private val _on = MutableStateFlow(false)
    /** Turned on from the iPhone. */
    val on: StateFlow<Boolean> = _on.asStateFlow()

    private val _revision = MutableStateFlow(0)
    /** Counts every change, so a screen knows to read again. */
    val revision: StateFlow<Int> = _revision.asStateFlow()

    @Synchronized
    fun <T> use(context: Context, block: (MedicationData) -> T): T {
        val current = data ?: read(context).also { data = it }
        val result = block(current)
        val saved = file(context)
        if (current.isEmpty) saved.delete() else saved.write(current.toJson().toString())
        _on.value = current.config.on
        _revision.value++
        return result
    }

    /** Reads without changing or saving anything, for a screen. */
    @Synchronized
    fun <T> peek(context: Context, block: (MedicationData) -> T): T {
        val current = data ?: read(context).also {
            data = it
            _on.value = it.config.on
        }
        return block(current)
    }

    /** Reads the file, so [on] is right from the start. */
    fun load(context: Context) = peek(context) {}

    /** Turned off: nothing is left. */
    @Synchronized
    fun wipe(context: Context) {
        data = MedicationData()
        file(context).delete()
        _on.value = false
        _revision.value++
    }

    private fun read(context: Context): MedicationData =
        file(context).read()?.let { text -> runCatching { MedicationData.parse(JSONObject(text)) }.getOrNull() } ?: MedicationData()

    private fun file(context: Context): PrivateFile =
        file ?: PrivateFile(File(context.applicationContext.noBackupFilesDir, FILE)).also { file = it }
}
