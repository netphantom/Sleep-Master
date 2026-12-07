package com.essensor.capture

import android.Manifest
import android.os.Build

/**
 * SDK-version-appropriate set of permissions SensorConnectionService needs
 * to scan for and connect to the sensor. Shared by the onboarding
 * permissions screen and the live screen's own Start button, so a user who
 * denied permissions during onboarding can still grant them later.
 */
object PermissionsUtil {
    fun required(): Array<String> {
        val perms = mutableListOf<String>()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            perms += Manifest.permission.BLUETOOTH_SCAN
            perms += Manifest.permission.BLUETOOTH_CONNECT
        } else {
            perms += Manifest.permission.ACCESS_FINE_LOCATION
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            perms += Manifest.permission.POST_NOTIFICATIONS
        }
        return perms.toTypedArray()
    }

    /**
     * The ones scanning and connecting need: [required] without the
     * notifications, which the foreground service runs without (its
     * notification is just hidden). Gates starting monitoring, so a user who
     * denied notifications is still recorded.
     */
    fun connection(): Array<String> =
        required().filter { it != Manifest.permission.POST_NOTIFICATIONS }.toTypedArray()
}
