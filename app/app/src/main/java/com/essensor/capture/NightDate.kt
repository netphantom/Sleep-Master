package com.essensor.capture

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * Which night an instant belongs to, named after the evening it starts in:
 * the day changes at noon, not at midnight. A pre-sleep note filled in at
 * 22:00 and a session starting at 00:30 are the same night; with calendar
 * days the session would pair with the next evening's note. Notes, session
 * counts, correlations and the 7-night chart all bucket with this.
 */
const val NIGHT_CUTOVER_HOUR = 12

fun nightOf(instantMs: Long, zone: ZoneId): LocalDate =
    // On local wall-clock time: on a daylight-saving day the cut-over stays at
    // 12:00, the instant nightStartMs() names.
    Instant.ofEpochMilli(instantMs).atZone(zone).toLocalDateTime().minusHours(NIGHT_CUTOVER_HOUR.toLong()).toLocalDate()

fun nightOf(instant: Instant, zone: ZoneId): LocalDate = nightOf(instant.toEpochMilli(), zone)

/** The first instant of [night]: noon of that day in [zone]. */
fun nightStartMs(night: LocalDate, zone: ZoneId): Long =
    night.atTime(NIGHT_CUTOVER_HOUR, 0).atZone(zone).toInstant().toEpochMilli()
