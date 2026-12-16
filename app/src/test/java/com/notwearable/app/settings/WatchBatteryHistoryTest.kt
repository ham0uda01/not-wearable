package com.notwearable.app.settings

import com.notwearable.app.settings.WatchBatteryHistory.Point
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class WatchBatteryHistoryTest {
    @get:Rule val folder = TemporaryFolder()
    private val now = 1_800_000_000L
    private val hour = 3600L

    @Test fun learnsOnlyFromEnoughUnpluggedUse() {
        val points = listOf(
            Point(now - 3 * hour, 90, false), Point(now - 2 * hour, 86, false),
            Point(now - hour, 82, false), Point(now, 80, false)
        )
        assertNull(WatchBatteryHistory.estimate(points.drop(1), points.last()))
        assertEquals(1440, WatchBatteryHistory.estimate(points, points.last()))
        assertNull(WatchBatteryHistory.estimate(points, points.last().copy(charging = true)))
        assertNull(WatchBatteryHistory.estimate(points.map { it.copy(charging = true) }, points.last()))
        assertNull(WatchBatteryHistory.estimate(listOf(points.first().copy(at = now - 4 * hour), points.last()), points.last()))
    }

    @Test fun persistsReadingsWithoutPhoneAndDropsOlderThanSevenDays() {
        val file = folder.newFile()
        val first = WatchBatteryHistory(file)
        first.record(now - 8 * 24 * hour, 40, true)
        first.record(now - 2 * hour, 100, true)
        first.record(now - hour, 99, false)

        val reopened = WatchBatteryHistory(file)
        reopened.record(now, 93, false)
        val result = reopened.snapshot(now)!!
        assertEquals(93, result.getInt("percent"))
        assertFalse(result.getBoolean("charging"))
        assertFalse(result.has("minutes"))
        val rows = result.getJSONArray("history")
        assertEquals(3, rows.length())
        assertEquals(now - 2 * hour, rows.getJSONArray(0).getLong(0))
        assertEquals(93, rows.getJSONArray(2).getInt(1))
    }
}
