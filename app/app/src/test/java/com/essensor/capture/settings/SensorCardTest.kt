package com.essensor.capture.settings

import org.junit.Assert.assertEquals
import org.junit.Test

class SensorCardTest {
    private val now = 1_800_000_000_000L

    @Test
    fun `lastDataLabel says never without data`() {
        assertEquals(LastDataAge.Never, lastDataLabel(now, null))
    }

    @Test
    fun `lastDataLabel picks seconds, minutes, hours and days`() {
        assertEquals(LastDataAge.Seconds(2), lastDataLabel(now, now - 2_000L))
        assertEquals(LastDataAge.Minutes(3), lastDataLabel(now, now - 3 * 60_000L))
        assertEquals(LastDataAge.Hours(5), lastDataLabel(now, now - 5 * 3_600_000L))
        assertEquals(LastDataAge.Days(2), lastDataLabel(now, now - 2 * 86_400_000L))
    }

    @Test
    fun `lastDataLabel treats a timestamp in the future as just now`() {
        assertEquals(LastDataAge.Seconds(0), lastDataLabel(now, now + 5_000L))
    }
}
