package com.essensor.capture

/**
 * Pure decision logic for "has too much time passed since the last BLE
 * frame arrived". Deliberately free of any Android framework dependency
 * (Handler, etc.) so it's testable with plain JUnit, same style as
 * ReconnectPolicy -- SensorConnectionService owns the actual timer
 * (Handler.postDelayed) and BLE calls, this class only answers
 * "is the sensor silent right now".
 */
class SilenceWatchdog(private val timeoutMs: Long) {

    private var lastFrameAtMs: Long = 0L

    /** Re-arms the clock, e.g. when a fresh connection attempt begins. */
    fun reset(nowMs: Long) {
        lastFrameAtMs = nowMs
    }

    /** Call whenever at least one valid BLE frame was received. */
    fun onFrameReceived(nowMs: Long) {
        lastFrameAtMs = nowMs
    }

    fun isSilent(nowMs: Long): Boolean = nowMs - lastFrameAtMs >= timeoutMs
}
