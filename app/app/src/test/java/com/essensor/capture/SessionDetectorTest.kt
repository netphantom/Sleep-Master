package com.essensor.capture

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SessionDetectorTest {

    private val startEvents = mutableListOf<Long>()
    private val endEvents = mutableListOf<Pair<Long, Long>>()

    private fun newDetector(debounceMs: Long = 600_000L) = SessionDetector(
        debounceMs = debounceMs,
        onSessionStarted = { startMs -> startEvents.add(startMs) },
        onSessionEnded = { startMs, endMs -> endEvents.add(startMs to endMs) },
    )

    private fun reading(
        timestampMs: Long,
        movementActive: Boolean,
        heartRateReliable: Boolean = false,
        respRateReliable: Boolean = false,
    ) = SleepReading(
        timestampMs = timestampMs,
        heartRateBpm = 60.0,
        heartRateReliable = heartRateReliable,
        respRateBpm = 14.0,
        respRateReliable = respRateReliable,
        movementActive = movementActive,
    )

    /**
     * Feeds the reading sequence that confirms a session: a baseline
     * reading (no prior state), then a movement edge with plausible HR at
     * t=60_000 (opens the candidate-start window), then 10 more minutes
     * (readings 2..11, 60s apart) of plausible HR with no further movement
     * edge -- proving the sustaining trigger alone holds the window open.
     * Leaves the detector ACTIVE, session started at 60_000, last trigger
     * seen at 660_000.
     */
    private fun confirmSession(detector: SessionDetector) {
        detector.onReading(reading(timestampMs = 0L, movementActive = false))
        detector.onReading(reading(timestampMs = 60_000L, movementActive = true, heartRateReliable = true))
        for (i in 2..11) {
            detector.onReading(reading(timestampMs = 60_000L * i, movementActive = true, heartRateReliable = true))
        }
    }

    @Test
    fun `edge trigger opens a candidate-start window and sustaining trigger confirms it after 10 minutes`() {
        val detector = newDetector()
        confirmSession(detector)
        assertEquals(listOf(60_000L), startEvents)
    }

    @Test
    fun `candidate-start window collapses if the sustaining trigger drops before 10 minutes elapse`() {
        val detector = newDetector()
        detector.onReading(reading(timestampMs = 0L, movementActive = false))
        detector.onReading(reading(timestampMs = 60_000L, movementActive = true, heartRateReliable = true))
        detector.onReading(reading(timestampMs = 120_000L, movementActive = true, heartRateReliable = false))
        assertTrue(startEvents.isEmpty())
    }

    @Test
    fun `active session closes after the sustaining trigger is absent for 10 minutes, with endMs at the last trigger reading`() {
        val detector = newDetector()
        confirmSession(detector)
        for (i in 12..22) {
            detector.onReading(reading(timestampMs = 60_000L * i, movementActive = true, heartRateReliable = false))
        }
        assertEquals(listOf(60_000L to 660_000L), endEvents)
    }

    @Test
    fun `active session stays open across a brief gap in the sustaining trigger`() {
        val detector = newDetector()
        confirmSession(detector)
        detector.onReading(reading(timestampMs = 60_000L * 12, movementActive = true, heartRateReliable = false))
        detector.onReading(reading(timestampMs = 60_000L * 13, movementActive = true, heartRateReliable = true))
        assertTrue(endEvents.isEmpty())
        assertEquals(listOf(60_000L), startEvents)
    }

    @Test
    fun `movement change without plausible HR or RR reliability never opens a candidate-start window`() {
        val detector = newDetector()
        detector.onReading(reading(timestampMs = 0L, movementActive = false))
        detector.onReading(reading(timestampMs = 60_000L, movementActive = true))
        detector.onReading(reading(timestampMs = 120_000L, movementActive = false))
        assertTrue(startEvents.isEmpty())
    }

    @Test
    fun `plausible reliability without a movement edge opens no session within 20 minutes`() {
        val detector = newDetector()
        for (i in 0..19) {
            detector.onReading(reading(timestampMs = 60_000L * i, movementActive = false, heartRateReliable = true))
        }
        assertTrue(startEvents.isEmpty())
    }

    @Test
    fun `plausible reliability held 20 minutes without a movement edge opens a session at the start of the run`() {
        val detector = newDetector()
        detector.onReading(reading(timestampMs = 0L, movementActive = false))
        for (i in 1..21) {
            detector.onReading(reading(timestampMs = 60_000L * i, movementActive = false, respRateReliable = true))
        }
        assertEquals(listOf(60_000L), startEvents)
    }

    @Test
    fun `a session opened by a sustained run ends like any other`() {
        val detector = newDetector()
        for (i in 0..20) {
            detector.onReading(reading(timestampMs = 60_000L * i, movementActive = false, heartRateReliable = true))
        }
        for (i in 21..31) {
            detector.onReading(reading(timestampMs = 60_000L * i, movementActive = false))
        }
        assertEquals(listOf(0L), startEvents)
        assertEquals(listOf(0L to 60_000L * 20), endEvents)
    }

    @Test
    fun `an implausible reading restarts the sustained run`() {
        val detector = newDetector()
        for (i in 0..15) {
            detector.onReading(reading(timestampMs = 60_000L * i, movementActive = false, heartRateReliable = true))
        }
        detector.onReading(reading(timestampMs = 60_000L * 16, movementActive = false))
        for (i in 17..35) {
            detector.onReading(reading(timestampMs = 60_000L * i, movementActive = false, heartRateReliable = true))
        }
        assertTrue(startEvents.isEmpty())
        detector.onReading(reading(timestampMs = 60_000L * 37, movementActive = false, heartRateReliable = true))
        assertEquals(listOf(60_000L * 17), startEvents)
    }

    @Test
    fun `a candidate opened late in a sustained run starts the session with the run`() {
        val detector = newDetector()
        for (i in 0..14) {
            detector.onReading(reading(timestampMs = 60_000L * i, movementActive = false, heartRateReliable = true))
        }
        // Movement edge at minute 15 opens a candidate; the run reaches 20 minutes first.
        for (i in 15..20) {
            detector.onReading(reading(timestampMs = 60_000L * i, movementActive = true, heartRateReliable = true))
        }
        assertEquals(listOf(0L), startEvents)
    }

    @Test
    fun `after a stop a sustained run opens nothing until the bed has been empty for the debounce`() {
        val detector = newDetector()
        confirmSession(detector)
        detector.reset()
        // Still in bed after Stop: no movement edge, reliability held, a few stray implausible readings.
        for (i in 12..60) {
            detector.onReading(reading(timestampMs = 60_000L * i, movementActive = true, respRateReliable = i % 25 != 0))
        }
        assertEquals(listOf(60_000L), startEvents)
        // Up for 10 minutes, then back in bed: the run counts again.
        for (i in 61..71) {
            detector.onReading(reading(timestampMs = 60_000L * i, movementActive = true))
        }
        for (i in 72..92) {
            detector.onReading(reading(timestampMs = 60_000L * i, movementActive = true, respRateReliable = true))
        }
        assertEquals(listOf(60_000L, 60_000L * 72), startEvents)
    }

    @Test
    fun `after a stop a movement edge opens nothing while still in bed`() {
        val detector = newDetector()
        confirmSession(detector)
        detector.reset()
        // Dozing after Stop: turning over now and then, breathing read most minutes.
        for (i in 12..80) {
            detector.onReading(
                reading(timestampMs = 60_000L * i, movementActive = i % 5 == 0, heartRateReliable = true, respRateReliable = i % 6 != 0),
            )
        }
        assertEquals(listOf(60_000L), startEvents)
    }

    @Test
    fun `after a stop a session never dates back into the empty bed that rearmed it`() {
        val detector = newDetector()
        confirmSession(detector)
        detector.reset()
        // Empty bed with the heart channel reliable throughout: rearms at minute 22.
        for (i in 12..25) {
            detector.onReading(reading(timestampMs = 60_000L * i, movementActive = false, heartRateReliable = true))
        }
        // Back in bed: an edge at minute 26, confirmed ten minutes later.
        for (i in 26..36) {
            detector.onReading(reading(timestampMs = 60_000L * i, movementActive = true, respRateReliable = true))
        }
        assertEquals(listOf(60_000L, 60_000L * 23), startEvents)
    }

    @Test
    fun `stray heart readings on an empty bed do not keep a session open`() {
        val detector = newDetector()
        confirmSession(detector)
        detector.onReading(reading(timestampMs = 60_000L * 12, movementActive = true, respRateReliable = true))
        // Empty bed: breathing never reliable, the heart channel now and then.
        for (i in 13..30) {
            detector.onReading(reading(timestampMs = 60_000L * i, movementActive = false, heartRateReliable = i % 3 == 0))
        }
        assertEquals(listOf(60_000L to 60_000L * 12), endEvents)
    }

    @Test
    fun `a session stays open while breathing is read, whatever the heart channel says`() {
        val detector = newDetector()
        confirmSession(detector)
        for (i in 12..60) {
            detector.onReading(reading(timestampMs = 60_000L * i, movementActive = false, respRateReliable = i % 4 != 0))
        }
        assertTrue(endEvents.isEmpty())
    }

    @Test
    fun `active session sustains across readings with no movement edge as long as reliability holds`() {
        val detector = newDetector()
        confirmSession(detector)
        for (i in 12..15) {
            detector.onReading(reading(timestampMs = 60_000L * i, movementActive = true, heartRateReliable = true))
        }
        assertEquals(listOf(60_000L), startEvents)
        assertTrue(endEvents.isEmpty())
    }

    @Test
    fun `reset after a stop forgets the session, so a later absence never ends it and a new edge can open another`() {
        val detector = newDetector()
        confirmSession(detector)
        detector.reset()
        for (i in 12..30) {
            detector.onReading(reading(timestampMs = 60_000L * i, movementActive = true, heartRateReliable = false))
        }
        assertTrue(endEvents.isEmpty())

        detector.onReading(reading(timestampMs = 60_000L * 31, movementActive = false, heartRateReliable = true))
        for (i in 32..42) {
            detector.onReading(reading(timestampMs = 60_000L * i, movementActive = true, heartRateReliable = true))
        }
        // The movement edge at minute 31 (true -> false) opens the candidate.
        assertEquals(listOf(60_000L, 60_000L * 31), startEvents)
    }

    @Test
    fun `an early movement edge starts the session with the plausible run it came in`() {
        val detector = newDetector()
        for (i in 0..4) {
            detector.onReading(reading(timestampMs = 60_000L * i, movementActive = false, heartRateReliable = true))
        }
        // Edge at minute 5, confirmed by the debounce at minute 15.
        for (i in 5..15) {
            detector.onReading(reading(timestampMs = 60_000L * i, movementActive = true, heartRateReliable = true))
        }
        assertEquals(listOf(0L), startEvents)
    }

    @Test
    fun `a gap of more than 3 minutes between readings breaks the sustained run`() {
        val detector = newDetector()
        for (i in 0..10) {
            detector.onReading(reading(timestampMs = 60_000L * i, movementActive = false, heartRateReliable = true))
        }
        // Silence from minute 10 to minute 15, then plausible again.
        for (i in 15..34) {
            detector.onReading(reading(timestampMs = 60_000L * i, movementActive = false, heartRateReliable = true))
        }
        assertTrue(startEvents.isEmpty())
        detector.onReading(reading(timestampMs = 60_000L * 35, movementActive = false, heartRateReliable = true))
        assertEquals(listOf(60_000L * 15), startEvents)
    }
    @Test
    fun `a turn of a minute or two does not cut the breathing run the session starts with`() {
        // Night of 11 Dec: breathing read from 22:24, two unreliable readings
        // while turning at 22:38-39, the edge at 22:40 opened the session
        // there instead of at 22:24.
        val detector = newDetector()
        for (i in 0..13) {
            detector.onReading(reading(timestampMs = 60_000L * i, movementActive = false, heartRateReliable = true, respRateReliable = true))
        }
        detector.onReading(reading(timestampMs = 60_000L * 14, movementActive = true))
        detector.onReading(reading(timestampMs = 60_000L * 15, movementActive = true))
        for (i in 16..26) {
            detector.onReading(reading(timestampMs = 60_000L * i, movementActive = false, heartRateReliable = true, respRateReliable = true))
        }
        assertEquals(listOf(0L), startEvents)
    }

    @Test
    fun `more than 3 minutes without breathing ends the run the session could start with`() {
        val detector = newDetector()
        for (i in 0..5) {
            detector.onReading(reading(timestampMs = 60_000L * i, movementActive = false, respRateReliable = true))
        }
        for (i in 6..10) {
            detector.onReading(reading(timestampMs = 60_000L * i, movementActive = true))
        }
        for (i in 11..21) {
            detector.onReading(reading(timestampMs = 60_000L * i, movementActive = false, respRateReliable = true))
        }
        assertEquals(listOf(60_000L * 11), startEvents)
    }

    @Test
    fun `stray heart readings before lying down do not date the session back`() {
        val detector = newDetector()
        // Empty bed: the heart channel reliable every other minute, no breathing.
        for (i in 0..13) {
            detector.onReading(reading(timestampMs = 60_000L * i, movementActive = true, heartRateReliable = i % 2 == 0))
        }
        for (i in 14..24) {
            detector.onReading(reading(timestampMs = 60_000L * i, movementActive = false, respRateReliable = true))
        }
        assertEquals(listOf(60_000L * 14), startEvents)
    }
    @Test
    fun `a detector disarmed at start opens nothing until the bed was empty for the debounce`() {
        var rearmed = 0
        val detector = SessionDetector(
            onSessionStarted = { startEvents.add(it) },
            onSessionEnded = { s, e -> endEvents.add(s to e) },
            onRearmed = { rearmed++ },
        )
        detector.disarm()
        // Still in bed after a Stop the service forgot: breathing all along.
        for (i in 0..30) {
            detector.onReading(reading(timestampMs = 60_000L * i, movementActive = i % 2 == 0, respRateReliable = true))
        }
        assertTrue(startEvents.isEmpty())
        assertEquals(0, rearmed)
        // Up for ten minutes: rearmed once, then a new night opens.
        for (i in 31..41) detector.onReading(reading(timestampMs = 60_000L * i, movementActive = false))
        assertEquals(1, rearmed)
        for (i in 42..52) {
            detector.onReading(reading(timestampMs = 60_000L * i, movementActive = true, respRateReliable = true))
        }
        assertEquals(listOf(60_000L * 42), startEvents)
    }
}
