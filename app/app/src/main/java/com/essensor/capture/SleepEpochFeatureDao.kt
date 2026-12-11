package com.essensor.capture

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query

@Dao
interface SleepEpochFeatureDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(feature: SleepEpochFeature)

    @Query("SELECT * FROM sleep_epoch_features WHERE epochStartMs BETWEEN :startMs AND :endMs ORDER BY epochStartMs ASC")
    suspend fun getBetween(startMs: Long, endMs: Long): List<SleepEpochFeature>

    @Query("SELECT COUNT(*) FROM sleep_epoch_features WHERE epochStartMs BETWEEN :startMs AND :endMs")
    suspend fun countBetween(startMs: Long, endMs: Long): Int

    @Query("SELECT COUNT(*) FROM sleep_epoch_features WHERE hrvAvailable = 1 AND epochStartMs BETWEEN :startMs AND :endMs")
    suspend fun countWithHrv(startMs: Long, endMs: Long): Int
}
