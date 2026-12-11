package com.essensor.capture.recording

import com.essensor.capture.CoreReading
import com.essensor.capture.SleepEpochFeature
import com.essensor.capture.SleepEpochFeatureDao
import com.essensor.capture.SleepReading
import com.essensor.capture.SleepReadingDao

internal class CapturingReadingDao(private val failing: Boolean = false) : SleepReadingDao {
    val rows = mutableListOf<SleepReading>()
    override suspend fun insert(reading: SleepReading) {
        if (failing) error("disk full")
        rows += reading
    }
    override suspend fun getAll(): List<SleepReading> = error("not used")
    override suspend fun getBetween(startMs: Long, endMs: Long): List<SleepReading> = error("not used")
    override suspend fun lastPlausibleBetween(startMs: Long, endMs: Long): Long? = error("not used")
}

internal class CapturingFeatureDao : SleepEpochFeatureDao {
    val rows = mutableListOf<SleepEpochFeature>()
    override suspend fun insert(feature: SleepEpochFeature) { rows += feature }
    override suspend fun getBetween(startMs: Long, endMs: Long): List<SleepEpochFeature> = error("not used")
    override suspend fun countWithHrv(startMs: Long, endMs: Long): Int = error("not used")
    override suspend fun countBetween(startMs: Long, endMs: Long): Int = error("not used")
}

internal fun liveReading(bpm: Double = 58.0) = CoreReading(bpm, true, 13.0, true, false, 40.0, 0.0, 0.2, 0L)
