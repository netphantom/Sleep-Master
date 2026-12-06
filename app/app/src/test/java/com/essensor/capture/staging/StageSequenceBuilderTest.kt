package com.essensor.capture.staging

import org.junit.Assert.assertEquals
import org.junit.Test

class StageSequenceBuilderTest {

    private val spec = identitySpec()
    private fun column(name: String) = spec.featureOrder.indexOf(name)

    @Test
    fun hrvIsTakenFromTheRowFourEpochsLater() {
        val sequence = StageSequenceBuilder.build(contiguous(10), spec)

        val first = sequence.inputs.first()
        assertEquals(0.0f, first[column("heartRateBpmMean")], 1e-6f)
        assertEquals(1004.0f, first[column("hrvHrMean")], 1e-6f)
    }

    @Test
    fun lastFourEpochsHaveNoStage() {
        val sequence = StageSequenceBuilder.build(contiguous(10), spec)

        assertEquals((0 until 6).map { it * EPOCH_MS }, sequence.epochStartMs)
        assertEquals(6, sequence.inputs.size)
    }

    @Test
    fun epochWithoutHrvIsSkippedWithoutBreakingTheSequence() {
        val epochs = contiguous(10).toMutableList()
        epochs[7] = epoch(7 * EPOCH_MS, hrv = false, hr = 7.0)

        val sequence = StageSequenceBuilder.build(epochs, spec)

        assertEquals(listOf(0, 1, 2, 4, 5).map { it * EPOCH_MS }, sequence.epochStartMs)
    }

    @Test
    fun aGapInTheEpochsLeavesTheFourBeforeItWithoutStage() {
        val gapStart = 10 * EPOCH_MS + 10 * 60_000L
        val epochs = contiguous(10) + contiguous(10, startMs = gapStart, firstIndex = 10)

        val sequence = StageSequenceBuilder.build(epochs, spec)

        val expected = (0 until 6).map { it * EPOCH_MS } + (0 until 6).map { gapStart + it * EPOCH_MS }
        assertEquals(expected, sequence.epochStartMs)
    }

    @Test
    fun alignmentTolerance() {
        fun withFifthAt(offsetMs: Long) =
            listOf(epoch(0), epoch(EPOCH_MS), epoch(2 * EPOCH_MS), epoch(3 * EPOCH_MS), epoch(offsetMs))

        assertEquals(listOf(0L), StageSequenceBuilder.build(withFifthAt(135_000L), spec).epochStartMs)
        assertEquals(emptyList<Long>(), StageSequenceBuilder.build(withFifthAt(135_001L), spec).epochStartMs)
        assertEquals(listOf(0L), StageSequenceBuilder.build(withFifthAt(105_000L), spec).epochStartMs)
        assertEquals(emptyList<Long>(), StageSequenceBuilder.build(withFifthAt(104_999L), spec).epochStartMs)
    }

    @Test
    fun emptySequenceWithFewerThanFiveEpochs() {
        val sequence = StageSequenceBuilder.build(contiguous(4), spec)

        assertEquals(0, sequence.epochStartMs.size)
        assertEquals(0, sequence.inputs.size)
    }
}
