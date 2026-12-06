package com.essensor.capture.sensor.driver

import com.essensor.capture.sensor.SensorDescriptor
import com.essensor.capture.sensor.driver.es.EsSensorDriver

/** A scanned device a driver recognised. */
data class Recognised(val driver: SensorDriver, val descriptor: SensorDescriptor)

/** The supported sensors. The first driver that recognises a device handles it. */
object SensorDrivers {
    val all: List<SensorDriver> = listOf(EsSensorDriver)

    fun recognise(advert: Advertisement, drivers: List<SensorDriver> = all): Recognised? =
        drivers.firstNotNullOfOrNull { driver -> driver.recognise(advert)?.let { Recognised(driver, it) } }

    fun byId(id: String, drivers: List<SensorDriver> = all): SensorDriver? = drivers.firstOrNull { it.id == id }

    /**
     * The scan filters that find every registered sensor, or null when one of
     * them cannot be filtered: a filtered scan would miss it.
     */
    fun scanMatches(drivers: List<SensorDriver> = all): List<ScanMatch>? =
        drivers.map { it.scanMatch ?: return null }
}
