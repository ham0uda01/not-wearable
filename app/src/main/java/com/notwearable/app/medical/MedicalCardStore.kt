package com.notwearable.app.medical

import android.content.Context
import com.notwearable.app.personal.PrivateFile
import com.notwearable.app.tile.MedicalCardTileService
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject
import java.io.File

/** The medical card stays in the same no-backup directory as medication. */
object MedicalCardStore {
    private const val FILE_NAME = "medical-card.json"
    private val _fields = MutableStateFlow<Map<MedicalCard.Field, String>?>(null)
    val fields = _fields.asStateFlow()

    private fun path(context: Context) = File(context.applicationContext.noBackupFilesDir, FILE_NAME)

    fun load(context: Context) {
        _fields.value = PrivateFile(path(context)).read()?.let { runCatching { MedicalCard.fields(JSONObject(it)) }.getOrNull() }
    }

    /** Acknowledge only after the new card is on disk or the previous card has been removed. */
    @Synchronized
    fun receive(context: Context, json: JSONObject): String? = runCatching {
        val (id, fields) = MedicalCard.parse(json) ?: return null
        val file = PrivateFile(path(context))
        if (fields == null) {
            file.delete()
            check(!path(context).exists())
        } else {
            file.write(JSONObject().apply { fields.forEach { (field, text) -> put(field.key, text) } }.toString())
        }
        val wasOn = _fields.value != null
        _fields.value = fields
        if (wasOn != (fields != null)) runCatching { MedicalCardTileService.requestUpdate(context) }
        id
    }.getOrNull()
}
