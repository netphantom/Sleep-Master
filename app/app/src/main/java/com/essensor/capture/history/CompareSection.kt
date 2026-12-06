package com.essensor.capture.history

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.essensor.capture.R
import com.essensor.capture.home.SectionTitle
import com.essensor.capture.home.clock
import com.essensor.capture.home.durationText
import com.essensor.capture.nights.PeriodKind
import com.essensor.capture.nights.PeriodStats
import com.essensor.capture.nights.delta
import com.essensor.capture.staging.ScoreBreakdown
import com.essensor.capture.staging.SleepScore
import com.essensor.capture.staging.SleepScoreResult
import com.essensor.capture.ui.components.GlassCard
import com.essensor.capture.ui.components.RingSize
import com.essensor.capture.ui.components.ScoreBars
import com.essensor.capture.ui.components.ScoreRing
import com.essensor.capture.ui.theme.NightPalette
import java.time.LocalTime
import java.time.format.TextStyle
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/** Whether a higher value is better, worse, or neither (bedtime, heart rate). */
private enum class Better { HIGHER, LOWER, NEUTRAL }

/** The average score as a ring; no scored night is an empty ring, never 0. */
private fun ringOf(stats: PeriodStats): SleepScoreResult? = stats.avgScore?.roundToInt()?.let {
    SleepScoreResult.Scored(it, SleepScore.bandOf(it), ScoreBreakdown(0.0, 0.0, 0.0, 0.0, 0))
}

/** Signed minutes from [previous] to [current] on the 24 h clock, in -720..720. */
private fun clockDeltaMinutes(current: LocalTime?, previous: LocalTime?): Double? {
    if (current == null || previous == null) return null
    val d = (current.toSecondOfDay() - previous.toSecondOfDay()) / 60
    return (((d + 720) % 1440 + 1440) % 1440 - 720).toDouble()
}

@Composable
fun CompareSection(modifier: Modifier = Modifier, viewModel: CompareViewModel = viewModel()) {
    val kind by viewModel.kind.collectAsState()
    val comparison by viewModel.comparison.collectAsState()
    Column(
        modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 18.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        KindToggle(kind, viewModel::onKindChanged)
        val c = comparison?.takeIf { it.kind == kind } ?: return@Column
        val week = kind == PeriodKind.WEEK
        GlassCard {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                PeriodRing(
                    stringResource(if (week) R.string.compare_this_week else R.string.compare_this_month),
                    c.currentStats,
                    Modifier.weight(1f).testTag("compareCurrent"),
                )
                val d = delta(c.currentStats.avgScore, c.previousStats.avgScore)
                Column(Modifier.weight(0.6f), horizontalAlignment = Alignment.CenterHorizontally) {
                    if (d != null) DeltaText(d, Better.HIGHER, R.string.compare_delta_points, 20)
                }
                PeriodRing(
                    stringResource(if (week) R.string.compare_last_week else R.string.compare_last_month),
                    c.previousStats,
                    Modifier.weight(1f).testTag("comparePrevious"),
                )
            }
        }
        GlassCard {
            SectionTitle(stringResource(R.string.compare_night_by_night))
            Spacer(Modifier.height(10.dp))
            val locale = Locale.getDefault()
            val labels = if (week) {
                (0 until 7).map { c.current.from.plusDays(it.toLong()).dayOfWeek.getDisplayName(TextStyle.NARROW, locale) }
            } else {
                (1..maxOf(c.currentDays.size, c.previousDays.size)).map { if (it == 1 || it % 7 == 1) it.toString() else "" }
            }
            ScoreBars(current = c.currentDays, previous = c.previousDays, labels = labels)
        }
        CompareTable(c.currentStats, c.previousStats)
        Spacer(Modifier.height(8.dp))
    }
}

@Composable
private fun KindToggle(kind: PeriodKind, onChange: (PeriodKind) -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .testTag("compareToggle")
            .clip(RoundedCornerShape(14.dp))
            .background(NightPalette.CardFill)
            .padding(4.dp),
    ) {
        for ((k, label) in listOf(PeriodKind.WEEK to R.string.compare_week, PeriodKind.MONTH to R.string.compare_month)) {
            val on = k == kind
            Surface(
                onClick = { onChange(k) },
                shape = RoundedCornerShape(10.dp),
                color = if (on) NightPalette.Accent.copy(alpha = 0.35f) else Color.Transparent,
                contentColor = if (on) NightPalette.Text else NightPalette.TextMuted,
                modifier = Modifier.weight(1f).testTag("compareKind-${k.name}"),
            ) {
                Text(stringResource(label), textAlign = TextAlign.Center, fontSize = 13.sp, modifier = Modifier.padding(vertical = 7.dp))
            }
        }
    }
}

@Composable
private fun PeriodRing(title: String, stats: PeriodStats, modifier: Modifier) {
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(title, fontSize = 13.sp, color = NightPalette.TextMuted)
        Spacer(Modifier.height(8.dp))
        ScoreRing(ringOf(stats), RingSize.MEDIUM, useBandColor = true)
        Spacer(Modifier.height(6.dp))
        Text(pluralStringResource(R.plurals.compare_nights, stats.nights, stats.nights), fontSize = 12.sp, color = NightPalette.TextMuted)
    }
}

@Composable
private fun DeltaText(value: Double, better: Better, format: Int, size: Int = 13) {
    val rounded = value.roundToInt()
    val color = when {
        rounded == 0 || better == Better.NEUTRAL -> NightPalette.TextMuted
        (rounded > 0) == (better == Better.HIGHER) -> NightPalette.Good
        else -> NightPalette.Bad
    }
    val sign = when {
        rounded > 0 -> "+"
        rounded < 0 -> "−"
        else -> "±"
    }
    Text(
        stringResource(format, sign, abs(rounded)),
        fontSize = size.sp,
        fontWeight = FontWeight.SemiBold,
        color = color,
        modifier = Modifier.testTag("compareDelta"),
    )
}

@Composable
private fun CompareTable(cur: PeriodStats, prev: PeriodStats) {
    GlassCard(Modifier.testTag("compareTable")) {
        TableRow(
            stringResource(R.string.stat_sleep),
            cur.avgSleepMinutes?.let { durationText(it) },
            delta(cur.avgSleepMinutes, prev.avgSleepMinutes), Better.HIGHER, R.string.compare_delta_minutes,
        )
        TableRow(
            stringResource(R.string.stat_efficiency),
            cur.avgEfficiency?.let { stringResource(R.string.percent_value, (it * 100).roundToInt()) },
            delta(cur.avgEfficiency, prev.avgEfficiency)?.times(100), Better.HIGHER, R.string.compare_delta_percent,
        )
        TableRow(
            stringResource(R.string.stat_latency),
            cur.avgLatencyMinutes?.let { stringResource(R.string.minutes_short, it.roundToInt()) },
            delta(cur.avgLatencyMinutes, prev.avgLatencyMinutes), Better.LOWER, R.string.compare_delta_minutes,
        )
        TableRow(
            stringResource(R.string.stat_waso),
            cur.avgWasoMinutes?.let { stringResource(R.string.minutes_short, it.roundToInt()) },
            delta(cur.avgWasoMinutes, prev.avgWasoMinutes), Better.LOWER, R.string.compare_delta_minutes,
        )
        TableRow(
            stringResource(R.string.compare_bedtime),
            cur.avgBedtime?.let { clock(it) },
            clockDeltaMinutes(cur.avgBedtime, prev.avgBedtime), Better.NEUTRAL, R.string.compare_delta_minutes,
        )
        TableRow(
            stringResource(R.string.compare_hr),
            cur.avgHeartRate?.let { stringResource(R.string.live_bpm, it.roundToInt()) },
            delta(cur.avgHeartRate, prev.avgHeartRate), Better.NEUTRAL, R.string.compare_delta_bpm,
        )
    }
}

@Composable
private fun TableRow(label: String, value: String?, change: Double?, better: Better, format: Int) {
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, fontSize = 13.sp, color = NightPalette.Text.copy(alpha = 0.75f), modifier = Modifier.weight(1f))
        Text(value ?: "—", fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
        Column(Modifier.weight(0.45f), horizontalAlignment = Alignment.End) {
            if (change != null) DeltaText(change, better, format)
        }
    }
}
