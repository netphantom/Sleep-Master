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
    fun lastFourEpochsAreStagedWithoutHrv() {
        val sequence = StageSequenceBuilder.build(contiguous(10), spec)

        assertEquals((0 until 10).map { it * EPOCH_MS }, sequence.epochStartMs)
        assertEquals(listOf(1f, 1f, 1f, 1f, 1f, 1f, 0f, 0f, 0f, 0f), sequence.inputs.map { it[column("hrvPresent")] })
        assertEquals(0f, sequence.inputs.last()[column("hrvHrMean")], 0f)
    }

    @Test
    fun epochWithoutHrvIsStagedWithHrvAbsent() {
        val epochs = contiguous(10).toMutableList()
        epochs[7] = epoch(7 * EPOCH_MS, hrv = false, hr = 7.0)

        val sequence = StageSequenceBuilder.build(epochs, spec)

        assertEquals((0 until 10).map { it * EPOCH_MS }, sequence.epochStartMs)
        assertEquals(0f, sequence.inputs[3][column("hrvPresent")], 0f)
        assertEquals(0f, sequence.inputs[3][column("hrvRmssdMs")], 0f)
        assertEquals(3f, sequence.inputs[3][column("heartRateBpmMean")], 0f)
    }

    @Test
    fun aGapInTheEpochsLeavesTheFourBeforeItWithoutHrv() {
        val gapStart = 10 * EPOCH_MS + 10 * 60_000L
        val epochs = contiguous(10) + contiguous(10, startMs = gapStart, firstIndex = 10)

        val sequence = StageSequenceBuilder.build(epochs, spec)

        assertEquals(epochs.map { it.epochStartMs }, sequence.epochStartMs)
        val absent = sequence.inputs.indices.filter { sequence.inputs[it][column("hrvPresent")] == 0f }
        assertEquals(listOf(6, 7, 8, 9, 16, 17, 18, 19), absent)
    }

    @Test
    fun alignmentTolerance() {
        fun withFifthAt(offsetMs: Long) =
            listOf(epoch(0), epoch(EPOCH_MS), epoch(2 * EPOCH_MS), epoch(3 * EPOCH_MS), epoch(offsetMs))
        fun firstHasHrv(offsetMs: Long) = StageSequenceBuilder.build(withFifthAt(offsetMs), spec).inputs[0][column("hrvPresent")] == 1f

        assertEquals(true, firstHasHrv(135_000L))
        assertEquals(false, firstHasHrv(135_001L))
        assertEquals(true, firstHasHrv(105_000L))
        assertEquals(false, firstHasHrv(104_999L))
    }

    @Test
    fun withoutPerNightEveryEpochIsStaged() {
        assertEquals(4, StageSequenceBuilder.build(contiguous(4), spec).epochStartMs.size)
    }

    @Test
    fun buildReturnsEmptyBelowPerNightMinEpochs() {
        val perNight = perNightSpec()
        assertEquals(0, StageSequenceBuilder.build(contiguous(19), perNight).epochStartMs.size)
        assertEquals(20, StageSequenceBuilder.build(contiguous(20), perNight).epochStartMs.size)
    }

    @Test
    fun perNightRobustZMatchesPython() {
        // ml/tests/test_dataset.py: HR 50..70 -> (x - 60) / IQR 10.
        val perNight = perNightSpec()
        val hr = listOf(50.0, 55.0, 60.0, 65.0, 70.0)
        val epochs = (0 until 20).map { epoch(it * EPOCH_MS, hr = hr[it % 5]) }
        val inputs = StageSequenceBuilder.build(epochs, perNight).inputs
        assertEquals(listOf(-1f, -0.5f, 0f, 0.5f, 1f), inputs.take(5).map { it[column("heartRateBpmMean")] })
    }

    @Test
    fun rowsAfterTheEndStayOutOfThePerNightStatistics() {
        // As in training: the night's median/IQR come from its own epochs;
        // the rows after the end only lend their HRV.
        val hr = listOf(50.0, 55.0, 60.0, 65.0, 70.0)
        val epochs = (0 until 20).map { epoch(it * EPOCH_MS, hr = hr[it % 5]) } +
            (20 until 25).map { epoch(it * EPOCH_MS, hr = 1000.0) }
        val sequence = StageSequenceBuilder.build(epochs, perNightSpec(), endMs = 19 * EPOCH_MS)
        assertEquals(20, sequence.epochStartMs.size)
        assertEquals(listOf(-1f, -0.5f, 0f, 0.5f, 1f), sequence.inputs.take(5).map { it[column("heartRateBpmMean")] })
    }

    @Test
    fun constantColumnGivesZeros() {
        val inputs = StageSequenceBuilder.build(contiguous(20), perNightSpec()).inputs
        assertEquals(List(20) { 0f }, inputs.map { it[column("respRateReliableFraction")] })
    }

    @Test
    fun absentHrvReadsZeroAndPresenceMinusOne() {
        val epochs = (0 until 20).map { epoch(it * EPOCH_MS, hrv = it != 10) }
        val inputs = StageSequenceBuilder.build(epochs, perNightSpec()).inputs
        assertEquals(-1f, inputs[6][column("hrvPresent")], 0f)
        assertEquals(0f, inputs[6][column("hrvHrMean")], 0f)
        assertEquals(1f, inputs[5][column("hrvPresent")], 0f)
    }
}
