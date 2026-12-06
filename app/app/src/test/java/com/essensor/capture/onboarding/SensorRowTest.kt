package com.essensor.capture.onboarding

import com.essensor.capture.sensor.LinkState
import org.junit.Assert.assertEquals
import org.junit.Test

class SensorRowTest {
    @Test
    fun `a sensor remembered from before is not found until the search finds it`() {
        assertEquals(SensorRow.SEARCHING, sensorRow(LinkState.SEARCHING, permission = true, bluetoothOn = true))
        assertEquals(SensorRow.SEARCHING, sensorRow(LinkState.IDLE, permission = true, bluetoothOn = true))
        assertEquals(SensorRow.FOUND, sensorRow(LinkState.FOUND, permission = true, bluetoothOn = true))
        assertEquals(SensorRow.FOUND, sensorRow(LinkState.CONNECTED, permission = true, bluetoothOn = true))
    }

    @Test
    fun `with Bluetooth off it says so instead of searching forever`() {
        assertEquals(SensorRow.BLUETOOTH_OFF, sensorRow(LinkState.SEARCHING, permission = true, bluetoothOn = false))
    }

    @Test
    fun `without the permission it waits`() {
        assertEquals(SensorRow.WAITING, sensorRow(LinkState.IDLE, permission = false, bluetoothOn = true))
    }
}
