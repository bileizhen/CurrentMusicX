package io.github.currencortex.music.feature.player

import kotlin.math.sqrt

/** Cache at most one pass, at ~24 fps, capped by both a per-cover and a heap budget. */
internal fun loopEdge(durationMs: Long, heapBytes: Long): Int {
    if (durationMs !in 500L..20_000L) return 0
    val budget = minOf(48L shl 20, heapBytes / 8)
    return sqrt(budget.toDouble() / (durationMs / 42 + 2) / 4).toInt().coerceAtMost(600)
}

/** Reflect at both ends, without repeating an endpoint for an extra frame. */
internal fun reversePosition(elapsedMs: Long, spanMs: Long): Long =
    if (spanMs <= 0) 0 else kotlin.math.abs(spanMs - elapsedMs % (2 * spanMs))
