package com.essensor.capture.history

import com.essensor.capture.SleepReading
import com.essensor.capture.SleepSession

/**
 * UI-only summary of a session for the history list -- never persisted.
 * Averages are computed only over readings where the corresponding
 * reliability flag is true; null when no reading in range is reliable
 * for that metric (rendered as "--" by HistoryScreen).
 */
data class SessionSummary(
    val id: Long,
    val startMs: Long,
    val endMs: Long?,
    val avgHeartRateBpm: Double?,
    val avgRespRateBpm: Double?,
) {
    companion object {
        fun from(session: SleepSession, readings: List<SleepReading>): SessionSummary {
            val reliableHr = readings.filter { it.heartRateReliable }.map { it.heartRateBpm }
            val reliableRr = readings.filter { it.respRateReliable }.map { it.respRateBpm }
            return SessionSummary(
                id = session.id,
                startMs = session.startMs,
                endMs = session.endMs,
                avgHeartRateBpm = if (reliableHr.isEmpty()) null else reliableHr.average(),
                avgRespRateBpm = if (reliableRr.isEmpty()) null else reliableRr.average(),
            )
        }
    }
}
