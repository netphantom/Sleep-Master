package com.essensor.capture.settings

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
import com.essensor.capture.SleepStore
import com.essensor.capture.onboarding.SensorChecklist
import com.essensor.capture.sensor.SensorLink
import com.essensor.capture.sensor.SensorServiceBinding
import com.essensor.capture.ui.theme.NightPalette
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * Whether the screen should ask the service for a new sensor now: once only
 * (a second request would drop a sensor being connected), with the Bluetooth
 * permission, and never during a night being recorded.
 */
fun shouldSendPair(alreadySent: Boolean, bluetoothGranted: Boolean, sessionOngoing: Boolean): Boolean =
    !alreadySent && bluetoothGranted && !sessionOngoing

/** Asks the service, once, to forget the saved sensor and pair a new one; follows the search. */
class SensorPairViewModel(application: Application) : AndroidViewModel(application) {
    private val binding = SensorServiceBinding(application, viewModelScope, create = true)
    // In the ViewModel, so a rotation does not ask again.
    private var sent = false

    val link: StateFlow<SensorLink> = binding.link
        .map { it ?: SensorLink.NONE }
        .stateIn(viewModelScope, SharingStarted.Eagerly, SensorLink.NONE)

    /** Called once the Bluetooth permission is there. Re-checks the session: one may have opened since the button showed. */
    fun pairOnce() {
        viewModelScope.launch {
            val context = getApplication<Application>()
            val ongoing = SleepStore.get(context).use { sleepSessionDao().getOngoing() } != null
            if (!shouldSendPair(sent, bluetoothGranted = true, sessionOngoing = ongoing)) return@launch
            sent = true
            val intent = Intent(context, SensorConnectionService::class.java).setAction(SensorConnectionService.ACTION_PAIR_NEW)
            ContextCompat.startForegroundService(context, intent)
            binding.bind()
        }
    }

    override fun onCleared() = binding.close()
}

/** Settings → Search and pair: forgets the saved sensor and pairs the first one found. */
@Composable
fun SensorPairScreen(onDone: () -> Unit, viewModel: SensorPairViewModel = viewModel()) {
    val link by viewModel.link.collectAsState()
    Column(
        Modifier.fillMaxSize().padding(16.dp).testTag("sensorPairScreen"),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text(stringResource(R.string.sensor_pair_title), fontSize = 22.sp, fontWeight = FontWeight.Bold)
        SensorChecklist(link, onBluetoothGranted = viewModel::pairOnce)
        Spacer(Modifier.weight(1f))
        Button(
            onClick = onDone,
            modifier = Modifier.fillMaxWidth().height(52.dp).testTag("sensorPairDone"),
            shape = RoundedCornerShape(16.dp),
            colors = ButtonDefaults.buttonColors(containerColor = NightPalette.Accent, contentColor = NightPalette.Text),
        ) { Text(stringResource(R.string.sensor_pair_done), fontWeight = FontWeight.SemiBold) }
    }
}
