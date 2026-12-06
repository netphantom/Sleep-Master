package com.essensor.capture.sensor

import android.app.Application
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.IBinder
import com.essensor.capture.CoreReading
import com.essensor.capture.SensorConnectionService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn

/**
 * Whether a screen that may start monitoring should start it now: allowed
 * (permissions, Bluetooth on) and the bound service says it is off. Unbound
 * (null) is unknown, so no start.
 */
fun shouldStartMonitoring(permissionsGranted: Boolean, bluetoothOn: Boolean, monitoring: Boolean?): Boolean =
    permissionsGranted && bluetoothOn && monitoring == false

/**
 * A screen's link to the sensor service: binds on [bind] (creating the
 * service only if [create]) and follows its state. Who starts monitoring
 * stays with each screen: Notte (via [shouldStartMonitoring]), onboarding
 * (always); the sensor card only watches.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class SensorServiceBinding(private val app: Application, scope: CoroutineScope, private val create: Boolean) {
    private val _service = MutableStateFlow<SensorConnectionService?>(null)
    val service: StateFlow<SensorConnectionService?> = _service.asStateFlow()

    /** Null while unbound. */
    val link: StateFlow<SensorLink?> = _service
        .flatMapLatest { it?.link ?: flowOf(null) }
        .stateIn(scope, SharingStarted.Eagerly, null)
    val reading: StateFlow<CoreReading> = _service
        .flatMapLatest { it?.reading ?: flowOf(CoreReading.EMPTY) }
        .stateIn(scope, SharingStarted.Eagerly, CoreReading.EMPTY)
    /** Null while unbound. */
    val monitoring: StateFlow<Boolean?> = _service
        .flatMapLatest { it?.monitoring ?: flowOf(null) }
        .stateIn(scope, SharingStarted.Eagerly, null)

    private var bound = false
    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            _service.value = (binder as SensorConnectionService.LocalBinder).getService()
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            _service.value = null
        }
    }

    /** Idempotent. */
    fun bind() {
        if (bound) return
        // Unbind is due whatever bindService returns (Android docs).
        bound = true
        app.bindService(
            Intent(app, SensorConnectionService::class.java),
            connection,
            if (create) Context.BIND_AUTO_CREATE else 0,
        )
    }

    /** Unbinds whenever a bind was attempted, connected yet or not. */
    fun close() {
        if (bound) app.unbindService(connection)
        bound = false
        _service.value = null
    }
}
