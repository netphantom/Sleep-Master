package com.essensor.capture.sensor

import androidx.annotation.StringRes
import com.essensor.capture.R

enum class LinkState { IDLE, SEARCHING, FOUND, CONNECTED, STOPPED }

/**
 * What the UI knows about a sensor. The UI never names a brand or a model
 * by itself: everything it shows comes from here, so another sensor only
 * needs its own descriptor.
 */
data class SensorDescriptor(
    val displayName: String,
    val model: String,
    val address: String?,
    val firmware: String?,
    @StringRes val placementRes: Int,
)

data class SensorLink(val state: LinkState, val sensor: SensorDescriptor?, val lastDataMs: Long?) {
    companion object {
        val NONE = SensorLink(LinkState.IDLE, null, null)
    }
}

/** The advertised-name prefix of the only sensor supported today; the one place in the code that knows it. */
const val ES_SENSOR_NAME_PREFIX = "ES-Sensor"

/** The descriptor of a scanned device, or null if it is not a supported sensor. */
fun descriptorForAdvertisedName(name: String, address: String): SensorDescriptor? =
    if (name.startsWith(ES_SENSOR_NAME_PREFIX)) {
        SensorDescriptor(displayName = name, model = ES_SENSOR_NAME_PREFIX, address = address, firmware = null, placementRes = R.string.sensor_placement_es)
    } else {
        null
    }
