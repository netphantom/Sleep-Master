package com.essensor.capture.history

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.background
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.essensor.capture.R
import com.essensor.capture.home.MutedText
import com.essensor.capture.home.NotePills
import com.essensor.capture.home.clock
import com.essensor.capture.home.durationText
import com.essensor.capture.nightOf
import com.essensor.capture.nights.Nap
import com.essensor.capture.nights.ScoredNight
import com.essensor.capture.staging.SleepScoreResult
import com.essensor.capture.ui.components.GlassCard
import com.essensor.capture.ui.components.RingSize
import com.essensor.capture.ui.components.ScoreRing
import com.essensor.capture.ui.theme.NightPalette
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.time.temporal.WeekFields
import java.util.Locale

private enum class HistoryTab(val tag: String, val label: Int) {
    CALENDAR("calendar", R.string.history_mode_calendar),
    COMPARE("compare", R.string.history_tab_compare),
    NOTES("notes", R.string.history_tab_notes),
}

/** History: calendar, comparison and notes. [onOpenNight] gets comma-joined session ids. */
@Composable
fun HistoryScreen(onOpenNight: (String) -> Unit, viewModel: HistoryViewModel = viewModel()) {
    var tab by rememberSaveable { mutableStateOf(HistoryTab.CALENDAR) }
    Column(Modifier.fillMaxSize()) {
        TabRow(tab) { tab = it }
        when (tab) {
            HistoryTab.CALENDAR -> CalendarTab(viewModel, onOpenNight)
            HistoryTab.COMPARE -> CompareSection(Modifier.weight(1f))
            HistoryTab.NOTES -> {
                val effects by viewModel.effects.collectAsState()
                val correlations by viewModel.correlations.collectAsState()
                NoteTrendSection(effects = effects, correlations = correlations, modifier = Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun TabRow(selected: HistoryTab, onSelect: (HistoryTab) -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 18.dp, vertical = 12.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(NightPalette.CardFill)
            .padding(4.dp),
    ) {
        for (t in HistoryTab.entries) {
            val on = t == selected
            Surface(
                onClick = { onSelect(t) },
                shape = RoundedCornerShape(10.dp),
                color = if (on) NightPalette.Accent.copy(alpha = 0.35f) else NightPalette.CardFill.copy(alpha = 0f),
                contentColor = if (on) NightPalette.Text else NightPalette.TextMuted,
                modifier = Modifier.weight(1f).testTag("historyTab-${t.tag}"),
            ) {
                Text(
                    stringResource(t.label),
                    textAlign = TextAlign.Center,
                    fontSize = 14.sp,
                    fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal,
                    modifier = Modifier.padding(vertical = 8.dp),
                )
            }
        }
    }
}

@Composable
private fun CalendarTab(viewModel: HistoryViewModel, onOpenNight: (String) -> Unit) {
    val month by viewModel.visibleMonth.collectAsState()
    val selected by viewModel.selectedDate.collectAsState()
    val scores by viewModel.scores.collectAsState()
    val naps by viewModel.napCounts.collectAsState()
    val empty by viewModel.empty.collectAsState()
    val panel by viewModel.panel.collectAsState()
    val note by viewModel.noteForSelectedDate.collectAsState()

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 18.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        GlassCard(Modifier.testTag("historyCalendar")) {
            MonthHeader(month, onMove = { viewModel.onMonthChanged(month.plusMonths(it)) })
            MonthGrid(month, scores, naps, selected, viewModel::onDaySelected)
        }
        val date = selected
        when {
            // Even with nothing recorded a tapped day opens: its evening notes can be written.
            date == null && empty == true -> MutedText(stringResource(R.string.history_empty))
            date == null -> MutedText(stringResource(R.string.history_pick_day))
            else -> {
                val p = panel?.takeIf { it.date == date }
                if (p != null) {
                    if (p.nights.isEmpty() && p.naps.isEmpty()) MutedText(stringResource(R.string.history_calendar_empty_day))
                    for (n in p.nights) NightRow(n) { onOpenNight(n.night.sessionIds.joinToString(",")) }
                    for (nap in p.naps) NapRow(nap) { onOpenNight(nap.session.id.toString()) }
                }
                // Tonight is the latest evening with notes: before noon that is still yesterday (nightOf).
                if (!date.isAfter(nightOf(Instant.now(), ZoneId.systemDefault()))) {
                    NotePills(stringResource(R.string.notes_card_title_day), note, viewModel::onNoteToggled)
                }
            }
        }
        Spacer(Modifier.height(8.dp))
    }
}

@Composable
private fun MonthHeader(month: YearMonth, onMove: (Long) -> Unit) {
    val locale = Locale.getDefault()
    val formatter = remember(locale) {
        DateTimeFormatter.ofPattern(android.text.format.DateFormat.getBestDateTimePattern(locale, "yMMMM"), locale)
    }
    val atCurrent = !month.isBefore(YearMonth.now())
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = { onMove(-1) }, modifier = Modifier.testTag("calendarPrev")) {
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, stringResource(R.string.history_prev_month), tint = NightPalette.Text)
        }
        Text(
            month.format(formatter).replaceFirstChar { it.uppercase(locale) },
            modifier = Modifier.weight(1f),
            textAlign = TextAlign.Center,
            fontWeight = FontWeight.SemiBold,
        )
        IconButton(onClick = { onMove(1) }, enabled = !atCurrent, modifier = Modifier.testTag("calendarNext")) {
            Icon(
                Icons.AutoMirrored.Filled.KeyboardArrowRight,
                stringResource(R.string.history_next_month),
                tint = if (atCurrent) NightPalette.TextMuted.copy(alpha = 0.3f) else NightPalette.Text,
            )
        }
    }
}

@Composable
private fun MonthGrid(
    month: YearMonth,
    scores: Map<LocalDate, SleepScoreResult>,
    naps: Map<LocalDate, Int>,
    selected: LocalDate?,
    onDaySelected: (LocalDate) -> Unit,
) {
    val locale = Locale.getDefault()
    val firstDayOfWeek = remember(locale) { WeekFields.of(locale).firstDayOfWeek }
    val days = remember(month, scores, naps, firstDayOfWeek) { monthGrid(month, scores, naps, firstDayOfWeek) }
    // Drop a trailing week made only of next-month padding.
    val weeks = days.chunked(7).filter { week -> week.any { it.inCurrentMonth } }
    Row(Modifier.fillMaxWidth()) {
        for (i in 0 until 7) {
            val day = DayOfWeek.of((firstDayOfWeek.value - 1 + i) % 7 + 1)
            Text(
                day.getDisplayName(TextStyle.NARROW, locale),
                modifier = Modifier.weight(1f),
                textAlign = TextAlign.Center,
                fontSize = 11.sp,
                color = NightPalette.TextMuted,
            )
        }
    }
    for (week in weeks) {
        Row(Modifier.fillMaxWidth()) {
            for (day in week) {
                Box(Modifier.weight(1f).aspectRatio(1f), contentAlignment = Alignment.Center) {
                    if (day.inCurrentMonth) DayCell(day, month, day.date == selected) { onDaySelected(day.date) }
                }
            }
        }
    }
}

@Composable
private fun DayCell(day: CalendarDay, month: YearMonth, selected: Boolean, onClick: () -> Unit) {
    val today = nightOf(Instant.now(), ZoneId.systemDefault())
    val isFuture = day.date.isAfter(today)
    val locale = Locale.getDefault()
    val dayFormatter = remember(locale) {
        DateTimeFormatter.ofPattern(android.text.format.DateFormat.getBestDateTimePattern(locale, "yMMMMd"), locale)
    }
    val scoreText = (day.score as? SleepScoreResult.Scored)?.score?.let { ", $it" } ?: ""
    val napText = if (day.napCount > 0) ", " + pluralStringResource(R.plurals.history_calendar_day_naps, day.napCount, day.napCount) else ""
    // The nap dot sits in the corner, outside the circle the day is clipped to.
    Box(Modifier.padding(2.dp)) {
    Box(
        Modifier
            // Qualified by the page's month: the same date could appear on two months.
            .testTag("calendarDay-$month-${day.date}")
            .clip(CircleShape)
            .then(if (selected) Modifier.border(1.5.dp, NightPalette.AccentLight, CircleShape) else Modifier)
            .then(
                if (isFuture) Modifier else Modifier.selectable(selected = selected, onClick = onClick, role = Role.Button),
            )
            .clearAndSetSemantics { contentDescription = day.date.format(dayFormatter) + scoreText + napText },
        contentAlignment = Alignment.Center,
    ) {
        if (day.score != null) {
            ScoreRing(day.score, RingSize.DAY, useBandColor = true, centerText = day.date.dayOfMonth.toString())
        } else {
            Text(
                day.date.dayOfMonth.toString(),
                fontSize = 12.sp,
                color = NightPalette.Text.copy(alpha = if (isFuture) 0.2f else 0.45f),
                modifier = Modifier.size(RingSize.DAY.diameter).padding(top = 8.dp),
                textAlign = TextAlign.Center,
            )
        }
    }
        if (day.napCount > 0) {
            Box(
                Modifier
                    .align(Alignment.BottomEnd)
                    .size(7.dp)
                    .clip(CircleShape)
                    .background(NightPalette.Wake),
            )
        }
    }
}

@Composable
private fun NightRow(n: ScoredNight, onClick: () -> Unit) {
    val zone = ZoneId.systemDefault()
    val breakdown = (n.score as? SleepScoreResult.Scored)?.breakdown
    GlassCard(onClick = onClick, modifier = Modifier.testTag("historyNightRow")) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            ScoreRing(n.score, RingSize.SMALL, useBandColor = true)
            Spacer(Modifier.width(14.dp))
            Column {
                Text("${clock(n.night.startMs, zone)} – ${clock(n.night.endMs, zone)}", fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                MutedText(
                    if (breakdown != null) {
                        stringResource(
                            R.string.history_night_row,
                            durationText(breakdown.sleepMinutes),
                            pluralStringResource(R.plurals.awakenings_count, breakdown.awakenings, breakdown.awakenings),
                        )
                    } else {
                        stringResource(R.string.score_insufficient)
                    },
                )
            }
        }
    }
}

@Composable
private fun NapRow(nap: Nap, onClick: () -> Unit) {
    val zone = ZoneId.systemDefault()
    val s = nap.session
    GlassCard(onClick = onClick, modifier = Modifier.testTag("historyNapRow")) {
        Text("${clock(s.startMs, zone)} – ${clock(s.endMs!!, zone)}", fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
        MutedText(stringResource(R.string.history_nap_row, durationText((s.endMs - s.startMs) / 60_000.0)))
    }
}
