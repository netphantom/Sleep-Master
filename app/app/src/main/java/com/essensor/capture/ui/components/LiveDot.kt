package com.essensor.capture.ui.components

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.essensor.capture.ui.theme.NightPalette

/** The green "live" dot with a breathing glow; grey and still when not live. */
@Composable
fun LiveDot(active: Boolean, modifier: Modifier = Modifier) {
    val glow by rememberInfiniteTransition(label = "liveDot").animateFloat(
        initialValue = 0.25f,
        targetValue = 0.6f,
        animationSpec = infiniteRepeatable(tween(1200), RepeatMode.Reverse),
        label = "liveDotGlow",
    )
    Canvas(modifier.size(14.dp)) {
        val r = size.minDimension / 2f
        if (active) {
            drawCircle(NightPalette.Live.copy(alpha = glow), radius = r)
            drawCircle(NightPalette.Live, radius = r * 0.5f)
        } else {
            drawCircle(NightPalette.TextMuted, radius = r * 0.5f)
        }
    }
}
