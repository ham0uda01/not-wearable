package com.notwearable.app.health

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import kotlin.math.sqrt

class StressEstimateTest {
    @Test
    fun dropsInvalidAndOutlyingIntervalsWithoutJoiningAcrossThem() {
        assertEquals(
            listOf(1_000, 990, null, 1_030, null, 1_000, null, 1_010),
            StressEstimate.clean(listOf(1_000, 990, 1_450, 1_030, null, 1_000, 120, 1_010))
        )
        val intervals = (0 until 60).map { if (it == 30) null else if (it < 30) 990 else 1_010 }
        val result = requireNotNull(StressEstimate.measure(intervals, moved = false))
        assertEquals(0.0, result.rmssdMs, 0.0001)
    }

    @Test
    fun computesRmssdAndSampleSdnnFromKnownValues() {
        val intervals = List(60) { if (it % 2 == 0) 980 else 1_020 }
        val result = requireNotNull(StressEstimate.measure(intervals, moved = false))
        assertEquals(40.0, result.rmssdMs, 0.0001)
        assertEquals(sqrt(24_000.0 / 59.0), result.sdnnMs, 0.0001)
        assertNull(StressEstimate.measure(intervals, moved = true))
        assertNull(StressEstimate.measure(intervals.take(25), moved = false))
        assertNull(StressEstimate.measure(intervals.mapIndexed { i, v -> v.takeIf { i % 4 != 0 } }, moved = false))
        assertNull(StressEstimate.measure(List(30) { 1_000 }, moved = false))
    }

    @Test
    fun needsThreePriorDaysAndWeightsDaysEqually() {
        val before = listOf(
            StressEstimate.Reference(97, 50.0), StressEstimate.Reference(97, 50.0),
            StressEstimate.Reference(98, 40.0), StressEstimate.Reference(98, 40.0)
        )
        assertNull(StressEstimate.baseline(before, today = 100))
        val third = listOf(StressEstimate.Reference(99, 30.0), StressEstimate.Reference(99, 30.0))
        val excluded = listOf(StressEstimate.Reference(50, 900.0), StressEstimate.Reference(100, 1.0))
        assertEquals(40.0, requireNotNull(StressEstimate.baseline(before + third + excluded, 100)), 0.0001)
        assertNotNull(StressEstimate.baseline(before + List(100) { third[0] }, 100))
        assertEquals(40.0, requireNotNull(StressEstimate.baseline(before + List(100) { third[0] }, 100)), 0.0001)
    }

    @Test
    fun normalizesToPersonalBaselineAndSetsTheLevelBoundaries() {
        assertEquals(50, StressEstimate.score(40.0, 40.0))
        assertEquals(85, StressEstimate.score(20.0, 40.0))
        assertEquals(15, StressEstimate.score(80.0, 40.0))
        assertEquals(100, StressEstimate.score(1.0, 40.0))
        assertEquals(0, StressEstimate.score(500.0, 40.0))
        assertNull(StressEstimate.score(0.0, 40.0))
        assertEquals(StressEstimate.Level.RELAXED, StressEstimate.level(34))
        assertEquals(StressEstimate.Level.NORMAL, StressEstimate.level(35))
        assertEquals(StressEstimate.Level.ELEVATED, StressEstimate.level(60))
        assertEquals(StressEstimate.Level.HIGH, StressEstimate.level(80))
    }

    @Test
    fun suppliesDistinctReasonsForMissingSdkPermissionAndPolicy() {
        assertEquals(IbiProblem.SDK_MISSING.message, IbiProblem.availability(false, true, true))
        assertNotNull(IbiProblem.availability(true, true, false))
        assertNull(IbiProblem.availability(true, true, true))
        assertEquals(IbiProblem.POLICY, IbiProblem.trackerError("SDK_POLICY_ERROR"))
        assertEquals(IbiProblem.PERMISSION, IbiProblem.trackerError("PERMISSION_ERROR"))
    }
}
