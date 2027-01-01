package com.pocketflow.dictation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PerformanceBenchmarkTest {
    @Test
    fun twentyStopsUseTheNineteenthSortedValue() {
        val stops = (20 downTo 1).map { it * 50_000_000L }
        assertEquals(950_000_000L, nearestRank95(stops))
        assertTrue(BenchmarkState(stopsNanos = stops).liveSummary.endsWith("PASS"))
        assertTrue(BenchmarkState(stopsNanos = stops.drop(1)).liveSummary.startsWith("Live stops 19/20"))
        assertTrue(BenchmarkState(stopsNanos = stops.map { it + 100_000_000 }).liveSummary.endsWith("FAIL"))
    }

    @Test
    fun replayGateAppliesTimeAndPssThresholdsToRawValues() {
        val replay = ReplayResult(
            listOf(100L, 105L, 60L, 59L, 58L).map { it * 1_000_000_000 },
            loadNanos = 250_000_000, firstOpenInProcess = true,
            peakPssKiB = 1024L * 1024, sampleCount = 5, largestSampleGapMillis = 1001, thermal = "none",
        )
        assertTrue(replay.speedPass)
        assertEquals(true, replay.memoryPass)
        assertTrue(replay.report.contains("RTF 1.000"))
        assertFalse(replay.copy(processingNanos = List(5) { 60_000_000_001L }).speedPass)
        assertEquals(false, replay.copy(peakPssKiB = 1024L * 1024 + 1).memoryPass)
        assertNull(replay.copy(peakPssKiB = null).memoryPass)
    }
}
