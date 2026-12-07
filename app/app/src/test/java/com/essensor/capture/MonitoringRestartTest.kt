package com.essensor.capture

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MonitoringRestartTest {
    private val boot = "android.intent.action.BOOT_COMPLETED"
    private val updated = "android.intent.action.MY_PACKAGE_REPLACED"

    @Test
    fun `restarts after a reboot or an update with a saved sensor and the permissions`() {
        assertTrue(shouldRestartMonitoring(boot, sensorKnown = true, permissionsGranted = true))
        assertTrue(shouldRestartMonitoring(updated, sensorKnown = true, permissionsGranted = true))
    }

    @Test
    fun `does not restart without a saved sensor, without the permissions, or for another action`() {
        assertFalse(shouldRestartMonitoring(boot, sensorKnown = false, permissionsGranted = true))
        assertFalse(shouldRestartMonitoring(boot, sensorKnown = true, permissionsGranted = false))
        assertFalse(shouldRestartMonitoring("android.intent.action.SCREEN_ON", sensorKnown = true, permissionsGranted = true))
        assertFalse(shouldRestartMonitoring(null, sensorKnown = true, permissionsGranted = true))
    }
}
