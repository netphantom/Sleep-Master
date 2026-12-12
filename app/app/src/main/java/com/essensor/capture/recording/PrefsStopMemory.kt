package com.essensor.capture.recording

import android.content.Context
import androidx.core.content.edit

/** [StopMemory] in the app's preferences. */
class PrefsStopMemory(context: Context) : StopMemory {
    private val prefs = context.getSharedPreferences("session", Context.MODE_PRIVATE)

    override fun load(): Long? = prefs.getLong(KEY, -1L).takeIf { it >= 0 }

    override fun save(stoppedAtMs: Long?) = prefs.edit { if (stoppedAtMs == null) remove(KEY) else putLong(KEY, stoppedAtMs) }

    private companion object {
        const val KEY = "user_stop_ms"
    }
}
