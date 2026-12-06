package com.essensor.capture

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import com.essensor.capture.notes.PreSleepNote
import com.essensor.capture.notes.PreSleepNoteDao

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
                ).addMigrations(*ALL_MIGRATIONS.toTypedArray())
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
    }
}
