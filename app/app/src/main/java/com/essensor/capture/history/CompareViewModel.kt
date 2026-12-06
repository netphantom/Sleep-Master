package com.essensor.capture.history

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import com.essensor.capture.SleepStore
import com.essensor.capture.nightOf
import com.essensor.capture.nights.NightRepository
import com.essensor.capture.nights.PeriodKind
import com.essensor.capture.nights.PeriodRange
import com.essensor.capture.nights.PeriodStats
import com.essensor.capture.nights.ScoredNight
import com.essensor.capture.nights.currentAndPrevious
import com.essensor.capture.nights.dayByDay
import com.essensor.capture.nights.periodStats
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.ZoneId

data class Comparison(
    val kind: PeriodKind,
    val current: PeriodRange,
    val previous: PeriodRange,
    val currentStats: PeriodStats,
    val previousStats: PeriodStats,
    val currentDays: List<Int?>,
    val previousDays: List<Int?>,
)

private const val KIND_KEY = "compareKind"

/** The period in progress against the one before, week or month. */
class CompareViewModel(application: Application, private val handle: SavedStateHandle) : AndroidViewModel(application) {
    private val zone = ZoneId.systemDefault()
    private val repository = NightRepository.from(application, zone)
    private val store = SleepStore.get(application)

    private val _kind = MutableStateFlow(handle.get<String>(KIND_KEY)?.let { PeriodKind.valueOf(it) } ?: PeriodKind.WEEK)
    val kind: StateFlow<PeriodKind> = _kind.asStateFlow()

    private val _comparison = MutableStateFlow<Comparison?>(null)
    val comparison: StateFlow<Comparison?> = _comparison.asStateFlow()

    private var job: Job? = null

    init {
        load()
    }

    fun onKindChanged(kind: PeriodKind) {
        if (kind == _kind.value) return
        _kind.value = kind
        handle[KIND_KEY] = kind.name
        load()
    }

    private fun load() {
        val kind = _kind.value
        job?.cancel()
        job = viewModelScope.launch {
            val today = nightOf(System.currentTimeMillis(), zone)
            val (current, previous) = currentAndPrevious(kind, today)
            val nights = repository.scoredBetween(previous.from, current.to)
            val heartRates = heartRateByNight(nights)
            fun inRange(r: PeriodRange) = nights.filter { it.night.night in r.from..r.to }
            _comparison.value = Comparison(
                kind = kind,
                current = current,
                previous = previous,
                currentStats = periodStats(inRange(current), heartRates, zone),
                previousStats = periodStats(inRange(previous), heartRates, zone),
                currentDays = dayByDay(current, inRange(current)),
                previousDays = dayByDay(previous, inRange(previous)),
            )
        }
    }

    /** Mean of the reliable heart rate readings of each night. */
    private suspend fun heartRateByNight(nights: List<ScoredNight>): Map<LocalDate, Double> = withContext(Dispatchers.IO) {
        nights.mapNotNull { n ->
            val rates = n.night.sessions
                .flatMap { s -> store.use { sleepReadingDao().getBetween(s.startMs, s.endMs!!) } }
                .filter { it.heartRateReliable }
                .map { it.heartRateBpm }
            if (rates.isEmpty()) null else n.night.night to rates.average()
        }.toMap()
    }
}
