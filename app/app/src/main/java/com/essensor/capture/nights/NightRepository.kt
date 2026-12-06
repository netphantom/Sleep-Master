package com.essensor.capture.nights

import android.content.Context
import com.essensor.capture.SleepDb
import com.essensor.capture.SleepStageEpoch
import com.essensor.capture.SleepStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.ZoneId

/** Nights, naps and their scores, read from the sessions and stages tables. */
class NightRepository(
    private val db: SleepDb,
    private val zone: ZoneId,
) {
    suspend fun nightsAndNaps(): NightsAndNaps = withContext(Dispatchers.IO) {
        groupNights(db.use { sleepSessionDao().getAll() }, zone)
    }

    /**
     * Scored once per process while its stages stay the same: a cheap
     * fingerprint of each session's stages (count, sum, last epoch) tells a
     * backfill or a recomputation apart from an unchanged night.
     */
    suspend fun scored(night: SleepNight): ScoredNight = withContext(Dispatchers.IO) {
        val fingerprint = db.use { night.sessions.map { sleepStageEpochDao().fingerprintBetween(it.startMs, it.endMs!! - 1) } }
        val key = CacheKey(night.sessions.map { Triple(it.id, it.startMs, it.endMs!!) }, fingerprint)
        scoreCache[night.sessionIds]?.takeIf { it.first == key }?.let { return@withContext it.second }
        val stages = db.use { night.sessions.flatMap { sleepStageEpochDao().getBetween(it.startMs, it.endMs!! - 1) } }
        ScoredNight(night, scoreNight(night, stages), stages).also { scoreCache[night.sessionIds] = key to it }
    }

    /** Scored nights whose `nightOf` is within [from]..[to], oldest first. */
    suspend fun scoredBetween(from: LocalDate, to: LocalDate): List<ScoredNight> =
        nightsAndNaps().nights.filter { it.night in from..to }.map { scored(it) }

    fun observeStages(startMs: Long, endMs: Long): Flow<List<SleepStageEpoch>> = db.observe { sleepStageEpochDao().observeBetween(startMs, endMs) }

    private data class CacheKey(val sessions: List<Triple<Long, Long, Long>>, val stages: List<StageFingerprint>)

    companion object {
        private val scoreCache = java.util.concurrent.ConcurrentHashMap<List<Long>, Pair<CacheKey, ScoredNight>>()

        /** For tests: every night is scored again. */
        fun clearScoreCache() = scoreCache.clear()

        fun from(context: Context, zone: ZoneId = ZoneId.systemDefault()): NightRepository {
            return NightRepository(SleepStore.get(context), zone)
        }
    }
}

/** See [com.essensor.capture.SleepStageEpochDao.fingerprintBetween]. */
data class StageFingerprint(val count: Int, val stageSum: Long, val lastMs: Long?)
