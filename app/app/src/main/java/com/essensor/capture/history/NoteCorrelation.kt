package com.essensor.capture.history

import com.essensor.capture.SleepReading
import com.essensor.capture.SleepSession
import com.essensor.capture.nights.ScoredNight
import com.essensor.capture.notes.ChecklistItem
import com.essensor.capture.staging.SleepScoreResult
import kotlin.math.abs
import com.essensor.capture.notes.PreSleepNote
import com.essensor.capture.notes.isSet
import java.time.LocalDate
import kotlin.math.roundToLong

/** Per-night metrics used for pre-sleep-note correlations -- a superset of
 *  [SessionSummary]'s HR/RR averages plus movement, kept separate since
 *  SessionSummary is documented as UI-only for the plain session list. */
data class SessionMetrics(
    val durationMinutes: Long,
    val avgHeartRateBpm: Double?,
    val avgRespRateBpm: Double?,
    val movementFraction: Double?,
)

/** [session] must be completed ([SleepSession.endMs] non-null) -- an ongoing
 *  session's duration/metrics are still changing and are not meaningful here. */
fun sessionMetricsOf(session: SleepSession, readings: List<SleepReading>): SessionMetrics {
    val endMs = requireNotNull(session.endMs) { "sessionMetricsOf requires a completed session" }
    val reliableHr = readings.filter { it.heartRateReliable }.map { it.heartRateBpm }
    val reliableRr = readings.filter { it.respRateReliable }.map { it.respRateBpm }
    return SessionMetrics(
        durationMinutes = (endMs - session.startMs) / 60_000L,
        avgHeartRateBpm = reliableHr.takeIf { it.isNotEmpty() }?.average(),
        avgRespRateBpm = reliableRr.takeIf { it.isNotEmpty() }?.average(),
        movementFraction = readings.takeIf { it.isNotEmpty() }?.let { list -> list.count { it.movementActive }.toDouble() / list.size },
    )
}

private fun averageMetrics(list: List<SessionMetrics>): SessionMetrics = SessionMetrics(
    durationMinutes = list.map { it.durationMinutes }.average().roundToLong(),
    avgHeartRateBpm = list.mapNotNull { it.avgHeartRateBpm }.takeIf { it.isNotEmpty() }?.average(),
    avgRespRateBpm = list.mapNotNull { it.avgRespRateBpm }.takeIf { it.isNotEmpty() }?.average(),
    movementFraction = list.mapNotNull { it.movementFraction }.takeIf { it.isNotEmpty() }?.average(),
)

sealed class ItemCorrelation {
    abstract val item: ChecklistItem

    data class InsufficientData(override val item: ChecklistItem) : ItemCorrelation()

    data class Available(
        override val item: ChecklistItem,
        val withCount: Int,
        val withoutCount: Int,
        val withAvg: SessionMetrics,
        val withoutAvg: SessionMetrics,
    ) : ItemCorrelation()
}

/**
 * Joins [notes] to [sessionsByDay] by calendar day (same bucketing convention
 * as [sessionCountsByDay]): a night only counts if it has both a note and at
 * least one completed session. Days with more than one session are averaged
 * into a single night's [SessionMetrics] before grouping, so a nap doesn't
 * skew the count. No time-window cutoff -- unlike the Home trend (recency),
 * correlations need sample breadth. Always returns exactly [ChecklistItem.entries].size
 * entries, one per item, so callers can render a card (or "not enough data" message)
 * for every checklist item unconditionally.
 */
fun correlateNotes(
    notes: List<PreSleepNote>,
    sessionsByDay: Map<LocalDate, List<SessionMetrics>>,
    minSampleSize: Int = 3,
): List<ItemCorrelation> {
    val nightly = notes.mapNotNull { note ->
        val day = LocalDate.ofEpochDay(note.epochDay)
        val sessions = sessionsByDay[day]
        if (sessions.isNullOrEmpty()) null else note to averageMetrics(sessions)
    }

    return ChecklistItem.entries.map { item ->
        val (withGroup, withoutGroup) = nightly.partition { (note, _) -> note.isSet(item) }
        if (withGroup.size < minSampleSize || withoutGroup.size < minSampleSize) {
            ItemCorrelation.InsufficientData(item)
        } else {
            ItemCorrelation.Available(
                item = item,
                withCount = withGroup.size,
                withoutCount = withoutGroup.size,
                withAvg = averageMetrics(withGroup.map { it.second }),
                withoutAvg = averageMetrics(withoutGroup.map { it.second }),
            )
        }
    }
}

/** How much the night score moves with a pre-sleep note: [delta] = with − without. */
data class ScoreEffect(
    val item: ChecklistItem,
    val withCount: Int,
    val withoutCount: Int,
    val withAvg: Double,
    val withoutAvg: Double,
) {
    val delta: Double get() = withAvg - withoutAvg
}

/**
 * One entry per [ChecklistItem]: the score with and without the note, over
 * the scored nights that have a note that evening. Nights without a score
 * are left out; naps never get here (only nights are passed in). An item
 * with fewer than [minSampleSize] nights on either side is null. Sorted by
 * the size of the effect, the nulls last.
 */
fun scoreEffects(notes: List<PreSleepNote>, nights: List<ScoredNight>, minSampleSize: Int = 3): List<ScoreEffect?> {
    val noteByDay = notes.associateBy { it.epochDay }
    val nightly = nights.mapNotNull { n ->
        val score = (n.score as? SleepScoreResult.Scored)?.score ?: return@mapNotNull null
        val note = noteByDay[n.night.night.toEpochDay()] ?: return@mapNotNull null
        note to score.toDouble()
    }
    val effects = ChecklistItem.entries.map { item ->
        val (with, without) = nightly.partition { (note, _) -> note.isSet(item) }
        if (with.size < minSampleSize || without.size < minSampleSize) {
            null
        } else {
            ScoreEffect(item, with.size, without.size, with.map { it.second }.average(), without.map { it.second }.average())
        }
    }
    return effects.sortedWith(compareBy<ScoreEffect?> { it == null }.thenByDescending { it?.delta?.let(::abs) ?: 0.0 })
}

/** The measured effect with the largest size, or null when none is measured. */
fun strongestEffect(effects: List<ScoreEffect?>): ScoreEffect? = effects.filterNotNull().maxByOrNull { abs(it.delta) }

enum class EffectDirection { HIGHER, LOWER, SAME }

/** How the sentence reads: on the rounded points shown, so never "0 points higher". */
fun effectDirection(delta: Double): EffectDirection {
    val points = kotlin.math.round(delta).toInt()
    return when {
        points > 0 -> EffectDirection.HIGHER
        points < 0 -> EffectDirection.LOWER
        else -> EffectDirection.SAME
    }
}

/** A note's name inside a sentence: lowercase, except in German where nouns keep their capital. */
fun inSentence(label: String, locale: java.util.Locale): String =
    if (locale.language == "de") label else label.lowercase(locale)
