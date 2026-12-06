package com.essensor.capture.home

/**
 * Pure decision logic for which state the Night banner should
 * render. Deliberately free of any Android framework dependency
 * (Context, BluetoothAdapter, etc.) so it's testable with plain JUnit --
 * NightViewModel owns the actual permission/Bluetooth checks and calls
 * this with the two booleans it already computed.
 */
sealed class ConnectionCardState {
    data object PermissionMissing : ConnectionCardState()
    data object BluetoothOff : ConnectionCardState()
    data object Active : ConnectionCardState()
}

fun computeConnectionCardState(permissionsGranted: Boolean, bluetoothEnabled: Boolean): ConnectionCardState = when {
    !permissionsGranted -> ConnectionCardState.PermissionMissing
    !bluetoothEnabled -> ConnectionCardState.BluetoothOff
    else -> ConnectionCardState.Active
}
