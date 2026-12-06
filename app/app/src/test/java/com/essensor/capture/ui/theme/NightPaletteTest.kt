package com.essensor.capture.ui.theme

import androidx.compose.ui.graphics.Color
import com.essensor.capture.staging.ScoreBand
import org.junit.Assert.assertEquals
import org.junit.Test

class NightPaletteTest {
    @Test
    fun `each score band has its spec colour`() {
        assertEquals(Color(0xFF6BE3A8), bandColor(ScoreBand.EXCELLENT))
        assertEquals(Color(0xFF8F7BFF), bandColor(ScoreBand.GOOD))
        assertEquals(Color(0xFFFFCF6B), bandColor(ScoreBand.FAIR))
        assertEquals(Color(0xFFFF8F8F), bandColor(ScoreBand.POOR))
    }
}
