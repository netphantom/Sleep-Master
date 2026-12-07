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
 *
 * Second way in: reliability held without a break for
 * [sustainedStartMs] opens a session too, starting at the first reading of
 * that run. It covers a person already lying still when monitoring starts,
 * or whose movement fell between two 60 s samples. Longer than the debounce,
 * so it stays the fallback for noise that only looks plausible. After
 * [reset] (the user's Stop: "I'm up") it waits for one implausible reading
 * first, so staying in bed after Stop does not reopen a session by itself.
 */
class SessionDetector(
    private val debounceMs: Long = DEFAULT_DEBOUNCE_MS,
    private val sustainedStartMs: Long = DEFAULT_SUSTAINED_START_MS,
    private val onSessionStarted: (startMs: Long) -> Unit,
    private val onSessionEnded: (startMs: Long, endMs: Long) -> Unit,
) {
    companion object {
        const val DEFAULT_DEBOUNCE_MS = 10 * 60 * 1000L
        const val DEFAULT_SUSTAINED_START_MS = 20 * 60 * 1000L

        /** Readings come every 60 s: a longer silence breaks a plausible run. */
        const val MAX_RUN_GAP_MS = 3 * 60 * 1000L
    }

    private enum class State { IDLE, CANDIDATE_START, ACTIVE, CANDIDATE_END }

    private var state = State.IDLE
    private var candidateWindowStartMs = 0L
    private var sessionStartMs = 0L
    private var lastTriggerMs = 0L
    private var previousMovementActive: Boolean? = null

    /** First reading of the current unbroken run of plausible readings, if any. */
    private var plausibleRunStartMs: Long? = null

    /** False after [reset] until an implausible reading: only then may a sustained run open a session. */
    private var sustainedArmed = true

    private var lastReadingMs: Long? = null

    /** Forgets any session or candidate: the caller closed the session itself. */
    fun reset() {
        state = State.IDLE
        previousMovementActive = null
        plausibleRunStartMs = null
        sustainedArmed = false
        lastReadingMs = null
    }

    fun onReading(reading: SleepReading) {
        val movementChanged = previousMovementActive != null && previousMovementActive != reading.movementActive
        previousMovementActive = reading.movementActive

        val plausible = reading.heartRateReliable || reading.respRateReliable
        val edgeTrigger = movementChanged && plausible
        val gap = lastReadingMs?.let { reading.timestampMs - it > MAX_RUN_GAP_MS } ?: false
        lastReadingMs = reading.timestampMs
        if (gap) plausibleRunStartMs = null
        if (plausible) {
            if (plausibleRunStartMs == null) plausibleRunStartMs = reading.timestampMs
        } else {
            plausibleRunStartMs = null
            sustainedArmed = true
        }

        when (state) {
            State.IDLE -> {
                if (startIfSustained(reading.timestampMs)) {
                    // Opened by the sustained run.
                } else if (edgeTrigger) {
                    state = State.CANDIDATE_START
                    candidateWindowStartMs = reading.timestampMs
                }
            }
            State.CANDIDATE_START -> {
                if (!plausible) {
                    state = State.IDLE
                } else if (startIfSustained(reading.timestampMs)) {
                    // A run older than the edge: the session starts with the run.
                } else if (reading.timestampMs - candidateWindowStartMs >= debounceMs) {
                    // From the start of the plausible run the edge came in, so
                    // an early turn does not start the session later than none.
                    val runStart = plausibleRunStartMs
                    sessionStartMs = if (sustainedArmed && runStart != null) minOf(runStart, candidateWindowStartMs) else candidateWindowStartMs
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

    /** Opens the session at the start of the plausible run, if that run is armed and long enough. */
    private fun startIfSustained(nowMs: Long): Boolean {
        val runStart = plausibleRunStartMs ?: return false
        if (!sustainedArmed || nowMs - runStart < sustainedStartMs) return false
        sessionStartMs = runStart
        lastTriggerMs = nowMs
        state = State.ACTIVE
        onSessionStarted(sessionStartMs)
        return true
    }
}
