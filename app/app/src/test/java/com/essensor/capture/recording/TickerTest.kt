@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package com.essensor.capture.recording

import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

class TickerTest {
    private val errors = mutableListOf<Throwable>()
    private val log: (Throwable) -> Unit = { errors += it }

    @Test
    fun firstTickAfterOnePeriod() = runTest {
        var calls = 0
        val job = launchTicker(5_000, "t", log) { calls++ }
        advanceTimeBy(4_999); runCurrent()
        assertEquals(0, calls)
        advanceTimeBy(1); runCurrent()
        assertEquals(1, calls)
        advanceTimeBy(10_000); runCurrent()
        assertEquals(3, calls)
        job.cancel()
    }

    @Test
    fun failingTickDoesNotStopLaterTicks() = runTest {
        var calls = 0
        val job = launchTicker(5_000, "t", log) {
            calls++
            if (calls == 1) error("db down")
        }
        advanceTimeBy(10_000); runCurrent()
        assertEquals(2, calls)
        assertEquals(1, errors.size)
        job.cancel()
    }

    @Test
    fun cancelStopsTicks() = runTest {
        var calls = 0
        val job = launchTicker(5_000, "t", log) { calls++ }
        advanceTimeBy(5_000); runCurrent()
        job.cancel()
        advanceTimeBy(15_000); runCurrent()
        assertEquals(1, calls)
    }
}
