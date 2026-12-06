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
import java.util.UUID

class SensorDriversTest {
    @Test
    fun `a known advertised name gives its driver and descriptor`() {
        val found = SensorDrivers.recognise(Advertisement("ES-Sensor_34FB1B", "98:7B:F3:34:FB:1B"))!!
        assertSame(EsSensorDriver, found.driver)
        val d = found.descriptor
        assertEquals("es-sensor", d.driverId)
        assertEquals("ES-Sensor_34FB1B", d.displayName)
        assertEquals("ES-Sensor", d.model)
        assertEquals("98:7B:F3:34:FB:1B", d.address)
        assertNull(d.firmware)
        assertEquals(R.string.sensor_placement_es, d.placementRes)
    }

    @Test
    fun `an unknown device is not a sensor`() {
        assertNull(SensorDrivers.recognise(Advertisement("Other", "00:11:22:33:44:55")))
        assertNull(SensorDrivers.recognise(Advertisement(null, "00:11:22:33:44:55")))
    }

    @Test
    fun `drivers are found by their id, which is unique`() {
        assertSame(EsSensorDriver, SensorDrivers.byId("es-sensor"))
        assertNull(SensorDrivers.byId("nope"))
        assertEquals(SensorDrivers.all.size, SensorDrivers.all.map { it.id }.toSet().size)
    }

    @Test
    fun `every driver sends a format the core accepts`() {
        assertTrue(SensorDrivers.all.all { it.signalFormat in CORE_SIGNAL_FORMATS })
    }

    @Test
    fun `the ES-Sensor cannot be filtered, so the scan stays unfiltered`() {
        assertNull(EsSensorDriver.scanMatch)
        assertNull(SensorDrivers.scanMatches())
    }

    @Test
    fun `filters are used only when every driver has one`() {
        val service = UUID.fromString("0000abcd-0000-1000-8000-00805f9b34fb")
        val a = FakeDriver("a", ScanMatch(serviceUuid = service))
        val b = FakeDriver("b", ScanMatch(manufacturerId = 0x0059))
        assertEquals(listOf(ScanMatch(serviceUuid = service), ScanMatch(manufacturerId = 0x0059)), SensorDrivers.scanMatches(listOf(a, b)))
        assertNull(SensorDrivers.scanMatches(listOf(a, FakeDriver("c", null))))
    }

    @Test
    fun `the first driver that recognises a device wins`() {
        val a = FakeDriver("a", null)
        val b = FakeDriver("b", null)
        assertEquals("a", SensorDrivers.recognise(Advertisement("x", "addr"), listOf(a, b))!!.driver.id)
        assertSame(b, SensorDrivers.byId("b", listOf(a, b)))
    }

    @Test(expected = IllegalArgumentException::class)
    fun `a scan match must match something`() {
        ScanMatch()
    }

    @Test
    fun `advertised manufacturer data is copied in and out`() {
        val bytes = byteArrayOf(1, 2)
        val advert = Advertisement("x", "addr", manufacturerData = mapOf(0x0059 to bytes))
        bytes[0] = 9
        advert.manufacturerData(0x0059)!![1] = 9
        assertEquals(listOf<Byte>(1, 2), advert.manufacturerData(0x0059)!!.toList())
        assertNull(advert.manufacturerData(1))
    }

    @Test
    fun `a sensor never seen is idle with no sensor`() {
        assertEquals(LinkState.IDLE, SensorLink.NONE.state)
        assertNull(SensorLink.NONE.sensor)
        assertNull(SensorLink.NONE.lastDataMs)
    }
}

private class FakeDriver(override val id: String, override val scanMatch: ScanMatch?) : SensorDriver {
    override fun recognise(advert: Advertisement) =
        com.essensor.capture.sensor.SensorDescriptor(id, advert.name ?: "", id, advert.address, null, 0)
    override val gatt = GattProfile(GattChar(UUID.randomUUID(), UUID.randomUUID()))
    override fun newDecoder(): FrameDecoder = object : FrameDecoder {
        override fun feed(chunk: ByteArray) = emptyList<SensorFrame>()
    }
    override val signalFormat = SignalFormat.ES_PIEZO_90
}
