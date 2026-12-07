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
}
