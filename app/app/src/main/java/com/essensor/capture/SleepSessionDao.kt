package com.essensor.capture

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query

@Dao
interface SleepSessionDao {
    @Insert
    suspend fun insert(session: SleepSession): Long

    @Query("UPDATE sleep_sessions SET endMs = :endMs WHERE id = :id")
    suspend fun close(id: Long, endMs: Long)

    @Query("SELECT * FROM sleep_sessions ORDER BY startMs ASC")
    suspend fun getAll(): List<SleepSession>

    /** The newest open session; older open rows are orphans OrphanSessionRecovery closes. */
    @Query("SELECT * FROM sleep_sessions WHERE endMs IS NULL ORDER BY startMs DESC LIMIT 1")
    suspend fun getOngoing(): SleepSession?

    @Query("SELECT * FROM sleep_sessions WHERE endMs IS NULL")
    suspend fun getAllOngoing(): List<SleepSession>

    @Query("SELECT * FROM sleep_sessions WHERE endMs IS NOT NULL ORDER BY startMs DESC LIMIT 1")
    suspend fun getLastCompleted(): SleepSession?

    @Query("SELECT * FROM sleep_sessions WHERE id = :id")
    suspend fun getById(id: Long): SleepSession?

    @Query("SELECT * FROM sleep_sessions WHERE startMs >= :cutoffMs ORDER BY startMs ASC")
    suspend fun getSince(cutoffMs: Long): List<SleepSession>
}
