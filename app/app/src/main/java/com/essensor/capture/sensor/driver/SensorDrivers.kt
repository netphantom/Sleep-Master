package com.essensor.capture.sensor.driver

import com.essensor.capture.sensor.SensorDescriptor
import com.essensor.capture.sensor.driver.es.EsSensorDriver

/** A scanned device a driver recognised. */
data class Recognised(val driver: SensorDriver, val descriptor: SensorDescriptor)

/** The supported sensors. The first driver that recognises a device handles it. */
object SensorDrivers {
    val all: List<SensorDriver> = listOf(EsSensorDriver)

    fun recognise(advertisedName: String, address: String): Recognised? =
        all.firstNotNullOfOrNull { driver -> driver.recognise(advertisedName, address)?.let { Recognised(driver, it) } }

    fun byId(id: String): SensorDriver? = all.firstOrNull { it.id == id }
}
