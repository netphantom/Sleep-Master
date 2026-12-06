package com.essensor.capture.home

import org.junit.Assert.assertEquals
import org.junit.Test

class ConnectionCardStateTest {

    @Test
    fun `missing permission takes priority over bluetooth state`() {
        assertEquals(
            ConnectionCardState.PermissionMissing,
            computeConnectionCardState(permissionsGranted = false, bluetoothEnabled = false),
        )
        assertEquals(
            ConnectionCardState.PermissionMissing,
            computeConnectionCardState(permissionsGranted = false, bluetoothEnabled = true),
        )
    }

    @Test
    fun `bluetooth off with permission granted`() {
        assertEquals(
            ConnectionCardState.BluetoothOff,
            computeConnectionCardState(permissionsGranted = true, bluetoothEnabled = false),
        )
    }

    @Test
    fun `active when permission granted and bluetooth on`() {
        assertEquals(
            ConnectionCardState.Active,
            computeConnectionCardState(permissionsGranted = true, bluetoothEnabled = true),
        )
    }
}
