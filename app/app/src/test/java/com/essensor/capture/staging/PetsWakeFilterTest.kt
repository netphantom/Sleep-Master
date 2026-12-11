package com.essensor.capture.staging

import com.essensor.capture.SleepEpochFeature
import com.essensor.capture.SleepStageEpoch
import org.junit.Assert.assertEquals
import org.junit.Test

class PetsWakeFilterTest {

    private val wake = 0
    private val deep = 2

    /** 12 calm epochs (HR 60, RR 14, still), then the epochs under test. */
    private fun night(vararg tail: SleepEpochFeature): Map<Long, SleepEpochFeature> =
        ((0 until 12).map { feature(it) } + tail).associateBy { it.epochStartMs }

    private fun feature(
        index: Int, hr: Double = 60.0, rr: Double = 14.0, movement: Double = 0.5, rrReliable: Double = 1.0, hrReliable: Double = 1.0,
    ) = epoch(index * EPOCH_MS, hr = hr).copy(
        respRateBpmMean = rr, movementIntensityPeak = movement, respRateReliableFraction = rrReliable, heartRateReliableFraction = hrReliable,
    )

    /** pDeep is the best sleep stage, so a downgraded wake becomes DEEP. */
    private fun stage(index: Int, stage: Int) =
        SleepStageEpoch(index * EPOCH_MS, stage, 0.5f, 0.1f, 0.3f, 0.1f, "m")

    private fun stagesWithWakeAt(wakeIndices: IntRange): List<SleepStageEpoch> =
        (0 until 30).map { stage(it, if (it in wakeIndices) wake else 1) }

    @Test
    fun `movement without arousal becomes sleep`() {
        val features = night(feature(12, movement = 5.0))
        val out = PetsWakeFilter.apply(stagesWithWakeAt(12..12), features)
        assertEquals(deep, out[12].stage)
        assertEquals(0.5f, out[12].pWake, 0f)
    }

    @Test
    fun `movement with HR rise stays wake`() {
        val features = night(feature(12, hr = 70.0, movement = 5.0))
        assertEquals(wake, PetsWakeFilter.apply(stagesWithWakeAt(12..12), features)[12].stage)
    }

    @Test
    fun `movement with RR change stays wake`() {
        val features = night(feature(12, rr = 16.0, movement = 5.0))
        assertEquals(wake, PetsWakeFilter.apply(stagesWithWakeAt(12..12), features)[12].stage)
    }

    @Test
    fun `still wake epoch stays wake`() {
        val features = night(feature(12, movement = 0.5))
        assertEquals(wake, PetsWakeFilter.apply(stagesWithWakeAt(12..12), features)[12].stage)
    }

    @Test
    fun `wake run of 10 epochs stays wake`() {
        val features = night(*(12 until 22).map { feature(it, movement = 5.0) }.toTypedArray())
        val out = PetsWakeFilter.apply(stagesWithWakeAt(12..21), features)
        assertEquals(List(10) { wake }, out.subList(12, 22).map { it.stage })
    }

    @Test
    fun `low RR reliability stays wake`() {
        val features = night(feature(12, movement = 5.0, rrReliable = 0.2))
        assertEquals(wake, PetsWakeFilter.apply(stagesWithWakeAt(12..12), features)[12].stage)
    }

    @Test
    fun `wake run split by a missing epoch still counts as one`() {
        // 11 epochs of wake with no row at 17: two short pieces, one awakening.
        val features = night(*(12..22).filter { it != 17 }.map { feature(it, movement = 5.0) }.toTypedArray())
        val stages = stagesWithWakeAt(12..22).filter { it.epochStartMs != 17 * EPOCH_MS }
        val out = PetsWakeFilter.apply(stages, features)
        assertEquals(List(10) { wake }, out.filter { it.epochStartMs in 12 * EPOCH_MS..22 * EPOCH_MS }.map { it.stage })
    }

    @Test
    fun `a long hole ends a wake run`() {
        // 5 wake epochs, a 10-minute disconnection, 5 more: two short runs.
        val first = (12..16).map { feature(it, movement = 5.0) }
        val second = (37..41).map { feature(it, movement = 5.0) }
        val features = night(*((6..11).map { feature(it + 25) } + first + second).toTypedArray())
        val stages = (0..16).map { stage(it, if (it >= 12) wake else 1) } +
            (31..41).map { stage(it, if (it >= 37) wake else 1) }
        assertEquals(List(10) { deep }, PetsWakeFilter.apply(stages, features).filter { it.pWake == 0.5f && it.epochStartMs >= 12 * EPOCH_MS && (it.epochStartMs <= 16 * EPOCH_MS || it.epochStartMs >= 37 * EPOCH_MS) }.map { it.stage })
    }

    @Test
    fun `low HR reliability stays wake`() {
        val features = night(feature(12, movement = 5.0, hrReliable = 0.2))
        assertEquals(wake, PetsWakeFilter.apply(stagesWithWakeAt(12..12), features)[12].stage)
    }

    @Test
    fun `unreliable epochs make no baseline`() {
        val unreliable = (6 until 12).map { feature(it, hr = 60.0, hrReliable = 0.2) }
        val features = ((0 until 6).map { feature(it, hr = 80.0) } + unreliable + feature(12, movement = 5.0))
            .associateBy { it.epochStartMs }
        // The reliable epochs are 7-12 before the run: outside the baseline window.
        assertEquals(wake, PetsWakeFilter.apply(stagesWithWakeAt(12..12), features)[12].stage)
    }

    @Test
    fun `wake without a baseline stays wake`() {
        val features = mapOf(0L to feature(0, movement = 5.0))
        assertEquals(wake, PetsWakeFilter.apply(listOf(stage(0, wake)), features)[0].stage)
    }

    @Test
    fun `non-wake epochs untouched`() {
        val stages = stagesWithWakeAt(IntRange.EMPTY)
        assertEquals(stages, PetsWakeFilter.apply(stages, night(feature(12, movement = 5.0))))
    }
}
