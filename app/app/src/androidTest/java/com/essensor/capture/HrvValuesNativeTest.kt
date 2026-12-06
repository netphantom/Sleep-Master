package com.essensor.capture

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.essensor.capture.staging.EPOCH_MS
import com.essensor.capture.staging.HRV_CENTRE_OFFSET_EPOCHS
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/** The app's copies of the core's lists and constants, checked against the real core. */
@RunWith(AndroidJUnit4::class)
class HrvValuesNativeTest {
    private fun column(field: String) = "hrv" + field.split('_').joinToString("") { it.replaceFirstChar(Char::uppercase) }

    @Test
    fun hrvColumnsFollowTheCoreFieldOrder() {
        val coreColumns = EssensorCoreBridge.nativeHrvFieldNames().map(::column)
        assertEquals(coreColumns, HrvValues.COLUMNS)
    }

    @Test
    fun computeHrvReturnsAvailablePlusEveryValue() {
        val handle = EssensorCoreBridge.create()
        try {
            val raw = EssensorCoreBridge.nativeComputeHrv(handle, 0L)
            assertEquals(1 + HrvValues.COLUMNS.size, raw.size)
        } finally {
            EssensorCoreBridge.destroy(handle)
        }
    }

    @Test
    fun stagingConstantsMatchTheCore() {
        val config = EssensorCoreBridge.coreConfig()
        assertEquals(config.epochSeconds * 1000, EPOCH_MS.toDouble(), 0.0)
        val windowEpochs = (config.hrvWindowSeconds / config.epochSeconds).toInt()
        assertEquals((windowEpochs - 1) / 2, HRV_CENTRE_OFFSET_EPOCHS)
    }
}
