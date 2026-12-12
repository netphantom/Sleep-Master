package com.essensor.capture.staging

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class EnsembleStageClassifierTest {
    private class Fixed(private val p: List<FloatArray>) : StageClassifier {
        var closed = false
        override fun classify(inputs: List<FloatArray>) = p.take(inputs.size)
        override fun close() { closed = true }
    }

    @Test
    fun `averages the members' probabilities epoch by epoch`() {
        val a = Fixed(listOf(floatArrayOf(1f, 0f, 0f, 0f), floatArrayOf(0f, 0f, 0f, 1f)))
        val b = Fixed(listOf(floatArrayOf(0f, 1f, 0f, 0f), floatArrayOf(0f, 0f, 0f, 1f)))
        val out = EnsembleStageClassifier(listOf(a, b)).classify(listOf(FloatArray(3), FloatArray(3)))
        assertEquals(2, out.size)
        assertArrayEquals(floatArrayOf(0.5f, 0.5f, 0f, 0f), out[0], 1e-6f)
        assertArrayEquals(floatArrayOf(0f, 0f, 0f, 1f), out[1], 1e-6f)
    }

    @Test
    fun `closing the ensemble closes every member`() {
        val a = Fixed(emptyList())
        val b = Fixed(emptyList())
        EnsembleStageClassifier(listOf(a, b)).close()
        assertEquals(listOf(true, true), listOf(a.closed, b.closed))
    }
}
