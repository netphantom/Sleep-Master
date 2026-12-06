package com.essensor.capture.nights

import com.essensor.capture.FakeDaos
import com.essensor.capture.FakeSleepDb
import com.essensor.capture.SleepSession
import com.essensor.capture.SleepSessionDao
import com.essensor.capture.SleepStageEpoch
import com.essensor.capture.SleepStageEpochDao
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Before
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneOffset

private class CountingStageDao : SleepStageEpochDao {
    val rows = sortedMapOf<Long, SleepStageEpoch>()
    var reads = 0
    override suspend fun insertAll(epochs: List<SleepStageEpoch>) { epochs.forEach { rows[it.epochStartMs] = it } }
    override suspend fun deleteBetween(startMs: Long, endMs: Long) { rows.keys.removeAll { it in startMs..endMs } }
    override suspend fun getBetween(startMs: Long, endMs: Long): List<SleepStageEpoch> {
        reads++
        return rows.values.filter { it.epochStartMs in startMs..endMs }
    }
    override fun observeBetween(startMs: Long, endMs: Long): Flow<List<SleepStageEpoch>> = flowOf(emptyList())
    override suspend fun fingerprintBetween(startMs: Long, endMs: Long): StageFingerprint {
        val r = rows.values.filter { it.epochStartMs in startMs..endMs }
        return StageFingerprint(r.size, r.sumOf { it.stage.toLong() }, r.maxOfOrNull { it.epochStartMs })
    }
}

private class NoSessionDao : SleepSessionDao {
    override suspend fun insert(session: SleepSession) = 0L
    override suspend fun close(id: Long, endMs: Long) = Unit
    override suspend fun getAll(): List<SleepSession> = emptyList()
    override suspend fun getOngoing(): SleepSession? = null
    override suspend fun getAllOngoing(): List<SleepSession> = emptyList()
    override suspend fun getLastCompleted(): SleepSession? = null
    override suspend fun getById(id: Long): SleepSession? = null
    override suspend fun getSince(cutoffMs: Long): List<SleepSession> = emptyList()
}

class NightRepositoryCacheTest {
    private val start = 1_800_000_000_000L
    private val night = SleepNight(LocalDate.of(2027, 1, 14), listOf(SleepSession(7, start, start + 8 * 3_600_000L)))

    @Before
    fun clearCache() = NightRepository.clearScoreCache()

    private fun epochs(stage: Int) = (0 until 900).map { SleepStageEpoch(start + it * 30_000L, stage, 0f, 0f, 0f, 0f, "t") }

    @Test
    fun `a night whose stages did not change is scored once`() = runBlocking {
        val stages = CountingStageDao().apply { insertAll(epochs(1)) }
        val repo = NightRepository(FakeSleepDb(FakeDaos(sessions = NoSessionDao(), stages = stages)), ZoneOffset.UTC)
        val first = repo.scored(night)
        val second = repo.scored(night)
        assertEquals(first, second)
        assertEquals(1, stages.reads)
    }

    @Test
    fun `stages recomputed later are picked up`() = runBlocking {
        val stages = CountingStageDao().apply { insertAll(epochs(1)) }
        val repo = NightRepository(FakeSleepDb(FakeDaos(sessions = NoSessionDao(), stages = stages)), ZoneOffset.UTC)
        val before = repo.scored(night)
        stages.replaceBetween(start, start + 8 * 3_600_000L, epochs(0)) // all awake now
        val after = repo.scored(night)
        assertNotEquals(before.score, after.score)
        assertEquals(2, stages.reads)
    }
}
