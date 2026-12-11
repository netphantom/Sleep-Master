package com.essensor.capture.staging

import com.essensor.capture.FakeDaos
import com.essensor.capture.FakeSleepDb
import com.essensor.capture.SleepEpochFeature
import com.essensor.capture.SleepEpochFeatureDao
import com.essensor.capture.SleepSession
import com.essensor.capture.SleepStageEpoch
import com.essensor.capture.SleepStageEpochDao
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

internal class FakeFeatureDao(private val rows: List<SleepEpochFeature>) : SleepEpochFeatureDao {
    override suspend fun insert(feature: SleepEpochFeature) = error("not used")
    override suspend fun getBetween(startMs: Long, endMs: Long) =
        rows.filter { it.epochStartMs in startMs..endMs }.sortedBy { it.epochStartMs }
    override suspend fun countWithHrv(startMs: Long, endMs: Long) =
        rows.count { it.hrvAvailable && it.epochStartMs in startMs..endMs }
    override suspend fun countBetween(startMs: Long, endMs: Long) =
        rows.count { it.epochStartMs in startMs..endMs }
}

internal class FakeStageDao : SleepStageEpochDao {
    override suspend fun fingerprintBetween(startMs: Long, endMs: Long) =
        com.essensor.capture.nights.StageFingerprint(0, 0L, null)

    val rows = sortedMapOf<Long, SleepStageEpoch>()
    override suspend fun insertAll(epochs: List<SleepStageEpoch>) = synchronized(rows) {
        epochs.forEach { rows[it.epochStartMs] = it }
    }
    override suspend fun deleteBetween(startMs: Long, endMs: Long) = synchronized(rows) {
        rows.keys.removeAll { it in startMs..endMs }
        Unit
    }
    override suspend fun getBetween(startMs: Long, endMs: Long) =
        synchronized(rows) { rows.values.filter { it.epochStartMs in startMs..endMs } }
    override fun observeBetween(startMs: Long, endMs: Long): Flow<List<SleepStageEpoch>> = flowOf(emptyList())
}

/** Says LIGHT for every epoch; counts calls and catches overlapping ones. */
internal class FakeClassifier(private val pauseMs: Long = 0) : StageClassifier {
    val calls = AtomicInteger()
    val running = AtomicInteger()
    var maxRunning = 0
    var closed = false
    override fun classify(inputs: List<FloatArray>): List<FloatArray> {
        calls.incrementAndGet()
        maxRunning = maxOf(maxRunning, running.incrementAndGet())
        try {
            return inputs.map {
                if (pauseMs > 0) Thread.sleep(pauseMs)
                floatArrayOf(0.1f, 0.6f, 0.2f, 0.1f)
            }
        } finally {
            running.decrementAndGet()
        }
    }
    override fun close() {
        closed = true
    }
}

class StageEngineTest {

    private val spec = identitySpec()
    private val end = 10 * EPOCH_MS

    private fun engine(features: List<SleepEpochFeature>, stages: FakeStageDao, classifier: FakeClassifier) =
        StageEngine(FakeSleepDb(FakeDaos(features = FakeFeatureDao(features), stages = stages)), spec) { classifier }

    private fun row(startMs: Long, version: String = expectedVersion("test-model", false)) = SleepStageEpoch(startMs, 1, 0f, 1f, 0f, 0f, version)

    private suspend fun waitUntilClassifying(classifier: FakeClassifier) {
        while (classifier.running.get() == 0) kotlinx.coroutines.delay(1)
    }

    @Test
    fun recomputeWritesOneRowPerStagedEpoch() = runBlocking {
        val stages = FakeStageDao()

        val written = engine(contiguous(10), stages, FakeClassifier()).recompute(0L, end)

        assertEquals(10, written)
        assertEquals((0 until 10).map { it * EPOCH_MS }, stages.rows.keys.toList())
        val row = stages.rows.getValue(0L)
        assertEquals(1, row.stage)
        assertEquals(0.6f, row.pLight, 1e-6f)
        assertEquals(expectedVersion("test-model", false), row.modelVersion)
    }

    @Test
    fun recomputeReplacesTheRowsOfTheRange() = runBlocking {
        val stages = FakeStageDao()
        stages.rows[7 * EPOCH_MS] = SleepStageEpoch(7 * EPOCH_MS, 3, 0f, 0f, 0f, 1f, "old")
        stages.rows[end + 60_000L] = SleepStageEpoch(end + 60_000L, 3, 0f, 0f, 0f, 1f, "old")

        engine(contiguous(10), stages, FakeClassifier()).recompute(0L, end)

        assertEquals("the old row inside the range must go", expectedVersion("test-model", false), stages.rows.getValue(7 * EPOCH_MS).modelVersion)
        assertEquals("old", stages.rows.getValue(end + 60_000L).modelVersion)
    }

    @Test
    fun sessionWithoutHrvIsStaged() = runBlocking {
        val stages = FakeStageDao()

        val written = engine((0 until 20).map { epoch(it * EPOCH_MS, hrv = false) }, stages, FakeClassifier()).recompute(0L, 20 * EPOCH_MS)

        assertEquals(20, written)
        assertEquals(20, stages.rows.size)
    }

    @Test
    fun concurrentRecomputesDoNotMix() = runBlocking {
        val stages = FakeStageDao()
        val classifier = FakeClassifier(pauseMs = 1)
        val engine = engine(contiguous(10), stages, classifier)

        (1..4).map { async(Dispatchers.Default) { engine.recompute(0L, end) } }.awaitAll()

        assertEquals(10, stages.rows.size)
        assertEquals(1, classifier.maxRunning)
    }

    @Test
    fun recomputeAfterCloseDoesNothing() = runBlocking {
        val stages = FakeStageDao()
        val classifier = FakeClassifier()
        val engine = engine(contiguous(10), stages, classifier)
        engine.recompute(0L, end)
        stages.rows.clear()

        engine.close()

        assertTrue(classifier.closed)
        assertEquals(0, engine.recompute(0L, end))
        assertTrue(stages.rows.isEmpty())
    }

    @Test
    fun rangeIsDecidedInsideTheLock() = runBlocking {
        // The 20 minute tick reads the ongoing session only when its turn
        // comes: if the session closed in the meantime, it writes nothing.
        val stages = FakeStageDao()
        val classifier = FakeClassifier(pauseMs = 1)
        val engine = engine(contiguous(10), stages, classifier)
        val first = async(Dispatchers.Default) { engine.recompute(0L, end) }
        waitUntilClassifying(classifier)
        var rowsSeenByTick = -1

        val written = engine.recomputeResolved { rowsSeenByTick = stages.rows.size; null }

        first.await()
        assertEquals(10, rowsSeenByTick)
        assertEquals(0, written)
    }

    @Test
    fun closeWaitsForTheQueuedRecomputes() = runBlocking {
        // The final recompute of a closed session, queued before close(),
        // must run to the end.
        val stages = FakeStageDao()
        val classifier = FakeClassifier(pauseMs = 1)
        val engine = engine(contiguous(10), stages, classifier)
        val first = async(Dispatchers.Default) { engine.recompute(0L, end) }
        waitUntilClassifying(classifier)
        val queued = async(Dispatchers.Default, start = CoroutineStart.UNDISPATCHED) { engine.recompute(0L, end) }

        engine.close()

        first.await()
        assertEquals(10, queued.await())
        assertTrue(classifier.closed)
    }

    @Test
    fun aModelThatFailsToLoadDisablesTheEngine() = runBlocking {
        var attempts = 0
        val engine = StageEngine(FakeSleepDb(FakeDaos(features = FakeFeatureDao(contiguous(10)), stages = FakeStageDao())), spec) {
            attempts++
            throw UnsatisfiedLinkError("libtensorflowlite_jni.so")
        }

        assertThrows(StageModelUnavailableException::class.java) { runBlocking { engine.recompute(0L, end) } }
        assertEquals(0, engine.recompute(0L, end))
        assertEquals(1, attempts)
    }

    @Test
    fun closedSessionUsesTheHrvOfTheRowsAfterTheEnd() = runBlocking {
        // The rows of the 2 minutes after the end exist: the session's last 4
        // epochs have their centred HRV window, and so a stage.
        val stages = FakeStageDao()
        stages.rows[12 * EPOCH_MS] = row(12 * EPOCH_MS, "other-session")

        val written = engine(contiguous(14), stages, FakeClassifier()).recompute(0L, 9 * EPOCH_MS)

        assertEquals(10, written)
        assertEquals((0 until 10).map { it * EPOCH_MS } + 12 * EPOCH_MS, stages.rows.keys.toList())
        assertEquals("other-session", stages.rows.getValue(12 * EPOCH_MS).modelVersion)
    }

    @Test
    fun backfillRecomputesOnlySessionsWithMissingOldOrIncompleteStages() = runBlocking {
        val hour = 3_600_000L
        fun night(start: Long) = contiguous(130, startMs = start)
        val noRows = SleepSession(1, 0L, hour)
        val oldVersion = SleepSession(2, 2 * hour, 3 * hour)
        val upToDate = SleepSession(3, 4 * hour, 5 * hour)
        val staleTail = SleepSession(4, 6 * hour, 7 * hour)
        val noHrv = SleepSession(5, 8 * hour, 9 * hour)
        // The last 20 minutes have no HRV (a restless wake-up): staged too,
        // so stages that stop where the HRV did are incomplete.
        val quietTailMissing = SleepSession(6, 10 * hour, 11 * hour)
        val features = night(0L) + night(2 * hour) + night(4 * hour) + night(6 * hour) +
            (0 until 130).map { epoch(8 * hour + it * EPOCH_MS, hrv = false) } +
            (0 until 130).map { epoch(10 * hour + it * EPOCH_MS, hrv = it < 104) }
        val stages = FakeStageDao()
        (0 until 120).forEach { stages.rows[2 * hour + it * EPOCH_MS] = row(2 * hour + it * EPOCH_MS, "old") }
        // A recompute stages every epoch up to and including the one at the end.
        (0..120).forEach { stages.rows[4 * hour + it * EPOCH_MS] = row(4 * hour + it * EPOCH_MS) }
        // Stages written when epochs without HRV were left out: up to 99.
        (0..99).forEach { stages.rows[10 * hour + it * EPOCH_MS] = row(10 * hour + it * EPOCH_MS) }
        // Stuck 20 minutes before the end: the closing recompute was lost.
        (0 until 80).forEach { stages.rows[6 * hour + it * EPOCH_MS] = row(6 * hour + it * EPOCH_MS) }
        val engine = StageEngine(FakeSleepDb(FakeDaos(features = FakeFeatureDao(features), stages = stages)), spec) { FakeClassifier() }

        val recomputed = engine.backfill(listOf(noRows, oldVersion, upToDate, staleTail, noHrv, quietTailMissing))

        assertEquals(listOf(1L, 2L, 4L, 5L, 6L), recomputed)
        assertTrue(stages.rows.values.none { it.modelVersion == "old" })
    }

    @Test
    fun aSessionTooShortToStageLosesItsOldStagesOnce() = runBlocking {
        // perNightSpec stages nothing below 20 epochs: an old model's rows
        // must go, and the session is then current, not recomputed forever.
        val stages = FakeStageDao()
        (0 until 10).forEach { stages.rows[it * EPOCH_MS] = row(it * EPOCH_MS, "old") }
        val classifier = FakeClassifier()
        val engine = StageEngine(FakeSleepDb(FakeDaos(features = FakeFeatureDao(contiguous(10)), stages = stages)), perNightSpec()) { classifier }
        val session = SleepSession(1, 0L, 9 * EPOCH_MS)

        assertEquals(listOf(1L), engine.backfill(listOf(session)))
        assertTrue(stages.rows.isEmpty())
        assertEquals(emptyList<Long>(), engine.backfill(listOf(session)))
        assertEquals(0, classifier.calls.get())
    }

    @Test
    fun storedVersionCarriesTheStagingRulesRevision() {
        // Stages from before the revision (the bare model version) are stale.
        assertEquals("m+r$STAGING_RULES_REVISION", expectedVersion("m", false))
        assertEquals("m+r$STAGING_RULES_REVISION+pets", expectedVersion("m", true))
    }

    private fun petsEngine(features: List<SleepEpochFeature>, stages: FakeStageDao, classifier: StageClassifier, pets: () -> Boolean) =
        StageEngine(FakeSleepDb(FakeDaos(features = FakeFeatureDao(features), stages = stages)), spec, { pets() }) { classifier }

    /** Says WAKE where the epoch moves (identity spec: raw movement), LIGHT elsewhere. */
    private inner class WakeOnMovementClassifier : StageClassifier {
        private val movement = spec.featureOrder.indexOf("movementIntensityPeak")
        override fun classify(inputs: List<FloatArray>) = inputs.map {
            if (it[movement] > 1f) floatArrayOf(0.7f, 0.1f, 0.15f, 0.05f) else floatArrayOf(0.1f, 0.6f, 0.2f, 0.1f)
        }
        override fun close() = Unit
    }

    @Test
    fun petsNightWritesPetsVersion() = runBlocking {
        val stages = FakeStageDao()
        petsEngine(contiguous(10), stages, FakeClassifier()) { true }.recompute(0L, end)
        assertTrue(stages.rows.values.all { it.modelVersion == expectedVersion("test-model", true) })
    }

    @Test
    fun petsNightAppliesTheWakeFilter() = runBlocking {
        val calm = (0 until 8).map { epoch(it * EPOCH_MS) }
        val catMoves = (8 until 14).map { epoch(it * EPOCH_MS).copy(movementIntensityPeak = 5.0) }
        val stages = FakeStageDao()
        petsEngine(calm + catMoves, stages, WakeOnMovementClassifier()) { true }.recompute(0L, 13 * EPOCH_MS)
        // Epoch 8 moves with no arousal after a calm baseline: the model's
        // wake becomes its best sleep stage (DEEP), the probabilities stay.
        assertEquals(2, stages.rows.getValue(8 * EPOCH_MS).stage)
        assertEquals(0.7f, stages.rows.getValue(8 * EPOCH_MS).pWake, 1e-6f)
        assertEquals(1, stages.rows.getValue(0L).stage)
    }

    @Test
    fun backfillTwiceRecomputesOnce() = runBlocking {
        val session = SleepSession(1, 0L, end)
        val stages = FakeStageDao()
        val engine = petsEngine(contiguous(14), stages, FakeClassifier()) { true }
        assertEquals(listOf(1L), engine.backfill(listOf(session)))
        assertEquals(emptyList<Long>(), engine.backfill(listOf(session)))
    }

    @Test
    fun togglingPetsMakesBackfillRecompute() = runBlocking {
        val session = SleepSession(1, 0L, end)
        val stages = FakeStageDao()
        var pets = false
        val engine = petsEngine(contiguous(14), stages, FakeClassifier()) { pets }
        engine.backfill(listOf(session))
        pets = true
        assertEquals(listOf(1L), engine.backfill(listOf(session)))
        assertTrue(stages.rows.values.all { it.modelVersion == expectedVersion("test-model", true) })
    }

    @Test
    fun backfillWithPetsAndNoFeaturesDoesNothing() = runBlocking {
        val stages = FakeStageDao()
        val engine = petsEngine(emptyList(), stages, FakeClassifier()) { true }
        assertEquals(emptyList<Long>(), engine.backfill(listOf(SleepSession(1, 0L, end))))
        assertTrue(stages.rows.isEmpty())
    }
}
