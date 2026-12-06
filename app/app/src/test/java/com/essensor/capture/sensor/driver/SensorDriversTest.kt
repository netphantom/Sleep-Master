package com.essensor.capture.sensor.driver

import com.essensor.capture.R
import com.essensor.capture.sensor.LinkState
import com.essensor.capture.sensor.SensorLink
import com.essensor.capture.sensor.driver.es.EsSensorDriver
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class SensorDriversTest {
    @Test
    fun `a known advertised name gives its driver and descriptor`() {
        val found = SensorDrivers.recognise("ES-Sensor_34FB1B", "98:7B:F3:34:FB:1B")!!
        assertSame(EsSensorDriver, found.driver)
        val d = found.descriptor
        assertEquals("ES-Sensor_34FB1B", d.displayName)
        assertEquals("ES-Sensor", d.model)
        assertEquals("98:7B:F3:34:FB:1B", d.address)
        assertNull(d.firmware)
        assertEquals(R.string.sensor_placement_es, d.placementRes)
    }

    @Test
    fun `an unknown device is not a sensor`() {
        assertNull(SensorDrivers.recognise("Other", "00:11:22:33:44:55"))
    }

    @Test
    fun `drivers are found by their id, which is unique`() {
        assertSame(EsSensorDriver, SensorDrivers.byId("es-sensor"))
        assertNull(SensorDrivers.byId("nope"))
        assertEquals(SensorDrivers.all.size, SensorDrivers.all.map { it.id }.toSet().size)
    }

    @Test
    fun `every driver sends a format the core accepts`() {
        assertTrue(SensorDrivers.all.all { it.signalFormat == SignalFormat.ES_PIEZO_90 })
    }

    @Test
    fun `a sensor never seen is idle with no sensor`() {
        assertEquals(LinkState.IDLE, SensorLink.NONE.state)
        assertNull(SensorLink.NONE.sensor)
        assertNull(SensorLink.NONE.lastDataMs)
    }
}
