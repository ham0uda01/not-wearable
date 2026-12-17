package com.notwearable.app.health

import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** Time-domain HRV definitions from Shaffer & Ginsberg (2017), doi:10.3389/fpubh.2017.00258.
 * A one-minute resting PPG window is sensitive to motion, breathing and sensor artifacts.
 * The logarithmic score and its bands are Not Wearable's heuristic, for personal trends only.
 */
internal object StressEstimate {
    const val WINDOW_MS = 60_000L
    private const val MIN_BEATS = 30
    private const val MIN_PAIRS = 20

    data class Variability(val rmssdMs: Double, val sdnnMs: Double)
    data class Reference(val day: Long, val rmssdMs: Double)
    enum class Level(val title: String) { RELAXED("Relaxed"), NORMAL("Normal"), ELEVATED("Elevated"), HIGH("High") }

    /** Null entries break adjacency. A rejected beat must not create a new RMSSD pair. */
    fun clean(intervals: List<Int?>): List<Int?> {
        val plausible = intervals.map { value -> value?.takeIf { it in 300..2_000 } }
        return plausible.mapIndexed { index, value ->
            if (value == null) return@mapIndexed null
            val neighbors = plausible.subList(maxOf(0, index - 3), minOf(plausible.size, index + 4))
                .filterNotNull()
            val center = median(neighbors.map(Int::toDouble))
            value.takeIf { abs(it - center) <= center * 0.25 }
        }
    }

    fun measure(intervals: List<Int?>, moved: Boolean): Variability? {
        if (moved || intervals.isEmpty()) return null
        val cleaned = clean(intervals)
        val valid = cleaned.filterNotNull()
        val differences = cleaned.zipWithNext().mapNotNull { (first, second) ->
            if (first != null && second != null) (second - first).toDouble() else null
        }
        if (valid.size < MIN_BEATS || valid.size < intervals.size * 0.8 || valid.sum() !in 48_000..70_000 ||
            differences.size < MIN_PAIRS) return null
        val rmssd = sqrt(differences.map { it * it }.average())
        val mean = valid.average()
        val sdnn = sqrt(valid.sumOf { (it - mean) * (it - mean) } / (valid.size - 1))
        return Variability(rmssd, sdnn)
    }

    /** Equal weight per day, using the previous two weeks and excluding the current day. */
    fun baseline(references: List<Reference>, today: Long): Double? {
        val eligible = references.filter { it.day in today - 14 until today && it.rmssdMs > 0 && it.rmssdMs.isFinite() }
        val days = eligible.groupBy { it.day }
        if (days.size < 3 || eligible.size < 6) return null
        return median(days.values.map { median(it.map(Reference::rmssdMs)) })
    }

    fun score(rmssdMs: Double, baselineMs: Double): Int? {
        if (rmssdMs <= 0 || baselineMs <= 0 || !rmssdMs.isFinite() || !baselineMs.isFinite()) return null
        // A person's baseline maps to 50. Halving RMSSD adds 35 points and doubling it subtracts 35.
        return (50 + 35 * (ln(baselineMs) - ln(rmssdMs)) / ln(2.0)).coerceIn(0.0, 100.0).roundToInt()
    }

    fun level(score: Int): Level = when {
        score < 35 -> Level.RELAXED
        score < 60 -> Level.NORMAL
        score < 80 -> Level.ELEVATED
        else -> Level.HIGH
    }

    private fun median(values: List<Double>): Double {
        val sorted = values.sorted()
        return (sorted[(sorted.size - 1) / 2] + sorted[sorted.size / 2]) / 2
    }
}
