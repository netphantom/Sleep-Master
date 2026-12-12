package com.essensor.capture.recording

import com.essensor.capture.OrphanSessionRecovery
import com.essensor.capture.SessionDetector
import com.essensor.capture.SleepDb
import com.essensor.capture.SleepReading
import com.essensor.capture.SleepSession
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.async

/** Where the user's last Stop is kept across service restarts (null: none pending). */
interface StopMemory {
    fun load(): Long?
    fun save(stoppedAtMs: Long?)
}

/**
 * The session rows: opened and closed by [SessionDetector] from the 60 s
 * readings, closed now by "I'm up" or by the silence watchdog ([endNow]).
 * A session is always closed by the id of the row this keeper inserted,
 * never as "the open one": a late close from a destroyed service must not
 * end the session a newer service opened. Touched from one thread only.
 *
 * [launchFinal] runs the close as final work (it outlives the service);
 * [onClosed] then gets the closed range, for the last stage recompute.
 */
class SessionKeeper(
    private val db: SleepDb,
    private val scope: CoroutineScope,
    private val launchFinal: (suspend () -> Unit) -> Job,
    private val stopMemory: StopMemory? = null,
    clock: () -> Long = System::currentTimeMillis,
    private val onClosed: suspend (startMs: Long, endMs: Long) -> Unit,
) {
    companion object {
        /** A remembered Stop older than this no longer holds sessions back. */
        const val STOP_MEMORY_MS = 12 * 60 * 60 * 1000L
    }

    private class Open(val startMs: Long, val id: Deferred<Long>)

    private var open: Open? = null
    private val detector = SessionDetector(
        onSessionStarted = ::opened,
        onSessionEnded = { _, endMs -> closeOpen(endMs) },
        onRearmed = { stopMemory?.save(null) },
    )

    init {
        stopMemory?.load()?.let { stoppedAt ->
            if (clock() - stoppedAt < STOP_MEMORY_MS) detector.disarm() else stopMemory.save(null)
        }
    }

    fun onReading(reading: SleepReading) = detector.onReading(reading)

    /**
     * Ends the session this keeper opened, if any; the detector starts again
     * from idle. [userStop]: the user's "I'm up", remembered so a restart of
     * the service does not let staying in bed open a new session.
     */
    fun endNow(endMs: Long, userStop: Boolean = false) {
        detector.reset()
        if (userStop) stopMemory?.save(endMs)
        closeOpen(endMs)
    }

    /** Sessions a dead process left open, closed at their last plausible reading. */
    suspend fun recoverOrphans(serviceStartMs: Long) = db.use {
        OrphanSessionRecovery.closures(sleepSessionDao().getAllOngoing(), serviceStartMs) { from, to ->
            sleepReadingDao().lastPlausibleBetween(from, to)
        }.forEach { orphan ->
            sleepSessionDao().close(orphan.id, orphan.endMs)
        }
    }

    private fun opened(startMs: Long) {
        open = Open(startMs, scope.async { db.use { sleepSessionDao().insert(SleepSession(startMs = startMs, endMs = null)) } })
    }

    private fun closeOpen(endMs: Long) {
        val session = open ?: return
        open = null
        launchFinal {
            val id = session.id.await()
            db.use { sleepSessionDao().close(id, endMs) }
            onClosed(session.startMs, endMs)
        }
    }
}
