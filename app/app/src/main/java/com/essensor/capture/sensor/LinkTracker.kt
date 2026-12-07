package com.essensor.capture.sensor

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * The sensor and the state of the link, for the UI, and its persistence in
 * [SensorPrefs]: saved at most every [saveIntervalMs] while data flows,
 * at once on a change of sensor, firmware or link.
 */
class LinkTracker(private val context: Context, private val saveIntervalMs: Long) {
    private val _link = MutableStateFlow(SensorPrefs.lastKnown(context) ?: SensorLink.NONE)
    val link: StateFlow<SensorLink> = _link.asStateFlow()
    private var lastSaveMs = 0L

    fun setState(state: LinkState) {
        _link.value = _link.value.copy(state = state)
    }

    /** Forgets the sensor, here and in [SensorPrefs], while a new one is searched for. */
    fun forget() {
        _link.value = SensorLink(LinkState.SEARCHING, null, null)
        SensorPrefs.clear(context)
    }

    /** A sensor seen in the scan: keeps the firmware already read for the same device. */
    fun found(found: SensorDescriptor, nowMs: Long) {
        val previous = _link.value.sensor
        val sensor = if (previous != null && previous.address == found.address) found.copy(firmware = previous.firmware) else found
        _link.value = SensorLink(LinkState.FOUND, sensor, _link.value.lastDataMs)
        save(nowMs, force = true)
    }

    fun firmware(version: String, nowMs: Long) {
        val sensor = _link.value.sensor ?: return
        _link.value = _link.value.copy(sensor = sensor.copy(firmware = version))
        save(nowMs, force = true)
    }

    /** Data arrived at [timestampMs]; true when the UI-facing state moved (at most once a second). */
    fun data(timestampMs: Long): Boolean {
        val previous = _link.value
        if (previous.state == LinkState.CONNECTED && timestampMs - (previous.lastDataMs ?: 0L) < 1_000L) return false
        _link.value = previous.copy(state = LinkState.CONNECTED, lastDataMs = timestampMs)
        save(timestampMs)
        return true
    }

    fun dropped(nowMs: Long) {
        setState(LinkState.STOPPED)
        save(nowMs, force = true)
    }

    private fun save(nowMs: Long, force: Boolean = false) {
        val current = _link.value
        val sensor = current.sensor ?: return
        if (!force && nowMs - lastSaveMs < saveIntervalMs) return
        lastSaveMs = nowMs
        SensorPrefs.save(context, sensor, current.lastDataMs)
    }
}
