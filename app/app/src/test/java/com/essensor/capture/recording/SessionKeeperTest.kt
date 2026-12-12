@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package com.essensor.capture.recording

import com.essensor.capture.FakeDaos
import com.essensor.capture.FakeSleepDb
import com.essensor.capture.SleepReading
import com.essensor.capture.SleepReadingDao
import com.essensor.capture.SleepSession
import com.essensor.capture.SleepSessionDao
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Sessions in memory; ids from [firstId]; [insertGate], when set, holds every insert. */
private class MemorySessionDao(private var nextId: Long = 1) : SleepSessionDao {
    val rows = linkedMapOf<Long, SleepSession>()
    val closes = mutableListOf<Pair<Long, Long>>()
    var insertGate: CompletableDeferred<Unit>? = null
    override suspend fun insert(session: SleepSession): Long {
        insertGate?.await()
        val id = nextId++
        rows[id] = session.copy(id = id)
        return id
    }
    override suspend fun close(id: Long, endMs: Long) {
        closes += id to endMs
        rows[id]?.let { rows[id] = it.copy(endMs = endMs) }
    }
    override suspend fun getAll() = rows.values.toList()
    override suspend fun getOngoing() = rows.values.filter { it.endMs == null }.maxByOrNull { it.startMs }
    override suspend fun getAllOngoing() = rows.values.filter { it.endMs == null }
    override suspend fun getLastCompleted() = rows.values.filter { it.endMs != null }.maxByOrNull { it.startMs }
    override suspend fun getById(id: Long) = rows[id]
    override suspend fun getSince(cutoffMs: Long) = rows.values.filter { it.startMs >= cutoffMs }
}

private class LastPlausibleDao(private val lastMs: Long?) : SleepReadingDao {
    override suspend fun insert(reading: SleepReading) = error("not used")
    override suspend fun getAll(): List<SleepReading> = error("not used")
    override suspend fun getBetween(startMs: Long, endMs: Long): List<SleepReading> = error("not used")
    override suspend fun lastPlausibleBetween(startMs: Long, endMs: Long) = lastMs?.takeIf { it in startMs..endMs }
}

class SessionKeeperTest {
    private val sessions = MemorySessionDao()
    private val closed = mutableListOf<Pair<Long, Long>>()

    private class MemoryStop(var stoppedAtMs: Long? = null) : StopMemory {
        override fun load() = stoppedAtMs
        override fun save(stoppedAtMs: Long?) { this.stoppedAtMs = stoppedAtMs }
    }

    private fun TestScope.keeper(
        dao: MemorySessionDao = sessions,
        readings: SleepReadingDao? = null,
        stop: StopMemory? = null,
        nowMs: Long = 0L,
    ) = SessionKeeper(
        FakeSleepDb(FakeDaos(sessions = dao, readings = readings)), this, { block -> launch { block() } },
        stopMemory = stop, clock = { nowMs },
    ) { s, e -> closed += s to e }

    private fun reading(t: Long, plausible: Boolean) =
        SleepReading(timestampMs = t, heartRateBpm = 60.0, heartRateReliable = plausible, respRateBpm = 14.0, respRateReliable = false, movementActive = true)

    /** Same sequence as SessionDetectorTest: a session confirmed, started at 60_000. */
    private fun SessionKeeper.confirm() {
        onReading(SleepReading(timestampMs = 0L, heartRateBpm = 60.0, heartRateReliable = false, respRateBpm = 14.0, respRateReliable = false, movementActive = false))
        for (i in 1..11) onReading(reading(60_000L * i, plausible = true))
    }

    @Test
    fun sessionOpenedAndClosedById() = runTest {
        val k = keeper()
        k.confirm()
        advanceUntilIdle()
        assertEquals(listOf(null), sessions.rows.values.map { it.endMs })
        for (i in 12..22) k.onReading(reading(60_000L * i, plausible = false))
        advanceUntilIdle()
        assertEquals(listOf(1L to 660_000L), sessions.closes)
        assertEquals(listOf(60_000L to 660_000L), closed)
    }

    @Test
    fun lateCloseLeavesNewerSessionOpen() = runTest {
        val k = keeper()
        k.confirm()
        advanceUntilIdle()
        // A newer service opened its own session meanwhile.
        val newer = sessions.insert(SleepSession(startMs = 5_000_000L, endMs = null))
        k.endNow(6_000_000L)
        advanceUntilIdle()
        assertEquals(6_000_000L, sessions.rows.getValue(1L).endMs)
        assertNull(sessions.rows.getValue(newer).endMs)
    }

    @Test
    fun endBeforeInsertReturnsClosesTheInsertedRow() = runTest {
        val dao = MemorySessionDao(nextId = 7).apply { insertGate = CompletableDeferred() }
        val k = keeper(dao)
        k.confirm()
        advanceUntilIdle()
        k.endNow(700_000L)
        advanceUntilIdle()
        assertTrue(dao.closes.isEmpty())
        dao.insertGate!!.complete(Unit)
        advanceUntilIdle()
        assertEquals(listOf(7L to 700_000L), dao.closes)
        assertEquals(listOf(60_000L to 700_000L), closed)
    }

    @Test
    fun endNowWithoutSessionDoesNothing() = runTest {
        val k = keeper()
        k.endNow(1_000L)
        advanceUntilIdle()
        assertTrue(sessions.closes.isEmpty())
        assertTrue(closed.isEmpty())
    }

    @Test
    fun orphansClosedAtStart() = runTest {
        sessions.insert(SleepSession(startMs = 1_000L, endMs = null))
        val k = keeper(readings = LastPlausibleDao(lastMs = 50_000L))
        k.recoverOrphans(serviceStartMs = 100_000L)
        assertEquals(listOf(1L to 50_000L), sessions.closes)
    }

    @Test
    fun userStopIsRememberedAcrossARestart() = runTest {
        val stop = MemoryStop()
        val k = keeper(stop = stop)
        k.confirm()
        advanceUntilIdle()
        k.endNow(700_000L, userStop = true)
        assertEquals(700_000L, stop.stoppedAtMs)
        // A new service: still in bed, nothing opens.
        val k2 = keeper(stop = stop, nowMs = 800_000L)
        k2.onReading(reading(800_000L, plausible = false).copy(movementActive = false))
        for (i in 1..25) k2.onReading(reading(800_000L + 60_000L * i, plausible = true).copy(respRateReliable = true))
        advanceUntilIdle()
        assertEquals(1, sessions.rows.size)
        assertEquals(700_000L, stop.stoppedAtMs)
    }

    @Test
    fun aStopOlderThanTheMemoryIsForgotten() = runTest {
        val stop = MemoryStop(stoppedAtMs = 0L)
        val k = keeper(stop = stop, nowMs = SessionKeeper.STOP_MEMORY_MS + 1)
        k.confirm()
        advanceUntilIdle()
        assertEquals(1, sessions.rows.size)
        assertNull(stop.stoppedAtMs)
    }

    @Test
    fun anEndThatIsNotTheUsersStopIsNotRemembered() = runTest {
        val stop = MemoryStop()
        val k = keeper(stop = stop)
        k.confirm()
        advanceUntilIdle()
        k.endNow(700_000L)
        assertNull(stop.stoppedAtMs)
    }
}
