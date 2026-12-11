package com.essensor.capture.history

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.FitnessCenter
import androidx.compose.material.icons.filled.LocalCafe
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.Medication
import androidx.compose.material.icons.filled.Pets
import androidx.compose.material.icons.filled.Psychology
import androidx.compose.material.icons.filled.WineBar
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.essensor.capture.R
import com.essensor.capture.SleepReading
import com.essensor.capture.home.SectionTitle
import com.essensor.capture.home.clock
import com.essensor.capture.home.durationText
import com.essensor.capture.notes.ChecklistItem
import com.essensor.capture.notes.isSet
import com.essensor.capture.notes.labelRes
import com.essensor.capture.staging.SleepScore
import com.essensor.capture.staging.SleepScoreResult
import com.essensor.capture.ui.components.BandKind
import com.essensor.capture.ui.components.GlassCard
import com.essensor.capture.ui.components.LegendItem
import com.essensor.capture.ui.components.RingSize
import com.essensor.capture.ui.components.ScoreRing
import com.essensor.capture.ui.components.SleepWakeBand
import com.essensor.capture.ui.components.StageEstimateStrip
import com.essensor.capture.ui.components.StatTile
import com.essensor.capture.ui.components.StatTone
import com.essensor.capture.ui.components.color
import com.essensor.capture.ui.components.sleepWakeSegments
import com.essensor.capture.ui.components.stageEstimateSegments
import com.essensor.capture.ui.theme.NightPalette
import com.patrykandpatrick.vico.compose.cartesian.CartesianChartHost
import com.patrykandpatrick.vico.compose.cartesian.axis.rememberBottom
import com.patrykandpatrick.vico.compose.cartesian.axis.rememberStart
import com.patrykandpatrick.vico.compose.cartesian.layer.rememberLineCartesianLayer
import com.patrykandpatrick.vico.compose.cartesian.rememberCartesianChart
import com.patrykandpatrick.vico.compose.common.ProvideVicoTheme
import com.patrykandpatrick.vico.compose.m3.common.rememberM3VicoTheme
import com.patrykandpatrick.vico.core.cartesian.CartesianMeasuringContext
import com.patrykandpatrick.vico.core.cartesian.axis.Axis
import com.patrykandpatrick.vico.core.cartesian.axis.HorizontalAxis
import com.patrykandpatrick.vico.core.cartesian.axis.VerticalAxis
import com.patrykandpatrick.vico.core.cartesian.data.CartesianChartModelProducer
import com.patrykandpatrick.vico.core.cartesian.data.CartesianValueFormatter
import com.patrykandpatrick.vico.core.cartesian.data.lineSeries
import com.patrykandpatrick.vico.compose.cartesian.rememberVicoScrollState
import com.patrykandpatrick.vico.compose.cartesian.rememberVicoZoomState
import com.patrykandpatrick.vico.core.cartesian.Zoom
import com.patrykandpatrick.vico.core.cartesian.CartesianDrawingContext
import java.text.SimpleDateFormat
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

fun noteIcon(item: ChecklistItem): ImageVector = when (item) {
    ChecklistItem.CAFFEINE -> Icons.Filled.LocalCafe
    ChecklistItem.ALCOHOL -> Icons.Filled.WineBar
    ChecklistItem.EXERCISE -> Icons.Filled.FitnessCenter
    ChecklistItem.SCREEN_TIME -> Icons.Filled.PhoneAndroid
    ChecklistItem.STRESS -> Icons.Filled.Psychology
    ChecklistItem.MELATONIN -> Icons.Filled.Medication
    ChecklistItem.PETS -> Icons.Filled.Pets
}

/**
 * One night (all its sessions) or one nap: awake and asleep, the staged
 * estimate, the score in detail and heart rate and breathing. A nap
 * shows no ring and no score; a night still going on updates live.
 */
@Composable
fun NightDetailScreen(sessionIds: List<Long>, onBack: () -> Unit, viewModel: NightDetailViewModel = viewModel()) {
    LaunchedEffect(sessionIds) { viewModel.load(sessionIds) }
    val state by viewModel.state.collectAsState()
    Column(
        Modifier
            .fillMaxSize()
            .testTag("nightDetail")
            .verticalScroll(rememberScrollState())
            
            .padding(horizontal = 18.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        when (val s = state) {
            NightDetailState.Loading -> BackRow(onBack)
            NightDetailState.NotFound -> {
                BackRow(onBack)
                Text(stringResource(R.string.detail_not_found), color = NightPalette.TextMuted)
            }
            is NightDetailState.Ready -> Detail(s.detail, onBack)
        }
    }
}

@Composable
private fun BackRow(onBack: () -> Unit, content: @Composable RowScope.() -> Unit = {}) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = onBack) {
            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.detail_back), tint = NightPalette.Text)
        }
        content()
    }
}

@Composable
private fun Detail(d: NightDetail, onBack: () -> Unit) {
    val zone = ZoneId.systemDefault()
    val endLabel = if (d.ongoing) stringResource(R.string.night_band_updated, clock(d.endMs, zone)) else clock(d.endMs, zone)
    BackRow(onBack) {
        Column(Modifier.weight(1f).padding(start = 4.dp)) {
            Text(
                if (d.isNap) stringResource(R.string.detail_nap) else d.night.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM)),
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold,
            )
            Text(
                "${clock(d.startMs, zone)} – ${if (d.ongoing) stringResource(R.string.night_so_far) else clock(d.endMs, zone)} · " +
                    stringResource(R.string.detail_in_bed, durationText(d.inBedMs / 60_000.0)),
                fontSize = 13.sp,
                color = NightPalette.TextMuted,
            )
        }
        if (!d.isNap) ScoreRing(d.score, RingSize.SMALL, useBandColor = true)
    }

    val band = remember(d.bandStages, d.startMs, d.endMs) { sleepWakeSegments(d.bandStages, d.startMs, d.endMs) }
    GlassCard {
        SectionTitle(stringResource(R.string.detail_awake_sleep))
        Spacer(Modifier.height(10.dp))
        SleepWakeBand(band, clock(d.startMs, zone), endLabel)
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            for ((kind, label) in listOf(BandKind.SLEEP to R.string.stage_sleep, BandKind.WAKE to R.string.stage_wake, BandKind.NO_DATA to R.string.stage_no_data)) {
                val percent = (band.filter { it.kind == kind }.sumOf { (it.endFraction - it.startFraction).toDouble() } * 100).roundToInt()
                LegendItem(
                    if (kind == BandKind.NO_DATA) NightPalette.NoData else kind.color(),
                    stringResource(R.string.percent_label, stringResource(label), percent),
                )
            }
        }
    }

    GlassCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            SectionTitle(stringResource(R.string.detail_sleep_type), Modifier.weight(1f))
            Text(stringResource(R.string.stage_estimate_label), fontSize = 11.sp, color = NightPalette.AccentLight)
        }
        Spacer(Modifier.height(10.dp))
        StageEstimateStrip(remember(d.stages, d.startMs, d.endMs) { stageEstimateSegments(d.stages, d.startMs, d.endMs) })
    }

    if (!d.isNap) ScoreDetail(d)

    HeartAndBreath(d.readings)
}

@Composable
private fun ScoreDetail(d: NightDetail) {
    val breakdown = (d.score as? SleepScoreResult.Scored)?.breakdown
    fun tone(value: Double) = if (value >= 1.0) StatTone.GOOD else StatTone.FAIR
    GlassCard(Modifier.testTag("scoreBreakdown")) {
        SectionTitle(stringResource(R.string.detail_score_breakdown))
        Spacer(Modifier.height(10.dp))
        if (breakdown == null) {
            Text(stringResource(R.string.score_insufficient), fontSize = 13.sp, color = NightPalette.TextMuted)
        } else {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                StatTile(
                    durationText(breakdown.sleepMinutes),
                    stringResource(if (d.ongoing) R.string.stat_sleep_so_far else R.string.stat_sleep),
                    tone = if (d.ongoing) StatTone.NEUTRAL else tone(SleepScore.durationValue(breakdown.sleepMinutes / 60.0)),
                )
                StatTile(
                    stringResource(R.string.percent_value, (breakdown.efficiency * 100).roundToInt()),
                    stringResource(R.string.stat_efficiency),
                    tone = tone(SleepScore.efficiencyValue(breakdown.efficiency)),
                )
                StatTile(
                    stringResource(R.string.minutes_short, breakdown.latencyMinutes.roundToInt()),
                    stringResource(R.string.stat_latency),
                    tone = tone(SleepScore.latencyValue(breakdown.latencyMinutes)),
                )
            }
            Spacer(Modifier.height(12.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(28.dp)) {
                StatTile(
                    stringResource(R.string.minutes_short, breakdown.wasoMinutes.roundToInt()),
                    stringResource(R.string.stat_waso),
                    tone = tone(SleepScore.wasoValue(breakdown.wasoMinutes)),
                )
                StatTile(
                    breakdown.awakenings.toString(),
                    pluralStringResource(R.plurals.stat_awakenings, breakdown.awakenings),
                    tone = tone(SleepScore.awakeningsValue(breakdown.awakenings)),
                )
            }
        }
        val set = d.note?.let { n -> ChecklistItem.entries.filter { n.isSet(it) } }.orEmpty()
        if (set.isNotEmpty()) {
            Spacer(Modifier.height(12.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.detail_notes), fontSize = 12.sp, color = NightPalette.TextMuted)
                for (item in set) {
                    Spacer(Modifier.width(8.dp))
                    Icon(noteIcon(item), contentDescription = stringResource(labelRes(item)), tint = NightPalette.AccentLight, modifier = Modifier.size(18.dp))
                }
            }
        }
    }
}

@Composable
private fun HeartAndBreath(readings: List<SleepReading>) {
    GlassCard {
        SectionTitle(stringResource(R.string.detail_hr_rr))
        Spacer(Modifier.height(10.dp))
        val hr = remember(readings) { readings.filter { it.heartRateReliable } }
        val rr = remember(readings) { readings.filter { it.respRateReliable } }
        if (hr.isEmpty() && rr.isEmpty()) {
            Text(stringResource(R.string.session_detail_no_data), fontSize = 13.sp, color = NightPalette.TextMuted)
            return@GlassCard
        }
        ProvideVicoTheme(rememberM3VicoTheme()) {
            Metric(
                stringResource(R.string.live_hr_label),
                hr.takeIf { it.isNotEmpty() }?.let { stringResource(R.string.live_bpm, it.map { r -> r.heartRateBpm }.average().roundToInt()) },
                hr,
            ) { it.heartRateBpm }
            Spacer(Modifier.height(12.dp))
            Metric(
                stringResource(R.string.live_rr_label),
                rr.takeIf { it.isNotEmpty() }?.let { stringResource(R.string.live_rpm, it.map { r -> r.respRateBpm }.average().roundToInt()) },
                rr,
            ) { it.respRateBpm }
        }
    }
}

/** Minutes between two chart points. */
private const val CHART_BUCKET_MINUTES = 5

@Composable
private fun Metric(label: String, average: String?, readings: List<SleepReading>, value: (SleepReading) -> Double) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, fontSize = 13.sp, modifier = Modifier.weight(1f))
        Text(average?.let { stringResource(R.string.detail_average, it) } ?: "—", fontSize = 13.sp, color = NightPalette.AccentLight)
    }
    // Vico throws on an empty series: a metric never reliable gets no chart.
    if (readings.isEmpty()) return
    val startMs = chartOrigin(readings.first().timestampMs, CHART_BUCKET_MINUTES)
    val points = remember(readings) { chartBuckets(readings, startMs, CHART_BUCKET_MINUTES, value) }
    val producer = remember { CartesianChartModelProducer() }
    LaunchedEffect(points) {
        producer.runTransaction {
            lineSeries { series(x = points.map { it.first }, y = points.map { it.second }) }
        }
    }
    val placement = remember(startMs, points.last().first) {
        hourLabels(startMs, points.last().first, ZoneId.systemDefault(), CHART_BUCKET_MINUTES)
    }
    Box(Modifier.fillMaxWidth().height(140.dp)) {
        CartesianChartHost(
            rememberCartesianChart(
                rememberLineCartesianLayer(),
                startAxis = VerticalAxis.rememberStart(),
                bottomAxis = HorizontalAxis.rememberBottom(
                    valueFormatter = rememberTimeOfDayFormatter(startMs),
                    itemPlacer = remember(placement, points.last().first) {
                        val lastMinute = points.last().first
                        val aligned = HorizontalAxis.ItemPlacer.aligned(
                            spacing = { placement.spacing },
                            offset = { placement.offset },
                            addExtremeLabelPadding = true,
                        )
                        // Vico refuses empty labels: the one that would be cut at the end is not placed at all.
                        object : HorizontalAxis.ItemPlacer by aligned {
                            override fun getLabelValues(
                                context: CartesianDrawingContext,
                                visibleXRange: ClosedFloatingPointRange<Double>,
                                fullXRange: ClosedFloatingPointRange<Double>,
                                maxLabelWidth: Float,
                            ): List<Double> = aligned.getLabelValues(context, visibleXRange, fullXRange, maxLabelWidth)
                                .filter { showsTimeLabel(it, lastMinute) }
                        }
                    },
                ),
                // A bucket per step even across a gap out of bed.
                getXStep = { CHART_BUCKET_MINUTES.toDouble() },
            ),
            producer,
            Modifier.fillMaxSize(),
            // The whole sleep in the card's width: no scrolling, no zoom.
            scrollState = rememberVicoScrollState(scrollEnabled = false),
            zoomState = rememberVicoZoomState(zoomEnabled = false, initialZoom = Zoom.Content),
        )
    }
}

@Composable
private fun rememberTimeOfDayFormatter(startMs: Long): CartesianValueFormatter {
    val locale = Locale.getDefault()
    return remember(locale, startMs) {
        object : CartesianValueFormatter {
            private val format = SimpleDateFormat("HH:mm", locale)

            override fun format(context: CartesianMeasuringContext, value: Double, verticalAxisPosition: Axis.Position.Vertical?): CharSequence =
                format.format(Date(startMs + (value * 60_000L).toLong()))
        }
    }
}
