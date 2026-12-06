package com.essensor.capture.sensor

import android.content.Context
import com.essensor.capture.sensor.driver.SensorDrivers

/** The last sensor seen and when its last data arrived, so the UI can show it with the service stopped. */
object SensorPrefs {
    private const val FILE = "sensor"
    private const val NAME = "name"
    private const val MODEL = "model"
    private const val ADDRESS = "address"
    private const val FIRMWARE = "firmware"
    private const val LAST_DATA = "lastDataMs"

    fun save(context: Context, sensor: SensorDescriptor, lastDataMs: Long?) {
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit()
            .putString(NAME, sensor.displayName)
            .putString(MODEL, sensor.model)
            .putString(ADDRESS, sensor.address)
            .putString(FIRMWARE, sensor.firmware)
            .apply { if (lastDataMs != null) putLong(LAST_DATA, lastDataMs) }
            .apply()
    }

    /** The last known sensor as an idle link, or null if none was ever found. */
    fun lastKnown(context: Context): SensorLink? {
        val prefs = context.getSharedPreferences(FILE, Context.MODE_PRIVATE)
        val name = prefs.getString(NAME, null) ?: return null
        val address = prefs.getString(ADDRESS, null) ?: ""
        val sensor = SensorDrivers.recognise(name, address)?.descriptor?.copy(
            address = prefs.getString(ADDRESS, null),
            firmware = prefs.getString(FIRMWARE, null),
        ) ?: return null
        val last = if (prefs.contains(LAST_DATA)) prefs.getLong(LAST_DATA, 0L) else null
        return SensorLink(LinkState.IDLE, sensor, last)
    }
}
