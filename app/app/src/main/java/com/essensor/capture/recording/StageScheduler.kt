package com.essensor.capture.recording

import com.essensor.capture.SleepDb
import com.essensor.capture.staging.StageEngine
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch

/**
 * When the sleep stages get computed: the ongoing session every 20 minutes,
 * a closed session once more at its end, the sessions left without stages at
 * start-up. [engine] is null when the model could not be loaded: everything
 * is then a no-op. Never throws (except cancellation): a model failure must
 * not stop the recording.
 *
 * The final work (a session's row closed, then its last recompute) runs in
 * [finalScope], which outlives the service; [close] waits for it before
 * releasing the model, so the last recompute of a night is never lost to it.
 */
class StageScheduler(
    private val engine: StageEngine?,
    private val db: SleepDb,
    private val finalScope: CoroutineScope,
    private val clock: () -> Long,
    private val log: (String, Throwable) -> Unit,
) {
    private val pending = mutableListOf<Job>()

    suspend fun recomputeOngoing() = guarded("ongoing session") { engine ->
        // The range is read once the engine is free: a session that closed
        // meanwhile already had its final recompute.
        engine.recomputeResolved { db.use { sleepSessionDao().getOngoing() }?.let { it.startMs to clock() } }
    }

    suspend fun recomputeFinal(startMs: Long, endMs: Long) = guarded("$startMs..$endMs") { it.recompute(startMs, endMs) }

    /** Closed sessions without current stages: recorded before this model, or whose final recompute was lost. */
    suspend fun backfill() = guarded("backfill") { engine ->
        engine.backfill(db.use { sleepSessionDao().getAll() }.filter { it.endMs != null })
    }

    /** Runs [block] as final work: in [finalScope], and waited for by [close]. */
    fun trackFinal(block: suspend () -> Unit): Job {
        val job = finalScope.launch {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                log("final work failed", e)
            }
        }
        synchronized(pending) { pending += job }
        job.invokeOnCompletion { synchronized(pending) { pending -= job } }
        return job
    }

    /** Waits for the final work tracked so far, then releases the model. */
    fun close(): Job {
        val waitFor = synchronized(pending) { pending.toList() }
        return finalScope.launch {
            waitFor.joinAll()
            engine?.close()
        }
    }

    private suspend fun guarded(what: String, block: suspend (StageEngine) -> Unit) {
        val engine = engine ?: return
        try {
            block(engine)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            log("sleep stage recompute failed for $what", e)
        }
    }
}
