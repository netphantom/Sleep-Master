@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package com.essensor.capture.recording

import com.essensor.capture.FakeDaos
import com.essensor.capture.FakeSleepDb
import com.essensor.capture.SleepReading
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

class ReadingRecorderTest {
    private val t0 = 1_800_000_000_000L
    private val fed = mutableListOf<SleepReading>()

    @Test
    fun readingStampedAtTick() = runTest {
        val dao = CapturingReadingDao()
        val recorder = ReadingRecorder(FakeSleepDb(FakeDaos(readings = dao)), this, { t0 + testScheduler.currentTime }, { liveReading() }) { fed += it }
        advanceTimeBy(60_000)
        recorder.record()
        advanceUntilIdle()
        assertEquals(1, dao.rows.size)
        val row = dao.rows.single()
        assertEquals(t0 + 60_000, row.timestampMs)
        assertEquals(58.0, row.heartRateBpm, 0.0)
        assertEquals(listOf(row), fed)
    }

    @Test
    fun insertFailureKeepsDetectorFed() = runTest {
        val errors = mutableListOf<Throwable>()
        val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler) + CoroutineExceptionHandler { _, e -> errors += e })
        val recorder = ReadingRecorder(FakeSleepDb(FakeDaos(readings = CapturingReadingDao(failing = true))), scope, { t0 }, { liveReading() }) { fed += it }
        recorder.record()
        advanceUntilIdle()
        assertEquals(1, fed.size)
        assertEquals(1, errors.size)
    }
}
