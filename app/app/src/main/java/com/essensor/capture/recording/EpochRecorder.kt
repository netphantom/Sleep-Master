package com.essensor.capture.recording

import com.essensor.capture.CoreReading
import com.essensor.capture.HrvFeatures
import com.essensor.capture.SleepDb
import com.essensor.capture.SleepEpochFeatureAggregator
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * The 30 s epochs of the stage model: [sample] every second into a buffer,
 * [flush] every 30 s and at a stop. Each core recompute cycle (about every
 * 5 s, paced by the frames) is taken once, known by its timestamp: polling
 * on a separate timer at the same 5 s pace read some cycles twice and missed
 * others, with their movement peaks. A reading without a cycle
 * (the sensor gone quiet) is taken at most every [EMPTY_SPACING_MS]. An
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

    /** The last core cycle taken, across epochs: one cycle never counts in two. */
    private var lastCycleMs = 0L
    private var lastTakenMs = Long.MIN_VALUE / 2

    /** A fresh window: the previous one was flushed by the stop. */
    fun open() {
        buffer.clear()
        windowStartMs = clock()
    }

    fun sample() {
        val nowMs = clock()
        val reading = current(nowMs)
        if (reading.timestampMs != 0L) {
            if (reading.timestampMs == lastCycleMs) return
            lastCycleMs = reading.timestampMs
        } else if (nowMs - lastTakenMs < EMPTY_SPACING_MS) {
            return
        }
        buffer += reading
        lastTakenMs = nowMs
    }

    companion object {
        /** The core's recompute cadence: readings without a cycle keep the old pace. */
        const val EMPTY_SPACING_MS = 5_000L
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
