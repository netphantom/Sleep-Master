package com.essensor.capture.onboarding

import android.app.Application
import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.essensor.capture.R
import com.essensor.capture.SensorConnectionService
import com.essensor.capture.sensor.SensorLink
import com.essensor.capture.sensor.SensorServiceBinding
import com.essensor.capture.ui.components.NightBackground
import com.essensor.capture.ui.theme.NightPalette
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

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

/**
 * Onboarding step 2: asks for Bluetooth and notifications, then starts the
 * search. "Next" works without a sensor too ("I'll connect it later"), and
 * monitoring stays on.
 */
@Composable
fun SensorSetupScreen(onDone: () -> Unit, totalSteps: Int, viewModel: SensorSetupViewModel = viewModel()) {
    val link by viewModel.link.collectAsState()

    NightBackground(blobs = true) {
        Column(
            Modifier.fillMaxSize().padding(horizontal = 22.dp, vertical = 18.dp).testTag("sensorSetupScreen"),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            StepIndicator(current = 2, total = totalSteps)
            Spacer(Modifier.height(12.dp))
            Text(stringResource(R.string.onboarding_sensor_title), fontSize = 26.sp, fontWeight = FontWeight.Bold)
            Text(stringResource(R.string.onboarding_permissions_body), fontSize = 14.sp, color = NightPalette.Text.copy(alpha = 0.7f))
            val found = SensorChecklist(link, onBluetoothGranted = viewModel::start)
            Spacer(Modifier.weight(1f))
            Button(
                onClick = onDone,
                modifier = Modifier.fillMaxWidth().height(52.dp).testTag("sensorSetupNext"),
                shape = RoundedCornerShape(16.dp),
                colors = ButtonDefaults.buttonColors(containerColor = NightPalette.Accent, contentColor = NightPalette.Text),
            ) {
                Text(
                    stringResource(if (found) R.string.onboarding_next else R.string.onboarding_connect_later),
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }
    }
}
