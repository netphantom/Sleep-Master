package com.essensor.capture

import android.bluetooth.BluetoothManager
import android.content.Context

/** Whether Bluetooth is on, through BluetoothManager (BluetoothAdapter.getDefaultAdapter is deprecated). */
fun Context.isBluetoothOn(): Boolean =
    getSystemService(BluetoothManager::class.java)?.adapter?.isEnabled == true
