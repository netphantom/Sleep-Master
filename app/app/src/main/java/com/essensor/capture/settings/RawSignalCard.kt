package com.essensor.capture.settings

import android.text.format.Formatter
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Icon
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.essensor.capture.R
import com.essensor.capture.home.MutedText
import com.essensor.capture.ui.components.GlassCard
import com.essensor.capture.ui.theme.NightPalette
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The raw-signal recording switch, with how much space it takes and a way to free it. */
@Composable
fun RawSignalCard() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var enabled by remember { mutableStateOf(RawSignalPrefs.isEnabled(context)) }
    var sizeBytes by remember { mutableLongStateOf(0L) }
    var refresh by remember { mutableIntStateOf(0) }
    LaunchedEffect(refresh) {
        sizeBytes = withContext(Dispatchers.IO) { RawSignalPrefs.sizeBytes(context) }
    }

    GlassCard(contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp)) {
        Column {
            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.settings_raw_signal_title), fontSize = 15.sp, modifier = Modifier.weight(1f))
                Switch(
                    checked = enabled,
                    onCheckedChange = {
                        enabled = it
                        RawSignalPrefs.setEnabled(context, it)
                    },
                    modifier = Modifier.testTag("rawSignalSwitch"),
                )
            }
            Spacer(Modifier.height(6.dp))
            Row(verticalAlignment = Alignment.Top) {
                Icon(Icons.Filled.Warning, contentDescription = null, tint = NightPalette.Fair, modifier = Modifier.padding(top = 2.dp))
                Spacer(Modifier.width(8.dp))
                MutedText(stringResource(R.string.settings_raw_signal_warning))
            }
            Spacer(Modifier.height(6.dp))
            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                MutedText(
                    stringResource(R.string.settings_raw_signal_used, Formatter.formatShortFileSize(context, sizeBytes)),
                    modifier = Modifier.weight(1f),
                )
                // Only while off: the file being written would be lost mid-hour.
                TextButton(
                    onClick = {
                        scope.launch {
                            withContext(Dispatchers.IO) { RawSignalPrefs.deleteAll(context) }
                            refresh++
                        }
                    },
                    enabled = !enabled && sizeBytes > 0,
                    modifier = Modifier.testTag("rawSignalDelete"),
                ) { Text(stringResource(R.string.settings_raw_signal_delete)) }
            }
        }
    }
}
