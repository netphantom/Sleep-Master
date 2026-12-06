package com.essensor.capture.nights

import com.essensor.capture.SleepSession
import com.essensor.capture.nightOf
import java.time.LocalDate
import java.time.ZoneId

/** A session of at most this long is a nap (user decision), at any hour. */
const val NAP_MAX_MS = 2 * 3_600_000L

/** A short session this close to a night of the same day is a piece of that night. */
const val NIGHT_JOIN_GAP_MS = 3_600_000L

/**
 * A main sleep: the closed sessions of one [night] (`nightOf`), from the start
 * of the first to the end of the last. The minutes between sessions count as
 * awake (see stagesWithGapsAsWake).
 */
data class SleepNight(val night: LocalDate, val sessions: List<SleepSession>) {
    val startMs: Long get() = sessions.minOf { it.startMs }
    val endMs: Long get() = sessions.maxOf { it.endMs!! }
    val sessionIds: List<Long> get() = sessions.map { it.id }
}

/** A session of at most [NAP_MAX_MS]: shown on its own, never in scores, averages or habits. */
data class Nap(val night: LocalDate, val session: SleepSession)

data class NightsAndNaps(val nights: List<SleepNight>, val naps: List<Nap>)

/**
 * Sessions longer than two hours sharing a `nightOf` form a night; a session
 * of two hours or less within [NIGHT_JOIN_GAP_MS] of a night of the same
 * `nightOf` joins it; the other short ones are naps. Open sessions are ignored.
 */
fun groupNights(closed: List<SleepSession>, zone: ZoneId): NightsAndNaps {
    val sessions = closed.filter { it.endMs != null && it.endMs > it.startMs }.sortedBy { it.startMs }
    val (long, short) = sessions.partition { it.endMs!! - it.startMs > NAP_MAX_MS }
    val byNight = LinkedHashMap<LocalDate, MutableList<SleepSession>>()
    for (s in long) byNight.getOrPut(nightOf(s.startMs, zone)) { mutableListOf() } += s
    val naps = ArrayList<Nap>()
    for (s in short) {
        val night = nightOf(s.startMs, zone)
        val pieces = byNight[night]
        val near = pieces != null &&
            s.endMs!! >= pieces.minOf { it.startMs } - NIGHT_JOIN_GAP_MS &&
            s.startMs <= pieces.maxOf { it.endMs!! } + NIGHT_JOIN_GAP_MS
        if (near) pieces!! += s else naps += Nap(night, s)
    }
    val nights = byNight.map { (night, pieces) -> SleepNight(night, pieces.sortedBy { it.startMs }) }.sortedBy { it.startMs }
    return NightsAndNaps(nights, naps)
}
