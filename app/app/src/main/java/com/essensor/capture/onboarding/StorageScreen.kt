package com.essensor.capture.onboarding

import com.essensor.capture.ui.components.NightBackground

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.essensor.capture.R
import com.essensor.capture.settings.StorageLocation
import com.essensor.capture.settings.StoragePrefs

@Composable
fun StorageScreen(onNext: () -> Unit, totalSteps: Int = 3) {
    val context = LocalContext.current
    var selected by rememberSaveable { mutableStateOf(StoragePrefs.getStorageLocation(context)) }

    NightBackground(blobs = true) {
        Column(
            modifier = Modifier.fillMaxSize().padding(16.dp),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Column {
                StepIndicator(current = 3, total = totalSteps)
                Spacer(Modifier.height(28.dp))
                Text(stringResource(R.string.onboarding_storage_title), style = MaterialTheme.typography.headlineSmall)
                Spacer(Modifier.height(8.dp))
                Text(stringResource(R.string.onboarding_storage_body), style = MaterialTheme.typography.bodyLarge)
                Spacer(Modifier.height(24.dp))
                listOf(
                    StorageLocation.INTERNAL to R.string.storage_location_internal,
                    StorageLocation.EXTERNAL to R.string.storage_location_external,
                ).forEach { (location, labelRes) ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .selectable(selected = selected == location, onClick = { selected = location })
                            .testTag("storageLocation-${location.name}")
                            .padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = selected == location, onClick = null)
                        Spacer(Modifier.width(12.dp))
                        Text(stringResource(labelRes))
                    }
                }
            }
            Button(
                onClick = {
                    StoragePrefs.setStorageLocation(context, selected)
                    onNext()
                },
                modifier = Modifier.align(Alignment.End),
            ) {
                Text(stringResource(R.string.onboarding_next))
            }
        }
    }
}
