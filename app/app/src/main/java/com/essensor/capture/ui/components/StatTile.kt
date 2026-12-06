package com.essensor.capture.ui.components

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.essensor.capture.ui.theme.NightPalette

enum class StatTone { GOOD, FAIR, NEUTRAL }

fun StatTone.color() = when (this) {
    StatTone.GOOD -> NightPalette.Good
    StatTone.FAIR -> NightPalette.Fair
    StatTone.NEUTRAL -> NightPalette.Text
}

/** A big value over a small label, coloured by the NSF thresholds when [tone] says so. */
@Composable
fun StatTile(value: String, label: String, modifier: Modifier = Modifier, tone: StatTone = StatTone.NEUTRAL) {
    Column(modifier) {
        Text(value, fontSize = 20.sp, fontWeight = FontWeight.Bold, color = tone.color())
        Text(label, style = MaterialTheme.typography.bodySmall, color = NightPalette.Text.copy(alpha = 0.65f))
    }
}
