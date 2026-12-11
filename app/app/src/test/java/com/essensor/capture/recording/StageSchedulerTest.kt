@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package com.essensor.capture.recording

import com.essensor.capture.FakeDaos
import com.essensor.capture.FakeSleepDb
import com.essensor.capture.NoopSessionDao
import com.essensor.capture.SleepSession
import com.essensor.capture.SleepSessionDao
import com.essensor.capture.staging.EPOCH_MS
import com.essensor.capture.staging.FakeClassifier
import com.essensor.capture.staging.FakeFeatureDao
import com.essensor.capture.staging.FakeStageDao
import com.essensor.capture.staging.StageEngine
import com.essensor.capture.staging.contiguous
import com.essensor.capture.staging.identitySpec
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StageSchedulerTest {
    private val end = 10 * EPOCH_MS
    private val errors = mutableListOf<Throwable>()
    private val log: (String, Throwable) -> Unit = { _, e -> errors += e }
    private val ongoingFromZero = object : SleepSessionDao by NoopSessionDao {
        override suspend fun getOngoing() = SleepSession(1, 0L, null)
    }

    @Test
    fun closeWaitsForQueuedFinalRecompute() = runTest {
        val stages = FakeStageDao()
        val classifier = FakeClassifier()
        val db = FakeSleepDb(FakeDaos(features = FakeFeatureDao(contiguous(10)), stages = stages))
        val engine = StageEngine(db, identitySpec()) { classifier }
        val finalScope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
        val scheduler = StageScheduler(engine, db, finalScope, { end }, log)
        // Final work that reaches the engine only later, like a session row closed first.
        val rowClosed = CompletableDeferred<Unit>()
        scheduler.trackFinal {
            rowClosed.await()
            scheduler.recomputeFinal(0L, end)
        }
        val closing = scheduler.close()
        runCurrent()
        assertFalse(classifier.closed)
        rowClosed.complete(Unit)
        closing.join()
        assertEquals((0 until 10).map { it * EPOCH_MS }, stages.rows.keys.toList())
        assertTrue(classifier.closed)
    }

    @Test
    fun engineFailureIsSwallowed() = runTest {
        val db = FakeSleepDb(FakeDaos(sessions = ongoingFromZero, features = FakeFeatureDao(contiguous(10)), stages = FakeStageDao()))
        val engine = StageEngine(db, identitySpec()) { throw UnsatisfiedLinkError("no model") }
        val scheduler = StageScheduler(engine, db, this, { end }, log)

        scheduler.recomputeOngoing()

        assertEquals(1, errors.size)
    }

    @Test
    fun nullEngineIsNoOp() = runTest {
        // No DAO faked: any database access would throw.
        val scheduler = StageScheduler(null, FakeSleepDb(FakeDaos()), this, { end }, log)

        scheduler.recomputeOngoing()
        scheduler.trackFinal { scheduler.recomputeFinal(0L, end) }.join()
        scheduler.backfill()
        scheduler.close().join()

        assertEquals(0, errors.size)
    }
}
