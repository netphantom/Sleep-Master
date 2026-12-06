package com.essensor.capture.settings

import android.content.Context

enum class StorageLocation { INTERNAL, EXTERNAL }

private const val PREFS_NAME = "storage"
private const val KEY_STORAGE_LOCATION = "storage_location"

object StoragePrefs {
    fun getStorageLocation(context: Context): StorageLocation =
        runCatching {
            StorageLocation.valueOf(prefs(context).getString(KEY_STORAGE_LOCATION, StorageLocation.INTERNAL.name)!!)
        }.getOrDefault(StorageLocation.INTERNAL)

    fun setStorageLocation(context: Context, location: StorageLocation) {
        prefs(context).edit().putString(KEY_STORAGE_LOCATION, location.name).apply()
    }

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
}
