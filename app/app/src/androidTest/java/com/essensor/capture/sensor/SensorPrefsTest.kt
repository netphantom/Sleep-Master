package com.essensor.capture.sensor

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.essensor.capture.sensor.driver.Advertisement
import com.essensor.capture.sensor.driver.es.EsSensorDriver
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SensorPrefsTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val prefs get() = context.getSharedPreferences("sensor", Context.MODE_PRIVATE)
    private var saved: Map<String, *> = emptyMap<String, Any>()

    @Before
    fun keepRealPrefs() {
        saved = prefs.all.toMap()
        prefs.edit().clear().commit()
    }

    @After
    fun restoreRealPrefs() {
        val editor = prefs.edit().clear()
        for ((k, v) in saved) when (v) {
            is String -> editor.putString(k, v)
            is Long -> editor.putLong(k, v)
        }
        editor.commit()
    }

    @Test
    fun savedSensorComesBackWithItsDriver() {
        val sensor = EsSensorDriver.recognise(Advertisement("ES-Sensor_34FB1B", "98:7B:F3:34:FB:1B"))!!.copy(firmware = "1.2")
        SensorPrefs.save(context, sensor, lastDataMs = 1234L)
        assertEquals("es-sensor", prefs.getString("driver", null))
        val link = SensorPrefs.lastKnown(context)!!
        assertEquals(LinkState.IDLE, link.state)
        assertEquals(sensor, link.sensor)
        assertEquals(1234L, link.lastDataMs)
    }

    @Test
    fun sensorSavedBeforeDriverIdsIsFoundByName() {
        prefs.edit().putString("name", "ES-Sensor_34FB1B").putString("address", "98:7B:F3:34:FB:1B").commit()
        assertEquals("es-sensor", SensorPrefs.lastKnown(context)!!.sensor!!.driverId)
    }

    @Test
    fun nothingSavedIsNoSensor() {
        assertNull(SensorPrefs.lastKnown(context))
    }

    @Test
    fun clearForgetsTheSensor() {
        val sensor = EsSensorDriver.recognise(Advertisement("ES-Sensor_34FB1B", "98:7B:F3:34:FB:1B"))!!
        SensorPrefs.save(context, sensor, lastDataMs = 1234L)
        SensorPrefs.clear(context)
        assertNull(SensorPrefs.lastKnown(context))
        assertTrue(prefs.all.isEmpty())
    }
}
