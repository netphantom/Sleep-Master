package com.essensor.capture.staging

import com.essensor.capture.SleepDb
import com.essensor.capture.SleepSession
import com.essensor.capture.SleepStageEpoch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.withLock

/** The model could not be loaded (missing asset, missing native library): stages are off for good. */
class StageModelUnavailableException(cause: Throwable) : Exception("sleep stage model unavailable", cause)

/**
 * Recomputes a session's sleep stages from scratch: it rereads the session's
 * epochs, rebuilds the whole sequence and replaces the stored rows. A night is
 * ~1000 steps of a small GRU (milliseconds), and starting over every time
 * means the session's retroactive start and repeated recomputes can never
 * leave a stale recurrent state behind.
 *
 * Recomputes and [close] are serialized by a fair mutex: the 20-minute tick
 * and a session closing can overlap, and a recompute queued before [close]
 * still runs to the end.
 */
class StageEngine(
    private val db: SleepDb,
    private val spec: StageModelSpec,
    /** Whether the night of a session starting then was noted "pets on the bed". */
    private val petsOnNight: suspend (sessionStartMs: Long) -> Boolean = { false },
    private val classifierFactory: () -> StageClassifier,
) {
    private val mutex = Mutex()
    private var classifier: StageClassifier? = null
    private var closed = false

    /** Returns how many epochs got a stage; 0 once closed. */
    suspend fun recompute(startMs: Long, endMs: Long): Int = recomputeResolved { startMs to endMs }

    /**
     * Like [recompute], with the range decided only once this call holds the
     * lock: the 20-minute tick asks for the ongoing session then, so a session
     * that closed (and got its final recompute) while the tick waited is left
     * alone. A null range writes nothing.
     */
    suspend fun recomputeResolved(range: suspend () -> Pair<Long, Long>?): Int = mutex.withLock {
        if (closed) return@withLock 0
        val (startMs, endMs) = range() ?: return@withLock 0
        recomputeLocked(startMs, endMs)
    }

    /**
     * Recomputes the closed sessions whose stages are missing, come from
     * another model version, or stop before the last epoch a recompute would
     * stage now (the final recompute was lost, e.g. the service died first).
     * Every epoch is staged, HRV or not; sessions without any epoch features
     * are skipped. Returns the recomputed ids.
     */
    suspend fun backfill(sessions: List<SleepSession>): List<Long> {
        val recomputed = mutableListOf<Long>()
        for (session in sessions) {
            val endMs = session.endMs ?: continue
            val done = mutex.withLock {
                if (closed || db.use { sleepEpochFeatureDao().countBetween(session.startMs, endMs) } == 0) return@withLock false
                val rows = db.use { sleepStageEpochDao().getBetween(session.startMs, endMs) }
                // Cheap checks first: the sequence is only built for sessions
                // whose stored stages could already be complete. A session
                // too short to stage is current once it holds no stages.
                val version = expectedVersion(spec.modelVersion, petsOnNight(session.startMs))
                val current = rows.all { it.modelVersion == version } &&
                    stageableSequence(session.startMs, endMs).epochStartMs.lastOrNull()
                        .let { lastStageable ->
                            if (lastStageable == null) rows.isEmpty()
                            else rows.isNotEmpty() && rows.last().epochStartMs >= lastStageable
                        }
                if (current) return@withLock false
                recomputeLocked(session.startMs, endMs)
                true
            }
            if (done) recomputed += session.id
        }
        return recomputed
    }

    /** Waits for the recomputes already queued, then releases the model. */
    suspend fun close() = mutex.withLock {
        closed = true
        classifier?.close()
        classifier = null
    }

    private suspend fun recomputeLocked(startMs: Long, endMs: Long): Int {
        val sequence = stageableSequence(startMs, endMs)
        if (sequence.inputs.isEmpty()) {
            // Nothing to stage now (e.g. a shorter session than the model's
            // minimum): stages of an earlier model must not linger.
            db.use { sleepStageEpochDao().deleteBetween(startMs, endMs) }
            return 0
        }
        val model = classifier ?: createClassifier()
        // CPU work off the caller's thread (the service's is the main one);
        // the lock was taken on the caller's, so queueing order is kept.
        val probabilities = withContext(Dispatchers.Default) { model.classify(sequence.inputs) }
        val pets = petsOnNight(startMs)
        val version = expectedVersion(spec.modelVersion, pets)
        val modelRows = sequence.epochStartMs.indices.map { i ->
            val p = probabilities[i]
            SleepStageEpoch(
                epochStartMs = sequence.epochStartMs[i],
                stage = p.indices.maxBy { p[it] },
                pWake = p[0],
                pLight = p[1],
                pDeep = p[2],
                pRem = p[3],
                modelVersion = version,
            )
        }
        val rows = if (pets) {
            val features = db.use { sleepEpochFeatureDao().getBetween(startMs, endMs) }.associateBy { it.epochStartMs }
            PetsWakeFilter.apply(modelRows, features)
        } else {
            modelRows
        }
        db.use { sleepStageEpochDao().replaceBetween(startMs, endMs, rows) }
        return rows.size
    }

    /** The session's model inputs, cut at its end; no inference. */
    private suspend fun stageableSequence(startMs: Long, endMs: Long): StageSequence {
        // The last epochs' centred HRV windows sit in the rows just after the
        // end; they exist once the session has closed.
        val features = db.use { sleepEpochFeatureDao().getBetween(startMs, endMs + HRV_CENTRE_OFFSET_EPOCHS * EPOCH_MS + HRV_ALIGN_TOLERANCE_MS) }
        return StageSequenceBuilder.build(features, spec, endMs)
    }

    private fun createClassifier(): StageClassifier = try {
        classifierFactory().also { classifier = it }
    } catch (t: Throwable) {
        // UnsatisfiedLinkError and friends are Errors: turn them into a plain
        // exception the service handles, and never try again.
        closed = true
        throw StageModelUnavailableException(t)
    }

}

/**
 * Bumped when the app's own staging rules change (how inputs are built, the
 * pets filter) with the same model, so the nights already staged are redone.
 * 2: per-night statistics without the rows after the end; pets filter runs
 * measured in time, reliable baselines.
 */
const val STAGING_RULES_REVISION = 2

/**
 * The version stored with a session's stages: the model's and the staging
 * rules' revision, plus "+pets" for a night noted with pets on the bed, so
 * a new revision or toggling the note makes [StageEngine.backfill] see the
 * stored stages as stale and restage the night.
 */
fun expectedVersion(base: String, pets: Boolean): String =
    "$base+r$STAGING_RULES_REVISION" + if (pets) "+pets" else ""
