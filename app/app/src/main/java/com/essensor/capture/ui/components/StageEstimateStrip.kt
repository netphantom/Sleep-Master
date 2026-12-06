package com.essensor.capture.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.essensor.capture.R
import com.essensor.capture.ui.theme.NightPalette

fun stageColor(stage: Int): Color = when (stage) {
    1 -> NightPalette.Light
    2 -> NightPalette.Deep
    3 -> NightPalette.Rem
    else -> NightPalette.Wake
}

/**
 * The staged estimate: three softer lanes (REM on top, light, deep at the
 * bottom) so it reads as a hypnogram, with a legend and no percentages.
 */
@Composable
fun StageEstimateStrip(segments: List<Pair<BandSegment, Int>>, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxWidth().testTag("stageEstimate")) {
        Canvas(Modifier.fillMaxWidth().height(54.dp)) {
            val lane = size.height / 3f
            for ((s, stage) in segments) {
                val row = when (stage) { 3 -> 0; 1 -> 1; else -> 2 }
                drawRect(
                    stageColor(stage).copy(alpha = 0.75f),
                    topLeft = Offset(s.startFraction * size.width, row * lane + 2f),
                    size = Size((s.endFraction - s.startFraction) * size.width, lane - 4f),
                )
            }
        }
        Row(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            LegendItem(NightPalette.Light, stringResource(R.string.stage_light))
            LegendItem(NightPalette.Deep, stringResource(R.string.stage_deep))
            LegendItem(NightPalette.Rem, stringResource(R.string.stage_rem))
        }
    }
}
