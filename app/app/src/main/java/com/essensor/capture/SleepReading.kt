package com.essensor.capture

import androidx.room.Entity
import androidx.room.PrimaryKey

/**
 * One unconditional snapshot of [CoreReading], taken every ~60s by
 * [SensorConnectionService] for as long as the service is running --
 * written regardless of reliability/movement state. Deliberately not
 * filtered or gated: a future session/spurious-detection layer (not
 * built yet) needs the complete raw history, false starts included, to
 * have any chance of learning to tell them apart. See this project's
 * memory notes on session detection design for the reasoning.
 */
@Entity(tableName = "sleep_readings")
data class SleepReading(
    @PrimaryKey val timestampMs: Long,
    val heartRateBpm: Double,
    val heartRateReliable: Boolean,
    val respRateBpm: Double,
    val respRateReliable: Boolean,
    val movementActive: Boolean,
)
