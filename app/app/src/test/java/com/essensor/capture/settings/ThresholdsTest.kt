package com.essensor.capture.settings

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ThresholdsTest {

    @Test
    fun `value within range is not out of range`() {
        assertFalse(isOutOfRange(value = 70.0, min = 40, max = 100, reliable = true))
    }

    @Test
    fun `value below min is out of range`() {
        assertTrue(isOutOfRange(value = 30.0, min = 40, max = 100, reliable = true))
    }

    @Test
    fun `value above max is out of range`() {
        assertTrue(isOutOfRange(value = 110.0, min = 40, max = 100, reliable = true))
    }

    @Test
    fun `value at the min boundary is not out of range`() {
        assertFalse(isOutOfRange(value = 40.0, min = 40, max = 100, reliable = true))
    }

    @Test
    fun `value at the max boundary is not out of range`() {
        assertFalse(isOutOfRange(value = 100.0, min = 40, max = 100, reliable = true))
    }

    @Test
    fun `an unreliable value is never out of range`() {
        assertFalse(isOutOfRange(value = 200.0, min = 40, max = 100, reliable = false))
    }
}
