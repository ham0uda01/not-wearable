package com.notwearable.app.phone

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime

/**
 * Words such as "lunch with Sam tomorrow at 1 pm for an hour", taken apart on the watch so they
 * can be shown before anything is sent. English only; what isn't understood is asked for.
 */
object EventWords {
    /** Each of [day], [time] and [minutes] is null when the words don't say it. */
    data class Parsed(val title: String, val day: LocalDate?, val time: LocalTime?, val minutes: Int?)

    private val NUMBERS = listOf(
        "one", "two", "three", "four", "five", "six", "seven", "eight", "nine", "ten", "eleven", "twelve"
    ).withIndex().associate { it.value to it.index + 1 } +
        mapOf("a" to 1, "an" to 1, "fifteen" to 15, "twenty" to 20, "thirty" to 30, "forty five" to 45, "ninety" to 90)
    private val NUMBER = "\\d+(?:\\.\\d+)?|" + NUMBERS.keys.sortedByDescending { it.length }.joinToString("|")

    private const val HOUR_WORDS = "one|two|three|four|five|six|seven|eight|nine|ten|eleven|twelve"
    private val WEEKDAYS = DayOfWeek.values().joinToString("|") { it.name.lowercase() }
    private val MONTHS = java.time.Month.values().joinToString("|") { it.name.lowercase() }
    private const val PART = "morning|afternoon|evening|night"

    private fun regex(pattern: String) = Regex(pattern, RegexOption.IGNORE_CASE)

    private val HALF_HOUR = regex("\\bfor half an hour\\b")
    private val LENGTH = regex("\\bfor ($NUMBER) (hours?|hrs?|minutes?|mins?)\\b( and a half\\b)?")

    private val DAY_AFTER = regex("\\b(?:on )?(?:the )?day after tomorrow\\b")
    private val NEAR_DAY = regex("\\b(?:(today|tomorrow)(?: ($PART))?|(tonight)|this (morning|afternoon|evening))\\b")
    private val IN_DAYS = regex("\\bin ($NUMBER) (days?|weeks?)\\b")
    private val WEEKDAY = regex("\\b(?:on |next |this )?($WEEKDAYS)(?: ($PART))?\\b")
    private val DAY_MONTH = regex("\\b(?:on )?(?:the )?(\\d{1,2})(?:st|nd|rd|th)?(?: of)? ($MONTHS)\\b")
    private val MONTH_DAY = regex("\\b(?:on )?($MONTHS) (?:the )?(\\d{1,2})(?:st|nd|rd|th)?\\b")

    private val PART_OF_DAY = regex("\\b(?:in the (morning|afternoon|evening)|at (night))\\b")
    private val NAMED_TIME = regex("\\b(?:at )?(noon|midday|midnight)\\b")
    private val HALF_DAY_TIME = regex("\\b(?:at )?(\\d{1,2})(?:[:.](\\d{2}))? ?([ap])\\.?m\\.?(?![a-z])")
    private val AT_TIME = regex("\\bat (\\d{1,2}|$HOUR_WORDS)(?:[:.](\\d{2}))?(?: o'?clock)?(?![a-z0-9])")
    private val CLOCK_TIME = regex("\\b(\\d{1,2}):(\\d{2})\\b")

    private val ASKING = regex(
        "^(?:please )?(?:(?:add|create|schedule|make) (?:an? )?(?:new )?(?:calendar )?(?:event|appointment)" +
            "(?: called| for| to)?|new (?:calendar )?event(?: called)?|add)\\b"
    )
    private val TO_CALENDAR = regex("\\b(?:to|in|on) (?:my |the )?calendar\\b")

    fun parse(text: String, today: LocalDate): Parsed {
        var words = text.trim()
        fun take(pattern: Regex, fits: (MatchResult) -> Boolean = { true }): MatchResult? {
            val found = pattern.findAll(words).firstOrNull(fits) ?: return null
            words = words.removeRange(found.range).toString().replaceFirst("  ", " ")
            return found
        }

        var minutes: Int? = null
        if (take(HALF_HOUR) != null) minutes = 30
        take(LENGTH) { lengthOf(it) != null }?.let { minutes = lengthOf(it) }

        var part: String? = null
        var day: LocalDate? = null
        if (take(DAY_AFTER) != null) {
            day = today.plusDays(2)
        } else {
            take(NEAR_DAY)?.let {
                val (near, after, tonight, thisPart) = it.destructured
                day = if (near.equals("tomorrow", true)) today.plusDays(1) else today
                part = after.ifEmpty { thisPart.ifEmpty { if (tonight.isEmpty()) "" else "night" } }.ifEmpty { null }
            }
        }
        if (day == null) take(WEEKDAY)?.let {
            val wanted = DayOfWeek.valueOf(it.groupValues[1].uppercase())
            // Never today: that's "today"
            day = today.plusDays(((wanted.value - today.dayOfWeek.value + 6) % 7 + 1).toLong())
            part = it.groupValues[2].ifEmpty { null }
        }
        if (day == null) take(IN_DAYS) { number(it.groupValues[1])?.let { n -> n % 1 == 0.0 && n <= 366 } == true }?.let {
            val count = number(it.groupValues[1])!!.toLong()
            day = if (it.groupValues[2].startsWith("w", true)) today.plusWeeks(count) else today.plusDays(count)
        }
        if (day == null) {
            take(DAY_MONTH) { dateOf(it.groupValues[1], it.groupValues[2], today) != null }
                ?.let { day = dateOf(it.groupValues[1], it.groupValues[2], today) }
        }
        if (day == null) {
            take(MONTH_DAY) { dateOf(it.groupValues[2], it.groupValues[1], today) != null }
                ?.let { day = dateOf(it.groupValues[2], it.groupValues[1], today) }
        }
        take(PART_OF_DAY)?.let { part = it.groupValues[1].ifEmpty { it.groupValues[2] } }

        var time: LocalTime? = null
        take(NAMED_TIME)?.let {
            time = if (it.groupValues[1].equals("midnight", true)) LocalTime.MIDNIGHT else LocalTime.NOON
        }
        if (time == null) take(HALF_DAY_TIME) { clock(it.groupValues[1], it.groupValues[2], 12) != null }?.let {
            val at = clock(it.groupValues[1], it.groupValues[2], 12)!!
            time = at.withHour(at.hour % 12 + if (it.groupValues[3].equals("p", true)) 12 else 0)
        }
        if (time == null) {
            val spoken = take(AT_TIME) { clock(it.groupValues[1], it.groupValues[2], 23) != null }
                ?: take(CLOCK_TIME) { clock(it.groupValues[1], it.groupValues[2], 23) != null }
            spoken?.let { time = guess(clock(it.groupValues[1], it.groupValues[2], 23)!!, part?.lowercase()) }
        }

        return Parsed(title(words), day, time, minutes)
    }

    /** The day meant when only a time is said: the next time the clock shows it. */
    fun dayFor(time: LocalTime, now: LocalDateTime): LocalDate =
        if (time > now.toLocalTime()) now.toLocalDate() else now.toLocalDate().plusDays(1)

    /**
     * Seconds since 1970. An hour the clocks skip in spring moves on by that hour; one they
     * repeat in autumn means the first.
     */
    fun start(day: LocalDate, time: LocalTime, zone: ZoneId): Long = ZonedDateTime.of(day, time, zone).toEpochSecond()

    private fun number(word: String): Double? = word.toDoubleOrNull() ?: NUMBERS[word.lowercase()]?.toDouble()

    private fun lengthOf(found: MatchResult): Int? {
        val count = number(found.groupValues[1]) ?: return null
        val hours = found.groupValues[2].startsWith("h", true)
        val minutes = count * (if (hours) 60 else 1) + (if (hours && found.groupValues[3].isNotEmpty()) 30 else 0)
        return minutes.toInt().takeIf { it in 1..24 * 60 }
    }

    private fun dateOf(dayOfMonth: String, month: String, today: LocalDate): LocalDate? {
        val of = java.time.Month.valueOf(month.uppercase())
        // This year's, or the next one that's still to come (29 February may be years off)
        return (today.year..today.year + 4).firstNotNullOfOrNull { year ->
            runCatching { LocalDate.of(year, of, dayOfMonth.toInt()) }.getOrNull()?.takeIf { it >= today }
        }
    }

    private fun clock(hour: String, minute: String, mostHours: Int): LocalTime? {
        val h = number(hour)?.takeIf { it % 1 == 0.0 }?.toInt() ?: return null
        val m = minute.ifEmpty { "0" }.toInt()
        return if (h in 0..mostHours && m in 0..59) LocalTime.of(h, m) else null
    }

    /** "At 5" without am or pm: as the part of the day says, else the daytime one. */
    private fun guess(at: LocalTime, part: String?): LocalTime = when {
        at.hour > 12 || at.hour == 0 -> at
        part == "morning" -> at.withHour(at.hour % 12)
        part == "night" && at.hour == 12 -> at.withHour(0)
        part != null -> at.withHour(at.hour % 12 + 12)
        at.hour in 1..6 -> at.withHour(at.hour + 12)
        else -> at
    }

    private fun title(rest: String): String {
        val words = rest.trim().replaceFirst(ASKING, "").replace(TO_CALENDAR, "")
            .split(' ').filter { it.isNotBlank() }.toMutableList()
        val joining = setOf("at", "on", "by", "in", "for", "from", "this", "next")
        while (words.isNotEmpty() && words.last().trim(',', '.').lowercase() in joining + "") words.removeAt(words.lastIndex)
        while (words.isNotEmpty() && words.first().lowercase() in setOf("at", "on", "", ",")) words.removeAt(0)
        return words.joinToString(" ").trim(' ', ',', '.', '!', '?', ':', ';', '-')
            .replaceFirstChar { it.uppercase() }
    }
}
