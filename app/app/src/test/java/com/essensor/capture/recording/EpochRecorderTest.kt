@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package com.essensor.capture.recording

import com.essensor.capture.CoreReading
import com.essensor.capture.FakeDaos
import com.essensor.capture.FakeSleepDb
import com.essensor.capture.HrvFeatures
import com.essensor.capture.SleepEpochFeatureAggregator
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

class EpochRecorderTest {
    private val t0 = 1_800_000_000_000L
    private val dao = CapturingFeatureDao()
    private val hrvAt = mutableListOf<Long>()

    private fun TestScope.recorder(current: (Long) -> CoreReading = { liveReading() }) =
        EpochRecorder(FakeSleepDb(FakeDaos(features = dao)), this, { t0 + testScheduler.currentTime }, current) { hrvAt += it; HrvFeatures.UNAVAILABLE }

    @Test
    fun epochStartsAtRealOpening() = runTest {
        val r = recorder()
        advanceTimeBy(1_234)
        r.open()
        repeat(6) { advanceTimeBy(5_000); r.sample() }
        r.flush()
        advanceUntilIdle()
        assertEquals(t0 + 1_234, dao.rows.single().epochStartMs)
        repeat(6) { advanceTimeBy(5_000); r.sample() }
        r.flush()
        advanceUntilIdle()
        assertEquals(t0 + 31_234, dao.rows[1].epochStartMs)
    }

    @Test
    fun partialEpochFlushedOnStop() = runTest {
        val r = recorder()
        r.open()
        advanceTimeBy(5_000); r.sample()
        advanceTimeBy(5_000); r.sample()
        r.flush()
        advanceUntilIdle()
        val expected = SleepEpochFeatureAggregator.aggregate(t0, List(2) { liveReading() }, HrvFeatures.UNAVAILABLE)
        assertEquals(listOf(expected), dao.rows)
    }

    @Test
    fun hrvWindowEndsAtFlush() = runTest {
        val r = recorder()
        r.open()
        advanceTimeBy(30_000); r.sample()
        r.flush()
        assertEquals(listOf(t0 + 30_000), hrvAt)
    }

    @Test
    fun emptyEpochWritesNothing() = runTest {
        val r = recorder()
        r.open()
        advanceTimeBy(30_000)
        r.flush()
        advanceUntilIdle()
        assertEquals(0, dao.rows.size)
    }

    @Test
    fun eachCoreCycleIsTakenOnceAtAFasterPoll() = runTest {
        // Cycles every 5 s, polled every second: each one lands exactly once.
        val r = recorder { now -> val cycle = (now - t0) / 5_000 * 5_000 + t0; liveReading(bpm = 50.0 + (cycle - t0) / 5_000).copy(timestampMs = cycle) }
        r.open()
        // Polls at 1..29 s see the cycles of 0, 5, ..., 25 s; the one of 30 s belongs to the next epoch.
        repeat(29) { advanceTimeBy(1_000); r.sample() }
        r.flush()
        advanceUntilIdle()
        assertEquals(6, dao.rows.single().subSampleCount)
    }

    @Test
    fun aCycleReadBeforeAFlushIsNotTakenAgainAfterIt() = runTest {
        val cycle = liveReading().copy(timestampMs = t0 + 1)
        val r = recorder { cycle }
        r.open()
        advanceTimeBy(1_000); r.sample()
        r.flush()
        advanceTimeBy(1_000); r.sample()
        r.flush()
        advanceUntilIdle()
        assertEquals(1, dao.rows.size)
    }

    @Test
    fun readingsWithoutACycleKeepTheFiveSecondPace() = runTest {
        val r = recorder { CoreReading.EMPTY }
        r.open()
        repeat(30) { advanceTimeBy(1_000); r.sample() }
        r.flush()
        advanceUntilIdle()
        assertEquals(6, dao.rows.single().subSampleCount)
    }
}
