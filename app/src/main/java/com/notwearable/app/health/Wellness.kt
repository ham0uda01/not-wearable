package com.notwearable.app.health

import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.ZoneId
import java.util.Locale

/*
 * Water, food and breathing, logged on the watch. Everything here is plain logic with no Android
 * in it, so it can be tested. The iPhone's side is Wellness.swift: the messages must match.
 */

/** What an entry is about. The codes are part of the messages to the iPhone. */
enum class WellKind(val code: String) {
    /** Millilitres. */
    WATER("w"),
    /** Kilocalories. */
    FOOD("f"),
    /** Seconds spent breathing. */
    BREATH("b"),
    /** A [Mood], from 1 to 5. */
    MOOD("m");

    companion object {
        fun of(code: String?): WellKind? = entries.find { it.code == code }
    }
}

enum class Meal(val code: String, val title: String) {
    BREAKFAST("b", "Breakfast"),
    LUNCH("l", "Lunch"),
    DINNER("d", "Dinner"),
    SNACK("s", "Snack");

    companion object {
        fun of(code: String?): Meal? = entries.find { it.code == code }

        /** The meal that most likely goes with the hour of the day. */
        fun at(hour: Int): Meal = when (hour) {
            in 5..10 -> BREAKFAST
            in 11..14 -> LUNCH
            in 17..21 -> DINNER
            else -> SNACK
        }
    }
}

/**
 * One thing logged. [at] is in seconds since 1970 and [id] is unique for ever: the iPhone uses it
 * to never save the same entry twice. [sent] is set once it may have reached the iPhone, [acked]
 * once the iPhone said it has it, and [deleted] when it was undone after that (see [WellLog.undo]).
 */
data class WellEntry(
    val id: Long,
    val kind: WellKind,
    val at: Long,
    val value: Int,
    val meal: Meal? = null,
    val sent: Boolean = false,
    val acked: Boolean = false,
    val deleted: Boolean = false,
    /** Only for [WellKind.MOOD]. */
    val reason: MoodReason? = null
)

/** A calendar day in the user's time zone, as seconds since 1970: [start] until [end]. */
data class Day(val start: Long, val end: Long) {
    operator fun contains(at: Long) = at in start until end

    companion object {
        fun of(nowSeconds: Long, zone: ZoneId = ZoneId.systemDefault()): Day {
            val date = Instant.ofEpochSecond(nowSeconds).atZone(zone).toLocalDate()
            return Day(date.atStartOfDay(zone).toEpochSecond(), date.plusDays(1).atStartOfDay(zone).toEpochSecond())
        }
    }
}

/** The daily targets, which the iPhone shows next to the totals. */
data class WellGoals(
    val waterMl: Int,
    val kcal: Int,
    /** Energy to burn in a day, and active minutes; 0 leaves them out. */
    val burnKcal: Int = 0,
    val activeMinutes: Int = 0,
    /** Not sent: an older iPhone app can't read moods, so they wait ([GoalSettings.hello]). */
    val phoneTakesMoods: Boolean = false
)

/** What goes to the iPhone in one message. */
data class WellBatch(val adds: List<WellEntry>, val removals: List<Long>, val goals: WellGoals) {
    val isEmpty get() = adds.isEmpty() && removals.isEmpty()

    /**
     * `{"t":"well","add":[[id,kind,at,value,meal]],"del":[id],"goal":{"w":ml,"f":kcal}}`, with
     * "e" (energy to burn) and "a" (active minutes) in the goals. A mood has its reason as the meal.
     */
    fun toJson(): JSONObject {
        val added = JSONArray()
        for (entry in adds) {
            added.put(
                JSONArray().put(entry.id).put(entry.kind.code).put(entry.at).put(entry.value)
                    .put(entry.meal?.code ?: entry.reason?.code ?: "")
            )
        }
        val removed = JSONArray()
        for (id in removals) removed.put(id)
        val targets = JSONObject().put("w", goals.waterMl).put("f", goals.kcal)
        if (goals.burnKcal > 0) targets.put("e", goals.burnKcal)
        if (goals.activeMinutes > 0) targets.put("a", goals.activeMinutes)
        return JSONObject().put("t", "well").put("add", added).put("del", removed).put("goal", targets)
    }
}

/**
 * Everything logged and not yet forgotten, newest last. Immutable: each change gives a new log.
 *
 * An entry is kept until the iPhone has said it has it. Undoing one the iPhone may already have
 * keeps a marker ([WellEntry.deleted]) until the iPhone has said it removed it, also from Health.
 */
data class WellLog(val entries: List<WellEntry> = emptyList(), val lastId: Long = 0) {

    /** Ids go up for ever, also if the clock goes back, so an id is never used twice. */
    fun add(kind: WellKind, at: Long, value: Int, meal: Meal?, nowMillis: Long, reason: MoodReason? = null): WellLog {
        val id = maxOf(nowMillis, lastId + 1)
        return copy(entries = entries + WellEntry(id, kind, at, value, meal, reason = reason), lastId = id)
    }

    /** The ones that count: not undone. */
    fun live(kind: WellKind, day: Day): List<WellEntry> =
        entries.filter { it.kind == kind && !it.deleted && it.at in day }

    fun total(kind: WellKind, day: Day): Int = live(kind, day).sumOf { it.value }

    /** Takes back the last one of the day. Null if there is none. */
    fun undo(kind: WellKind, day: Day): Pair<WellLog, WellEntry>? {
        val last = live(kind, day).maxByOrNull { it.id } ?: return null
        // Never sent: nobody else knows about it. Otherwise the iPhone must be told.
        val rest = if (last.sent) entries.map { if (it.id == last.id) it.copy(deleted = true) else it }
        else entries.filter { it.id != last.id }
        return copy(entries = rest) to last
    }

    /** Not confirmed by the iPhone yet, oldest first. */
    fun waiting(): List<WellEntry> = entries.filter { !it.deleted && !it.acked }.sortedBy { it.id }

    /** Entries undone after the iPhone may have got them, which it hasn't confirmed removing. */
    fun removals(): List<Long> = entries.filter { it.deleted }.map { it.id }.sorted()

    /** What to send, leaving out what is on its way already and waiting for the answer. */
    fun batch(
        goals: WellGoals, addsInFlight: Set<Long> = emptySet(), removalsInFlight: Set<Long> = emptySet(),
        limit: Int = 100
    ) = WellBatch(
        waiting().filter { it.id !in addsInFlight && (goals.phoneTakesMoods || it.kind != WellKind.MOOD) }
            .take(limit),
        removals().filter { it !in removalsInFlight }.take(limit), goals
    )

    fun markSent(ids: Collection<Long>): WellLog =
        copy(entries = entries.map { if (it.id in ids) it.copy(sent = true) else it })

    /** The iPhone has [added] entries, and has removed [removed] ones. Answers may repeat. */
    fun acknowledge(added: Collection<Long>, removed: Collection<Long>): WellLog = copy(
        entries = entries.filterNot { it.deleted && it.id in removed }
            .map { if (it.id in added) it.copy(sent = true, acked = true) else it }
    )

    /** Lets go of old entries the iPhone has. Waiting ones are kept however old. */
    fun prune(nowSeconds: Long, keepDays: Int = 8): WellLog {
        val oldest = nowSeconds - keepDays * 86_400L
        return copy(entries = entries.filterNot { it.acked && !it.deleted && it.at < oldest })
    }

    fun toJson(): JSONObject {
        val list = JSONArray()
        for (e in entries) {
            val flags = (if (e.sent) 1 else 0) or (if (e.acked) 2 else 0) or (if (e.deleted) 4 else 0)
            list.put(JSONArray().put(e.id).put(e.kind.code).put(e.at).put(e.value).put(e.meal?.code ?: e.reason?.code ?: "").put(flags))
        }
        return JSONObject().put("last", lastId).put("e", list)
    }

    companion object {
        /** An empty log if [text] is missing or damaged. */
        fun parse(text: String?): WellLog = runCatching {
            val json = JSONObject(text ?: return@runCatching WellLog())
            val list = json.getJSONArray("e")
            val entries = (0 until list.length()).mapNotNull { index ->
                val row = list.getJSONArray(index)
                val kind = WellKind.of(row.getString(1)) ?: return@mapNotNull null
                val flags = row.getInt(5)
                WellEntry(
                    row.getLong(0), kind, row.getLong(2), row.getInt(3), Meal.of(row.optString(4)),
                    sent = flags and 1 != 0, acked = flags and 2 != 0, deleted = flags and 4 != 0,
                    reason = MoodReason.of(row.optString(4))
                )
            }
            WellLog(entries, maxOf(json.optLong("last"), entries.maxOfOrNull { it.id } ?: 0L))
        }.getOrDefault(WellLog())

        /** The ids in a `wellack` message from the iPhone: what it has, and what it removed. */
        fun parseAck(json: JSONObject): Pair<List<Long>, List<Long>> {
            fun ids(name: String): List<Long> {
                val list = json.optJSONArray(name) ?: return emptyList()
                return (0 until list.length()).map { list.getLong(it) }
            }
            return ids("add") to ids("del")
        }
    }
}

/** How volumes are shown. Entries are always kept in millilitres. */
enum class VolumeUnit(val code: String, val millilitres: Double) {
    MILLILITRES("ml", 1.0),
    FLUID_OUNCES("fl oz", 29.5735);

    /** A number without its unit: "1,250", or "8.5" for ounces. */
    fun number(ml: Int): String = if (this == MILLILITRES) String.format(Locale.US, "%,d", ml) else {
        val ounces = ml / millilitres
        // Whole ounces without a decimal, as on a label
        if (kotlin.math.abs(ounces - Math.round(ounces)) < 0.05) Math.round(ounces).toString()
        else String.format(Locale.US, "%.1f", ounces)
    }

    fun format(ml: Int): String = "${number(ml)} $code"

    /** The sizes of a glass to pick from, in millilitres. */
    val cups: List<Int> get() = if (this == MILLILITRES) listOf(150, 200, 250, 330, 500)
    else listOf(4, 6, 8, 12, 16).map { toMl(it.toDouble()) }

    /** The next size up (1) or down (-1) from [current], which needn't be one of the sizes. */
    fun nextCup(current: Int, direction: Int): Int =
        if (direction > 0) cups.firstOrNull { it > current } ?: cups.last()
        else cups.lastOrNull { it < current } ?: cups.first()

    val defaultCup: Int get() = if (this == MILLILITRES) 250 else toMl(8.0)

    /** A daily target goes up by this. */
    val goalStep: Int get() = if (this == MILLILITRES) 250 else toMl(8.0)

    val defaultGoal: Int get() = if (this == MILLILITRES) 2000 else toMl(64.0)

    fun toMl(amount: Double): Int = Math.round(amount * millilitres).toInt()

    companion object {
        /** Where drinks are measured in fluid ounces. */
        fun ofRegion(locale: Locale): VolumeUnit = if (locale.country == "US") FLUID_OUNCES else MILLILITRES
    }
}

/**
 * The breathing exercise: in for [inhale] seconds, out for [exhale], [cycles] times. Only cycles
 * that are finished count as time spent breathing.
 */
data class Breathing(val cycles: Int, val inhale: Int = 4, val exhale: Int = 6) {
    enum class Phase { IN, OUT, DONE }

    /** What the screen shows at one moment: [phase], how far along it is from 0 to 1, and the cycle (from 1). */
    data class Moment(val phase: Phase, val progress: Float, val cycle: Int)

    val cycleSeconds get() = inhale + exhale
    val totalMs get() = cycles * cycleSeconds * 1000L

    fun at(elapsedMs: Long): Moment {
        if (elapsedMs >= totalMs) return Moment(Phase.DONE, 1f, cycles)
        val inCycle = elapsedMs.coerceAtLeast(0) % (cycleSeconds * 1000L)
        val cycle = (elapsedMs.coerceAtLeast(0) / (cycleSeconds * 1000L)).toInt() + 1
        return if (inCycle < inhale * 1000L) Moment(Phase.IN, inCycle / (inhale * 1000f), cycle)
        else Moment(Phase.OUT, (inCycle - inhale * 1000L) / (exhale * 1000f), cycle)
    }

    /** Seconds to log when stopped after [elapsedMs]: whole cycles only. Zero when there is nothing to log. */
    fun seconds(elapsedMs: Long): Int =
        (minOf(elapsedMs.coerceAtLeast(0), totalMs) / (cycleSeconds * 1000L)).toInt() * cycleSeconds

    companion object {
        const val MIN_CYCLES = 1
        const val MAX_CYCLES = 20
        const val DEFAULT_CYCLES = 6
    }
}
