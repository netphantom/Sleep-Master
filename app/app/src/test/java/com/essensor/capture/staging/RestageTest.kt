package com.essensor.capture.staging

import org.junit.Assert.assertEquals
import org.junit.Test

class RestageTest {
    @Test
    fun restagesThroughTheRunningService() {
        var calls = 0
        requestRestage { calls++ }
        assertEquals(1, calls)
    }

    @Test
    fun withNoServiceRunningNothingIsStarted() {
        // The next service start backfills anyway; starting it here could
        // crash without the Bluetooth permission (foreground service type).
        requestRestage(null)
    }
}
