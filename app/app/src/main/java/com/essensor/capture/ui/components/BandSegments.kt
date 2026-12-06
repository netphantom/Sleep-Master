package com.essensor.capture.ui.components

import com.essensor.capture.SleepStageEpoch
import com.essensor.capture.staging.EPOCH_MS
import com.essensor.capture.staging.SleepScore

enum class BandKind { SLEEP, WAKE, NO_DATA }

/** A stretch of a night as fractions of its length, 0..1. */
data class BandSegment(val startFraction: Float, val endFraction: Float, val kind: BandKind)

private const val WAKE = 0

/** Gaps shorter than this between two epochs are slack, not missing data. */
private const val SLACK_MS = SleepScore.CONSECUTIVE_MAX_GAP_MS - EPOCH_MS

private data class Span(val startMs: Long, val endMs: Long, val kind: BandKind, val stage: Int)

/** Epoch spans laid end to end from [startMs] to [endMs], with holes as NO_DATA. */
private fun spans(stages: List<SleepStageEpoch>, startMs: Long, endMs: Long): List<Span> {
    val out = ArrayList<Span>()
    var cursor = startMs
    for (e in stages.sortedBy { it.epochStartMs }) {
        if (e.epochStartMs >= endMs) break
        val epochEnd = minOf(e.epochStartMs + EPOCH_MS, endMs)
        if (epochEnd <= cursor) continue
        if (e.epochStartMs - cursor > SLACK_MS) {
            out += Span(cursor, e.epochStartMs, BandKind.NO_DATA, -1)
            cursor = e.epochStartMs
        }
        val kind = if (e.stage == WAKE) BandKind.WAKE else BandKind.SLEEP
        out += Span(cursor, epochEnd, kind, e.stage)
        cursor = epochEnd
    }
    if (endMs > cursor) {
        val last = out.lastOrNull()
        if (last != null && last.kind != BandKind.NO_DATA && endMs - cursor <= SLACK_MS) {
            out[out.lastIndex] = last.copy(endMs = endMs)
        } else {
            out += Span(cursor, endMs, BandKind.NO_DATA, -1)
        }
    }
    return out
}

private fun fraction(t: Long, startMs: Long, endMs: Long): Float =
    if (endMs <= startMs) 0f else ((t - startMs).toDouble() / (endMs - startMs)).toFloat().coerceIn(0f, 1f)

/** Sleep / wake / no-data band of a night, covering it entirely from 0 to 1. */
fun sleepWakeSegments(stages: List<SleepStageEpoch>, startMs: Long, endMs: Long): List<BandSegment> {
    if (endMs <= startMs) return emptyList()
    val merged = ArrayList<Span>()
    for (s in spans(stages, startMs, endMs)) {
        val last = merged.lastOrNull()
        if (last != null && last.kind == s.kind && last.endMs == s.startMs) {
            merged[merged.lastIndex] = last.copy(endMs = s.endMs)
        } else {
            merged += s
        }
    }
    return merged.map { BandSegment(fraction(it.startMs, startMs, endMs), fraction(it.endMs, startMs, endMs), it.kind) }
}

/** Sleep epochs only, with their stage (1 light, 2 deep, 3 REM), contiguous runs merged. */
fun stageEstimateSegments(stages: List<SleepStageEpoch>, startMs: Long, endMs: Long): List<Pair<BandSegment, Int>> {
    if (endMs <= startMs) return emptyList()
    val merged = ArrayList<Span>()
    for (s in spans(stages, startMs, endMs)) {
        if (s.kind != BandKind.SLEEP) continue
        val last = merged.lastOrNull()
        if (last != null && last.stage == s.stage && last.endMs == s.startMs) {
            merged[merged.lastIndex] = last.copy(endMs = s.endMs)
        } else {
            merged += s
        }
    }
    return merged.map {
        BandSegment(fraction(it.startMs, startMs, endMs), fraction(it.endMs, startMs, endMs), BandKind.SLEEP) to it.stage
    }
}
