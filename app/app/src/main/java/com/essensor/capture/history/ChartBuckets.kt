package com.essensor.capture.history

import com.essensor.capture.SleepReading

/**
 * [readings] averaged over buckets of [bucketMinutes], each placed at its
 * start in minutes from [startMs]: a whole night fits the chart width with
 * a point every few minutes, not one per reading.
 */
fun chartBuckets(
    readings: List<SleepReading>,
    startMs: Long,
    bucketMinutes: Int,
    value: (SleepReading) -> Double,
): List<Pair<Double, Double>> {
    val bucketMs = bucketMinutes * 60_000L
    return readings
        .groupBy { (it.timestampMs - startMs).coerceAtLeast(0L) / bucketMs }
        .toSortedMap()
        .map { (bucket, inBucket) -> (bucket * bucketMinutes).toDouble() to inBucket.map(value).average() }
}

/** The bucket a chart starts from: [firstMs] down to the clock's [bucketMinutes]. */
fun chartOrigin(firstMs: Long, bucketMinutes: Int): Long {
    val bucketMs = bucketMinutes * 60_000L
    return Math.floorDiv(firstMs, bucketMs) * bucketMs
}

/** Every [spacing] buckets, the first [offset] buckets after the origin. */
data class LabelPlacement(val spacing: Int, val offset: Int)

/**
 * Time labels on round clock times: every half hour up to two hours of
 * sleep, otherwise every so many whole hours that about four fit.
 */
fun hourLabels(originMs: Long, lastMinute: Double, zone: java.time.ZoneId, bucketMinutes: Int): LabelPlacement {
    val interval = if (lastMinute <= 120.0) 30 else kotlin.math.ceil(lastMinute / 60.0 / 4.0).toInt().coerceAtLeast(1) * 60
    val clock = java.time.Instant.ofEpochMilli(originMs).atZone(zone)
    val minuteOfDay = clock.hour * 60 + clock.minute
    val offsetMinutes = (interval - minuteOfDay % interval) % interval
    return LabelPlacement(spacing = interval / bucketMinutes, offset = offsetMinutes / bucketMinutes)
}

/** Share of the chart's width at its end where half a time label would stick out. */
private const val END_LABEL_MARGIN_SHARE = 0.06

/** Whether the time label at [minute] fits: not right at the end, the start always. */
fun showsTimeLabel(minute: Double, lastMinute: Double): Boolean =
    minute == 0.0 || minute <= lastMinute * (1 - END_LABEL_MARGIN_SHARE)
