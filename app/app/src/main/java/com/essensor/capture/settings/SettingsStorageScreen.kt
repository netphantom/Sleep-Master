package com.essensor.capture.settings

import android.content.Context
import android.content.Intent
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.essensor.capture.R
import com.essensor.capture.SleepDatabase
import kotlinx.coroutines.launch

@Composable
fun SettingsStorageScreen() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var current by remember { mutableStateOf(StoragePrefs.getStorageLocation(context)) }
    var pendingSelection by remember { mutableStateOf<StorageLocation?>(null) }
    var migrating by remember { mutableStateOf(false) }
    // Saved: after a move the store is closed until the restart this dialog asks for.
    var showRestartPrompt by rememberSaveable { mutableStateOf(false) }

    Column(modifier = Modifier.fillMaxSize().padding(16.dp)) {
        Text(stringResource(R.string.settings_storage_title), style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.height(8.dp))
        listOf(
            StorageLocation.INTERNAL to R.string.storage_location_internal,
            StorageLocation.EXTERNAL to R.string.storage_location_external,
        ).forEach { (location, labelRes) ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .selectable(
                        selected = current == location,
                        onClick = { if (location != current && !migrating) pendingSelection = location },
                    )
                    .testTag("storageLocation-${location.name}")
                    .padding(vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RadioButton(selected = current == location, onClick = null)
                Spacer(Modifier.width(12.dp))
                Text(stringResource(labelRes))
            }
        }
        if (migrating) {
            Spacer(Modifier.height(16.dp))
            CircularProgressIndicator(modifier = Modifier.testTag("storageMigratingIndicator"))
        }
    }

    pendingSelection?.let { target ->
        AlertDialog(
            onDismissRequest = { pendingSelection = null },
            title = { Text(stringResource(R.string.settings_storage_migrate_confirm_title)) },
            text = { Text(stringResource(R.string.settings_storage_migrate_confirm_body)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        pendingSelection = null
                        migrating = true
                        scope.launch {
                            val ok = SleepDatabase.migrateTo(context, target)
                            migrating = false
                            if (ok) {
                                current = target
                                showRestartPrompt = true
                            }
                        }
                    },
                    modifier = Modifier.testTag("storageMigrateConfirm"),
                ) { Text(stringResource(R.string.settings_storage_migrate_confirm)) }
            },
            dismissButton = {
                TextButton(onClick = { pendingSelection = null }) {
                    Text(stringResource(R.string.settings_storage_migrate_cancel))
                }
            },
        )
    }

    if (showRestartPrompt) {
        AlertDialog(
            onDismissRequest = {},
            title = { Text(stringResource(R.string.settings_storage_restart_title)) },
            text = { Text(stringResource(R.string.settings_storage_restart_body)) },
            confirmButton = {
                TextButton(
                    onClick = { restartApp(context) },
                    modifier = Modifier.testTag("storageRestartNow"),
                ) { Text(stringResource(R.string.settings_storage_restart_now)) }
            },
        )
    }
}

private fun restartApp(context: Context) {
    val intent = context.packageManager.getLaunchIntentForPackage(context.packageName)
    intent?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
    context.startActivity(intent)
    Runtime.getRuntime().exit(0)
}
