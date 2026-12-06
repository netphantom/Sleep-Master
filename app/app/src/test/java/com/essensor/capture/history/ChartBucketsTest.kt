package com.essensor.capture.history

import com.essensor.capture.SleepReading
import org.junit.Assert.assertEquals
import org.junit.Test

class ChartBucketsTest {
    private fun r(ms: Long, hr: Double) = SleepReading(ms, hr, true, 14.0, true, false)

    @Test
    fun `readings are averaged in buckets placed in minutes from the start of the night`() {
        val start = 1_000_000L
        val points = chartBuckets(
            listOf(r(start, 50.0), r(start + 60_000, 70.0), r(start + 5 * 60_000 + 1, 80.0), r(start + 8 * 60 * 60_000, 40.0)),
            startMs = start,
            bucketMinutes = 5,
        ) { it.heartRateBpm }
        assertEquals(listOf(0.0 to 60.0, 5.0 to 80.0, 480.0 to 40.0), points)
    }

    @Test
    fun `no readings give no points`() {
        assertEquals(emptyList<Pair<Double, Double>>(), chartBuckets(emptyList(), 0L, 5) { it.heartRateBpm })
    }
}

class HourLabelsTest {
    private val zone = java.time.ZoneId.of("Europe/Rome")
    private fun at(h: Int, m: Int) = java.time.ZonedDateTime.of(2026, 12, 2, h, m, 0, 0, zone).toInstant().toEpochMilli()

    @Test
    fun `a night gets a label every two hours on even hours`() {
        // From 23:30: first label at 00:00 (6 buckets of 5'), then every 24 buckets.
        assertEquals(LabelPlacement(spacing = 24, offset = 6), hourLabels(at(23, 30), lastMinute = 460.0, zone = zone, bucketMinutes = 5))
    }

    @Test
    fun `a nap gets a label every half hour`() {
        assertEquals(LabelPlacement(spacing = 6, offset = 0), hourLabels(at(14, 30), lastMinute = 50.0, zone = zone, bucketMinutes = 5))
    }

    @Test
    fun `buckets start on the clock's five minutes`() {
        assertEquals(at(23, 30), chartOrigin(at(23, 30) + 4 * 60_000 + 17_000, bucketMinutes = 5))
    }
}

class EdgeLabelTest {
    @Test
    fun `a label too close to the chart's end is left out, it would be cut`() {
        assertEquals(false, showsTimeLabel(475.0, lastMinute = 480.0))
        assertEquals(true, showsTimeLabel(355.0, lastMinute = 480.0))
        assertEquals(true, showsTimeLabel(0.0, lastMinute = 10.0))
        // A nap's chart is short: half an hour before its end still fits.
        assertEquals(true, showsTimeLabel(30.0, lastMinute = 45.0))
        assertEquals(false, showsTimeLabel(44.0, lastMinute = 45.0))
    }
}
