package com.essensor.capture.calculator

import androidx.compose.foundation.BorderStroke
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.Surface
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.essensor.capture.ui.theme.NightPalette
import ai.asleep.compose.wheelpicker.PeriodPosition
import ai.asleep.compose.wheelpicker.TimeFormat as WheelTimeFormat
import ai.asleep.compose.wheelpicker.TimePicker as WheelTimePicker
import android.text.format.DateFormat
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Alarm
import androidx.compose.material.icons.filled.Bedtime
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.essensor.capture.R
import com.essensor.capture.settings.CalculatorPrefs
import java.time.LocalTime

private enum class Mode { BEDTIME, WAKE }

// +30% over the original 48.dp row height, per Fabio's UX note (2026-08-05):
// the wheel read as too small/cramped at the old size.
private val WHEEL_ITEM_HEIGHT = 62.dp

// The wheel picker's own scroll position is saveable internally (survives Activity
// recreation, e.g. rotation), but plain remember is not -- without this Saver,
// selectedTime would silently reset to "now + 1h" on rotation while the wheel still
// displayed whatever the user had picked, desyncing the Calculate button's result
// from what's on screen.
private val LocalTimeSaver = Saver<LocalTime, Int>(
    save = { it.toSecondOfDay() },
    restore = { LocalTime.ofSecondOfDay(it.toLong()) },
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CalculatorScreen(viewModel: CalculatorViewModel = viewModel()) {
    val context = LocalContext.current
    val latency by viewModel.latency.collectAsState()
    var mode by remember { mutableStateOf(Mode.BEDTIME) }
    var results by remember { mutableStateOf<List<SleepCycleSuggestion>>(emptyList()) }

    val fallAsleepMinutes = latency.minutes
    val cycleMinutes = CalculatorPrefs.getCycleMinutes(context)
    val cycleCount = CalculatorPrefs.getCycleCount(context)
    val timeFormat = CalculatorPrefs.getTimeFormat(context)
    val showEstimatedSleepLength = CalculatorPrefs.getShowEstimatedSleepLength(context)
    val showNumberOfCycles = CalculatorPrefs.getShowNumberOfCycles(context)
    val systemIs24Hour = DateFormat.is24HourFormat(context)
    val amLabel = stringResource(R.string.calculator_am_label)
    val pmLabel = stringResource(R.string.calculator_pm_label)

    // Finally lets the wheel picker itself honor the user's Settings > Calculator
    // > "Formato ora" choice, unlike the old Material3 TimePicker which always
    // followed the raw system format regardless of this preference.
    val wheelUse24Hour = when (timeFormat) {
        TimeFormat.AUTO -> systemIs24Hour
        TimeFormat.H12 -> false
        TimeFormat.H24 -> true
    }

    var selectedTime by rememberSaveable(stateSaver = LocalTimeSaver) {
        mutableStateOf(defaultWakeTime(null, LocalTime.now()))
    }
    // The wheel starts on the habitual wake-up once it is known, until the user turns it.
    val suggestedWake by viewModel.suggestedWake.collectAsState()
    var userPicked by rememberSaveable { mutableStateOf(false) }
    var wheelSeed by remember { mutableStateOf(0) }
    LaunchedEffect(suggestedWake) {
        val suggested = suggestedWake
        if (!userPicked && suggested != null && suggested != selectedTime) {
            selectedTime = suggested
            wheelSeed++
        }
    }
    val onWheelChange: (LocalTime) -> Unit = {
        if (it != selectedTime) {
            userPicked = true
            selectedTime = it
        }
    }

    // Results computed before the measured time to fall asleep arrived are
    // computed again with it, so they match the line that says "(measured)".
    LaunchedEffect(latency) {
        if (results.isNotEmpty()) {
            results = if (mode == Mode.BEDTIME) {
                suggestedBedtimes(selectedTime, latency.minutes, cycleMinutes, cycleCount)
            } else {
                suggestedWakeTimes(LocalTime.now(), latency.minutes, cycleMinutes, cycleCount)
            }
        }
    }

    Column(modifier = Modifier.fillMaxSize().padding(16.dp)) {
        SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
            SegmentedButton(
                selected = mode == Mode.BEDTIME,
                onClick = {
                    mode = Mode.BEDTIME
                    results = emptyList()
                },
                shape = SegmentedButtonDefaults.itemShape(index = 0, count = 2),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.Bedtime, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.calculator_mode_bedtime))
                }
            }
            SegmentedButton(
                selected = mode == Mode.WAKE,
                onClick = {
                    mode = Mode.WAKE
                    results = emptyList()
                },
                shape = SegmentedButtonDefaults.itemShape(index = 1, count = 2),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.Alarm, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.calculator_mode_wake))
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        Text(
            stringResource(R.string.calculator_screen_description),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        // Only the empty state (no results yet) is vertically centered in the
        // remaining space -- once results exist the screen reverts to a normal
        // top-anchored, scrollable layout (picker, then a label explaining what
        // the times below mean, then the result cards). Centering unconditionally
        // would make the picker shrink into a cramped sliver above a long list of
        // results instead. LazyGridItemScope has no fillParentMaxHeight() (unlike
        // LazyItemScope for LazyColumn/LazyRow), so the empty/non-empty switch
        // happens one level up instead of inside the grid.
        if (results.isEmpty()) {
            Box(modifier = Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                if (mode == Mode.BEDTIME) {
                    BedtimeInput(
                        selectedTime = selectedTime,
                        onTimeChange = onWheelChange,
                        wheelSeed = wheelSeed,
                        wheelUse24Hour = wheelUse24Hour,
                        onCalculate = { results = suggestedBedtimes(selectedTime, fallAsleepMinutes, cycleMinutes, cycleCount) },
                    )
                } else {
                    WakeInput(
                        onCalculate = { results = suggestedWakeTimes(LocalTime.now(), fallAsleepMinutes, cycleMinutes, cycleCount) },
                    )
                }
            }
        } else {
            LazyVerticalGrid(
                columns = GridCells.Fixed(2),
                modifier = Modifier.weight(1f).fillMaxWidth(),
            ) {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    if (mode == Mode.BEDTIME) {
                        BedtimeInput(
                            selectedTime = selectedTime,
                            onTimeChange = onWheelChange,
                        wheelSeed = wheelSeed,
                            wheelUse24Hour = wheelUse24Hour,
                            onCalculate = { results = suggestedBedtimes(selectedTime, fallAsleepMinutes, cycleMinutes, cycleCount) },
                        )
                    } else {
                        WakeInput(
                            onCalculate = { results = suggestedWakeTimes(LocalTime.now(), fallAsleepMinutes, cycleMinutes, cycleCount) },
                        )
                    }
                }
                item(span = { GridItemSpan(maxLineSpan) }) {
                    Spacer(Modifier.height(16.dp))
                    Text(
                        stringResource(
                            if (mode == Mode.BEDTIME) R.string.calculator_results_bedtime_label else R.string.calculator_results_wake_label
                        ),
                        style = MaterialTheme.typography.titleSmall,
                    )
                    Spacer(Modifier.height(8.dp))
                }

                items(results) { suggestion ->
                    ResultCard(suggestion, mode, timeFormat, systemIs24Hour, amLabel, pmLabel, showEstimatedSleepLength, showNumberOfCycles)
                }
            }
        }
        LatencyLine(latency)
    }
}

@Composable
private fun LatencyLine(latency: Latency) {
    Text(
        stringResource(if (latency.measured) R.string.calculator_latency_measured else R.string.calculator_latency_default, latency.minutes),
        fontSize = 12.sp,
        color = NightPalette.TextMuted,
        modifier = Modifier.fillMaxWidth().padding(top = 8.dp).testTag("calculatorLatency"),
    )
}

/** One suggested time; 5 cycles gets the star and the accent, 6 a lighter accent. */
@Composable
private fun ResultCard(
    suggestion: SleepCycleSuggestion,
    mode: Mode,
    timeFormat: TimeFormat,
    systemIs24Hour: Boolean,
    amLabel: String,
    pmLabel: String,
    showEstimatedSleepLength: Boolean,
    showNumberOfCycles: Boolean,
) {
    val highlight = highlightedCycles(suggestion.cycles)
    val border = when (highlight) {
        Highlight.BEST -> NightPalette.Accent
        Highlight.GOOD -> NightPalette.AccentLight.copy(alpha = 0.45f)
        Highlight.NONE -> NightPalette.CardBorder
    }
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = if (highlight == Highlight.BEST) NightPalette.Accent.copy(alpha = 0.18f) else NightPalette.CardFill,
        contentColor = NightPalette.Text,
        border = BorderStroke(if (highlight == Highlight.NONE) 1.dp else 1.5.dp, border),
        modifier = Modifier.padding(4.dp).testTag("calculatorResultCard"),
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    if (mode == Mode.BEDTIME) Icons.Filled.Bedtime else Icons.Filled.Alarm,
                    contentDescription = null,
                    tint = NightPalette.TextMuted,
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    formatTime(suggestion.time, timeFormat, systemIs24Hour, amLabel, pmLabel),
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f),
                )
                if (highlight == Highlight.BEST) {
                    Icon(Icons.Filled.Star, contentDescription = null, tint = NightPalette.Fair, modifier = Modifier.testTag("calculatorResultBest"))
                }
            }
            if (showEstimatedSleepLength) {
                Text(
                    stringResource(R.string.calculator_duration_format, suggestion.totalSleepMinutes / 60, suggestion.totalSleepMinutes % 60),
                    fontSize = 12.sp,
                    color = NightPalette.Text.copy(alpha = 0.75f),
                )
            }
            if (showNumberOfCycles) {
                Text(
                    pluralStringResource(R.plurals.calculator_cycles_format, suggestion.cycles, suggestion.cycles),
                    fontSize = 12.sp,
                    color = NightPalette.Text.copy(alpha = 0.75f),
                )
            }
        }
    }
}

@Composable
private fun BedtimeInput(
    selectedTime: LocalTime,
    onTimeChange: (LocalTime) -> Unit,
    wheelSeed: Int,
    wheelUse24Hour: Boolean,
    onCalculate: () -> Unit,
) {
    Column {
        Text(
            stringResource(R.string.calculator_wake_at),
            fontSize = 14.sp,
            color = NightPalette.TextMuted,
            modifier = Modifier.padding(top = 12.dp, bottom = 4.dp),
        )
        // The library has no built-in boxed-selector style (only thin dividers via
        // dividerColor/dividerThickness), so its own divider is disabled and a
        // bordered Box is overlaid on top instead, matching the box style chosen
        // during brainstorming. itemHeight is pinned explicitly (rather than left
        // at its automatic default) so the overlay's height can match it exactly.
        Box(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxWidth()) {
            // Recreated on a new seed: the library only reads initialTime once.
            key(wheelSeed) { WheelTimePicker(
                initialTime = selectedTime,
                onTimeChange = onTimeChange,
                format = if (wheelUse24Hour) WheelTimeFormat.HOUR_24 else WheelTimeFormat.HOUR_12,
                // Matches formatTime()'s own convention ("%d:%02d %s", suffix
                // last, e.g. "7:30 PM") rather than the library's default START.
                periodPosition = PeriodPosition.END,
                itemHeight = WHEEL_ITEM_HEIGHT,
                dividerThickness = null,
                modifier = Modifier.fillMaxWidth(),
            ) }
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(WHEEL_ITEM_HEIGHT)
                    .border(2.dp, MaterialTheme.colorScheme.primary, RoundedCornerShape(8.dp)),
            )
        }
        Spacer(Modifier.height(16.dp))
        Button(
            onClick = onCalculate,
            colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(stringResource(R.string.calculator_calculate_bedtime))
        }
    }
}

@Composable
private fun WakeInput(onCalculate: () -> Unit) {
    Button(
        onClick = onCalculate,
        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.secondary),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text(stringResource(R.string.calculator_calculate_wake))
    }
}
