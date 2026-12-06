package com.essensor.capture.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.essensor.capture.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

@Composable
fun SettingsThresholdsScreen() {
    val context = LocalContext.current

    var hrMinText by remember { mutableStateOf(SettingsPrefs.getHrMin(context).toString()) }
    var hrMaxText by remember { mutableStateOf(SettingsPrefs.getHrMax(context).toString()) }
    var rrMinText by remember { mutableStateOf(SettingsPrefs.getRrMin(context).toString()) }
    var rrMaxText by remember { mutableStateOf(SettingsPrefs.getRrMax(context).toString()) }

    val hrMinValue = hrMinText.toIntOrNull()
    val hrMaxValue = hrMaxText.toIntOrNull()
    val hrRangeValid = hrMinValue != null && hrMaxValue != null && hrMinValue < hrMaxValue

    val rrMinValue = rrMinText.toIntOrNull()
    val rrMaxValue = rrMaxText.toIntOrNull()
    val rrRangeValid = rrMinValue != null && rrMaxValue != null && rrMinValue < rrMaxValue

    // Debounced: a new keystroke re-triggers this effect, which cancels the
    // previous (still-delayed) invocation before it can write -- so only the
    // value the user settles on for a moment actually gets persisted. Runs on
    // Dispatchers.Default (not a bare delay() on Compose's frame-driven
    // dispatcher) because once this screen goes idle with nothing left to
    // recompose, a frame-tied delay can stall well past its nominal duration.
    LaunchedEffect(hrMinText, hrMaxText) {
        withContext(Dispatchers.Default) { delay(500) }
        if (hrRangeValid) SettingsPrefs.setHrRange(context, hrMinValue!!, hrMaxValue!!)
    }
    LaunchedEffect(rrMinText, rrMaxText) {
        withContext(Dispatchers.Default) { delay(500) }
        if (rrRangeValid) SettingsPrefs.setRrRange(context, rrMinValue!!, rrMaxValue!!)
    }

    Column(modifier = Modifier.fillMaxSize().padding(16.dp)) {
        Text(stringResource(R.string.settings_thresholds_title), style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.height(8.dp))
        Text(
            stringResource(R.string.settings_hr_threshold_explanation),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(
            value = hrMinText,
            onValueChange = { hrMinText = it },
            label = { Text(stringResource(R.string.settings_hr_min_label)) },
            isError = !hrRangeValid,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(
            value = hrMaxText,
            onValueChange = { hrMaxText = it },
            label = { Text(stringResource(R.string.settings_hr_max_label)) },
            isError = !hrRangeValid,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(16.dp))
        Text(
            stringResource(R.string.settings_rr_threshold_explanation),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(
            value = rrMinText,
            onValueChange = { rrMinText = it },
            label = { Text(stringResource(R.string.settings_rr_min_label)) },
            isError = !rrRangeValid,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(
            value = rrMaxText,
            onValueChange = { rrMaxText = it },
            label = { Text(stringResource(R.string.settings_rr_max_label)) },
            isError = !rrRangeValid,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            modifier = Modifier.fillMaxWidth(),
        )
    }
}
