package com.essensor.capture.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable

private val NightColors = darkColorScheme(
    primary = NightPalette.Accent,
    onPrimary = NightPalette.Text,
    primaryContainer = NightPalette.Deep,
    onPrimaryContainer = NightPalette.Text,
    secondary = NightPalette.Rem,
    tertiary = NightPalette.Wake,
    background = NightPalette.Background2,
    onBackground = NightPalette.Text,
    surface = NightPalette.Background1,
    onSurface = NightPalette.Text,
    surfaceVariant = NightPalette.Background0,
    onSurfaceVariant = NightPalette.TextMuted,
    surfaceContainer = NightPalette.Background1,
    surfaceContainerHigh = NightPalette.Background0,
    outline = NightPalette.CardBorder,
    error = NightPalette.Bad,
)

/** Always dark: the app has a single theme, by design. */
@Composable
fun SleepMasterTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = NightColors, typography = SleepMasterTypography, content = content)
}
