package com.essensor.capture

/**
 * Pure decision logic for sleep session boundaries: debounces a raw
 * SleepReading stream into confirmed session start/end events. Reads
 * every reading unconditionally -- never gates what SensorConnectionService
 * persists to sleep_readings, only interprets it after the fact.
 *
 * Deliberately free of any Room/Android dependency so it's testable with
 * plain JUnit, same as ReconnectPolicy -- the caller (SensorConnectionService)
 * owns the actual SleepSessionDao calls, driven by the callbacks below.
 *
 * Not thread-safe: must only ever be called from one thread at a time
 * (SensorConnectionService calls it from its single persistence timer).
 *
 * Key asymmetry: the "edge" trigger (a movement
 * change corroborated by plausible HR/RR reliability) only ever opens a
 * candidate window; the "sustaining" trigger (reliability alone) governs
 * whether that window holds for the full debounce period once open.
 */
class SessionDetector(
    private val debounceMs: Long = DEFAULT_DEBOUNCE_MS,
    private val onSessionStarted: (startMs: Long) -> Unit,
    private val onSessionEnded: (startMs: Long, endMs: Long) -> Unit,
) {
    companion object {
        const val DEFAULT_DEBOUNCE_MS = 10 * 60 * 1000L
    }

    private enum class State { IDLE, CANDIDATE_START, ACTIVE, CANDIDATE_END }

    private var state = State.IDLE
    private var candidateWindowStartMs = 0L
    private var sessionStartMs = 0L
    private var lastTriggerMs = 0L
    private var previousMovementActive: Boolean? = null

    /** Forgets any session or candidate: the caller closed the session itself. */
    fun reset() {
        state = State.IDLE
        previousMovementActive = null
    }

    fun onReading(reading: SleepReading) {
        val movementChanged = previousMovementActive != null && previousMovementActive != reading.movementActive
        previousMovementActive = reading.movementActive

        val plausible = reading.heartRateReliable || reading.respRateReliable
        val edgeTrigger = movementChanged && plausible

        when (state) {
            State.IDLE -> {
                if (edgeTrigger) {
                    state = State.CANDIDATE_START
                    candidateWindowStartMs = reading.timestampMs
                }
            }
            State.CANDIDATE_START -> {
                if (!plausible) {
                    state = State.IDLE
                } else if (reading.timestampMs - candidateWindowStartMs >= debounceMs) {
                    sessionStartMs = candidateWindowStartMs
                    lastTriggerMs = reading.timestampMs
                    state = State.ACTIVE
                    onSessionStarted(sessionStartMs)
                }
            }
            State.ACTIVE -> {
                if (plausible) {
                    lastTriggerMs = reading.timestampMs
                } else {
                    state = State.CANDIDATE_END
                    candidateWindowStartMs = reading.timestampMs
                }
            }
            State.CANDIDATE_END -> {
                if (plausible) {
                    lastTriggerMs = reading.timestampMs
                    state = State.ACTIVE
                } else if (reading.timestampMs - candidateWindowStartMs >= debounceMs) {
                    state = State.IDLE
                    onSessionEnded(sessionStartMs, lastTriggerMs)
                }
            }
        }
    }
}
