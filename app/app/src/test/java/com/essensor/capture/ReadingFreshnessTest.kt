package com.essensor.capture

import org.junit.Assert.assertEquals
import org.junit.Test

class ReadingFreshnessTest {
    private val live = CoreReading(62.0, true, 14.0, true, false, 40.0, 300.0, 2.0, 1_000L)

    @Test
    fun `a reading from a recent frame is passed through`() {
        assertEquals(live, ReadingFreshness.freshOrEmpty(live, lastFrameAtMs = 100_000L, nowMs = 115_000L, maxAgeMs = 15_000L))
    }

    @Test
    fun `a reading older than the limit is replaced by the empty, unreliable one`() {
        assertEquals(
            CoreReading.EMPTY,
            ReadingFreshness.freshOrEmpty(live, lastFrameAtMs = 100_000L, nowMs = 115_001L, maxAgeMs = 15_000L),
        )
    }
}
