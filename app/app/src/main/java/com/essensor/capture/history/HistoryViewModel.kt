package com.essensor.capture.history

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import com.essensor.capture.SleepStore
import com.essensor.capture.SleepSession
import com.essensor.capture.nights.Nap
import com.essensor.capture.nights.groupNights
import com.essensor.capture.nights.NightRepository
import com.essensor.capture.nights.NightsAndNaps
import com.essensor.capture.nights.ScoredNight
import com.essensor.capture.SleepMasterApp
import com.essensor.capture.staging.requestRestage
import com.essensor.capture.notes.ChecklistItem
import com.essensor.capture.notes.PreSleepNote
import com.essensor.capture.notes.toggled
import com.essensor.capture.staging.SleepScoreResult
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId

/** What the calendar shows under a tapped day: its night, its naps and that evening's notes. */
data class DayPanel(val date: LocalDate, val nights: List<ScoredNight>, val naps: List<Nap>)

class HistoryViewModel(
    application: Application,
    savedStateHandle: SavedStateHandle,
) : AndroidViewModel(application) {
    private val store = SleepStore.get(application)
    private val zone = ZoneId.systemDefault()
    private val repository = NightRepository.from(application, zone)

    // Read once from the nav route's optional "date" arg; SavedStateViewModelFactory
    // fills the handle before this ViewModel exists, so there is no seeding race.
    private val initialDate: LocalDate? =
        savedStateHandle.get<String>("date")?.let { runCatching { LocalDate.parse(it) }.getOrNull() }

    private val _visibleMonth = MutableStateFlow(initialDate?.let(YearMonth::from) ?: YearMonth.now(zone))
    val visibleMonth: StateFlow<YearMonth> = _visibleMonth.asStateFlow()

    private val _selectedDate = MutableStateFlow(initialDate)
    val selectedDate: StateFlow<LocalDate?> = _selectedDate.asStateFlow()

    /** Scores of the nights loaded so far, by `nightOf`. */
    private val _scores = MutableStateFlow<Map<LocalDate, SleepScoreResult>>(emptyMap())
    val scores: StateFlow<Map<LocalDate, SleepScoreResult>> = _scores.asStateFlow()

    private val _napCounts = MutableStateFlow<Map<LocalDate, Int>>(emptyMap())
    val napCounts: StateFlow<Map<LocalDate, Int>> = _napCounts.asStateFlow()

    /** null until loaded; true when not a single night or nap is recorded. */
    private val _empty = MutableStateFlow<Boolean?>(null)
    val empty: StateFlow<Boolean?> = _empty.asStateFlow()

    private val _panel = MutableStateFlow<DayPanel?>(null)
    val panel: StateFlow<DayPanel?> = _panel.asStateFlow()

    private val _noteForSelectedDate = MutableStateFlow<PreSleepNote?>(null)
    val noteForSelectedDate: StateFlow<PreSleepNote?> = _noteForSelectedDate.asStateFlow()

    /** null while correlations are still being computed. */
    private val _correlations = MutableStateFlow<List<ItemCorrelation>?>(null)
    val correlations: StateFlow<List<ItemCorrelation>?> = _correlations.asStateFlow()

    /** The score with and without each note; null while still being computed. */
    private val _effects = MutableStateFlow<List<ScoreEffect?>?>(null)
    val effects: StateFlow<List<ScoreEffect?>?> = _effects.asStateFlow()

    private var all: NightsAndNaps? = null
    private val scoredCache = HashMap<LocalDate, ScoredNight>()

    // A day switch or a toggle must both cancel a still-running note load:
    // a stale read landing after a toggle would revert it on screen.
    private var noteLoadJob: Job? = null
    private var monthJob: Job? = null
    private var panelJob: Job? = null

    init {
        viewModelScope.launch {
            val loaded = repository.nightsAndNaps()
            all = loaded
            _empty.value = loaded.nights.isEmpty() && loaded.naps.isEmpty()
            _napCounts.value = loaded.naps.groupingBy { it.night }.eachCount()
            loadMonth(_visibleMonth.value)
            refreshPanel()
            loadEffects()
            loadCorrelations(store.use { sleepSessionDao().getAll() })
        }
        loadNoteForSelectedDate()
    }

    /** Scores the nights of [month] (and the padding days around it) once each. */
    private suspend fun loadMonth(month: YearMonth) {
        val nights = all?.nights ?: return
        val from = month.atDay(1).minusDays(7)
        val to = month.atEndOfMonth().plusDays(14)
        val missing = nights.filter { it.night in from..to && it.night !in scoredCache }
        if (missing.isEmpty()) return
        for (n in missing) scoredCache[n.night] = repository.scored(n)
        _scores.value = scoredCache.mapValues { it.value.score }
    }

    private suspend fun refreshPanel() {
        val date = _selectedDate.value
        val loaded = all
        if (date == null || loaded == null) {
            _panel.value = null
            return
        }
        val nights = loaded.nights.filter { it.night == date }.map { n -> scoredCache.getOrPut(n.night) { repository.scored(n) } }
        _panel.value = DayPanel(date, nights, loaded.naps.filter { it.night == date })
    }

    /** Every night is scored once (cached), then measured against the notes. */
    private suspend fun loadEffects() {
        val nights = all?.nights ?: return
        val scored = nights.map { n -> scoredCache.getOrPut(n.night) { repository.scored(n) } }
        _scores.value = scoredCache.mapValues { it.value.score }
        _effects.value = scoreEffects(store.use { preSleepNoteDao().getAll() }, scored)
    }

    private fun loadNoteForSelectedDate() {
        noteLoadJob?.cancel()
        noteLoadJob = viewModelScope.launch {
            _noteForSelectedDate.value = _selectedDate.value?.let { store.use { preSleepNoteDao().getByDay(it.toEpochDay()) } }
        }
    }

    /** Nights only: naps stay out of what the notes are measured on. */
    private suspend fun loadCorrelations(sessions: List<SleepSession>) {
        val sessionsByDay = store.use {
            groupNights(sessions, zone).nights.associate { n ->
                n.night to n.sessions.map { session -> sessionMetricsOf(session, sleepReadingDao().getBetween(session.startMs, session.endMs!!)) }
            }
        }
        _correlations.value = correlateNotes(store.use { preSleepNoteDao().getAll() }, sessionsByDay)
    }

    /** Tap on a calendar day: selects it, or deselects it if it was already selected. */
    fun onDaySelected(date: LocalDate) {
        _selectedDate.value = toggleSelectedDate(_selectedDate.value, date)
        // A slower panel of the day tapped before must not land after this one.
        panelJob?.cancel()
        panelJob = viewModelScope.launch { refreshPanel() }
        loadNoteForSelectedDate()
    }

    fun onMonthChanged(month: YearMonth) {
        val clamped = clampMonthNavigation(month, Instant.now(), zone)
        _visibleMonth.value = clamped
        monthJob?.cancel()
        monthJob = viewModelScope.launch { loadMonth(clamped) }
    }

    /**
     * Toggles one item for the selected day. Cancels a pending note load first,
     * and reuses the held note only if it is this day's, so a leftover note of
     * another day never carries its epochDay into the upsert.
     */
    fun onNoteToggled(item: ChecklistItem) {
        val date = _selectedDate.value ?: return
        noteLoadJob?.cancel()
        val epochDay = date.toEpochDay()
        val current = _noteForSelectedDate.value?.takeIf { it.epochDay == epochDay } ?: PreSleepNote(epochDay = epochDay)
        val updated = current.toggled(item)
        _noteForSelectedDate.value = updated
        viewModelScope.launch {
            store.use { preSleepNoteDao().upsert(updated) }
            // The pets note changes how that night is staged.
            if (item == ChecklistItem.PETS) requestRestage(getApplication<SleepMasterApp>().runningService)
            loadEffects()
            loadCorrelations(store.use { sleepSessionDao().getAll() })
        }
    }
}
