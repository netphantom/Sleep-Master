package com.essensor.capture.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.essensor.capture.R
import com.essensor.capture.staging.ScoreBand
import com.essensor.capture.staging.SleepScoreResult
import com.essensor.capture.ui.theme.NightPalette
import com.essensor.capture.ui.theme.bandColor

enum class RingSize(val diameter: Dp, val stroke: Dp, val number: TextUnit, val showCaption: Boolean) {
    LARGE(176.dp, 12.dp, 44.sp, true),
    MEDIUM(104.dp, 8.dp, 28.sp, false),
    SMALL(44.dp, 4.dp, 14.sp, false),
    DAY(32.dp, 3.dp, 11.sp, false),
}

fun bandLabelRes(band: ScoreBand): Int = when (band) {
    ScoreBand.EXCELLENT -> R.string.score_band_excellent
    ScoreBand.GOOD -> R.string.score_band_good
    ScoreBand.FAIR -> R.string.score_band_fair
    ScoreBand.POOR -> R.string.score_band_poor
}

/**
 * Ring filled as much as the score. Accent colour by default, the band colour
 * with [useBandColor]. [InsufficientData] (and null, no night) is an empty ring
 * with "—": never a 0. [centerText] replaces the number (the calendar's day).
 */
@Composable
fun ScoreRing(
    result: SleepScoreResult?,
    size: RingSize,
    modifier: Modifier = Modifier,
    useBandColor: Boolean = false,
    centerText: String? = null,
) {
    val scored = result as? SleepScoreResult.Scored
    val color = when {
        scored == null -> NightPalette.NoData
        useBandColor -> bandColor(scored.band)
        else -> NightPalette.Accent
    }
    val sweep = (scored?.score ?: 0).coerceIn(0, 100) / 100f * 360f
    Box(modifier.size(size.diameter).testTag("scoreRing"), contentAlignment = Alignment.Center) {
        Canvas(Modifier.size(size.diameter)) {
            val stroke = size.stroke.toPx()
            val inset = stroke / 2f
            val arcSize = androidx.compose.ui.geometry.Size(this.size.width - stroke, this.size.height - stroke)
            val topLeft = androidx.compose.ui.geometry.Offset(inset, inset)
            if (scored != null && size == RingSize.LARGE) {
                drawCircle(
                    Brush.radialGradient(listOf(color.copy(alpha = 0.28f), Color.Transparent)),
                    radius = this.size.minDimension / 2f,
                )
            }
            drawArc(Color.White.copy(alpha = 0.08f), 0f, 360f, false, topLeft, arcSize, style = Stroke(stroke))
            if (sweep > 0f) {
                drawArc(color, -90f, sweep, false, topLeft, arcSize, style = Stroke(stroke, cap = StrokeCap.Round))
            }
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                centerText ?: scored?.score?.toString() ?: "—",
                fontSize = size.number,
                fontWeight = FontWeight.Bold,
                color = NightPalette.Text,
            )
            if (size.showCaption) {
                Text(
                    if (scored != null) stringResource(bandLabelRes(scored.band)) else stringResource(R.string.score_out_of),
                    fontSize = 13.sp,
                    color = if (scored != null) bandColor(scored.band) else NightPalette.TextMuted,
                )
            }
        }
    }
    if (size.showCaption && result is SleepScoreResult.InsufficientData) {
        Text(
            stringResource(R.string.score_insufficient),
            fontSize = 12.sp,
            color = NightPalette.TextMuted,
            textAlign = TextAlign.Center,
            modifier = Modifier.testTag("scoreInsufficient"),
        )
    }
}
