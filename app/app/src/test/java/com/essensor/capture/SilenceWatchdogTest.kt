package com.essensor.capture

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SilenceWatchdogTest {

    @Test
    fun `not silent before the timeout elapses`() {
        val watchdog = SilenceWatchdog(timeoutMs = 1000L)
        watchdog.reset(nowMs = 0L)
        assertFalse(watchdog.isSilent(nowMs = 999L))
    }

    @Test
    fun `silent once the timeout elapses`() {
        val watchdog = SilenceWatchdog(timeoutMs = 1000L)
        watchdog.reset(nowMs = 0L)
        assertTrue(watchdog.isSilent(nowMs = 1000L))
    }

    @Test
    fun `a received frame resets the clock`() {
        val watchdog = SilenceWatchdog(timeoutMs = 1000L)
        watchdog.reset(nowMs = 0L)
        watchdog.onFrameReceived(nowMs = 500L)
        assertFalse(watchdog.isSilent(nowMs = 1499L))
        assertTrue(watchdog.isSilent(nowMs = 1500L))
    }
}
