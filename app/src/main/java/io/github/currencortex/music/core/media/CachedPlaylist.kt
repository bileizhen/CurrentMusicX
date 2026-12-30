package io.github.currencortex.music.core.media

import io.github.currencortex.music.data.song.MusicSource
import io.github.currencortex.music.data.song.Song

internal const val CACHED_PLAYLIST_LIMIT = 200

internal data class CachedPlay(val song: Song, val playedAt: Long, val complete: Boolean = true, val preview: Boolean = false)

internal fun recentCachedPlays(plays: Sequence<CachedPlay>): List<CachedPlay> =
    plays.filter { !it.song.video && it.song.musicSource != MusicSource.LOCAL }
        .sortedByDescending { it.playedAt }
        .groupBy {
            listOf(
                it.song.musicSource,
                it.song.id,
                it.song.neteaseCloud,
                it.song.externalIds.bilibiliCid?.takeIf(String::isNotBlank),
                it.song.directPlaybackOnly,
            )
        }
        .values.asSequence()
        .map { versions -> versions.first().copy(complete = versions.any { it.complete }, preview = versions.all { it.preview }) }
        .take(CACHED_PLAYLIST_LIMIT)
        .toList()
