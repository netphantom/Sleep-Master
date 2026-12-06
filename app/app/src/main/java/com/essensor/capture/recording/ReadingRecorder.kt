package com.essensor.capture.recording

import com.essensor.capture.CoreReading
import com.essensor.capture.SleepDb
import com.essensor.capture.SleepReading
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * The 60 s snapshot into sleep_readings, unconditional: see SleepReading's
 * doc comment for why it must not be gated on the connection. The snapshot
 * goes to [onReading] (the session keeper) even if its write fails.
 */
class ReadingRecorder(
    private val db: SleepDb,
    private val scope: CoroutineScope,
    private val clock: () -> Long,
    private val current: (nowMs: Long) -> CoreReading,
    private val onReading: (SleepReading) -> Unit,
) {
    fun record() {
        val nowMs = clock()
        val reading = current(nowMs)
        val row = SleepReading(
            timestampMs = nowMs,
            heartRateBpm = reading.heartRateBpm,
            heartRateReliable = reading.heartRateReliable,
            respRateBpm = reading.respRateBpm,
            respRateReliable = reading.respRateReliable,
            movementActive = reading.movementActive,
        )
        scope.launch { db.use { sleepReadingDao().insert(row) } }
        onReading(row)
    }
}
