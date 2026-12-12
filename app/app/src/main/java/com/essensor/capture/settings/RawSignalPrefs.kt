package com.essensor.capture.settings

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import java.io.File

private const val PREFS_NAME = "settings"
private const val KEY_RAW_SIGNAL = "raw_signal_recording"

/**
 * The raw-signal recording switch (every BLE notification, for offline
 * analysis), off by default: it takes about 3 MB an hour.
 */
object RawSignalPrefs {
    fun isEnabled(context: Context): Boolean = prefs(context).getBoolean(KEY_RAW_SIGNAL, false)

    fun setEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit { putBoolean(KEY_RAW_SIGNAL, enabled) }
    }

    /** Calls [onChange] with the new value whenever the switch changes; keep the returned listener to unregister it. */
    fun listen(context: Context, onChange: (Boolean) -> Unit): SharedPreferences.OnSharedPreferenceChangeListener {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { p, key ->
            if (key == KEY_RAW_SIGNAL) onChange(p.getBoolean(KEY_RAW_SIGNAL, false))
        }
        prefs(context).registerOnSharedPreferenceChangeListener(listener)
        return listener
    }

    fun unlisten(context: Context, listener: SharedPreferences.OnSharedPreferenceChangeListener) {
        prefs(context).unregisterOnSharedPreferenceChangeListener(listener)
    }

    /** Where the recordings go: readable with a plain adb pull. */
    fun dir(context: Context): File = File(context.getExternalFilesDir(null) ?: context.filesDir, "raw")

    fun sizeBytes(context: Context): Long = dir(context).listFiles().orEmpty().sumOf { it.length() }

    fun deleteAll(context: Context) {
        dir(context).listFiles().orEmpty().forEach { it.delete() }
    }

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
}
