package com.essensor.capture

import android.content.Context
import android.content.Intent
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.essensor.capture.notes.PreSleepNote
import com.essensor.capture.notes.PreSleepNoteDao
import com.essensor.capture.settings.StorageLocation
import com.essensor.capture.settings.StoragePrefs
import com.essensor.capture.settings.isExternalStorageAvailable
import com.essensor.capture.settings.resolveDatabaseDir
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import kotlinx.coroutines.CancellationException

val MIGRATION_2_3 = object : Migration(2, 3) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            """CREATE TABLE IF NOT EXISTS `pre_sleep_notes` (
                `epochDay` INTEGER NOT NULL PRIMARY KEY,
                `caffeine` INTEGER NOT NULL DEFAULT 0,
                `alcohol` INTEGER NOT NULL DEFAULT 0,
                `exercise` INTEGER NOT NULL DEFAULT 0,
                `screenTime` INTEGER NOT NULL DEFAULT 0,
                `stress` INTEGER NOT NULL DEFAULT 0)""",
        )
    }
}

val MIGRATION_3_4 = object : Migration(3, 4) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            """CREATE TABLE IF NOT EXISTS `sleep_epoch_features` (
                `epochStartMs` INTEGER NOT NULL PRIMARY KEY,
                `heartRateBpmMean` REAL NOT NULL,
                `heartRateVariabilityMsMean` REAL NOT NULL,
                `heartRateReliableFraction` REAL NOT NULL,
                `respRateBpmMean` REAL NOT NULL,
                `respRateVariabilityMsMean` REAL NOT NULL,
                `respRateReliableFraction` REAL NOT NULL,
                `movementIntensityPeak` REAL NOT NULL,
                `subSampleCount` INTEGER NOT NULL)""",
        )
    }
}

val MIGRATION_4_5 = object : Migration(4, 5) {
    override fun migrate(db: SupportSQLiteDatabase) {
        // Additive: sessions already recorded stay, with HRV at NULL. For them
        // the 4-class hypnogram is not available; the 2-state one stands on
        // the 8 columns they already have.
        db.execSQL("ALTER TABLE `sleep_epoch_features` ADD COLUMN `hrvAvailable` INTEGER NOT NULL DEFAULT 0")
        for (column in listOf(
            "hrvHrMean", "hrvHrStd", "hrvSdnnMs", "hrvRmssdMs", "hrvPnn50",
            "hrvIbiP10Ms", "hrvIbiP90Ms", "hrvIbiRangeMs",
            "hrvWvVlfEnergy", "hrvWvVlfCv", "hrvWvLfEnergy", "hrvWvLfCv",
            "hrvWvHfEnergy", "hrvWvHfCv",
            "hrvWvLfhfLogMedian", "hrvWvLfhfLogStd", "hrvWvLfhfLogDrift",
            "hrvRespRateMean", "hrvRespRateStdMs", "hrvBeatCoverage",
        )) {
            db.execSQL("ALTER TABLE `sleep_epoch_features` ADD COLUMN `$column` REAL")
        }
    }
}

val MIGRATION_5_6 = object : Migration(5, 6) {
    override fun migrate(db: SupportSQLiteDatabase) {
        // Additive: a new table, empty until the stage engine first runs.
        db.execSQL(
            """CREATE TABLE IF NOT EXISTS `sleep_stage_epochs` (
                `epochStartMs` INTEGER NOT NULL,
                `stage` INTEGER NOT NULL,
                `pWake` REAL NOT NULL,
                `pLight` REAL NOT NULL,
                `pDeep` REAL NOT NULL,
                `pRem` REAL NOT NULL,
                `modelVersion` TEXT NOT NULL,
                PRIMARY KEY(`epochStartMs`))""",
        )
    }
}

private const val DB_FILE_NAME = "sleep_master.db"

/** Thin Android-coupled wrapper around the pure settings.isExternalStorageAvailable(List<File?>). */
fun isExternalStorageAvailable(context: Context): Boolean =
    isExternalStorageAvailable(context.getExternalFilesDirs(null).toList())

fun databaseFile(context: Context): File {
    val preferred = StoragePrefs.getStorageLocation(context)
    val externalDirs = context.getExternalFilesDirs(null).toList()
    val dir = resolveDatabaseDir(preferred, context.filesDir, externalDirs)
    return File(dir, DB_FILE_NAME)
}

@Database(entities = [SleepReading::class, SleepSession::class, PreSleepNote::class, SleepEpochFeature::class, SleepStageEpoch::class], version = 6, exportSchema = true)
abstract class SleepDatabase : RoomDatabase(), SleepDaos {
    abstract override fun sleepReadingDao(): SleepReadingDao
    abstract override fun sleepSessionDao(): SleepSessionDao
    abstract override fun preSleepNoteDao(): PreSleepNoteDao
    abstract override fun sleepEpochFeatureDao(): SleepEpochFeatureDao
    abstract override fun sleepStageEpochDao(): SleepStageEpochDao

    companion object {
        @Volatile
        private var instance: SleepDatabase? = null

        fun getInstance(context: Context): SleepDatabase {
            return instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    SleepDatabase::class.java,
                    databaseFile(context.applicationContext).absolutePath,
                ).addMigrations(MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6)
                    // Only v1 (no 1->2 migration was ever written) may be wiped: a
                    // migration missing for a later version must fail loudly, not
                    // silently delete every night recorded so far.
                    .fallbackToDestructiveMigrationFrom(dropAllTables = false, 1)
                    .build().also { instance = it }
            }
        }

        /** Closes the open instance; only [SleepStore] calls it. */
        fun closeInstance() = synchronized(this) {
            instance?.close()
            instance = null
        }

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
        suspend fun migrateTo(context: Context, newLocation: StorageLocation): Boolean = withContext(Dispatchers.IO) {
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
            return@withContext try {
                listOf("", "-wal", "-shm").forEach { suffix ->
                    val src = File(oldFile.parentFile, oldFile.name + suffix)
                    if (src.exists()) {
                        src.copyTo(File(newFile.parentFile, newFile.name + suffix), overwrite = true)
                    }
                }
                listOf("", "-wal", "-shm").forEach { suffix ->
                    File(oldFile.parentFile, oldFile.name + suffix).delete()
                }
                StoragePrefs.setStorageLocation(app, newLocation)
                true
            } catch (e: Exception) {
                // Any failure (I/O, a volume gone): the file stays where it was.
                SleepStore.get(app).reopenAfterFailedMove()
                if (e is CancellationException) throw e
                false
            }
        }
    }
}
