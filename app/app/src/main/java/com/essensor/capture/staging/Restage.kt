package com.essensor.capture.staging

/** Something that can restage the closed sessions whose stored stages are stale. */
fun interface Restager {
    fun restage()
}

/**
 * Restages through the running connection service. With none running nothing
 * happens: the next service start backfills every stale session anyway, and
 * starting the service just for this could crash where its Bluetooth
 * permission was revoked (it is a connectedDevice foreground service).
 */
fun requestRestage(running: Restager?) {
    running?.restage()
}
