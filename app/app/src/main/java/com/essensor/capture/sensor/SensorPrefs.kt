package com.essensor.capture.sensor

import android.content.Context
import com.essensor.capture.sensor.driver.Advertisement
import com.essensor.capture.sensor.driver.SensorDrivers

/** The last sensor seen and when its last data arrived, so the UI can show it with the service stopped. */
object SensorPrefs {
    private const val FILE = "sensor"
    private const val NAME = "name"
    private const val DRIVER = "driver"
    private const val MODEL = "model"
    private const val ADDRESS = "address"
    private const val FIRMWARE = "firmware"
    private const val LAST_DATA = "lastDataMs"

    fun save(context: Context, sensor: SensorDescriptor, lastDataMs: Long?) {
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit()
            .putString(NAME, sensor.displayName)
            .putString(DRIVER, sensor.driverId)
            .putString(MODEL, sensor.model)
            .putString(ADDRESS, sensor.address)
            .putString(FIRMWARE, sensor.firmware)
            .apply { if (lastDataMs != null) putLong(LAST_DATA, lastDataMs) }
            .apply()
    }

    /** Forgets the saved sensor: the next search may pair any sensor a driver recognises. */
    fun clear(context: Context) {
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit().clear().apply()
    }

    /** The last known sensor as an idle link, or null if none was ever found. */
    fun lastKnown(context: Context): SensorLink? {
        val prefs = context.getSharedPreferences(FILE, Context.MODE_PRIVATE)
        val name = prefs.getString(NAME, null) ?: return null
        val address = prefs.getString(ADDRESS, null) ?: ""
        // The saved driver first; by name for what was saved before drivers had ids.
        val advert = Advertisement(name, address)
        val savedDriver = prefs.getString(DRIVER, null)?.let { SensorDrivers.byId(it) }
        val found = savedDriver?.recognise(advert) ?: SensorDrivers.recognise(advert)?.descriptor
        val sensor = found?.copy(
            address = prefs.getString(ADDRESS, null),
            firmware = prefs.getString(FIRMWARE, null),
        ) ?: return null
        val last = if (prefs.contains(LAST_DATA)) prefs.getLong(LAST_DATA, 0L) else null
        return SensorLink(LinkState.IDLE, sensor, last)
    }
}
