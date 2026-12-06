package com.essensor.capture

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

class NightDateTest {
    private val zone = ZoneId.of("Europe/Rome")
    private fun ms(text: String) = LocalDateTime.parse(text).atZone(zone).toInstant().toEpochMilli()

    @Test
    fun `a note at 22 and a session starting at 00 30 belong to the same night`() {
        val evening = LocalDate.parse("2026-12-04")
        assertEquals(evening, nightOf(ms("2026-12-04T22:00"), zone))
        assertEquals(evening, nightOf(ms("2026-12-05T00:30"), zone))
        assertEquals(evening, nightOf(ms("2026-12-05T11:59"), zone))
    }

    @Test
    fun `the night changes at noon`() {
        assertEquals(LocalDate.parse("2026-12-05"), nightOf(ms("2026-12-05T12:00"), zone))
        assertEquals(ms("2026-12-05T12:00"), nightStartMs(LocalDate.parse("2026-12-05"), zone))
    }

    @Test
    fun `the cut-over stays at local noon on daylight-saving days`() {
        // 29 March 2026: clocks go forward in Rome; 25 October: back.
        assertEquals(LocalDate.parse("2026-03-29"), nightOf(ms("2026-03-29T12:30"), zone))
        assertEquals(LocalDate.parse("2026-10-24"), nightOf(ms("2026-10-25T11:30"), zone))
    }
}
