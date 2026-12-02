package io.github.currencortex.music.core.media

internal enum class LocalPlaybackEnd { IGNORE, ADVANCE, PREMATURE }

/** Media3 can report ENDED for an empty or unplayable source, not just after playing a track. */
internal fun localPlaybackEnd(
    matchesQueue: Boolean,
    resolving: Boolean,
    playWhenReady: Boolean,
    audioSelected: Boolean,
    positionMs: Long,
    expectedDurationMs: Long,
    startPositionMs: Long,
    unstartedAutoSpatial: Boolean,
): LocalPlaybackEnd = when {
    !matchesQueue || resolving || !playWhenReady -> LocalPlaybackEnd.IGNORE
    !audioSelected || positionMs <= 0L -> LocalPlaybackEnd.PREMATURE
    // Don't reject genuine short clips or a deliberate seek/resume right at the end.
    expectedDurationMs >= 5_000L && (positionMs < 1_000L ||
        unstartedAutoSpatial && startPositionMs < expectedDurationMs - 1_000L) -> LocalPlaybackEnd.PREMATURE
    else -> LocalPlaybackEnd.ADVANCE
}
