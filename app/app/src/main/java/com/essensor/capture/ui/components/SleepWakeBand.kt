package com.essensor.capture.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.essensor.capture.ui.theme.NightPalette

fun BandKind.color(): Color = when (this) {
    BandKind.SLEEP -> NightPalette.Sleep
    BandKind.WAKE -> NightPalette.Wake
    BandKind.NO_DATA -> Color.Transparent
}

/** Diagonal white stripes at 15%: the "no data" pattern. */
internal fun DrawScope.noDataStripes(left: Float, width: Float) {
    clipRect(left = left, right = left + width) {
        drawRect(Color.White.copy(alpha = 0.04f), topLeft = Offset(left, 0f), size = Size(width, size.height))
        val step = 6.dp.toPx()
        var x = left - size.height
        while (x < left + width) {
            drawLine(Color.White.copy(alpha = 0.15f), Offset(x, size.height), Offset(x + size.height, 0f), strokeWidth = 1.5.dp.toPx())
            x += step
        }
    }
}

/** Horizontal awake/asleep band with no-data stretches, clock labels below. */
@Composable
fun SleepWakeBand(segments: List<BandSegment>, startLabel: String, endLabel: String, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxWidth().testTag("sleepWakeBand")) {
        Canvas(Modifier.fillMaxWidth().height(28.dp).clip(RoundedCornerShape(8.dp))) {
            for (s in segments) {
                val left = s.startFraction * size.width
                val width = (s.endFraction - s.startFraction) * size.width
                if (s.kind == BandKind.NO_DATA) noDataStripes(left, width)
                else drawRect(s.kind.color(), topLeft = Offset(left, 0f), size = Size(width, size.height))
            }
        }
        Row(Modifier.fillMaxWidth().padding(top = 4.dp)) {
            Text(startLabel, fontSize = 11.sp, color = NightPalette.TextMuted)
            Spacer(Modifier.weight(1f))
            Text(endLabel, fontSize = 11.sp, color = NightPalette.TextMuted)
        }
    }
}

/** A legend entry: a small colour swatch and its label. */
@Composable
fun LegendItem(color: Color, label: String, modifier: Modifier = Modifier) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        Canvas(Modifier.size(10.dp)) { drawRoundRect(color, cornerRadius = androidx.compose.ui.geometry.CornerRadius(3.dp.toPx())) }
        Spacer(Modifier.width(5.dp))
        Text(label, fontSize = 11.sp, color = NightPalette.Text.copy(alpha = 0.75f))
    }
}
