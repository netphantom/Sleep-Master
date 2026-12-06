package com.essensor.capture.ui.components

import com.essensor.capture.SleepStageEpoch
import org.junit.Assert.assertEquals
import org.junit.Test

class BandSegmentsTest {
    private val epoch = 30_000L

    private fun ep(index: Int, stage: Int) =
        SleepStageEpoch(index * epoch, stage, 0f, 0f, 0f, 0f, "test")

    @Test
    fun `no stages is a single no-data band`() {
        assertEquals(listOf(BandSegment(0f, 1f, BandKind.NO_DATA)), sleepWakeSegments(emptyList(), 0, 10 * epoch))
    }

    @Test
    fun `contiguous epochs of the same kind merge`() {
        val stages = (0 until 4).map { ep(it, 1) } + (4 until 6).map { ep(it, 0) } + (6 until 10).map { ep(it, 3) }
        val segments = sleepWakeSegments(stages, 0, 10 * epoch)
        assertEquals(listOf(BandKind.SLEEP, BandKind.WAKE, BandKind.SLEEP), segments.map { it.kind })
        assertEquals(0.4f, segments[0].endFraction, 1e-4f)
        assertEquals(0.6f, segments[1].endFraction, 1e-4f)
        assertEquals(1.0f, segments[2].endFraction, 1e-4f)
    }

    @Test
    fun `a hole without epochs is no data`() {
        val stages = (0 until 3).map { ep(it, 1) } + (6 until 10).map { ep(it, 1) }
        val segments = sleepWakeSegments(stages, 0, 10 * epoch)
        assertEquals(listOf(BandKind.SLEEP, BandKind.NO_DATA, BandKind.SLEEP), segments.map { it.kind })
        assertEquals(0.3f, segments[1].endFraction - segments[1].startFraction, 1e-4f)
    }

    @Test
    fun `segments cover the whole night`() {
        val stages = (2 until 5).map { ep(it, 0) } + (7 until 9).map { ep(it, 2) }
        val segments = sleepWakeSegments(stages, 0, 10 * epoch)
        assertEquals(1.0f, segments.sumOf { (it.endFraction - it.startFraction).toDouble() }.toFloat(), 1e-4f)
        assertEquals(0f, segments.first().startFraction, 0f)
        assertEquals(1f, segments.last().endFraction, 0f)
    }

    @Test
    fun `stage estimate keeps only sleep epochs with their stage`() {
        val stages = listOf(ep(0, 0), ep(1, 1), ep(2, 2), ep(3, 2), ep(4, 3))
        val segments = stageEstimateSegments(stages, 0, 5 * epoch)
        assertEquals(listOf(1, 2, 3), segments.map { it.second })
        assertEquals(0.4f, segments[1].first.startFraction, 1e-4f)
        assertEquals(0.8f, segments[1].first.endFraction, 1e-4f)
    }
}
