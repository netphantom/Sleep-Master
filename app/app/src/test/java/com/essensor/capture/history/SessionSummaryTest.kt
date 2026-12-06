package com.essensor.capture.history

import com.essensor.capture.SleepReading
import com.essensor.capture.SleepSession
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SessionSummaryTest {

    private fun reading(
        timestampMs: Long,
        heartRateBpm: Double = 60.0,
        heartRateReliable: Boolean = true,
        respRateBpm: Double = 14.0,
        respRateReliable: Boolean = true,
    ) = SleepReading(
        timestampMs = timestampMs,
        heartRateBpm = heartRateBpm,
        heartRateReliable = heartRateReliable,
        respRateBpm = respRateBpm,
        respRateReliable = respRateReliable,
        movementActive = false,
    )

    @Test
    fun `no readings yields null averages`() {
        val session = SleepSession(id = 1L, startMs = 0L, endMs = 3_600_000L)
        val summary = SessionSummary.from(session, emptyList())
        assertNull(summary.avgHeartRateBpm)
        assertNull(summary.avgRespRateBpm)
    }

    @Test
    fun `readings with no reliable HR or RR yield null averages`() {
        val session = SleepSession(id = 1L, startMs = 0L, endMs = 3_600_000L)
        val readings = listOf(
            reading(timestampMs = 0L, heartRateReliable = false, respRateReliable = false),
            reading(timestampMs = 60_000L, heartRateReliable = false, respRateReliable = false),
        )
        val summary = SessionSummary.from(session, readings)
        assertNull(summary.avgHeartRateBpm)
        assertNull(summary.avgRespRateBpm)
    }

    @Test
    fun `averages only the reliable readings for each metric independently`() {
        val session = SleepSession(id = 1L, startMs = 0L, endMs = 3_600_000L)
        val readings = listOf(
            reading(timestampMs = 0L, heartRateBpm = 60.0, heartRateReliable = true, respRateBpm = 12.0, respRateReliable = false),
            reading(timestampMs = 60_000L, heartRateBpm = 62.0, heartRateReliable = true, respRateBpm = 14.0, respRateReliable = true),
            reading(timestampMs = 120_000L, heartRateBpm = 58.0, heartRateReliable = false, respRateBpm = 16.0, respRateReliable = true),
        )
        val summary = SessionSummary.from(session, readings)
        assertEquals(61.0, summary.avgHeartRateBpm!!, 0.001)
        assertEquals(15.0, summary.avgRespRateBpm!!, 0.001)
    }

    @Test
    fun `preserves a null endMs for an ongoing session`() {
        val session = SleepSession(id = 5L, startMs = 100L, endMs = null)
        val summary = SessionSummary.from(session, listOf(reading(timestampMs = 100L)))
        assertEquals(5L, summary.id)
        assertEquals(100L, summary.startMs)
        assertNull(summary.endMs)
    }
}
