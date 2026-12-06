package com.essensor.capture.sensor

import com.essensor.capture.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SensorDescriptorTest {
    @Test
    fun `a known advertised name gives its descriptor`() {
        val d = descriptorForAdvertisedName("ES-Sensor_34FB1B", "98:7B:F3:34:FB:1B")!!
        assertEquals("ES-Sensor_34FB1B", d.displayName)
        assertEquals("98:7B:F3:34:FB:1B", d.address)
        assertNull(d.firmware)
        assertEquals(R.string.sensor_placement_es, d.placementRes)
    }

    @Test
    fun `an unknown device is not a sensor`() {
        assertNull(descriptorForAdvertisedName("Other", "00:11:22:33:44:55"))
    }

    @Test
    fun `a sensor never seen is idle with no sensor`() {
        assertEquals(LinkState.IDLE, SensorLink.NONE.state)
        assertNull(SensorLink.NONE.sensor)
        assertNull(SensorLink.NONE.lastDataMs)
    }
}
