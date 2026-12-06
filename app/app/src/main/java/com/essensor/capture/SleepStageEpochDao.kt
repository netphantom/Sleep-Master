package com.essensor.capture

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import com.essensor.capture.nights.StageFingerprint
import kotlinx.coroutines.flow.Flow

@Dao
interface SleepStageEpochDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(epochs: List<SleepStageEpoch>)

    @Query("DELETE FROM sleep_stage_epochs WHERE epochStartMs BETWEEN :startMs AND :endMs")
    suspend fun deleteBetween(startMs: Long, endMs: Long)

    @Query("SELECT * FROM sleep_stage_epochs WHERE epochStartMs BETWEEN :startMs AND :endMs ORDER BY epochStartMs ASC")
    suspend fun getBetween(startMs: Long, endMs: Long): List<SleepStageEpoch>

    @Query("SELECT * FROM sleep_stage_epochs WHERE epochStartMs BETWEEN :startMs AND :endMs ORDER BY epochStartMs ASC")
    fun observeBetween(startMs: Long, endMs: Long): Flow<List<SleepStageEpoch>>

    /** A cheap summary of the stages in a range: changes whenever they are added or recomputed. */
    @Query("SELECT COUNT(*) AS count, COALESCE(SUM(stage), 0) AS stageSum, MAX(epochStartMs) AS lastMs FROM sleep_stage_epochs WHERE epochStartMs BETWEEN :startMs AND :endMs")
    suspend fun fingerprintBetween(startMs: Long, endMs: Long): StageFingerprint

    /** A session's stages are recomputed as a whole: what was there is dropped, atomically. */
    @Transaction
    suspend fun replaceBetween(startMs: Long, endMs: Long, epochs: List<SleepStageEpoch>) {
        deleteBetween(startMs, endMs)
        insertAll(epochs)
    }
}
