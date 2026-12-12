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
 * Once a session is open only reliable breathing keeps it: on an empty bed
 * the heart channel still turns reliable now and then (vibration), and a
 * single such reading would restart the end debounce, so the session never
 * closed. Breathing is never reliable on an empty bed, and in bed it was
 * missing for at most 5 minutes in a row on the first real night.
 *
 * Second way in: reliability held without a break for
 * [sustainedStartMs] opens a session too, starting at the first reading of
 * that run. It covers a person already lying still when monitoring starts,
 * or whose movement fell between two 60 s samples. Longer than the debounce,
 * so it stays the fallback for noise that only looks plausible.
 *
 * A session opened by an edge starts no later than the breathing run it
 * came in: a turn of a minute or two while settling makes a couple of
 * readings unreliable, and must not push the start past it. Only breathing
 * bridges such a break (never reliable on an empty bed), and at most
 * [MAX_RUN_GAP_MS] without it.
 *
 * After [reset] (the user's Stop: "I'm up") neither way opens a session
 * until the bed has been empty for the debounce, without reliable breathing:
 * dozing after Stop still turns over and still breathes, and must not
 * reopen a session.
 */
class SessionDetector(
    private val debounceMs: Long = DEFAULT_DEBOUNCE_MS,
    private val sustainedStartMs: Long = DEFAULT_SUSTAINED_START_MS,
    private val onSessionStarted: (startMs: Long) -> Unit,
    private val onSessionEnded: (startMs: Long, endMs: Long) -> Unit,
    /** Called when a [reset] or [disarm] wears off: the bed was empty for the debounce. */
    private val onRearmed: () -> Unit = {},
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

    /** False after [reset] until the bed was empty for the debounce: only then may a session open. */
    private var armed = true

    /** First reading of the current run without reliable breathing, if any. */
    private var absentRunStartMs: Long? = null

    private var lastReadingMs: Long? = null

    /** First reading of the current breathing run, bridging breaks up to [MAX_RUN_GAP_MS]. */
    private var breathingRunStartMs: Long? = null
    private var lastBreathingMs: Long? = null

    /** Forgets any session or candidate: the caller closed the session itself. */
    fun reset() {
        state = State.IDLE
        previousMovementActive = null
        plausibleRunStartMs = null
        armed = false
        absentRunStartMs = null
        lastReadingMs = null
        breathingRunStartMs = null
        lastBreathingMs = null
    }

    /**
     * As after a [reset], for a fresh detector: the user's Stop survived a
     * restart of the service, so staying in bed must not open a session.
     */
    fun disarm() {
        armed = false
        absentRunStartMs = null
    }

    fun onReading(reading: SleepReading) {
        val movementChanged = previousMovementActive != null && previousMovementActive != reading.movementActive
        previousMovementActive = reading.movementActive

        val plausible = reading.heartRateReliable || reading.respRateReliable
        val present = reading.respRateReliable
        val edgeTrigger = armed && movementChanged && plausible
        val gap = lastReadingMs?.let { reading.timestampMs - it > MAX_RUN_GAP_MS } ?: false
        lastReadingMs = reading.timestampMs
        if (gap) plausibleRunStartMs = null
        if (plausible) {
            if (plausibleRunStartMs == null) plausibleRunStartMs = reading.timestampMs
        } else {
            plausibleRunStartMs = null
        }
        val sinceBreathing = lastBreathingMs?.let { reading.timestampMs - it }
        if (sinceBreathing == null || sinceBreathing > MAX_RUN_GAP_MS) breathingRunStartMs = null
        if (present) {
            if (breathingRunStartMs == null) breathingRunStartMs = reading.timestampMs
            lastBreathingMs = reading.timestampMs
            absentRunStartMs = null
        } else {
            val absentSince = absentRunStartMs ?: reading.timestampMs.also { absentRunStartMs = it }
            if (!armed && reading.timestampMs - absentSince >= debounceMs) {
                armed = true
                // A plausible run (heart only) going on now spans the empty
                // bed: it must not date a new session back into it.
                plausibleRunStartMs = null
                onRearmed()
            }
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
                    sessionStartMs = listOfNotNull(plausibleRunStartMs, breathingRunStartMs, candidateWindowStartMs).min()
                    lastTriggerMs = reading.timestampMs
                    state = State.ACTIVE
                    onSessionStarted(sessionStartMs)
                }
            }
            State.ACTIVE -> {
                if (present) {
                    lastTriggerMs = reading.timestampMs
                } else {
                    state = State.CANDIDATE_END
                    candidateWindowStartMs = reading.timestampMs
                }
            }
            State.CANDIDATE_END -> {
                if (present) {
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
        if (!armed || nowMs - runStart < sustainedStartMs) return false
        sessionStartMs = runStart
        lastTriggerMs = nowMs
        state = State.ACTIVE
        onSessionStarted(sessionStartMs)
        return true
    }
}
