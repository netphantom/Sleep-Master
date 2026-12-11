package com.essensor.capture.home

import android.app.Application
import com.essensor.capture.isBluetoothOn
import android.content.Intent
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.essensor.capture.CoreReading
import com.essensor.capture.PermissionsUtil
import com.essensor.capture.SensorConnectionService
import com.essensor.capture.SleepMasterApp
import com.essensor.capture.staging.requestRestage
import com.essensor.capture.SleepStore
import com.essensor.capture.SleepStageEpoch
import com.essensor.capture.nightOf
import com.essensor.capture.nights.DayType
import com.essensor.capture.nights.Habit
import com.essensor.capture.nights.NightRepository
import com.essensor.capture.nights.ScoredNight
import com.essensor.capture.nights.dayTypeOf
import com.essensor.capture.nights.habitFor
import com.essensor.capture.nights.measuredLatencyMinutes
import com.essensor.capture.nights.recommendedBedtime
import com.essensor.capture.notes.ChecklistItem
import com.essensor.capture.notes.PreSleepNote
import com.essensor.capture.notes.toggled
import com.essensor.capture.sensor.SensorLink
import com.essensor.capture.sensor.SensorPrefs
import com.essensor.capture.sensor.SensorServiceBinding
import com.essensor.capture.sensor.shouldStartMonitoring
import com.essensor.capture.settings.CalculatorPrefs
import com.essensor.capture.settings.SettingsPrefs
import com.essensor.capture.settings.isOutOfRange
import com.essensor.capture.staging.SleepScore
import com.essensor.capture.staging.SleepScoreResult
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId

private const val STATE_POLL_MS = 5_000L

/** How many recent nights are scored: enough for 14 of each day type. */
private const val SCORED_NIGHTS = 40

/** The live part of "in bed": the score so far over the stages computed until now. */
data class LiveNight(val startMs: Long, val nowMs: Long, val stages: List<SleepStageEpoch>, val score: SleepScoreResult)

/** "In bed by" advice for the "before sleep" state. */
data class BedtimeAdvice(val bedBy: LocalTime, val wake: LocalTime, val latencyMinutes: Int)

/**
 * The Notte tab: which state to show ([nightMode]) and its data. Every 5 s it
 * checks permissions and Bluetooth, restarts monitoring that the silence
 * watchdog stopped, and recomputes the state; in bed it also follows heart
 * rate and breathing as the service publishes them.
 */
class NightViewModel(application: Application) : AndroidViewModel(application) {
    private val zone: ZoneId = ZoneId.systemDefault()
    private val repository = NightRepository.from(application, zone)
    private val store = SleepStore.get(application)

    private val _mode = MutableStateFlow<NightMode?>(null)
    val mode: StateFlow<NightMode?> = _mode.asStateFlow()

    private val _banner = MutableStateFlow<ConnectionCardState>(ConnectionCardState.Active)
    val banner: StateFlow<ConnectionCardState> = _banner.asStateFlow()

    private val _link = MutableStateFlow(SensorPrefs.lastKnown(application) ?: SensorLink.NONE)
    val link: StateFlow<SensorLink> = _link.asStateFlow()

    private val _reading = MutableStateFlow(CoreReading.EMPTY)
    val reading: StateFlow<CoreReading> = _reading.asStateFlow()
    private val _hrOutOfRange = MutableStateFlow(false)
    val hrOutOfRange: StateFlow<Boolean> = _hrOutOfRange.asStateFlow()
    private val _rrOutOfRange = MutableStateFlow(false)
    val rrOutOfRange: StateFlow<Boolean> = _rrOutOfRange.asStateFlow()

    /** The scored version of the night shown in "after sleep". */
    private val _lastScored = MutableStateFlow<ScoredNight?>(null)
    val lastScored: StateFlow<ScoredNight?> = _lastScored.asStateFlow()

    /** Scores of the last 7 recorded nights, oldest first (null = no score). */
    private val _lastSeven = MutableStateFlow<List<Pair<java.time.LocalDate, Int?>>>(emptyList())
    val lastSeven: StateFlow<List<Pair<java.time.LocalDate, Int?>>> = _lastSeven.asStateFlow()

    private val _live = MutableStateFlow<LiveNight?>(null)
    val live: StateFlow<LiveNight?> = _live.asStateFlow()

    private val _advice = MutableStateFlow<BedtimeAdvice?>(null)
    val advice: StateFlow<BedtimeAdvice?> = _advice.asStateFlow()

    /** Whether the after-sleep screen shows tonight's notes ([showsTonightNotes]). */
    private val _tonightNotesOpen = MutableStateFlow(false)
    val tonightNotesOpen: StateFlow<Boolean> = _tonightNotesOpen.asStateFlow()

    private val _tonightNote = MutableStateFlow<PreSleepNote?>(null)
    val tonightNote: StateFlow<PreSleepNote?> = _tonightNote.asStateFlow()

    private val binding = SensorServiceBinding(application, viewModelScope, create = true)

    /** True once the service is bound: until then "I'm up" would not reach it. */
    val serviceReady: StateFlow<Boolean> = binding.service
        .map { it != null }
        .stateIn(viewModelScope, SharingStarted.Eagerly, false)

    private var scoredKey: List<Pair<List<Long>, Long>>? = null
    private var scoredAtMs = 0L
    private var scored: List<ScoredNight> = emptyList()
    private var habits: Map<DayType, Habit> = emptyMap()
    private var liveJob: Job? = null
    private var liveStartMs: Long? = null

    private var pollJob: Job? = null
    private var tonightNoteLoaded = false

    init {
        binding.bind()
        viewModelScope.launch { binding.link.filterNotNull().collect { _link.value = it } }
    }

    /**
     * The 5 s check (and, in bed, the live reading) runs only while the tab is
     * on screen: the ViewModel outlives it under the other tabs and in the background.
     */
    fun onScreenStarted() {
        if (pollJob != null) return
        pollJob = viewModelScope.launch {
            while (true) {
                checkConnection()
                refresh()
                delay(STATE_POLL_MS)
            }
        }
    }

    fun onScreenStopped() {
        pollJob?.cancel()
        pollJob = null
        stopLive()
    }

    private fun checkConnection() {
        val context = getApplication<Application>()
        val permissionsGranted = PermissionsUtil.connection().all {
            context.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED
        }
        val bluetoothEnabled = context.isBluetoothOn()
        _banner.value = computeConnectionCardState(permissionsGranted, bluetoothEnabled)
        // Asks the service itself: after the silence watchdog stopped monitoring, an open Notte starts it again.
        if (shouldStartMonitoring(permissionsGranted, bluetoothEnabled, binding.monitoring.value)) {
            ContextCompat.startForegroundService(context, Intent(context, SensorConnectionService::class.java))
        }
    }

    private suspend fun refresh() {
        val nowMs = System.currentTimeMillis()
        val all = repository.nightsAndNaps().nights
        val recent = all.takeLast(SCORED_NIGHTS)
        val key = recent.map { it.sessionIds to it.endMs }
        // Stages of a closed night can still arrive (backfill): rescore every minute too.
        if (key != scoredKey || nowMs - scoredAtMs > 60_000L) {
            scored = recent.map { repository.scored(it) }
            scoredKey = key
            scoredAtMs = nowMs
            habits = DayType.entries.mapNotNull { t -> habitFor(t, scored, zone)?.let { t to it } }.toMap()
            _lastSeven.value = scored.takeLast(7).map { it.night.night to (it.score as? SleepScoreResult.Scored)?.score }
        }
        val ongoing = store.use { sleepSessionDao().getOngoing() }
        val mode = nightMode(nowMs, ongoing, all.lastOrNull(), habits, zone)
        _mode.value = mode
        _lastScored.value = (mode as? NightMode.AfterSleep)?.night?.let { n -> scored.lastOrNull { it.night.sessionIds == n.sessionIds } }
        _advice.value = (mode as? NightMode.BeforeSleep)?.habit?.let { adviceFor(it) }
        val tonightNight = nightOf(nowMs, zone)
        _tonightNotesOpen.value = mode is NightMode.AfterSleep && showsTonightNotes(mode.night?.night, tonightNight)
        val tonight = tonightNight.toEpochDay()
        val held = _tonightNote.value
        if (shouldReloadTonightNote(held, tonight, tonightNoteLoaded)) {
            val read = store.use { preSleepNoteDao().getByDay(tonight) }
            // A tap that landed while reading wins: the read is older than it.
            if (_tonightNote.compareAndSet(held, read)) tonightNoteLoaded = true
        }
        if (mode is NightMode.InBed) startLive(mode.sessionStartMs) else stopLive()
    }

    /** 5 cycles before the usual wake-up of tonight's kind of day. */
    private fun adviceFor(habit: Habit): BedtimeAdvice {
        val context = getApplication<Application>()
        val latency = measuredLatencyMinutes(scored) ?: CalculatorPrefs.getFallAsleepMinutes(context)
        val bedBy = recommendedBedtime(habit.wakeTime, latency, CalculatorPrefs.getCycleMinutes(context))
        return BedtimeAdvice(bedBy, habit.wakeTime, latency)
    }

    private fun startLive(startMs: Long) {
        if (liveJob != null && liveStartMs == startMs) return
        stopLive()
        liveStartMs = startMs
        liveJob = viewModelScope.launch {
            launch {
                repository.observeStages(startMs, Long.MAX_VALUE).collect { stages ->
                    val now = System.currentTimeMillis()
                    _live.value = LiveNight(startMs, now, stages, SleepScore.compute(stages, startMs, now, ongoing = true))
                }
            }
            binding.reading.collect { onLiveReading(it) }
        }
    }

    private fun stopLive() {
        liveJob?.cancel()
        liveJob = null
        liveStartMs = null
        _live.value = null
    }

    private fun onLiveReading(current: CoreReading) {
        val context = getApplication<Application>()
        _reading.value = current
        _hrOutOfRange.value = isOutOfRange(current.heartRateBpm, SettingsPrefs.getHrMin(context), SettingsPrefs.getHrMax(context), current.heartRateReliable)
        _rrOutOfRange.value = isOutOfRange(current.respRateBpm, SettingsPrefs.getRrMin(context), SettingsPrefs.getRrMax(context), current.respRateReliable)
    }

    /** "I'm up": closes the ongoing session; monitoring goes on (see SensorConnectionService.endSession). */
    fun endSession() {
        binding.service.value?.endSession()
        viewModelScope.launch {
            delay(500)
            refresh()
        }
    }

    fun onNoteToggled(item: ChecklistItem) {
        val epochDay = nightOf(Instant.now(), zone).toEpochDay()
        val current = _tonightNote.value?.takeIf { it.epochDay == epochDay } ?: PreSleepNote(epochDay = epochDay)
        val updated = current.toggled(item)
        _tonightNote.value = updated
        viewModelScope.launch {
            store.use { preSleepNoteDao().upsert(updated) }
            // The pets note changes how the night is staged.
            if (item == ChecklistItem.PETS) requestRestage(getApplication<SleepMasterApp>().runningService)
        }
    }

    override fun onCleared() {
        binding.close()
    }
}

/**
 * Whether tonight's note must be read again: on the first load or a new
 * evening. A note already held for tonight is never re-read, so a tap still
 * being saved is not reverted on screen.
 */
fun shouldReloadTonightNote(held: PreSleepNote?, tonightEpochDay: Long, loaded: Boolean): Boolean =
    !loaded || held == null || held.epochDay != tonightEpochDay
