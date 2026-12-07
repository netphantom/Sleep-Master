package com.essensor.capture.sensor

import androidx.annotation.StringRes

enum class LinkState { IDLE, SEARCHING, FOUND, CONNECTED, STOPPED }

/**
 * What the UI knows about a sensor. The UI never names a brand or a model
 * by itself: everything it shows comes from here, built by the sensor's
 * driver (see sensor/driver).
 */
data class SensorDescriptor(
    /** The [com.essensor.capture.sensor.driver.SensorDriver.id] that handles this sensor. */
    val driverId: String,
    val displayName: String,
    val model: String,
    val address: String?,
    val firmware: String?,
    @param:StringRes val placementRes: Int,
)

data class SensorLink(val state: LinkState, val sensor: SensorDescriptor?, val lastDataMs: Long?) {
    companion object {
        val NONE = SensorLink(LinkState.IDLE, null, null)
    }
}
