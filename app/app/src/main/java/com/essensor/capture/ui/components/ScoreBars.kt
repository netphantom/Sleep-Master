package com.essensor.capture.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.essensor.capture.ui.theme.NightPalette

/**
 * Score bars, one slot per night; null is an empty slot. With [previous] each
 * slot holds a pair: the previous period in faded white beside the current.
 */
@Composable
fun ScoreBars(current: List<Int?>, labels: List<String>, modifier: Modifier = Modifier, previous: List<Int?>? = null, height: androidx.compose.ui.unit.Dp = 72.dp) {
    val slots = maxOf(current.size, previous?.size ?: 0)
    if (slots == 0) return
    Column(modifier.fillMaxWidth()) {
        Canvas(Modifier.fillMaxWidth().height(height)) {
            val slot = size.width / slots
            val gap = slot * 0.2f
            val pairs = previous != null
            val barW = if (pairs) (slot - gap) / 2f else slot - gap
            val r = CornerRadius(minOf(barW / 2f, 4.dp.toPx()))
            fun bar(i: Int, offset: Float, value: Int?, color: Color) {
                if (value == null) return
                val h = (value.coerceIn(0, 100) / 100f) * size.height
                drawRoundRect(color, Offset(i * slot + gap / 2f + offset, size.height - h), Size(barW, h), r)
            }
            for (i in 0 until slots) {
                if (pairs) {
                    bar(i, 0f, previous!!.getOrNull(i), Color.White.copy(alpha = 0.22f))
                    bar(i, barW, current.getOrNull(i), NightPalette.Accent)
                } else {
                    bar(i, 0f, current.getOrNull(i), NightPalette.Accent)
                }
            }
        }
        if (labels.isNotEmpty()) {
            Row(Modifier.fillMaxWidth().padding(top = 4.dp)) {
                labels.forEach {
                    // One line, allowed to spill into the empty neighbours (the month labels only every 7th day).
                    Text(
                        it,
                        Modifier.weight(1f),
                        fontSize = 10.sp,
                        color = NightPalette.TextMuted,
                        textAlign = TextAlign.Center,
                        maxLines = 1,
                        softWrap = false,
                        overflow = androidx.compose.ui.text.style.TextOverflow.Visible,
                    )
                }
            }
        }
    }
}
