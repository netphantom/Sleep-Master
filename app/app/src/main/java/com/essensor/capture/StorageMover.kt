package com.essensor.capture

import android.content.Intent
import com.essensor.capture.settings.StorageLocation
import com.essensor.capture.settings.StoragePrefs
import com.essensor.capture.settings.isExternalStorageAvailable
import com.essensor.capture.settings.resolveDatabaseDir
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import android.content.Context
import java.io.File

/** Moves the database between internal storage and the SD card (Settings). */
object StorageMover {
    /**
     * Copies the DB file (+ -wal/-shm siblings) to [newLocation], deletes
     * the old copy, and persists the new preference. Never called during
     * onboarding (no DB exists yet there) -- only from Settings, where
     * data may already exist. Stops the sensor service and waits, through
     * [SleepStore], for every operation and the service's final work
     * before the file is closed and copied; the caller then restarts the
     * process, which opens the database in its new place. Returns false
     * (no changes made) if [newLocation] is
     * EXTERNAL but no removable volume is actually available, or if the
     * file copy fails.
     */
    suspend fun moveTo(context: Context, newLocation: StorageLocation): Boolean = withContext(Dispatchers.IO) {
        val app = context.applicationContext
        val externalDirs = app.getExternalFilesDirs(null).toList()
        if (newLocation == StorageLocation.EXTERNAL && !isExternalStorageAvailable(externalDirs)) {
            return@withContext false
        }
        val oldFile = databaseFile(app)
        val newDir = resolveDatabaseDir(newLocation, app.filesDir, externalDirs)
        val newFile = File(newDir, DB_FILE_NAME)
        if (oldFile.absolutePath == newFile.absolutePath) {
            StoragePrefs.setStorageLocation(app, newLocation)
            return@withContext true
        }
        // The service stops for real even while a screen keeps it bound:
        // its session is closed and staged as final work, which the
        // store waits for before it closes the database.
        withContext(Dispatchers.Main) { (app as SleepMasterApp).runningService?.shutdownForStorageMove() }
        app.stopService(Intent(app, SensorConnectionService::class.java))
        closeAfter({ (app as SleepMasterApp).finalWorkIdle() }, SleepStore.get(app))
        return@withContext copyOrReopen(
            copy = {
                listOf("", "-wal", "-shm").forEach { suffix ->
                    val src = File(oldFile.parentFile, oldFile.name + suffix)
                    if (src.exists()) {
                        src.copyTo(File(newFile.parentFile, newFile.name + suffix), overwrite = true)
                    }
                }
                // The new place is recorded before the old copy goes: a failure
                // here still finds the database where it was.
                StoragePrefs.setStorageLocation(app, newLocation)
                listOf("", "-wal", "-shm").forEach { suffix ->
                    File(oldFile.parentFile, oldFile.name + suffix).delete()
                }
            },
            reopen = { SleepStore.get(app).reopenAfterFailedMove() },
        )
    }

    /**
     * Runs [copy]; on any failure (I/O, a volume gone, a security refusal)
     * the file stays where it was and [reopen] opens the database there
     * again, so the app does not go on with it closed. A cancellation still
     * reopens, then propagates.
     */
    internal inline fun copyOrReopen(copy: () -> Unit, reopen: () -> Unit): Boolean = try {
        copy()
        true
    } catch (e: Exception) {
        reopen()
        if (e is CancellationException) throw e
        false
    }
}
