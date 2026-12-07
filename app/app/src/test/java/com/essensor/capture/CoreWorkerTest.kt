package com.essensor.capture

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CoreWorkerTest {
    private class FakeCore : NativeCore {
        val fed = mutableListOf<Pair<Int, Long>>()
        val destroyed = mutableListOf<Long>()
        var hrvCalls = 0
        override fun create() = 7L
        override fun destroy(handle: Long) { destroyed += handle }
        override fun feed(handle: Long, payload90: ByteArray, timestampMs: Long) { fed += payload90[0].toInt() to timestampMs }
        override fun reading(handle: Long) = CoreReading.EMPTY.copy(timestampMs = fed.last().second)
        override fun computeHrv(handle: Long, epochEndMs: Long): HrvFeatures { hrvCalls++; return HrvFeatures.UNAVAILABLE }
    }

    private val core = FakeCore()
    private val workQueue = ArrayDeque<Runnable>()
    private val mainQueue = ArrayDeque<Runnable>()
    private val delivered = mutableListOf<Pair<CoreReading, Long>>()
    private val worker = CoreWorker(core, { workQueue += it }, { mainQueue += it }) { r, ts -> delivered += r to ts }

    private fun runAll() {
        while (workQueue.isNotEmpty()) workQueue.removeFirst().run()
        while (mainQueue.isNotEmpty()) mainQueue.removeFirst().run()
    }

    private fun payload(tag: Int) = ByteArray(90).also { it[0] = tag.toByte() }

    @Test
    fun feedsOnTheWorkerInOrderAndDeliversTheReadingOnMain() {
        worker.feed(listOf(payload(1), payload(2)), 100L)
        worker.feed(listOf(payload(3)), 200L)
        assertTrue("nothing fed on the caller's thread", core.fed.isEmpty())
        runAll()
        assertEquals(listOf(1 to 100L, 2 to 100L, 3 to 200L), core.fed)
        assertEquals(listOf(100L, 200L), delivered.map { it.second })
    }

    @Test
    fun noPayloadsFeedsNothing() {
        worker.feed(emptyList(), 100L)
        runAll()
        assertTrue(core.fed.isEmpty())
        assertTrue(delivered.isEmpty())
    }

    @Test
    fun aReadingFedBeforeADisconnectIsNotDelivered() {
        worker.feed(listOf(payload(1)), 100L)
        worker.discardPending()
        runAll()
        assertTrue(delivered.isEmpty())
        worker.feed(listOf(payload(2)), 200L)
        runAll()
        assertEquals(listOf(200L), delivered.map { it.second })
    }

    @Test
    fun afterCloseNothingIsFedOrDeliveredAndHrvIsUnavailable() {
        worker.feed(listOf(payload(1)), 100L)
        worker.close()
        runAll()
        assertTrue(core.fed.isEmpty())
        assertTrue(delivered.isEmpty())
        assertEquals(listOf(7L), core.destroyed)
        assertEquals(HrvFeatures.UNAVAILABLE, worker.computeHrv(1L))
        assertEquals(0, core.hrvCalls)
        worker.close()
        assertEquals(listOf(7L), core.destroyed)
    }
}
