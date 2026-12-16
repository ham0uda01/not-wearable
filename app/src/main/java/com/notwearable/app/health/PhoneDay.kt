package com.notwearable.app.health

import org.json.JSONObject
import java.time.LocalDate

/**
 * What only the iPhone counted today, such as a walk while the watch was charging. The iPhone app
 * works it out with Apple Health, which counts steps that both saw once, so this can simply be
 * added to the watch's own count. See HealthCounts.swift.
 */
data class PhoneDay(val day: LocalDate, val steps: Int, val distanceM: Double, val floors: Int) {
    fun toJson(): JSONObject =
        JSONObject().put("day", day.toString()).put("steps", steps).put("m", distanceM).put("floors", floors)

    companion object {
        fun parse(json: JSONObject) = PhoneDay(
            LocalDate.parse(json.getString("day")),
            json.optInt("steps").coerceIn(0, 200_000),
            json.optDouble("m", 0.0).coerceIn(0.0, 500_000.0),
            json.optInt("floors").coerceIn(0, 5_000)
        )
    }
}
