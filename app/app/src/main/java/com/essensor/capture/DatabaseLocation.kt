package com.essensor.capture

import android.content.Context
import com.essensor.capture.settings.StoragePrefs
import com.essensor.capture.settings.isExternalStorageAvailable
import com.essensor.capture.settings.resolveDatabaseDir
import java.io.File

internal const val DB_FILE_NAME = "sleep_master.db"

/** Thin Android-coupled wrapper around the pure settings.isExternalStorageAvailable(List<File?>). */
fun isExternalStorageAvailable(context: Context): Boolean =
    isExternalStorageAvailable(context.getExternalFilesDirs(null).toList())

fun databaseFile(context: Context): File {
    val preferred = StoragePrefs.getStorageLocation(context)
    val externalDirs = context.getExternalFilesDirs(null).toList()
    val dir = resolveDatabaseDir(preferred, context.filesDir, externalDirs)
    return File(dir, DB_FILE_NAME)
}
