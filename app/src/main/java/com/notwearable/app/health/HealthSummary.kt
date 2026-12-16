package com.notwearable.app.health

import com.notwearable.app.phone.PhoneLink
import java.time.LocalDate
import java.time.ZoneId

/** Today so far: what the watch recorded, and what only the iPhone counted. */
data class HealthSummary(
    val steps: Int = 0,
    val distanceM: Double = 0.0,
    val floors: Int = 0,
    val bpm: Int? = null,
    val bpmAt: Long = 0,
    /** The lowest and highest heart rate. */
    val range: IntRange? = null,
    val waiting: Int = 0,
    val syncedAt: Long = 0,
    /** How many of the steps only the iPhone counted. */
    val phoneSteps: Int = 0
) {
    /** With the iPhone's share. Yesterday's says nothing about today. */
    fun plus(phone: PhoneDay?, today: LocalDate): HealthSummary =
        if (phone == null || phone.day != today) this
        else copy(
            steps = steps + phone.steps, distanceM = distanceM + phone.distanceM,
            floors = floors + phone.floors, phoneSteps = phone.steps
        )

    companion object {
        fun read(store: HealthStore): HealthSummary {
            val today = LocalDate.now()
            val midnight = today.atStartOfDay(ZoneId.systemDefault()).toEpochSecond()
            val heart = store.latestHeartRate()
            return HealthSummary(
                steps = store.total(HealthType.STEPS, midnight).toInt(),
                distanceM = store.total(HealthType.DISTANCE, midnight),
                floors = store.total(HealthType.FLOORS, midnight).toInt(),
                bpm = heart?.value?.toInt(),
                bpmAt = heart?.start ?: 0,
                range = store.heartRateRange(midnight),
                waiting = store.waitingCount(),
                syncedAt = store.ackedAt
            ).plus(PhoneLink.phoneDay.value, today)
        }
    }
}
