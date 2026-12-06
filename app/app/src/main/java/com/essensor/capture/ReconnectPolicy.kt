package com.essensor.capture

/**
 * Pure decision logic for when the persistent connection service should
 * try to reconnect. Deliberately free of any Android framework
 * dependency (Handler, BluetoothAdapter, etc.) so it's testable with
 * plain JUnit -- the caller (SensorConnectionService) owns the actual
 * timer and BLE calls, this class only answers "should you retry now".
 */
class ReconnectPolicy(private val retryDelayMs: Long = 2500L) {

    private var bluetoothOn = true
    private var explicitlyStopped = true // no connection requested yet
    private var awaitingRetry = false

    /** User (or auto-reconnect-to-last-device) asked to connect. */
    fun onExplicitConnectRequested() {
        explicitlyStopped = false
        awaitingRetry = false
    }

    /** User explicitly asked to disconnect: no auto-retry until asked again. */
    fun onExplicitDisconnectRequested() {
        explicitlyStopped = true
        awaitingRetry = false
    }

    /** The GATT link dropped without the user asking for it. */
    fun onUnexpectedDisconnect() {
        if (!explicitlyStopped) {
            awaitingRetry = true
        }
    }

    fun onBluetoothOff() {
        bluetoothOn = false
    }

    fun onBluetoothOn() {
        bluetoothOn = true
    }

    /** Whether a reconnect attempt should happen right now. */
    fun shouldRetryNow(): Boolean = awaitingRetry && bluetoothOn && !explicitlyStopped

    /** Call after actually attempting the retry (successful or not). */
    fun retryConsumed() {
        awaitingRetry = false
    }

    fun nextRetryDelayMs(): Long = retryDelayMs
}
