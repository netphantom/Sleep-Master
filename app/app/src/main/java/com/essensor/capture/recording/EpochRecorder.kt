package com.essensor.capture.recording

import com.essensor.capture.CoreReading
import com.essensor.capture.HrvFeatures
import com.essensor.capture.SleepDb
import com.essensor.capture.SleepEpochFeatureAggregator
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * The 30 s epochs of the stage model: [sample] every 5 s (the core's own
 * recompute cadence) into a buffer, [flush] every 30 s and at a stop. An
 * epoch starts when its window actually opened, not "now minus 30 s": a
 * window closed early by a stop, or a delayed tick, keeps its true times.
 * Touched from one thread only.
 */
class EpochRecorder(
    private val db: SleepDb,
    private val scope: CoroutineScope,
    private val clock: () -> Long,
    private val current: (nowMs: Long) -> CoreReading,
    private val hrv: (epochEndMs: Long) -> HrvFeatures,
) {
    private val buffer = mutableListOf<CoreReading>()
    private var windowStartMs = clock()

    /** A fresh window: the previous one was flushed by the stop. */
    fun open() {
        buffer.clear()
        windowStartMs = clock()
    }

    fun sample() {
        buffer += current(clock())
    }

    /** Writes the window in [into]: the service scope, or the final scope at a stop. */
    fun flush(into: CoroutineScope = scope) {
        val startMs = windowStartMs
        val endMs = clock()
        val readings = buffer.toList()
        buffer.clear()
        windowStartMs = endMs
        // The HRV window ends where this epoch closes, on the same clock as
        // the frame timestamps fed to the core.
        val feature = SleepEpochFeatureAggregator.aggregate(startMs, readings, hrv(endMs)) ?: return
        into.launch { db.use { sleepEpochFeatureDao().insert(feature) } }
    }
}
