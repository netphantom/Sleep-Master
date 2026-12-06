package com.essensor.capture.ui.theme

import androidx.compose.ui.graphics.Color
import com.essensor.capture.staging.ScoreBand

/** The single, always-dark palette of the app. */
object NightPalette {
    val Background0 = Color(0xFF2B2F6B)
    val Background1 = Color(0xFF141633)
    val Background2 = Color(0xFF0C0D1F)
    val CardFill = Color(0x0FFFFFFF) // white 6%
    val CardBorder = Color(0x14FFFFFF) // white 8%
    val Accent = Color(0xFF8F7BFF)
    val AccentLight = Color(0xFFC9BFFF)
    val Text = Color(0xFFE8E9FF)
    val TextMuted = Color(0xFF9A9CC8)
    val Wake = Color(0xFFFFB86B)
    val Sleep = Color(0xFF5B6BD6)
    val Light = Color(0xFF7AA2FF)
    val Deep = Color(0xFF4B3FD1)
    val Rem = Color(0xFF53D1C4)
    val Live = Color(0xFF6BE3A8)
    val NoData = Color(0x1FFFFFFF)
    val Good = Color(0xFF6BE3A8)
    val Fair = Color(0xFFFFCF6B)
    val Bad = Color(0xFFFF8F8F)
    val NavBar = Color(0xE60A0B1E)
}

fun bandColor(band: ScoreBand): Color = when (band) {
    ScoreBand.EXCELLENT -> NightPalette.Good
    ScoreBand.GOOD -> NightPalette.Accent
    ScoreBand.FAIR -> NightPalette.Fair
    ScoreBand.POOR -> NightPalette.Bad
}
