package com.essensor.capture

import java.util.concurrent.Executor

/** The native core's calls, behind an interface so [CoreWorker] is testable without JNI. */
interface NativeCore {
    fun create(): Long
    fun destroy(handle: Long)
    fun feed(handle: Long, payload90: ByteArray, timestampMs: Long)
    fun reading(handle: Long): CoreReading
    fun computeHrv(handle: Long, epochEndMs: Long): HrvFeatures

    object Jni : NativeCore {
        override fun create() = EssensorCoreBridge.create()
        override fun destroy(handle: Long) = EssensorCoreBridge.destroy(handle)
        override fun feed(handle: Long, payload90: ByteArray, timestampMs: Long) {
            EssensorCoreBridge.feed(handle, payload90, timestampMs)
        }
        override fun reading(handle: Long) = EssensorCoreBridge.getReading(handle)
        override fun computeHrv(handle: Long, epochEndMs: Long) = EssensorCoreBridge.computeHrv(handle, epochEndMs)
    }
}

/**
 * Owns the core instance and feeds it off the main thread: every ~5 s a frame
 * triggers a recompute (two forward-backward filters and an autocorrelation),
 * which used to run on the main thread with every frame.
 *
 * Frames go to [worker] (one thread, so they stay in order); the reading after
 * them comes back through [deliver] (the main thread). [computeHrv] stays a
 * plain call: once per 30 s epoch, it waits at most for the feed in progress,
 * and the stop's last epoch keeps being written before the session closes.
 * One lock guards the handle, so [close] never frees it under a call.
 */
class CoreWorker(
    private val core: NativeCore,
    private val worker: Executor,
    private val deliver: (Runnable) -> Unit,
    private val onReading: (reading: CoreReading, frameTimestampMs: Long) -> Unit,
) {
    private val lock = Any()
    private var handle = core.create()

    /** Bumped by [discardPending]: readings computed before it are not delivered. */
    @Volatile
    private var generation = 0

    fun feed(payloads: List<ByteArray>, timestampMs: Long) {
        if (payloads.isEmpty()) return
        val fedIn = generation
        worker.execute {
            val reading = synchronized(lock) {
                if (handle == 0L) return@execute
                for (payload in payloads) core.feed(handle, payload, timestampMs)
                core.reading(handle)
            }
            deliver(Runnable { if (generation == fedIn && !closed) onReading(reading, timestampMs) })
        }
    }

    /** The link dropped: a reading still on its way is from before the drop. Main thread. */
    fun discardPending() {
        generation++
    }

    fun computeHrv(epochEndMs: Long): HrvFeatures = synchronized(lock) {
        if (handle == 0L) HrvFeatures.UNAVAILABLE else core.computeHrv(handle, epochEndMs)
    }

    @Volatile
    private var closed = false

    fun close() {
        closed = true
        synchronized(lock) {
            if (handle != 0L) core.destroy(handle)
            handle = 0L
        }
    }
}
