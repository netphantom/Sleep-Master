package com.essensor.capture

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.essensor.capture.settings.StorageLocation
import com.essensor.capture.settings.StoragePrefs
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class StorageMigrationTest {

    private val context get() = ApplicationProvider.getApplicationContext<android.content.Context>()

    @Before
    fun resetState() {
        context.getSharedPreferences("storage", android.content.Context.MODE_PRIVATE)
            .edit()
            .clear()
            .apply()
        databaseFile(context).let { if (it.exists()) it.delete() }
    }

    @After
    fun cleanUp() {
        // A successful move leaves the process-wide store closed for the
        // restart that follows in the app; tests run on in this process.
        SleepStore.get(context).reopenAfterFailedMove()
        // Best-effort: leave both possible locations clean for the next test.
        val externalDirs = context.getExternalFilesDirs(null).toList()
        listOf(context.filesDir, externalDirs.getOrNull(1)).filterNotNull().forEach { dir ->
            File(dir, "sleep_master.db").delete()
        }
        context.getSharedPreferences("storage", android.content.Context.MODE_PRIVATE)
            .edit()
            .clear()
            .apply()
    }

    @Test
    fun migratingToExternalMovesTheFileAndPersistsThePreference() {
        // This device has a real secondary storage volume (see plan's Global
        // Constraints) -- skip gracefully if that's ever not true, rather
        // than failing on an environment this test doesn't support.
        val externalAvailable = isExternalStorageAvailable(context)
        if (!externalAvailable) return

        val internalFile = databaseFile(context)
        internalFile.parentFile?.mkdirs()
        internalFile.writeText("fake-db-contents")

        val migrated = runBlocking { SleepDatabase.migrateTo(context, StorageLocation.EXTERNAL) }

        assertTrue(migrated)
        assertEquals(StorageLocation.EXTERNAL, StoragePrefs.getStorageLocation(context))
        assertFalse("old internal file should be gone", internalFile.exists())
        val newFile = databaseFile(context)
        assertTrue("new external file should exist", newFile.exists())
        assertEquals("fake-db-contents", newFile.readText())
    }

    @Test
    fun migratingToTheCurrentLocationIsANoOpThatStillSucceeds() = runBlocking {
        // Exercises migrateTo's early-return branch (oldFile == newFile):
        // already Internal, "migrating" to Internal again shouldn't touch any
        // file, shouldn't stop the service, and should still report success.
        // The genuine "no volume available" case is already covered as pure
        // logic in StorageLocationResolverTest (isExternalStorageAvailable
        // returns false for an empty/single-entry list) -- re-simulating that
        // here would require faking Context.getExternalFilesDirs, which this
        // instrumented test intentionally doesn't do; it exercises the real
        // Android integration instead, and this device always reports a real
        // second volume (see plan's Global Constraints), so a "not available"
        // branch can't be reached from here honestly.
        assertEquals(StorageLocation.INTERNAL, StoragePrefs.getStorageLocation(context))

        val migrated = SleepDatabase.migrateTo(context, StorageLocation.INTERNAL)

        assertTrue(migrated)
        assertEquals(StorageLocation.INTERNAL, StoragePrefs.getStorageLocation(context))
    }
}
