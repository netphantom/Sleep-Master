package com.essensor.capture.onboarding

import android.Manifest
import android.bluetooth.BluetoothAdapter
import android.app.Application
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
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
import androidx.compose.runtime.collectAsState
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewmodel.compose.viewModel
import com.essensor.capture.PermissionsUtil
import com.essensor.capture.R
import com.essensor.capture.SensorConnectionService
import com.essensor.capture.sensor.LinkState
import com.essensor.capture.sensor.SensorLink
import com.essensor.capture.ui.components.GlassCard
import com.essensor.capture.ui.components.NightBackground
import com.essensor.capture.ui.theme.NightPalette
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.SharingStarted
import com.essensor.capture.sensor.SensorServiceBinding
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.delay

/** Starts the service once Bluetooth is allowed and follows its search for the sensor. */
class SensorSetupViewModel(application: Application) : AndroidViewModel(application) {
    private val binding = SensorServiceBinding(application, viewModelScope, create = true)

    val link: StateFlow<SensorLink> = binding.link
        .map { it ?: SensorLink.NONE }
        .stateIn(viewModelScope, SharingStarted.Eagerly, SensorLink.NONE)

    /** Starts monitoring (it stays on after onboarding) and binds to watch the search. */
    fun start() {
        val context = getApplication<Application>()
        ContextCompat.startForegroundService(context, Intent(context, SensorConnectionService::class.java))
        binding.bind()
    }

    override fun onCleared() = binding.close()
}

enum class SensorRow { WAITING, SEARCHING, BLUETOOTH_OFF, FOUND }

/**
 * The sensor row of step 2. Found only once the search found it: the service
 * starts from the sensor saved last time, which must not tick the row.
 */
fun sensorRow(state: LinkState, permission: Boolean, bluetoothOn: Boolean): SensorRow = when {
    state == LinkState.FOUND || state == LinkState.CONNECTED -> SensorRow.FOUND
    !permission -> SensorRow.WAITING
    !bluetoothOn -> SensorRow.BLUETOOTH_OFF
    else -> SensorRow.SEARCHING
}

private fun bluetoothPermissions(): List<String> =
    PermissionsUtil.required().filter { it != notificationPermission() }

private fun notificationPermission(): String? =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) Manifest.permission.POST_NOTIFICATIONS else null

private fun granted(context: Context, permissions: List<String>) =
    permissions.all { context.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }

/**
 * Onboarding step 2: asks for Bluetooth and notifications, then starts the
 * search. Three rows tick as each is done; "Next" works without a sensor too
 * ("I'll connect it later"), and monitoring stays on.
 */
@Composable
fun SensorSetupScreen(onDone: () -> Unit, totalSteps: Int, viewModel: SensorSetupViewModel = viewModel()) {
    val context = LocalContext.current
    // Bumped after each permission answer, so the rows re-read what was granted.
    var answers by rememberSaveable { mutableIntStateOf(0) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { answers++ }
    val bluetoothOk = remember(answers) { granted(context, bluetoothPermissions()) }
    val notificationsOk = remember(answers) { granted(context, listOfNotNull(notificationPermission())) }
    val link by viewModel.link.collectAsState()
    var bluetoothOn by remember { mutableStateOf(BluetoothAdapter.getDefaultAdapter()?.isEnabled == true) }
    LaunchedEffect(Unit) {
        while (true) {
            bluetoothOn = BluetoothAdapter.getDefaultAdapter()?.isEnabled == true
            delay(1_000L)
        }
    }
    val row = sensorRow(link.state, bluetoothOk, bluetoothOn)
    val sensor = link.sensor?.takeIf { row == SensorRow.FOUND }

    LaunchedEffect(Unit) {
        val missing = PermissionsUtil.required().filter { context.checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
        if (missing.isNotEmpty()) launcher.launch(missing.toTypedArray())
    }
    LaunchedEffect(bluetoothOk) { if (bluetoothOk) viewModel.start() }

    NightBackground(blobs = true) {
        Column(
            Modifier.fillMaxSize().padding(horizontal = 22.dp, vertical = 18.dp).testTag("sensorSetupScreen"),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            StepIndicator(current = 2, total = totalSteps)
            Spacer(Modifier.height(12.dp))
            Text(stringResource(R.string.onboarding_sensor_title), fontSize = 26.sp, fontWeight = FontWeight.Bold)
            Text(stringResource(R.string.onboarding_permissions_body), fontSize = 14.sp, color = NightPalette.Text.copy(alpha = 0.7f))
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
            GlassCard {
                // Without a sensor yet, the placement of the only supported one.
                Text(stringResource(sensor?.placementRes ?: R.string.sensor_placement_es), fontSize = 14.sp)
            }
            Spacer(Modifier.weight(1f))
            if (!bluetoothOk || !notificationsOk) {
                Button(
                    onClick = { launcher.launch(PermissionsUtil.required()) },
                    modifier = Modifier.fillMaxWidth().height(50.dp),
                    shape = RoundedCornerShape(16.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = NightPalette.CardFill, contentColor = NightPalette.Text),
                ) { Text(stringResource(R.string.onboarding_allow)) }
            }
            Button(
                onClick = onDone,
                modifier = Modifier.fillMaxWidth().height(52.dp).testTag("sensorSetupNext"),
                shape = RoundedCornerShape(16.dp),
                colors = ButtonDefaults.buttonColors(containerColor = NightPalette.Accent, contentColor = NightPalette.Text),
            ) {
                Text(
                    stringResource(if (sensor != null) R.string.onboarding_next else R.string.onboarding_connect_later),
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }
    }
}

@Composable
private fun CheckRow(text: String, done: Boolean, tag: String, searching: Boolean = false) {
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
