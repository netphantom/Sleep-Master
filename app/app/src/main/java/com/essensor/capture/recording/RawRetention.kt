package com.essensor.capture.recording

/**
 * Which hourly raw-signal files to delete: a file is kept while its hour
 * ended less than [KEEP_RECENT_MS] ago (the night may not have a session
 * yet: sessions open retroactively), or while it overlaps one of the last
 * [KEEP_SESSIONS] sessions widened by [SESSION_MARGIN_MS] (an open session
 * counts until now). Everything else is daytime or an empty bed.
 */
object RawRetention {
    const val HOUR_MS = 60 * 60 * 1000L
    const val KEEP_RECENT_MS = 24 * HOUR_MS
    const val SESSION_MARGIN_MS = 30 * 60 * 1000L
    const val KEEP_SESSIONS = 30

    /** [sessions] as (startMs, endMs or null when open); returns the hour starts to delete. */
    fun toDelete(hourStarts: List<Long>, sessions: List<Pair<Long, Long?>>, nowMs: Long): List<Long> {
        val kept = sessions.sortedByDescending { it.first }.take(KEEP_SESSIONS)
            .map { (start, end) -> (start - SESSION_MARGIN_MS) to ((end ?: nowMs) + SESSION_MARGIN_MS) }
        return hourStarts.filter { hour ->
            val hourEnd = hour + HOUR_MS
            val recent = hourEnd > nowMs - KEEP_RECENT_MS
            !recent && kept.none { (from, to) -> hour < to && hourEnd > from }
        }
    }
}
