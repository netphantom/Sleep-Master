package com.essensor.capture.history

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.essensor.capture.R
import com.essensor.capture.home.SectionTitle
import com.essensor.capture.home.durationText
import com.essensor.capture.notes.ChecklistItem
import com.essensor.capture.notes.labelRes
import com.essensor.capture.ui.components.GlassCard
import com.essensor.capture.ui.theme.NightPalette
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Pre-sleep notes measured on the night score: the largest effect as a
 * sentence, then one card per item sorted by effect, with the score with and
 * without; tapping a measured item shows duration and heart rate with and
 * without ([correlations]). Null [effects] while loading.
 */
@Composable
fun NoteTrendSection(effects: List<ScoreEffect?>?, correlations: List<ItemCorrelation>?, modifier: Modifier = Modifier) {
    if (effects == null) {
        Box(modifier.fillMaxSize())
        return
    }
    var open by rememberSaveable { mutableStateOf<String?>(null) }
    val measured = effects.filterNotNull()
    val unmeasured = ChecklistItem.entries.filter { item -> measured.none { it.item == item } }
    Column(
        modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 18.dp).testTag("noteTrendSection"),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        val locale = java.util.Locale.getDefault()
        Text(
            stringResource(R.string.notes_trend_intro),
            fontSize = 13.sp,
            lineHeight = 18.sp,
            color = NightPalette.TextMuted,
            modifier = Modifier.padding(horizontal = 4.dp).testTag("notesIntro"),
        )
        GlassCard(Modifier.testTag("notesHeadline")) {
            val top = strongestEffect(effects)
            Text(
                if (top == null) {
                    stringResource(R.string.notes_effect_none)
                } else {
                    when (effectDirection(top.delta)) {
                        EffectDirection.SAME -> stringResource(
                            R.string.notes_effect_same,
                            inSentence(stringResource(labelRes(top.item)), locale),
                            top.withCount,
                            top.withoutCount,
                        )
                        else -> stringResource(
                            if (top.delta > 0) R.string.notes_effect_higher else R.string.notes_effect_lower,
                            inSentence(stringResource(labelRes(top.item)), locale),
                            abs(top.delta).roundToInt(),
                            top.withCount,
                            top.withoutCount,
                        )
                    }
                },
                fontSize = 15.sp,
                lineHeight = 21.sp,
            )
        }
        for (effect in measured) {
            val expanded = open == effect.item.name
            GlassCard(
                Modifier.testTag("trendCard-${effect.item.name}"),
                onClick = { open = if (expanded) null else effect.item.name },
            ) {
                Text(stringResource(labelRes(effect.item)), fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(4.dp))
                // In words, not a signed number: what "with" and "without" mean is spelled out.
                Text(
                    stringResource(
                        R.string.trend_card_summary,
                        inSentence(stringResource(labelRes(effect.item)), locale),
                        effect.withAvg.roundToInt(),
                        effect.withoutAvg.roundToInt(),
                        effect.withCount,
                        effect.withoutCount,
                    ),
                    fontSize = 13.sp,
                    lineHeight = 18.sp,
                    color = NightPalette.Text.copy(alpha = 0.8f),
                )
                Spacer(Modifier.height(8.dp))
                ScoreBar(stringResource(R.string.trend_group_with), effect.withAvg, NightPalette.Accent)
                ScoreBar(stringResource(R.string.trend_group_without), effect.withoutAvg, NightPalette.TextMuted)
                if (expanded) {
                    (correlations?.firstOrNull { it.item == effect.item } as? ItemCorrelation.Available)?.let { c ->
                        Spacer(Modifier.height(6.dp))
                        MetricComparisonRow(
                            stringResource(R.string.trend_metric_duration),
                            c.withAvg.durationMinutes.toDouble(),
                            c.withoutAvg.durationMinutes.toDouble(),
                        ) { durationText(it) }
                        MetricComparisonRow(
                            stringResource(R.string.trend_metric_avg_hr),
                            c.withAvg.avgHeartRateBpm,
                            c.withoutAvg.avgHeartRateBpm,
                        ) { stringResource(R.string.trend_hr_value, it.roundToInt()) }
                    }
                }
            }
        }
        for (item in unmeasured) {
            GlassCard(Modifier.testTag("trendCard-${item.name}")) {
                Text(stringResource(labelRes(item)), fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(4.dp))
                Text(stringResource(R.string.trend_insufficient_data), fontSize = 13.sp, color = NightPalette.TextMuted)
            }
        }
        Spacer(Modifier.height(8.dp))
    }
}

/** The score with or without, on the 0–100 scale. */
@Composable
private fun ScoreBar(label: String, score: Double, color: Color) {
    Bar(label, score, 100.0, color) { it.roundToInt().toString() }
}

@Composable
private fun MetricComparisonRow(label: String, withValue: Double?, withoutValue: Double?, format: @Composable (Double) -> String) {
    if (withValue == null && withoutValue == null) return
    val maxValue = maxOf(withValue ?: 0.0, withoutValue ?: 0.0).takeIf { it > 0 } ?: 1.0
    Column(Modifier.padding(top = 6.dp)) {
        SectionTitle(label)
        Bar(stringResource(R.string.trend_group_with), withValue, maxValue, NightPalette.Accent, format)
        Bar(stringResource(R.string.trend_group_without), withoutValue, maxValue, NightPalette.TextMuted, format)
    }
}

@Composable
private fun Bar(label: String, value: Double?, maxValue: Double, color: Color, format: @Composable (Double) -> String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, fontSize = 11.sp, color = NightPalette.TextMuted, modifier = Modifier.width(56.dp))
        Box(Modifier.weight(1f).height(12.dp).background(NightPalette.CardFill, RoundedCornerShape(6.dp))) {
            Box(
                Modifier
                    .fillMaxWidth(((value ?: 0.0) / maxValue).toFloat().coerceIn(0f, 1f))
                    .fillMaxHeight()
                    .background(color, RoundedCornerShape(6.dp)),
            )
        }
        Text(value?.let { format(it) } ?: "—", fontSize = 12.sp, modifier = Modifier.padding(start = 8.dp).width(64.dp))
    }
}
