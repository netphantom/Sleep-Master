package com.essensor.capture.history

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.essensor.capture.SleepStore
import com.essensor.capture.SleepReading
import com.essensor.capture.SleepSession
import com.essensor.capture.SleepStageEpoch
import com.essensor.capture.nightOf
import com.essensor.capture.nights.NAP_MAX_MS
import com.essensor.capture.nights.NightRepository
import com.essensor.capture.nights.SleepNight
import com.essensor.capture.nights.bandStages
import com.essensor.capture.notes.PreSleepNote
import com.essensor.capture.staging.SleepScore
import com.essensor.capture.staging.SleepScoreResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.ZoneId

/** One night (all its sessions) or one nap, closed or still going on. */
data class NightDetail(
    val night: LocalDate,
    val startMs: Long,
    /** The end of the last session, or "now" while it is still going on. */
    val endMs: Long,
    val inBedMs: Long,
    val ongoing: Boolean,
    val isNap: Boolean,
    val score: SleepScoreResult,
    val stages: List<SleepStageEpoch>,
    /** [stages] plus the time out of bed between sessions as awake, for the sleep/wake band. */
    val bandStages: List<SleepStageEpoch>,
    val readings: List<SleepReading>,
    val note: PreSleepNote?,
)

/** How often an open night checks whether it was closed meanwhile. */
private const val CLOSED_CHECK_MS = 10_000L

sealed interface NightDetailState {
    data object Loading : NightDetailState
    data object NotFound : NightDetailState
    data class Ready(val detail: NightDetail) : NightDetailState
}

class NightDetailViewModel(application: Application) : AndroidViewModel(application) {
    private val zone = ZoneId.systemDefault()
    private val store = SleepStore.get(application)
    private val repository = NightRepository.from(application, zone)

    private val _state = MutableStateFlow<NightDetailState>(NightDetailState.Loading)
    val state: StateFlow<NightDetailState> = _state.asStateFlow()

    private var loaded: List<Long>? = null

    fun load(sessionIds: List<Long>) {
        if (loaded == sessionIds) return
        loaded = sessionIds
        viewModelScope.launch {
            val sessions = withContext(Dispatchers.IO) {
                store.use { sessionIds.mapNotNull { sleepSessionDao().getById(it) } }.sortedBy { it.startMs }
            }
            if (sessions.isEmpty()) {
                _state.value = NightDetailState.NotFound
                return@launch
            }
            val night = nightOf(sessions.first().startMs, zone)
            val note = withContext(Dispatchers.IO) { store.use { preSleepNoteDao().getByDay(night.toEpochDay()) } }
            if (sessions.any { it.endMs == null }) observeOngoing(sessions, night, note) else showClosed(sessions, night, note)
        }
    }

    private suspend fun showClosed(sessions: List<SleepSession>, night: LocalDate, note: PreSleepNote?) {
        val scored = repository.scored(SleepNight(night, sessions))
        val inBed = sessions.sumOf { it.endMs!! - it.startMs }
        _state.value = NightDetailState.Ready(
            NightDetail(
                night = night,
                startMs = scored.night.startMs,
                endMs = scored.night.endMs,
                inBedMs = inBed,
                ongoing = false,
                isNap = sessions.size == 1 && inBed <= NAP_MAX_MS,
                score = scored.score,
                stages = scored.stages,
                bandStages = bandStages(scored),
                readings = readingsOf(sessions),
                note = note,
            ),
        )
    }

    /**
     * "So far": the score and the band follow every new stage, readings are
     * fetched only past the last one held, and once the session is closed
     * ("I'm up") the screen turns into the closed night.
     */
    private suspend fun observeOngoing(sessions: List<SleepSession>, night: LocalDate, note: PreSleepNote?) = coroutineScope {
        val startMs = sessions.first().startMs
        val readings = ArrayList<SleepReading>()
        val live = launch {
            repository.observeStages(startMs, Long.MAX_VALUE).collect { stages ->
                val nowMs = System.currentTimeMillis()
                val from = readings.lastOrNull()?.let { it.timestampMs + 1 } ?: startMs
                readings += withContext(Dispatchers.IO) { store.use { sleepReadingDao().getBetween(from, nowMs) } }
                _state.value = NightDetailState.Ready(
                    NightDetail(
                        night = night,
                        startMs = startMs,
                        endMs = nowMs,
                        inBedMs = nowMs - startMs,
                        ongoing = true,
                        isNap = false,
                        score = SleepScore.compute(stages, startMs, nowMs, ongoing = true),
                        stages = stages,
                        bandStages = stages,
                        readings = readings.toList(),
                        note = note,
                    ),
                )
            }
        }
        while (true) {
            delay(CLOSED_CHECK_MS)
            val fresh = withContext(Dispatchers.IO) {
                store.use { sessions.mapNotNull { sleepSessionDao().getById(it.id) } }.sortedBy { it.startMs }
            }
            if (fresh.isNotEmpty() && fresh.all { it.endMs != null }) {
                live.cancel()
                showClosed(fresh, night, note)
                break
            }
        }
    }

    private suspend fun readingsOf(sessions: List<SleepSession>): List<SleepReading> = withContext(Dispatchers.IO) {
        store.use { sessions.flatMap { sleepReadingDao().getBetween(it.startMs, it.endMs!!) } }
    }
}
