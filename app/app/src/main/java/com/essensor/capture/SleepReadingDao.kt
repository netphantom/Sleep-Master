package com.essensor.capture

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query

@Dao
interface SleepReadingDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(reading: SleepReading)

    @Query("SELECT * FROM sleep_readings ORDER BY timestampMs ASC")
    suspend fun getAll(): List<SleepReading>

    @Query("SELECT * FROM sleep_readings WHERE timestampMs BETWEEN :startMs AND :endMs ORDER BY timestampMs ASC")
    suspend fun getBetween(startMs: Long, endMs: Long): List<SleepReading>

    /** Last reading SessionDetector counts as plausible (HR or RR reliable), within [startMs, endMs]. */
    @Query("SELECT MAX(timestampMs) FROM sleep_readings WHERE timestampMs BETWEEN :startMs AND :endMs AND (heartRateReliable = 1 OR respRateReliable = 1)")
    suspend fun lastPlausibleBetween(startMs: Long, endMs: Long): Long?
}
