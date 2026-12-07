package com.essensor.capture.settings

import android.app.Application
import android.content.pm.PackageManager
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.essensor.capture.PermissionsUtil
import com.essensor.capture.R
import com.essensor.capture.SleepDb
import com.essensor.capture.SleepStore
import com.essensor.capture.StoreClosedException
import com.essensor.capture.home.ConnectionCardState
import com.essensor.capture.home.MutedText
import com.essensor.capture.home.NightBanner
import com.essensor.capture.home.SensorStatusLine
import com.essensor.capture.home.computeConnectionCardState
import com.essensor.capture.isBluetoothOn
import com.essensor.capture.sensor.LinkState
import com.essensor.capture.sensor.SensorLink
import com.essensor.capture.sensor.SensorPrefs
import com.essensor.capture.sensor.SensorServiceBinding
import com.essensor.capture.ui.components.GlassCard
import com.essensor.capture.ui.theme.NightPalette
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch

/** How long ago the sensor's last data arrived. */
sealed interface LastDataAge {
    data object Never : LastDataAge
    data class Seconds(val s: Long) : LastDataAge
    data class Minutes(val m: Long) : LastDataAge
    data class Hours(val h: Long) : LastDataAge
    data class Days(val d: Long) : LastDataAge
}

fun lastDataLabel(nowMs: Long, lastDataMs: Long?): LastDataAge {
    if (lastDataMs == null) return LastDataAge.Never
    val seconds = ((nowMs - lastDataMs) / 1_000L).coerceAtLeast(0L)
    return when {
        seconds < 60 -> LastDataAge.Seconds(seconds)
        seconds < 3_600 -> LastDataAge.Minutes(seconds / 60)
        seconds < 86_400 -> LastDataAge.Hours(seconds / 3_600)
        else -> LastDataAge.Days(seconds / 86_400)
    }
}

/**
 * What the card shows: the live link, except that a service that has not
 * looked yet (idle, no sensor) keeps the saved sensor on screen. Past idle,
 * a link without a sensor means there is none: it was forgotten.
 */
fun cardLink(saved: SensorLink, live: SensorLink): SensorLink =
    if (live.sensor == null && live.state == LinkState.IDLE) live.copy(sensor = saved.sensor, lastDataMs = saved.lastDataMs) else live

/**
 * Whether a night is being recorded, or null when the database cannot say:
 * it is closed for a storage move, which the card outlives on the back stack.
 */
suspend fun sessionOngoing(db: SleepDb): Boolean? = try {
    db.use { sleepSessionDao().getOngoing() } != null
} catch (_: StoreClosedException) {
    null
}

/** The Sensor card's button: pair a first sensor, change it, or wait for the night to end. */
enum class PairButton { PAIR, CHANGE, DISABLED_DURING_NIGHT }

/** Changing the sensor mid-night would break the session being recorded. */
fun pairButton(sessionOngoing: Boolean, sensorSaved: Boolean): PairButton = when {
    sessionOngoing -> PairButton.DISABLED_DURING_NIGHT
    sensorSaved -> PairButton.CHANGE
    else -> PairButton.PAIR
}

/**
 * The sensor as the service sees it when bound, otherwise the last one saved;
 * plus the permission / Bluetooth state for the banner, checked every second.
 */
class SensorCardViewModel(application: Application) : AndroidViewModel(application) {
    private val _link = MutableStateFlow(SensorPrefs.lastKnown(application) ?: SensorLink.NONE)
    val link: StateFlow<SensorLink> = _link.asStateFlow()
    private val _banner = MutableStateFlow<ConnectionCardState>(ConnectionCardState.Active)
    val banner: StateFlow<ConnectionCardState> = _banner.asStateFlow()
    private val _nowMs = MutableStateFlow(System.currentTimeMillis())
    val nowMs: StateFlow<Long> = _nowMs.asStateFlow()
    private val _sessionOngoing = MutableStateFlow(false)
    val sessionOngoing: StateFlow<Boolean> = _sessionOngoing.asStateFlow()

    // Binds without creating: Settings shows the service if it runs, it never starts it.
    private val binding = SensorServiceBinding(application, viewModelScope, create = false).also { it.bind() }

    init {
        viewModelScope.launch {
            binding.link.filterNotNull().collect { live ->
                _link.value = cardLink(_link.value, live)
            }
        }
    }

    private var pollJob: Job? = null

    /**
     * Polls every second while the card is on screen: not from the back
     * stack (where it would query the database during a storage move) nor
     * with the app in the background.
     */
    fun onScreenStarted() {
        if (pollJob != null) return
        pollJob = viewModelScope.launch {
            while (true) {
                val context = getApplication<Application>()
                val granted = PermissionsUtil.connection().all { context.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }
                val bluetoothOn = context.isBluetoothOn()
                _banner.value = computeConnectionCardState(granted, bluetoothOn)
                _nowMs.value = System.currentTimeMillis()
                sessionOngoing(SleepStore.get(context))?.let { _sessionOngoing.value = it }
                delay(1_000L)
            }
        }
    }

    fun onScreenStopped() {
        pollJob?.cancel()
        pollJob = null
    }

    override fun onCleared() = binding.close()
}

@Composable
fun SensorCard(onPairClick: () -> Unit, viewModel: SensorCardViewModel = viewModel()) {
    val link by viewModel.link.collectAsState()
    val banner by viewModel.banner.collectAsState()
    val now by viewModel.nowMs.collectAsState()
    val sessionOngoing by viewModel.sessionOngoing.collectAsState()
    LifecycleStartEffect(viewModel) {
        viewModel.onScreenStarted()
        onStopOrDispose { viewModel.onScreenStopped() }
    }
    Column {
        NightBanner(banner)
        if (banner != ConnectionCardState.Active) Spacer(Modifier.height(12.dp))
        GlassCard(Modifier.testTag("sensorCard")) {
            val sensor = link.sensor
            if (sensor == null) {
                Text(stringResource(R.string.settings_sensor_title), fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(4.dp))
                MutedText(stringResource(R.string.settings_sensor_none))
            } else {
                Text(sensor.displayName, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(6.dp))
                SensorStatusLine(link)
                Spacer(Modifier.height(6.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    MutedText(lastDataText(lastDataLabel(now, link.lastDataMs)))
                    sensor.firmware?.let {
                        Spacer(Modifier.width(10.dp))
                        Text(stringResource(R.string.settings_sensor_firmware, it), fontSize = 13.sp, color = NightPalette.TextMuted)
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
            PairButtonRow(pairButton(sessionOngoing, sensorSaved = link.sensor != null), onPairClick)
        }
    }
}

@Composable
private fun PairButtonRow(state: PairButton, onClick: () -> Unit) {
    Button(
        onClick = onClick,
        enabled = state != PairButton.DISABLED_DURING_NIGHT,
        modifier = Modifier.fillMaxWidth().testTag("sensorPairButton"),
        shape = RoundedCornerShape(14.dp),
        colors = ButtonDefaults.buttonColors(containerColor = NightPalette.CardFill, contentColor = NightPalette.Text),
    ) {
        Text(stringResource(if (state == PairButton.PAIR) R.string.settings_sensor_pair else R.string.settings_sensor_change))
    }
    if (state == PairButton.DISABLED_DURING_NIGHT) {
        Spacer(Modifier.height(4.dp))
        MutedText(stringResource(R.string.settings_sensor_pair_night))
    }
}

@Composable
private fun lastDataText(age: LastDataAge): String = when (age) {
    LastDataAge.Never -> stringResource(R.string.settings_last_data_never)
    is LastDataAge.Seconds -> stringResource(R.string.settings_last_data_seconds, age.s)
    is LastDataAge.Minutes -> stringResource(R.string.settings_last_data_minutes, age.m)
    is LastDataAge.Hours -> stringResource(R.string.settings_last_data_hours, age.h)
    is LastDataAge.Days -> stringResource(R.string.settings_last_data_days, age.d)
}
