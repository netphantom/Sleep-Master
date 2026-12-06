package com.essensor.capture.settings

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.essensor.capture.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

@Composable
fun SettingsThresholdsScreen() {
    val context = LocalContext.current
    Column(modifier = Modifier.fillMaxSize().padding(16.dp)) {
        Text(stringResource(R.string.settings_thresholds_title), style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.height(8.dp))
        RangeEditor(
            explanation = R.string.settings_hr_threshold_explanation,
            minLabel = R.string.settings_hr_min_label,
            maxLabel = R.string.settings_hr_max_label,
            initialMin = remember { SettingsPrefs.getHrMin(context) },
            initialMax = remember { SettingsPrefs.getHrMax(context) },
            onValidRange = { min, max -> SettingsPrefs.setHrRange(context, min, max) },
        )
        Spacer(Modifier.height(16.dp))
        RangeEditor(
            explanation = R.string.settings_rr_threshold_explanation,
            minLabel = R.string.settings_rr_min_label,
            maxLabel = R.string.settings_rr_max_label,
            initialMin = remember { SettingsPrefs.getRrMin(context) },
            initialMax = remember { SettingsPrefs.getRrMax(context) },
            onValidRange = { min, max -> SettingsPrefs.setRrRange(context, min, max) },
        )
    }
}

/**
 * Two whole-number fields for a min-max range, both marked in error until
 * min < max. A valid range is saved once the user stops typing for 500 ms:
 * a new keystroke restarts the effect, which cancels the pending save. The
 * delay runs on Dispatchers.Default (not on Compose's frame-driven
 * dispatcher) because an idle screen with nothing to recompose can stall a
 * frame-tied delay well past its nominal duration.
 */
@Composable
private fun RangeEditor(
    @StringRes explanation: Int,
    @StringRes minLabel: Int,
    @StringRes maxLabel: Int,
    initialMin: Int,
    initialMax: Int,
    onValidRange: (min: Int, max: Int) -> Unit,
) {
    var minText by remember { mutableStateOf(initialMin.toString()) }
    var maxText by remember { mutableStateOf(initialMax.toString()) }
    val min = minText.toIntOrNull()
    val max = maxText.toIntOrNull()
    val valid = min != null && max != null && min < max

    LaunchedEffect(minText, maxText) {
        withContext(Dispatchers.Default) { delay(500) }
        if (valid) onValidRange(min!!, max!!)
    }

    Text(
        stringResource(explanation),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Spacer(Modifier.height(8.dp))
    NumberField(minText, { minText = it }, minLabel, isError = !valid)
    Spacer(Modifier.height(8.dp))
    NumberField(maxText, { maxText = it }, maxLabel, isError = !valid)
}
