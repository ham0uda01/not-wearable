package com.notwearable.app.cycle

import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import java.time.temporal.ChronoUnit

enum class EntryKind(val code: String) {
    START("start"), END("end"), FLOW("flow"), SYMPTOM("symptom");

    companion object {
        fun of(code: String?) = entries.firstOrNull { it.code == code }
    }
}

/** The flow that can be logged. */
enum class Flow(val code: String, val title: String) {
    LIGHT("light", "Light"), MEDIUM("medium", "Medium"), HEAVY("heavy", "Heavy")
}

/** The symptoms that can be logged: a short fixed list, the same on the iPhone. */
enum class Symptom(val code: String, val title: String) {
    CRAMPS("cramps", "Cramps"), HEADACHE("headache", "Headache"), BLOATING("bloating", "Bloating"),
    TIRED("tired", "Tired"), NAUSEA("nausea", "Nausea"), MOOD("mood", "Mood Changes"),
    BACKACHE("backache", "Backache"), TENDER("tender", "Tender")
}

/**
 * One thing logged: on a [date] (the day on the clock of whoever logged it), a period start or
 * end, a flow, or a symptom. [id] is how the other device knows it has it; [time] is when it was
 * logged, in seconds, so a later entry for the same day wins. Must match Cycle.swift.
 */
data class CycleEntry(val id: String, val date: LocalDate, val kind: EntryKind, val value: String?, val time: Long) {
    fun toJson(): JSONObject {
        val json = JSONObject().put("id", id).put("d", date.toString()).put("k", kind.code).put("ts", time)
        if (value != null) json.put("v", value)
        return json
    }

    companion object {
        /** Null when it isn't something the other side would write. */
        fun parse(json: JSONObject): CycleEntry? {
            val id = json.optString("id").takeIf { it.isNotEmpty() && it.length <= 64 } ?: return null
            val date = runCatching { LocalDate.parse(json.optString("d")) }.getOrNull() ?: return null
            val kind = EntryKind.of(json.optString("k")) ?: return null
            val value = json.optString("v").ifEmpty { null }
            val valid = when (kind) {
                EntryKind.FLOW -> Flow.entries.any { it.code == value }
                EntryKind.SYMPTOM -> Symptom.entries.any { it.code == value }
                else -> true
            }
            return if (valid) CycleEntry(id, date, kind, value.takeIf { kind == EntryKind.FLOW || kind == EntryKind.SYMPTOM }, json.optLong("ts")) else null
        }

        fun parseAll(array: JSONArray?): List<CycleEntry> =
            (0 until (array?.length() ?: 0)).mapNotNull { array!!.optJSONObject(it)?.let(::parse) }
    }
}

/** A period, from its first day to its last when that was logged. */
data class Period(val start: LocalDate, val end: LocalDate?)

/** What the past cycles say about the next. An estimate and nothing more. */
data class Estimate(val nextStart: LocalDate, val averageLength: Int, val cycles: Int)

/**
 * The arithmetic on what was logged. Plain averages of the person's own past cycles, no more:
 * not for contraception, and not a diagnosis. Must match Cycle.swift.
 */
object CycleMath {
    /** Starts closer than this are the same period, logged twice. Gaps longer than [LONGEST] are a period that went unlogged. */
    const val SHORTEST = 15
    const val LONGEST = 90
    /** Past cycles needed before an estimate is shown. */
    const val CYCLES_NEEDED = 2
    private const val CYCLES_USED = 6

    /** The first day of each period, oldest first. */
    fun starts(entries: List<CycleEntry>): List<LocalDate> {
        val kept = mutableListOf<LocalDate>()
        for (day in entries.filter { it.kind == EntryKind.START }.map { it.date }.distinct().sorted()) {
            if (kept.isEmpty() || ChronoUnit.DAYS.between(kept.last(), day) >= SHORTEST) kept.add(day)
        }
        return kept
    }

    /** Days from each start to the next, leaving out the gaps that are too long to be one cycle. */
    fun lengths(starts: List<LocalDate>): List<Int> =
        starts.zipWithNext { a, b -> ChronoUnit.DAYS.between(a, b).toInt() }.filter { it <= LONGEST }

    /** Day 1 is the first day of the period; null without one in the last [LONGEST] days. */
    fun dayOfCycle(entries: List<CycleEntry>, today: LocalDate): Int? {
        val start = starts(entries).lastOrNull { !it.isAfter(today) } ?: return null
        val day = ChronoUnit.DAYS.between(start, today).toInt() + 1
        return day.takeIf { it <= LONGEST }
    }

    /** Null with fewer than [CYCLES_NEEDED] past cycles. */
    fun estimate(entries: List<CycleEntry>, today: LocalDate): Estimate? {
        val starts = starts(entries).filter { !it.isAfter(today) }
        val lengths = lengths(starts).takeLast(CYCLES_USED)
        if (lengths.size < CYCLES_NEEDED) return null
        val average = Math.round(lengths.sum().toDouble() / lengths.size).toInt()
        return Estimate(starts.last().plusDays(average.toLong()), average, lengths.size)
    }

    /** Each period, newest first. */
    fun periods(entries: List<CycleEntry>): List<Period> {
        val starts = starts(entries)
        val ends = entries.filter { it.kind == EntryKind.END }.map { it.date }.distinct().sorted()
        return starts.mapIndexed { index, start ->
            val next = starts.getOrNull(index + 1)
            Period(start, ends.firstOrNull { !it.isBefore(start) && (next == null || it.isBefore(next)) })
        }.reversed()
    }

    /** The newest flow logged on a day. */
    fun flow(entries: List<CycleEntry>, day: LocalDate): Flow? =
        entries.filter { it.kind == EntryKind.FLOW && it.date == day }.maxByOrNull { it.time }
            ?.let { entry -> Flow.entries.firstOrNull { it.code == entry.value } }

    fun symptoms(entries: List<CycleEntry>, day: LocalDate): Set<Symptom> =
        entries.filter { it.kind == EntryKind.SYMPTOM && it.date == day }
            .mapNotNull { entry -> Symptom.entries.firstOrNull { it.code == entry.value } }.toSet()
}
