package com.essensor.capture

/**
 * Closes sessions a dead process left open (endMs = NULL). SessionDetector's
 * state lives only in memory: after a kill, crash, reboot or app update the
 * new service starts from IDLE and nothing would ever close the old row --
 * it would end days later, with whatever stop closed every open row at once.
 *
 * Any row still open when the service is created is an orphan: a live
 * session is always closed by stopConnection() or SessionDetector before the
 * service that opened it goes away. Each orphan ends at its last reliable-breathing
 * reading, the same point SessionDetector would have picked (lastTriggerMs),
 * looked for only before the next orphan's start and before this service
 * started, so a reading the new service persists meanwhile does not count.
 */
object OrphanSessionRecovery {

    data class Closure(val id: Long, val startMs: Long, val endMs: Long)

    suspend fun closures(
        open: List<SleepSession>,
        serviceStartMs: Long,
        lastPlausibleBetween: suspend (fromMs: Long, toMs: Long) -> Long?,
    ): List<Closure> {
        val sorted = open.sortedBy { it.startMs }
        return sorted.mapIndexed { i, session ->
            val boundMs = (sorted.getOrNull(i + 1)?.startMs ?: serviceStartMs) - 1
            val endMs = lastPlausibleBetween(session.startMs, boundMs) ?: session.startMs
            Closure(session.id, session.startMs, endMs.coerceAtLeast(session.startMs))
        }
    }
}
