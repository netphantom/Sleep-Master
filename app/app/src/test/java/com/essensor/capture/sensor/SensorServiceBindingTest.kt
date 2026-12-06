package com.essensor.capture.sensor

import org.junit.Assert.assertEquals
import org.junit.Test

class SensorServiceBindingTest {
    @Test
    fun startsOnlyWhenAllowedAndOff() {
        assertEquals(true, shouldStartMonitoring(permissionsGranted = true, bluetoothOn = true, monitoring = false))
        assertEquals(false, shouldStartMonitoring(permissionsGranted = true, bluetoothOn = true, monitoring = true))
        // Not bound yet: the state is unknown, so no start.
        assertEquals(false, shouldStartMonitoring(permissionsGranted = true, bluetoothOn = true, monitoring = null))
        assertEquals(false, shouldStartMonitoring(permissionsGranted = false, bluetoothOn = true, monitoring = false))
        assertEquals(false, shouldStartMonitoring(permissionsGranted = true, bluetoothOn = false, monitoring = false))
    }
}
