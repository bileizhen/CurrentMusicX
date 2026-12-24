package io.github.currencortex.music.core.media

import io.github.currencortex.music.data.song.MusicSource
import io.github.currencortex.music.data.song.Song
import org.junit.Assert.assertEquals
import org.junit.Test

class CachedPlaylistTest {
    private val track = Song(1, "A")

    @Test fun replayMovesToFrontBeforeLimiting() {
        val plays = (1L..201L).asSequence().map { CachedPlay(track.copy(id = it), it) } +
            CachedPlay(track.copy(name = "updated"), 202L)
        val songs = recentCachedPlays(plays)
        assertEquals("updated", songs.first().song.name)
        assertEquals(listOf(1L) + (201L downTo 3L), songs.map { it.song.id })
    }

    @Test fun sameIdAcrossSourcesIsIndependent() {
        val qq = track.copy(musicSource = MusicSource.QQ_MUSIC)
        assertEquals(listOf(qq, track), recentCachedPlays(sequenceOf(
            CachedPlay(track, 1), CachedPlay(qq, 2), CachedPlay(track.copy(video = true), 3),
            CachedPlay(track.copy(musicSource = MusicSource.LOCAL), 4))).map { it.song })
    }

    @Test fun clearedCacheIsEmpty() {
        assertEquals(emptyList<CachedPlay>(), recentCachedPlays(emptySequence()))
    }
}
