package com.essensor.capture.notes

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query

@Dao
interface PreSleepNoteDao {
    @Query("SELECT * FROM pre_sleep_notes WHERE epochDay = :epochDay")
    suspend fun getByDay(epochDay: Long): PreSleepNote?

    @Query("SELECT * FROM pre_sleep_notes")
    suspend fun getAll(): List<PreSleepNote>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(note: PreSleepNote)
}
