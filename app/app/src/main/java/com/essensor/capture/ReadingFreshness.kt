package com.essensor.capture

/**
 * A sensor can go quiet without a GATT disconnect. Its last reading must then
 * stop counting: copied into sleep_readings and epochs as if live, a
 * "reliable" heart rate from before the silence would keep a session open
 * for up to the 15-minute silence watchdog.
 */
object ReadingFreshness {
    fun freshOrEmpty(reading: CoreReading, lastFrameAtMs: Long, nowMs: Long, maxAgeMs: Long): CoreReading =
        if (nowMs - lastFrameAtMs <= maxAgeMs) reading else CoreReading.EMPTY
}
