package com.essensor.capture

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.os.Build
import androidx.core.app.NotificationCompat

/**
 * The foreground service's ongoing notification: the connection status and,
 * when reliable, the heart rate. [reading] gives the current reading.
 */
class ConnectionNotification(private val context: Context, private val reading: () -> CoreReading) {
    var status: String = "Idle"
        private set

    private val manager get() = context.getSystemService(NotificationManager::class.java)

    fun createChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            manager?.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_ID,
                    context.getString(R.string.notification_channel_name),
                    NotificationManager.IMPORTANCE_LOW,
                ),
            )
        }
    }

    /** Shows [text] as the new status. */
    fun update(text: String) {
        status = text
        manager?.notify(ID, build())
    }

    fun build(): Notification {
        val current = reading()
        val hrText = if (current.heartRateReliable) {
            context.getString(R.string.notification_hr_suffix, current.heartRateBpm.toInt())
        } else {
            ""
        }
        return NotificationCompat.Builder(context, CHANNEL_ID)
            .setContentTitle(context.getString(R.string.notification_title))
            .setContentText(status + hrText)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
    }

    companion object {
        const val ID = 1
        private const val CHANNEL_ID = "sensor_connection"
    }
}
