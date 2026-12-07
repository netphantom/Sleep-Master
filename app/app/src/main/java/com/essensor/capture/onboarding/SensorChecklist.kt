package com.essensor.capture.onboarding

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.outlined.Circle
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.essensor.capture.PermissionsUtil
import com.essensor.capture.R
import com.essensor.capture.isBluetoothOn
import com.essensor.capture.sensor.LinkState
import com.essensor.capture.sensor.SensorDescriptor
import com.essensor.capture.sensor.SensorLink
import com.essensor.capture.ui.components.GlassCard
import com.essensor.capture.ui.theme.NightPalette
import kotlinx.coroutines.delay

enum class SensorRow { WAITING, SEARCHING, BLUETOOTH_OFF, FOUND }

/**
 * The sensor row of the checklist. Found only once the search found it: the
 * service starts from the sensor saved last time, which must not tick the row.
 */
fun sensorRow(state: LinkState, permission: Boolean, bluetoothOn: Boolean): SensorRow = when {
    state == LinkState.FOUND || state == LinkState.CONNECTED -> SensorRow.FOUND
    !permission -> SensorRow.WAITING
    !bluetoothOn -> SensorRow.BLUETOOTH_OFF
    else -> SensorRow.SEARCHING
}

/** Where to put the sensor depends on the sensor: no advice until one is found. */
@StringRes
fun placementFor(row: SensorRow, sensor: SensorDescriptor?): Int? =
    if (row == SensorRow.FOUND && sensor != null) sensor.placementRes else null

internal fun bluetoothPermissions(): List<String> = PermissionsUtil.connection().toList()

internal fun notificationPermission(): String? =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) Manifest.permission.POST_NOTIFICATIONS else null

internal fun granted(context: Context, permissions: List<String>) =
    permissions.all { context.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }

/**
 * Bluetooth and notification permissions and the search for the sensor, as
 * three rows that tick as each is done, then the found sensor's placement.
 * Asks for the missing permissions when it first shows, and offers "Allow"
 * while any is missing. [onBluetoothGranted] runs once the Bluetooth
 * permission is there (again after each change). Returns whether the sensor
 * was found, for the caller's button.
 */
@Composable
fun SensorChecklist(link: SensorLink, onBluetoothGranted: () -> Unit, modifier: Modifier = Modifier): Boolean {
    val context = LocalContext.current
    // Bumped after each permission answer, so the rows re-read what was granted.
    var answers by rememberSaveable { mutableIntStateOf(0) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { answers++ }
    val bluetoothOk = remember(answers) { granted(context, bluetoothPermissions()) }
    val notificationsOk = remember(answers) { granted(context, listOfNotNull(notificationPermission())) }
    var bluetoothOn by remember { mutableStateOf(context.isBluetoothOn()) }
    LaunchedEffect(Unit) {
        while (true) {
            bluetoothOn = context.isBluetoothOn()
            delay(1_000L)
        }
    }
    val row = sensorRow(link.state, bluetoothOk, bluetoothOn)
    val sensor = link.sensor?.takeIf { row == SensorRow.FOUND }
    val placement = placementFor(row, sensor)

    LaunchedEffect(Unit) {
        val missing = PermissionsUtil.required().filter { context.checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
        if (missing.isNotEmpty()) launcher.launch(missing.toTypedArray())
    }
    LaunchedEffect(bluetoothOk) { if (bluetoothOk) onBluetoothGranted() }

    Column(modifier, verticalArrangement = Arrangement.spacedBy(16.dp)) {
        GlassCard {
            CheckRow(stringResource(R.string.onboarding_check_bluetooth), bluetoothOk, "checkBluetooth")
            CheckRow(stringResource(R.string.onboarding_check_notifications), notificationsOk, "checkNotifications")
            CheckRow(
                when {
                    sensor != null -> stringResource(R.string.onboarding_check_sensor_found, sensor.displayName)
                    row == SensorRow.BLUETOOTH_OFF -> stringResource(R.string.live_bluetooth_off)
                    else -> stringResource(R.string.onboarding_check_sensor_searching)
                },
                done = sensor != null,
                tag = "checkSensor",
                searching = row == SensorRow.SEARCHING,
            )
        }
        if (placement != null) {
            GlassCard { Text(stringResource(placement), fontSize = 14.sp) }
        }
        if (!bluetoothOk || !notificationsOk) {
            Button(
                onClick = { launcher.launch(PermissionsUtil.required()) },
                modifier = Modifier.fillMaxWidth().height(50.dp),
                shape = RoundedCornerShape(16.dp),
                colors = ButtonDefaults.buttonColors(containerColor = NightPalette.CardFill, contentColor = NightPalette.Text),
            ) { Text(stringResource(R.string.onboarding_allow)) }
        }
    }
    return sensor != null
}

@Composable
internal fun CheckRow(text: String, done: Boolean, tag: String, searching: Boolean = false) {
    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp).testTag(tag), verticalAlignment = Alignment.CenterVertically) {
        when {
            done -> Icon(Icons.Filled.CheckCircle, contentDescription = null, tint = NightPalette.Good, modifier = Modifier.size(22.dp))
            searching -> CircularProgressIndicator(Modifier.size(20.dp), color = NightPalette.Accent, strokeWidth = 2.dp)
            else -> Icon(Icons.Outlined.Circle, contentDescription = null, tint = NightPalette.TextMuted, modifier = Modifier.size(22.dp))
        }
        Spacer(Modifier.width(12.dp))
        Text(text, fontSize = 15.sp)
    }
}
