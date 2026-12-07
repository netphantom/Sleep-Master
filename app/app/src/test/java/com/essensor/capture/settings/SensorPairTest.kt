package com.essensor.capture.settings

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
}
