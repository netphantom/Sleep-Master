package com.essensor.capture

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

class OrphanSessionRecoveryTest {

    private val serviceStartMs = 10_000_000L

    private fun recover(
        open: List<SleepSession>,
        lastPlausible: Map<Long, Long?>,
    ): List<Pair<Long, Long>> {
        val asked = mutableListOf<Pair<Long, Long>>()
        val closures = runBlocking {
            OrphanSessionRecovery.closures(open, serviceStartMs) { from, to ->
                asked.add(from to to)
                lastPlausible[from]
            }
        }
        // Every lookup is bounded by the service start, so a reading the new
        // service persists meanwhile can never stretch the orphan to "now".
        asked.forEach { (_, to) -> assertEquals(serviceStartMs - 1, to) }
        return closures.map { it.id to it.endMs }
    }

    @Test
    fun noOpenSessionsMeansNothingToClose() {
        assertEquals(emptyList<Pair<Long, Long>>(), recover(emptyList(), emptyMap()))
    }

    @Test
    fun orphanEndsAtItsLastPlausibleReading() {
        val open = listOf(SleepSession(id = 7, startMs = 1_000_000L, endMs = null))
        assertEquals(listOf(7L to 4_000_000L), recover(open, mapOf(1_000_000L to 4_000_000L)))
    }

    @Test
    fun orphanWithoutPlausibleReadingsEndsAtItsStart() {
        val open = listOf(SleepSession(id = 7, startMs = 1_000_000L, endMs = null))
        assertEquals(listOf(7L to 1_000_000L), recover(open, mapOf(1_000_000L to null)))
    }

    @Test
    fun eachOrphanIsBoundedByTheNextOneStart() {
        val open = listOf(
            SleepSession(id = 9, startMs = 5_000_000L, endMs = null),
            SleepSession(id = 3, startMs = 1_000_000L, endMs = null),
        )
        val asked = mutableListOf<Pair<Long, Long>>()
        val closures = runBlocking {
            OrphanSessionRecovery.closures(open, serviceStartMs) { from, to ->
                asked.add(from to to)
                to
            }
        }
        assertEquals(listOf(1_000_000L to 4_999_999L, 5_000_000L to serviceStartMs - 1), asked)
        assertEquals(listOf(3L to 4_999_999L, 9L to serviceStartMs - 1), closures.map { it.id to it.endMs })
    }
}
