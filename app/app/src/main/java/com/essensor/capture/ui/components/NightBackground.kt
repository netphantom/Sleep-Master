package com.essensor.capture.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import com.essensor.capture.ui.theme.NightPalette

/**
 * The night gradient behind every screen: radial from the top, #2B2F6B →
 * #141633 → #0C0D1F. With [blobs] (onboarding) two soft violet glows sit in
 * opposite corners.
 */
@Composable
fun NightBackground(modifier: Modifier = Modifier, blobs: Boolean = false, content: @Composable () -> Unit) {
    Box(modifier = modifier.fillMaxSize().background(NightPalette.Background2)) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            drawRect(
                Brush.radialGradient(
                    0f to NightPalette.Background0,
                    0.55f to NightPalette.Background1,
                    1f to NightPalette.Background2,
                    center = Offset(size.width / 2f, 0f),
                    radius = size.height * 0.85f,
                ),
            )
            if (blobs) {
                glow(NightPalette.Accent, Offset(size.width * 1.05f, size.height * 0.02f), size.width * 0.55f, 0.45f)
                glow(NightPalette.Deep, Offset(-size.width * 0.1f, size.height * 0.85f), size.width * 0.5f, 0.45f)
            }
        }
        content()
    }
}

private fun DrawScope.glow(color: Color, center: Offset, radius: Float, alpha: Float) {
    drawCircle(
        Brush.radialGradient(listOf(color.copy(alpha = alpha), Color.Transparent), center = center, radius = radius),
        radius = radius,
        center = center,
    )
}
