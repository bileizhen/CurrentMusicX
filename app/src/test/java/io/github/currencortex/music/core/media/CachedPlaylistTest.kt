package io.github.currencortex.music.core.media

import io.github.currencortex.music.data.song.MusicSource
import io.github.currencortex.music.data.song.Song
import org.junit.Assert.*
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

    @Test fun cloudAndNormalNeteaseWithSameIdStaySeparate() {
        val cloud = track.copy(neteaseCloud = true)
        assertEquals(listOf(cloud, track), recentCachedPlays(sequenceOf(
            CachedPlay(track, 1), CachedPlay(cloud, 2))).map { it.song })
    }

    @Test fun completeCacheIntentSurvivesTransportAndRestoreButNotNewPlayback() {
        val queue = PlaybackQueue()
        val next = track.copy(id = 2)
        queue.replace(listOf(track, next), 0, completeCacheOnly = true)
        assertTrue(queue.state.value.completeCacheOnly)
        assertTrue(queue.next())
        assertEquals(next, queue.state.value.current)
        val restored = PlaybackQueue()
        restored.restore(queue.state.value)
        assertTrue(restored.state.value.completeCacheOnly)
        restored.playSong(track)
        assertFalse(restored.state.value.completeCacheOnly)
        queue.replace(listOf(track), 0)
        assertFalse(queue.state.value.completeCacheOnly)
    }

    @Test fun clearedCacheIsEmpty() {
        assertEquals(emptyList<CachedPlay>(), recentCachedPlays(emptySequence()))
    }
}
