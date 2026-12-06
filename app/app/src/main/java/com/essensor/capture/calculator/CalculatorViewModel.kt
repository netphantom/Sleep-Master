package com.essensor.capture.calculator

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.essensor.capture.nightOf
import com.essensor.capture.nights.Habit
import com.essensor.capture.nights.NightRepository
import com.essensor.capture.nights.dayTypeOf
import com.essensor.capture.nights.habitFor
import com.essensor.capture.nights.measuredLatencyMinutes
import com.essensor.capture.settings.CalculatorPrefs
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.time.LocalTime
import java.time.ZoneId

/** Minutes to fall asleep and whether they were measured (else the saved default). */
data class Latency(val minutes: Int, val measured: Boolean)

/**
 * Where the wake-up wheel starts: the habitual wake-up of tonight's kind of
 * day, otherwise a full night (8 h) from [now], on the hour.
 */
fun defaultWakeTime(habit: Habit?, now: LocalTime): LocalTime =
    habit?.wakeTime ?: now.plusHours(8).withMinute(0).withSecond(0).withNano(0)

/** How many recent nights are scored to find the measured time to fall asleep. */
private const val LATENCY_NIGHTS = 40

class CalculatorViewModel(application: Application) : AndroidViewModel(application) {
    private val zone = ZoneId.systemDefault()
    private val repository = NightRepository.from(application, zone)

    private val _latency = MutableStateFlow(Latency(CalculatorPrefs.getFallAsleepMinutes(application), measured = false))
    val latency: StateFlow<Latency> = _latency.asStateFlow()

    /** Null until the nights are read; then [defaultWakeTime]. */
    private val _suggestedWake = MutableStateFlow<LocalTime?>(null)
    val suggestedWake: StateFlow<LocalTime?> = _suggestedWake.asStateFlow()

    init {
        viewModelScope.launch {
            val nights = repository.nightsAndNaps().nights.takeLast(LATENCY_NIGHTS).map { repository.scored(it) }
            measuredLatencyMinutes(nights)?.let { _latency.value = Latency(it, measured = true) }
            val tonight = dayTypeOf(nightOf(System.currentTimeMillis(), zone))
            _suggestedWake.value = defaultWakeTime(habitFor(tonight, nights, zone), LocalTime.now(zone))
        }
    }
}
