package com.essensor.capture

import androidx.room.Entity
import androidx.room.PrimaryKey

/**
 * A detected sleep session boundary, written by SensorConnectionService
 * once SessionDetector confirms a candidate start/end window. [endMs] is
 * null while the session is ongoing; by construction of SessionDetector's
 * state machine, at most one row has a null endMs at a time.
 */
@Entity(tableName = "sleep_sessions")
data class SleepSession(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val startMs: Long,
    val endMs: Long?,
)
