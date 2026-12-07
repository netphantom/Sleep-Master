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
import com.essensor.capture.home.MutedText
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** What the screen does with a pair request: send it, wait, or refuse it because a night is being recorded. */
enum class PairDecision { SEND, WAIT, REFUSED_NIGHT }

/**
 * Asks the service for a new sensor once only (a second request would drop
 * a sensor being connected), with the Bluetooth permission, and never during
 * a night being recorded: that is refused, and the screen says why.
 */
fun pairDecision(alreadySent: Boolean, bluetoothGranted: Boolean, sessionOngoing: Boolean): PairDecision = when {
    alreadySent || !bluetoothGranted -> PairDecision.WAIT
    sessionOngoing -> PairDecision.REFUSED_NIGHT
    else -> PairDecision.SEND
}

/** Asks the service, once, to forget the saved sensor and pair a new one; follows the search. */
class SensorPairViewModel(application: Application) : AndroidViewModel(application) {
    private val binding = SensorServiceBinding(application, viewModelScope, create = true)
    // In the ViewModel, so a rotation does not ask again.
    private var sent = false

    private val _refused = MutableStateFlow(false)

    /** A night opened since the button showed: nothing was changed. */
    val refused: StateFlow<Boolean> = _refused.asStateFlow()

    val link: StateFlow<SensorLink> = binding.link
        .map { it ?: SensorLink.NONE }
        .stateIn(viewModelScope, SharingStarted.Eagerly, SensorLink.NONE)

    /** Called once the Bluetooth permission is there. Re-checks the session: one may have opened since the button showed. */
    fun pairOnce() {
        viewModelScope.launch {
            val context = getApplication<Application>()
            // Unknown (the database is being moved) counts as a night: nothing changes.
            val ongoing = sessionOngoing(SleepStore.get(context)) ?: true
            when (pairDecision(sent, bluetoothGranted = true, sessionOngoing = ongoing)) {
                PairDecision.WAIT -> return@launch
                PairDecision.REFUSED_NIGHT -> {
                    _refused.value = true
                    return@launch
                }
                PairDecision.SEND -> Unit
            }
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
    val refused by viewModel.refused.collectAsState()
    Column(
        Modifier.fillMaxSize().padding(16.dp).testTag("sensorPairScreen"),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text(stringResource(R.string.sensor_pair_title), fontSize = 22.sp, fontWeight = FontWeight.Bold)
        if (refused) {
            MutedText(stringResource(R.string.settings_sensor_pair_night))
        } else {
            SensorChecklist(link, onBluetoothGranted = viewModel::pairOnce)
        }
        Spacer(Modifier.weight(1f))
        Button(
            onClick = onDone,
            modifier = Modifier.fillMaxWidth().height(52.dp).testTag("sensorPairDone"),
            shape = RoundedCornerShape(16.dp),
            colors = ButtonDefaults.buttonColors(containerColor = NightPalette.Accent, contentColor = NightPalette.Text),
        ) { Text(stringResource(R.string.sensor_pair_done), fontWeight = FontWeight.SemiBold) }
    }
}
