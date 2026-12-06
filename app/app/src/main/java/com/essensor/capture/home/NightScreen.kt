package com.essensor.capture.home

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.viewmodel.compose.viewModel
import com.essensor.capture.CoreReading
import com.essensor.capture.R
import com.essensor.capture.nights.ScoredNight
import com.essensor.capture.nights.bandStages
import com.essensor.capture.onboarding.OnboardingPrefs
import com.essensor.capture.sensor.SensorLink
import com.essensor.capture.staging.SleepScoreResult
import com.essensor.capture.ui.components.GlassCard
import com.essensor.capture.ui.components.LiveDot
import com.essensor.capture.ui.components.RingSize
import com.essensor.capture.ui.components.ScoreRing
import com.essensor.capture.ui.components.SleepWakeBand
import com.essensor.capture.ui.components.sleepWakeSegments
import com.essensor.capture.ui.theme.NightPalette
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import kotlin.math.roundToInt

/**
 * The first tab: after sleep, in bed or before sleep.
 * [onOpenNight] gets the night's session ids joined by commas.
 */
@Composable
fun NightScreen(onOpenNight: (String) -> Unit, viewModel: NightViewModel = viewModel()) {
    val mode by viewModel.mode.collectAsState()
    val banner by viewModel.banner.collectAsState()
    val link by viewModel.link.collectAsState()
    val lastSeven by viewModel.lastSeven.collectAsState()

    LifecycleStartEffect(viewModel) {
        viewModel.onScreenStarted()
        onStopOrDispose { viewModel.onScreenStopped() }
    }

    val context = LocalContext.current
    // Once-ever popup (see OnboardingPrefs.isWelcomeShown), on top of a usable tab.
    var showWelcome by remember { mutableStateOf(!OnboardingPrefs.isWelcomeShown(context)) }
    if (showWelcome) {
        WelcomeDialog(onDismiss = {
            OnboardingPrefs.setWelcomeShown(context)
            showWelcome = false
        })
    }

    Column(
        Modifier
            .fillMaxSize()
            .testTag("nightScreen")
            .verticalScroll(rememberScrollState())
            
            .padding(horizontal = 18.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        NightBanner(banner)
        when (val m = mode) {
            null -> Unit
            NightMode.Empty -> EmptyNight(link)
            is NightMode.InBed -> {
                val live by viewModel.live.collectAsState()
                val reading by viewModel.reading.collectAsState()
                val hrOut by viewModel.hrOutOfRange.collectAsState()
                val rrOut by viewModel.rrOutOfRange.collectAsState()
                val ready by viewModel.serviceReady.collectAsState()
                InBedNight(m.sessionStartMs, live, reading, hrOut, rrOut, ready, viewModel::endSession)
            }
            is NightMode.BeforeSleep -> {
                val advice by viewModel.advice.collectAsState()
                val note by viewModel.tonightNote.collectAsState()
                Column(Modifier.testTag("nightModeBefore"), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    SensorStatusLine(link)
                    BigLabel(stringResource(R.string.night_before_sleep_title))
                    advice?.let { BedByCard(it) }
                    NotePills(stringResource(R.string.notes_card_title_tonight), note, viewModel::onNoteToggled)
                    LastNightsCard(lastSeven)
                }
            }
            is NightMode.AfterSleep -> {
                val lastScored by viewModel.lastScored.collectAsState()
                Column(Modifier.testTag("nightModeAfter"), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    val night = m.night
                    if (night == null) {
                        SensorStatusLine(link)
                        GlassCard { Text(stringResource(R.string.night_none_recent), fontSize = 15.sp) }
                    } else {
                        AfterSleepNight(
                            scored = lastScored?.takeIf { it.night.sessionIds == night.sessionIds },
                            startMs = night.startMs,
                            endMs = night.endMs,
                            date = night.night,
                            onOpen = { onOpenNight(night.sessionIds.joinToString(",")) },
                        )
                    }
                    val notesOpen by viewModel.tonightNotesOpen.collectAsState()
                    if (notesOpen) {
                        val note by viewModel.tonightNote.collectAsState()
                        Box(Modifier.testTag("afterSleepNotes")) {
                            NotePills(stringResource(R.string.notes_card_title_this_evening), note, viewModel::onNoteToggled)
                        }
                    }
                    LastNightsCard(lastSeven)
                }
            }
        }
    }
}

@Composable
private fun EmptyNight(link: SensorLink) {
    Column(Modifier.testTag("nightModeEmpty"), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        SensorStatusLine(link)
        GlassCard {
            Text(stringResource(R.string.night_empty_title), fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(6.dp))
            MutedText(stringResource(R.string.night_empty_body))
        }
    }
}

@Composable
private fun AfterSleepNight(scored: ScoredNight?, startMs: Long, endMs: Long, date: java.time.LocalDate, onOpen: () -> Unit) {
    val zone = ZoneId.systemDefault()
    val dateText = date.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM))
    Column {
        MutedText(stringResource(R.string.night_sleep_times, dateText, clock(startMs, zone), clock(endMs, zone)))
        BigLabel(stringResource(R.string.night_last_sleep))
    }
    Centered { ScoreRing(scored?.score, RingSize.LARGE, useBandColor = true) }
    GlassCard(onClick = onOpen) {
        BreakdownRow((scored?.score as? SleepScoreResult.Scored)?.breakdown, live = false)
        Gap()
        SleepWakeBand(
            sleepWakeSegments(scored?.let { bandStages(it) }.orEmpty(), startMs, endMs),
            clock(startMs, zone),
            clock(endMs, zone),
        )
    }
}

@Composable
private fun InBedNight(
    startMs: Long,
    live: LiveNight?,
    reading: CoreReading,
    hrOut: Boolean,
    rrOut: Boolean,
    canEnd: Boolean,
    onEnd: () -> Unit,
) {
    val zone = ZoneId.systemDefault()
    Column(Modifier.testTag("nightModeInBed"), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            LiveDot(active = true)
            Spacer(Modifier.padding(start = 8.dp))
            Text(stringResource(R.string.night_monitoring_since, clock(startMs, zone)), fontSize = 13.sp, color = NightPalette.Live)
        }
        BigLabel(stringResource(R.string.night_so_far))
        Centered {
            ScoreRing(live?.score, RingSize.MEDIUM)
            if (live?.score is SleepScoreResult.InsufficientData) {
                Gap(8)
                MutedText(stringResource(R.string.score_insufficient_so_far), Modifier.testTag("scoreInsufficient"))
            }
        }
        GlassCard {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                LiveValue(
                    if (reading.heartRateReliable && reading.heartRateBpm > 0) stringResource(R.string.live_bpm, reading.heartRateBpm.roundToInt()) else "—",
                    stringResource(R.string.live_hr_label),
                    hrOut,
                )
                LiveValue(
                    if (reading.respRateReliable && reading.respRateBpm > 0) stringResource(R.string.live_rpm, reading.respRateBpm.roundToInt()) else "—",
                    stringResource(R.string.live_rr_label),
                    rrOut,
                )
            }
        }
        GlassCard {
            BreakdownRow((live?.score as? SleepScoreResult.Scored)?.breakdown, live = true)
            Gap()
            val nowMs = live?.nowMs ?: System.currentTimeMillis()
            SleepWakeBand(
                sleepWakeSegments(live?.stages.orEmpty(), startMs, nowMs),
                clock(startMs, zone),
                stringResource(R.string.night_band_updated, clock(nowMs, zone)),
            )
        }
        EndSessionButton(enabled = canEnd, onClick = onEnd)
    }
}

@Composable
private fun LiveValue(value: String, label: String, outOfRange: Boolean) {
    Column {
        Text(value, fontSize = 24.sp, fontWeight = FontWeight.Bold, color = if (outOfRange) NightPalette.Bad else NightPalette.Text)
        MutedText(label)
    }
}

@Composable
private fun BedByCard(advice: BedtimeAdvice) {
    GlassCard {
        Text(stringResource(R.string.night_bed_by, clock(advice.bedBy)), fontSize = 30.sp, fontWeight = FontWeight.Bold, color = NightPalette.AccentLight)
        Gap(6)
        MutedText(stringResource(R.string.night_bed_by_detail, clock(advice.wake), advice.latencyMinutes))
    }
}
