package com.essensor.capture.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.essensor.capture.R
import com.essensor.capture.calculator.TimeFormat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

@Composable
fun SettingsCalculatorScreen() {
    val context = LocalContext.current

    var selectedTimeFormat by remember { mutableStateOf(CalculatorPrefs.getTimeFormat(context)) }
    var cycleMinutesText by remember { mutableStateOf(CalculatorPrefs.getCycleMinutes(context).toString()) }
    var cycleCountText by remember { mutableStateOf(CalculatorPrefs.getCycleCount(context).toString()) }
    var showEstimatedSleepLength by remember { mutableStateOf(CalculatorPrefs.getShowEstimatedSleepLength(context)) }
    var showNumberOfCycles by remember { mutableStateOf(CalculatorPrefs.getShowNumberOfCycles(context)) }

    val cycleMinutesValue = cycleMinutesText.toIntOrNull()
    val cycleMinutesValid = cycleMinutesValue != null && cycleMinutesValue > 0
    val cycleCountValue = cycleCountText.toIntOrNull()
    val cycleCountValid = cycleCountValue != null && cycleCountValue > 0

    LaunchedEffect(cycleMinutesText) {
        withContext(Dispatchers.Default) { delay(500) }
        if (cycleMinutesValid) CalculatorPrefs.setCycleMinutes(context, cycleMinutesValue!!)
    }
    LaunchedEffect(cycleCountText) {
        withContext(Dispatchers.Default) { delay(500) }
        if (cycleCountValid) CalculatorPrefs.setCycleCount(context, cycleCountValue!!)
    }

    Column(modifier = Modifier.fillMaxSize().padding(16.dp)) {
        Text(stringResource(R.string.settings_calculator_title), style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.height(8.dp))
        Text(stringResource(R.string.settings_calculator_time_format_title), style = MaterialTheme.typography.bodyMedium)
        listOf(
            TimeFormat.AUTO to R.string.settings_calculator_time_format_auto,
            TimeFormat.H12 to R.string.settings_calculator_time_format_12h,
            TimeFormat.H24 to R.string.settings_calculator_time_format_24h,
        ).forEach { (format, labelRes) ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .selectable(
                        selected = selectedTimeFormat == format,
                        onClick = {
                            selectedTimeFormat = format
                            CalculatorPrefs.setTimeFormat(context, format)
                        },
                    )
                    .padding(vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RadioButton(selected = selectedTimeFormat == format, onClick = null)
                Spacer(Modifier.width(12.dp))
                Text(stringResource(labelRes))
            }
        }
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(
            value = cycleMinutesText,
            onValueChange = { cycleMinutesText = it },
            label = { Text(stringResource(R.string.settings_calculator_cycle_minutes_label)) },
            isError = !cycleMinutesValid,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(
            value = cycleCountText,
            onValueChange = { cycleCountText = it },
            label = { Text(stringResource(R.string.settings_calculator_cycle_count_label)) },
            isError = !cycleCountValid,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(8.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(stringResource(R.string.settings_calculator_show_duration_label), modifier = Modifier.weight(1f))
            Switch(
                checked = showEstimatedSleepLength,
                onCheckedChange = {
                    showEstimatedSleepLength = it
                    CalculatorPrefs.setShowEstimatedSleepLength(context, it)
                },
            )
        }
        Spacer(Modifier.height(8.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(stringResource(R.string.settings_calculator_show_cycles_label), modifier = Modifier.weight(1f))
            Switch(
                checked = showNumberOfCycles,
                onCheckedChange = {
                    showNumberOfCycles = it
                    CalculatorPrefs.setShowNumberOfCycles(context, it)
                },
            )
        }
    }
}
