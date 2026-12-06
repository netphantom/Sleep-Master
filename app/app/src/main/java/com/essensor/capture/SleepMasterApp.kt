package com.essensor.capture

import android.app.Application
import com.essensor.capture.recording.loggingHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.job
import kotlinx.coroutines.joinAll

class SleepMasterApp : Application() {
    /**
     * Never cancelled: a closed session's row and its final stage recompute
     * must outlive the service's onDestroy().
     */
    val finalScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate + loggingHandler("SleepMasterApp"))

    /** The sensor service while it exists (same process); set by the service itself. */
    var runningService: SensorConnectionService? = null

    /** Waits for the final work launched so far. */
    suspend fun finalWorkIdle() = finalScope.coroutineContext.job.children.toList().joinAll()
}
