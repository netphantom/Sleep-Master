package com.essensor.capture

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.util.Log
import androidx.core.content.ContextCompat
import com.essensor.capture.sensor.SensorPrefs

/**
 * Starts monitoring again after the phone restarts or the app is updated:
 * both stop the service, and nothing else would bring it back before the
 * user opens Notte, so a night would go unrecorded. Only with a saved sensor
 * and the permissions granted; the scan looks for that sensor alone, which
 * Android does not pause with the screen off. Bluetooth still off at boot is
 * fine: the silence watchdog waits while it is off, and the service scans
 * when it comes on. A screen asking for a connection widens the scan, in case
 * the saved sensor was replaced.
 */
class MonitoringRestartReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val permissionsGranted = PermissionsUtil.connection().all {
            context.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED
        }
        val sensorKnown = SensorPrefs.lastKnown(context)?.sensor?.address != null
        if (!shouldRestartMonitoring(intent.action, sensorKnown, permissionsGranted)) return
        val start = Intent(context, SensorConnectionService::class.java)
            .putExtra(SensorConnectionService.EXTRA_KNOWN_SENSOR_ONLY, true)
        try {
            ContextCompat.startForegroundService(context, start)
        } catch (e: IllegalStateException) {
            // The system refused a start from the background: Notte starts it when opened.
            Log.w(TAG, "monitoring not restarted after ${intent.action}", e)
        }
    }

    private companion object {
        const val TAG = "MonitoringRestart"
    }
}

/** The broadcasts after which monitoring is started again. */
val MONITORING_RESTART_ACTIONS = setOf(Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED)

fun shouldRestartMonitoring(action: String?, sensorKnown: Boolean, permissionsGranted: Boolean): Boolean =
    action in MONITORING_RESTART_ACTIONS && sensorKnown && permissionsGranted
