@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package com.essensor.capture

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

class SleepStoreTest {
    private val sessions = object : SleepSessionDao by NoopSessionDao {}
    private val daos = FakeDaos(sessions = sessions)
    private var opens = 0
    private var closes = 0
    private val store = SleepStore(open = { opens++; daos }, closeDb = { closes++ })

    @Test
    fun useRunsBlockWithDaos() = runTest {
        assertSame(sessions, store.use { sleepSessionDao() })
    }

    @Test
    fun closeWaitsForInFlightUse() = runTest {
        val gate = CompletableDeferred<Unit>()
        launch { store.use { gate.await() } }
        runCurrent()
        launch { store.closeForMove() }
        runCurrent()
        assertEquals(0, closes)
        gate.complete(Unit)
        advanceUntilIdle()
        assertEquals(1, closes)
    }

    @Test
    fun useAfterCloseFails() = runTest {
        store.closeForMove()
        val refused = runCatching { store.use { } }.exceptionOrNull()
        assertTrue(refused is StoreClosedException)
    }

    @Test
    fun closeForMoveOnRealThreadsNeverClosesUnderAUse() = runBlocking {
        val inBlock = AtomicInteger(0)
        val closed = AtomicBoolean(false)
        val closedUnderAUse = AtomicBoolean(false)
        val blockAfterClose = AtomicBoolean(false)
        val done = AtomicInteger(0)
        val threaded = SleepStore(open = { daos }, closeDb = {
            if (inBlock.get() != 0) closedUnderAUse.set(true)
            closed.set(true)
        })
        // Own threads, not Dispatchers.Default: the workers never suspend, and
        // on a 2-core CI runner they would take every Default thread and the
        // close below could never run.
        val workerPool = Executors.newFixedThreadPool(8).asCoroutineDispatcher()
        val closerThread = Executors.newSingleThreadExecutor().asCoroutineDispatcher()
        // Workers keep using the store until it refuses them.
        val workers = List(8) {
            launch(workerPool) {
                while (true) {
                    try {
                        threaded.use {
                            inBlock.incrementAndGet()
                            if (closed.get()) blockAfterClose.set(true)
                            // Long enough for the close to land in the middle of blocks.
                            Thread.sleep(1)
                            if (closed.get()) blockAfterClose.set(true)
                            inBlock.decrementAndGet()
                        }
                        done.incrementAndGet()
                    } catch (e: StoreClosedException) {
                        break
                    }
                }
            }
        }
        while (done.get() < 200) Thread.yield()
        withContext(closerThread) { threaded.closeForMove() }
        workers.joinAll()
        workerPool.close()
        closerThread.close()
        assertTrue(closed.get())
        assertFalse("closed while a block ran", closedUnderAUse.get())
        assertFalse("a block ran after or across the close", blockAfterClose.get())
    }

    @Test
    fun closeForMoveAfterFinalWork() = runTest {
        var finalUseRan = false
        val finalWork = launch {
            kotlinx.coroutines.delay(1_000)
            store.use { finalUseRan = true }
        }
        closeAfter({ finalWork.join() }, store)
        assertEquals(true, finalUseRan)
        assertEquals(1, closes)
    }

    @Test
    fun reopenAfterFailedMoveAllowsUse() = runTest {
        store.use { }
        store.closeForMove()
        store.reopenAfterFailedMove()
        assertSame(sessions, store.use { sleepSessionDao() })
        assertEquals(2, opens)
    }

    @Test
    fun openIsLazyAndOnce() = runTest {
        assertEquals(0, opens)
        store.use { }
        store.use { }
        assertEquals(1, opens)
    }
}

object NoopSessionDao : SleepSessionDao {
    override suspend fun insert(session: SleepSession) = error("not used")
    override suspend fun close(id: Long, endMs: Long) = error("not used")
    override suspend fun getAll(): List<SleepSession> = error("not used")
    override suspend fun getOngoing(): SleepSession? = error("not used")
    override suspend fun getAllOngoing(): List<SleepSession> = error("not used")
    override suspend fun getLastCompleted(): SleepSession? = error("not used")
    override suspend fun getById(id: Long): SleepSession? = error("not used")
    override suspend fun getSince(cutoffMs: Long): List<SleepSession> = error("not used")
}
