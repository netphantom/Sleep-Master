package com.essensor.capture.onboarding

import com.essensor.capture.R
import com.essensor.capture.sensor.LinkState
import com.essensor.capture.sensor.driver.Advertisement
import com.essensor.capture.sensor.driver.es.EsSensorDriver
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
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

    @Test
    fun `no placement advice until a sensor is found`() {
        assertNull(placementFor(SensorRow.SEARCHING, null))
        assertNull(placementFor(SensorRow.BLUETOOTH_OFF, null))
        assertNull(placementFor(SensorRow.WAITING, null))
    }

    @Test
    fun `the found sensor's own placement`() {
        val sensor = EsSensorDriver.recognise(Advertisement("ES-Sensor_34FB1B", "98:7B:F3:34:FB:1B"))!!
        assertEquals(R.string.sensor_placement_es, placementFor(SensorRow.FOUND, sensor))
    }
}
