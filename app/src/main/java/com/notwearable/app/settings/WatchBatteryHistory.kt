package com.notwearable.app.settings

import com.notwearable.app.personal.PrivateFile
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** The watch's own readings, with no extra alarms or polling. Times are Unix seconds. */
internal class WatchBatteryHistory(file: File) {
    private val storage = PrivateFile(file)
    private var saved = runCatching {
        val json = JSONArray(storage.read() ?: "[]")
        (0 until json.length()).mapNotNull { index ->
            val row = json.optJSONArray(index) ?: return@mapNotNull null
            val at = row.optLong(0)
            val level = row.optInt(1, -1)
            if (at > 0 && level in 0..100) Point(at, level, row.getBoolean(2)) else null
        }
    }.getOrDefault(emptyList())
    private var live: Point? = null

    data class Point(val at: Long, val level: Int, val charging: Boolean) {
        fun json(): JSONArray = JSONArray().put(at).put(level).put(charging)
    }

    @Synchronized
    fun record(now: Long, level: Int, charging: Boolean) {
        val point = Point(now, level, charging)
        val previous = live
        live = point
        val last = saved.lastOrNull()
        val keep = last == null || now < last.at || now - last.at >= HOUR || charging != last.charging
        if (!keep) return
        val ending = previous?.takeIf { it.charging != charging && it.at > (last?.at ?: 0) && it.at < now }
        saved = window(saved + listOfNotNull(ending, point), now)
        runCatching { storage.write(JSONArray().apply { saved.forEach { put(it.json()) } }.toString()) }
    }

    @Synchronized
    fun snapshot(now: Long): JSONObject? {
        val current = live ?: return null
        val points = window(saved + current, now)
        return JSONObject().put("percent", current.level).put("charging", current.charging)
            .put("history", JSONArray().apply { points.forEach { put(it.json()) } })
            .apply { estimate(points, current)?.let { put("minutes", it) } }
    }

    companion object {
        private const val HOUR = 3600L
        const val MAX_POINTS = 256

        fun window(points: List<Point>, now: Long): List<Point> = points
            .filter { it.at in (now - 7 * 24 * HOUR)..now }
            .associateBy { it.at }.values.sortedBy { it.at }.takeLast(MAX_POINTS)

        /** Average observed drain in unplugged intervals, ignoring long gaps and charge gains. */
        fun estimate(points: List<Point>, current: Point): Int? {
            if (current.charging) return null
            var seconds = 0L
            var percent = 0
            for ((before, after) in points.zipWithNext()) {
                val elapsed = after.at - before.at
                val used = before.level - after.level
                if (!before.charging && !after.charging && elapsed in 1..(3 * HOUR) && used >= 0) {
                    seconds += elapsed
                    percent += used
                }
            }
            if (seconds < 3 * HOUR || percent < 8) return null
            return (current.level * seconds / percent / 60).toInt()
        }
    }
}
