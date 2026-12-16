package com.notwearable.app.medication

import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime

/** One medicine as set up on the iPhone: when to take it, every day. Times are minutes after midnight. */
data class Medicine(val id: String, val name: String, val dose: String, val times: List<Int>)

/**
 * What the iPhone set up. Off until it says so. Must match Medication.swift.
 * Only the choices travel; Not Wearable never suggests a dose or checks medicines against each other.
 */
data class MedicationConfig(
    val on: Boolean = false,
    /** Whether a reminder says which medicine. Off: it only says "Medication reminder". */
    val showNames: Boolean = false,
    val medicines: List<Medicine> = emptyList()
) {
    fun medicine(id: String) = medicines.firstOrNull { it.id == id }

    fun toJson(): JSONObject = JSONObject().put("on", on).put("names", showNames).put(
        "items",
        JSONArray(medicines.map { JSONArray().put(it.id).put(it.name).put(it.dose).put(JSONArray(it.times)) })
    )

    companion object {
        const val MAX_MEDICINES = 30
        const val MAX_TIMES = 12
        private const val MAX_TEXT = 60

        /** Reads "medcfg" (or what [toJson] wrote); what doesn't make sense is left out. */
        fun parse(json: JSONObject): MedicationConfig {
            if (!json.optBoolean("on")) return MedicationConfig()
            val items = json.optJSONArray("items") ?: JSONArray()
            val medicines = (0 until items.length()).mapNotNull { index ->
                val row = items.optJSONArray(index) ?: return@mapNotNull null
                // "|" separates the parts of a dose's key
                val id = row.optString(0).replace('|', '_').ifEmpty { return@mapNotNull null }
                val minutes = row.optJSONArray(3) ?: return@mapNotNull null
                val times = (0 until minutes.length()).map { minutes.optInt(it, -1) }
                    .filter { it in 0 until 24 * 60 }.distinct().sorted().take(MAX_TIMES)
                if (times.isEmpty()) return@mapNotNull null
                Medicine(id, row.optString(1).trim().take(MAX_TEXT), row.optString(2).trim().take(MAX_TEXT), times)
            }.distinctBy { it.id }.take(MAX_MEDICINES)
            return MedicationConfig(true, json.optBoolean("names"), medicines)
        }
    }
}

/** One medicine at one time of one day. [key] says which, so it is only ever reminded once. */
data class Slot(val key: String, val medicine: String, val at: Long, val date: LocalDate, val minute: Int)

/** When the reminders are due. Pure: everything it needs is passed in. Times are in milliseconds. */
object Schedule {
    fun slot(medicine: Medicine, date: LocalDate, minute: Int, zone: ZoneId): Slot {
        // A time that doesn't exist that day (the clock jumps forward) happens when the jump ends;
        // one that happens twice (the clock goes back) is the first of them
        val at = ZonedDateTime.of(date, LocalTime.of(minute / 60, minute % 60), zone).toInstant().toEpochMilli()
        return Slot("${medicine.id}|$date|$minute", medicine.id, at, date, minute)
    }

    /** Every slot of one day, in time order. */
    fun on(config: MedicationConfig, date: LocalDate, zone: ZoneId): List<Slot> =
        config.medicines.flatMap { medicine -> medicine.times.map { slot(medicine, date, it, zone) } }
            .sortedWith(compareBy({ it.at }, { it.key }))

    /** The slots after [from], up to and including [to]. */
    fun between(config: MedicationConfig, from: Long, to: Long, zone: ZoneId): List<Slot> {
        if (to <= from) return emptyList()
        val first = ZonedDateTime.ofInstant(java.time.Instant.ofEpochMilli(from), zone).toLocalDate().minusDays(1)
        val last = ZonedDateTime.ofInstant(java.time.Instant.ofEpochMilli(to), zone).toLocalDate().plusDays(1)
        return generateSequence(first) { it.plusDays(1) }.takeWhile { !it.isAfter(last) }
            .flatMap { on(config, it, zone) }.filter { it.at > from && it.at <= to }.toList()
    }

    /** The first slot after [after] that [skip] doesn't rule out, which is how a reminder that was already given stays given. */
    fun next(config: MedicationConfig, after: Long, zone: ZoneId, skip: (Slot) -> Boolean = { false }): Slot? {
        if (config.medicines.isEmpty()) return null
        val first = ZonedDateTime.ofInstant(java.time.Instant.ofEpochMilli(after), zone).toLocalDate().minusDays(1)
        return generateSequence(first) { it.plusDays(1) }.take(10)
            .flatMap { on(config, it, zone).asSequence() }
            .filter { it.at > after && !skip(it) }.minByOrNull { it.at }
    }
}
