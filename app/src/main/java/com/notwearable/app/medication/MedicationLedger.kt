package com.notwearable.app.medication

import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.ZoneId

enum class DoseState(val code: String) {
    /** The reminder was given and nobody has answered. */
    PENDING("pending"),
    SNOOZED("snoozed"),
    TAKEN("taken"),
    SKIPPED("skipped"),
    /** Nobody answered in time. It stays in the list, as missed. */
    MISSED("missed");

    companion object {
        fun of(code: String?) = entries.firstOrNull { it.code == code }
    }
}

/** What happened to one slot. [changed] and [until] are milliseconds; [until] is when a snooze ends. */
data class Dose(
    val key: String, val medicine: String, val at: Long, val state: DoseState, val changed: Long, val until: Long = 0
) {
    fun toJson(): JSONArray = JSONArray().put(key).put(medicine).put(at).put(state.code).put(changed).put(until)

    companion object {
        fun parse(row: JSONArray): Dose? {
            val state = DoseState.of(row.optString(3)) ?: return null
            val key = row.optString(0).ifEmpty { return null }
            return Dose(key, row.optString(1), row.optLong(2), state, row.optLong(4), row.optLong(5))
        }
    }
}

/** A change to tell the iPhone about, for its history. The id is the same however often it's sent. */
data class DoseEvent(val medicine: String, val at: Long, val state: DoseState, val time: Long) {
    val id get() = "$medicine-${at / 1000}-${state.code.first()}${time / 1000}"

    /** Seconds, as the iPhone has them. */
    fun toJson(): JSONObject =
        JSONObject().put("id", id).put("m", medicine).put("at", at / 1000).put("s", state.code).put("ts", time / 1000)
}

/** A slot of today with what became of it; null when its time hasn't come. */
data class TodayDose(val slot: Slot, val dose: Dose?)

/**
 * Which reminders were given and how they were answered. [process] is the one place that moves
 * things on, and it can be called at any time, as often as you like: after the alarm, a reboot,
 * an update, or the clock or time zone changing. A slot is remembered by its key (medicine, date
 * and time on the clock), so it is never reminded twice, however the clock moves.
 */
class MedicationLedger(var cursor: Long = 0, doses: Collection<Dose> = emptyList()) {
    private val byKey = LinkedHashMap<String, Dose>().apply { doses.forEach { put(it.key, it) } }

    val doses: List<Dose> get() = byKey.values.toList()

    fun dose(key: String): Dose? = byKey[key]

    /** [notify]: reminders to give now. [closed]: reminders that ended unanswered. */
    class Outcome(val notify: List<Dose>, val closed: List<Dose>, val events: List<DoseEvent>)

    fun process(config: MedicationConfig, now: Long, zone: ZoneId): Outcome {
        val notify = mutableListOf<Dose>()
        val closed = mutableListOf<Dose>()
        val events = mutableListOf<DoseEvent>()
        if (!config.on) return Outcome(notify, closed, events)

        // Reminders that nobody answered for an hour
        for (dose in doses) {
            if ((dose.state == DoseState.PENDING || dose.state == DoseState.SNOOZED) && now >= dose.at + WINDOW) {
                val missed = dose.copy(state = DoseState.MISSED, changed = now, until = 0)
                byKey[dose.key] = missed
                closed.add(missed)
                events.add(DoseEvent(dose.medicine, dose.at, DoseState.MISSED, now))
            }
        }
        // Slots since the last time. After the clock was set back, start from now: the keys
        // already in the ledger keep what was done from being done again.
        if (now < cursor) cursor = now
        for (slot in Schedule.between(config, maxOf(cursor, now - LOOK_BACK), now, zone)) {
            if (slot.key in byKey) continue
            if (now - slot.at >= WINDOW) {
                // Too late to remind (the watch was off): shown as missed instead
                byKey[slot.key] = Dose(slot.key, slot.medicine, slot.at, DoseState.MISSED, now)
                events.add(DoseEvent(slot.medicine, slot.at, DoseState.MISSED, now))
            } else {
                val dose = Dose(slot.key, slot.medicine, slot.at, DoseState.PENDING, now)
                byKey[slot.key] = dose
                notify.add(dose)
            }
        }
        cursor = now
        // Snoozes that are over
        for (dose in doses) {
            if (dose.state == DoseState.SNOOZED && dose.until in 1..now) {
                val again = dose.copy(state = DoseState.PENDING, changed = now, until = 0)
                byKey[dose.key] = again
                notify.add(again)
            }
        }
        return Outcome(notify, closed, events)
    }

    /** Taken or skipped: from a notification, or from the list, where a later or earlier dose can be answered too. */
    fun answer(key: String, medicine: String, at: Long, state: DoseState, now: Long): DoseEvent? {
        if (state != DoseState.TAKEN && state != DoseState.SKIPPED) return null
        if (byKey[key]?.state == state) return null
        byKey[key] = Dose(key, medicine, at, state, now)
        return DoseEvent(medicine, at, state, now)
    }

    /** Reminds again in ten minutes, if that is still within the hour. */
    fun snooze(key: String, now: Long): Boolean {
        val dose = byKey[key] ?: return false
        if (dose.state != DoseState.PENDING || now + SNOOZE >= dose.at + WINDOW) return false
        byKey[key] = dose.copy(state = DoseState.SNOOZED, changed = now, until = now + SNOOZE)
        return true
    }

    /** When something is next due: a slot, the end of a snooze, or the end of the hour. Null when nothing is. */
    fun nextWake(config: MedicationConfig, now: Long, zone: ZoneId): Long? {
        if (!config.on) return null
        val times = mutableListOf<Long>()
        Schedule.next(config, now, zone) { it.key in byKey }?.let { times.add(it.at) }
        for (dose in doses) {
            if (dose.state == DoseState.SNOOZED && dose.until > now) times.add(dose.until)
            if (dose.state == DoseState.PENDING || dose.state == DoseState.SNOOZED) times.add(dose.at + WINDOW)
        }
        return times.filter { it > now }.minOrNull()
    }

    /** Today's slots, in time order. */
    fun today(config: MedicationConfig, now: Long, zone: ZoneId): List<TodayDose> =
        Schedule.on(config, Instant.ofEpochMilli(now).atZone(zone).toLocalDate(), zone).map { TodayDose(it, byKey[it.key]) }

    /** Medicines taken out of the setup. */
    fun forget(config: MedicationConfig) {
        byKey.keys.removeAll { key -> byKey[key]?.medicine?.let { config.medicine(it) } == null }
    }

    /** Old ones; keys are kept for three days, which is more than any time zone change moves a day. */
    fun prune(now: Long) {
        byKey.keys.removeAll { byKey[it]!!.at < now - KEEP }
    }

    fun toJson(): JSONObject = JSONObject().put("cursor", cursor).put("doses", JSONArray(doses.map { it.toJson() }))

    companion object {
        const val WINDOW = 60 * 60_000L
        const val SNOOZE = 10 * 60_000L
        private const val LOOK_BACK = 3 * 24 * 60 * 60_000L
        private const val KEEP = 3 * 24 * 60 * 60_000L

        fun parse(json: JSONObject?): MedicationLedger {
            val rows = json?.optJSONArray("doses") ?: JSONArray()
            return MedicationLedger(
                json?.optLong("cursor") ?: 0,
                (0 until rows.length()).mapNotNull { rows.optJSONArray(it)?.let(Dose::parse) }
            )
        }
    }
}
