package com.essensor.capture.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SensorPairTest {
    @Test
    fun `sends once permission is granted and no night is running`() =
        assertTrue(shouldSendPair(alreadySent = false, bluetoothGranted = true, sessionOngoing = false))

    @Test
    fun `never twice`() =
        assertFalse(shouldSendPair(alreadySent = true, bluetoothGranted = true, sessionOngoing = false))

    @Test
    fun `not without the Bluetooth permission`() =
        assertFalse(shouldSendPair(alreadySent = false, bluetoothGranted = false, sessionOngoing = false))

    @Test
    fun `not during a night being recorded`() =
        assertFalse(shouldSendPair(alreadySent = false, bluetoothGranted = true, sessionOngoing = true))

    @Test
    fun `pair without a sensor, change with one`() {
        assertEquals(PairButton.PAIR, pairButton(sessionOngoing = false, sensorSaved = false))
        assertEquals(PairButton.CHANGE, pairButton(sessionOngoing = false, sensorSaved = true))
    }

    @Test
    fun `disabled during a night either way`() {
        assertEquals(PairButton.DISABLED_DURING_NIGHT, pairButton(sessionOngoing = true, sensorSaved = true))
        assertEquals(PairButton.DISABLED_DURING_NIGHT, pairButton(sessionOngoing = true, sensorSaved = false))
    }
}
