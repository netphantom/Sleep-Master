package com.essensor.capture.recording

import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Runs [action] every [periodMs], the first time one period from now. A tick
 * that fails is reported to [onError] and the next one runs as usual: one
 * failed write must not stop the recording.
 */
fun CoroutineScope.launchTicker(
    periodMs: Long,
    tag: String,
    onError: (Throwable) -> Unit = { Log.e(tag, "tick failed", it) },
    action: suspend () -> Unit,
): Job = launch {
    while (true) {
        delay(periodMs)
        try {
            action()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            onError(e)
        }
    }
}

/** Logs what a coroutine of the scope threw instead of taking the process down. */
fun loggingHandler(tag: String): CoroutineExceptionHandler =
    CoroutineExceptionHandler { _, e -> Log.e(tag, "coroutine failed", e) }
