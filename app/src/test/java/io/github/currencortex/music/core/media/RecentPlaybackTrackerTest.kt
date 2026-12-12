package io.github.currencortex.music.core.media

import io.github.currencortex.music.core.network.RequestSession
import io.github.currencortex.music.data.song.MusicSource
import io.github.currencortex.music.data.song.Song
import org.junit.Assert.assertEquals
import org.junit.Test

class RecentPlaybackTrackerTest {
    private val sessionA = RequestSession("https://a.example", "token-a", 1L)
    private val sessionB = RequestSession("https://a.example", "token-b", 2L)
    private fun song(id: Long, source: MusicSource = MusicSource.QQ_MUSIC, video: Boolean = false) =
        Song(id = id, name = "Song $id", musicSource = source, video = video)

    @Test
    fun recordsOncePerTrackAcrossRepeatedPlayingAndPauseResume() {
        val recorded = mutableListOf<Long>()
        val tracker = RecentPlaybackTracker { recorded += it.id }
        val first = song(10)

        tracker.onTrackPrepared(first, sessionA, forceReset = true)
        tracker.onPlaybackUpdate(first, sessionA, isPlaying = false)
        assertEquals(emptyList<Long>(), recorded)

        tracker.onPlaybackUpdate(first, sessionA, isPlaying = true)
        tracker.onPlaybackUpdate(first, sessionA, isPlaying = true)
        tracker.onPlaybackUpdate(first, sessionA, isPlaying = false)
        tracker.onPlaybackUpdate(first, sessionA, isPlaying = true)
        assertEquals(listOf(10L), recorded)
    }

    @Test
    fun ignoresVideoTracksAndResetsOnTrackSwitchExplicitReplayAndSessionChange() {
        val recorded = mutableListOf<Long>()
        val tracker = RecentPlaybackTracker { recorded += it.id }
        val first = song(10)
        val second = song(20, MusicSource.KUGOU)
        val mv = song(30, video = true)

        tracker.onTrackPrepared(mv, sessionA, forceReset = true)
        tracker.onPlaybackUpdate(mv, sessionA, isPlaying = true)
        assertEquals(emptyList<Long>(), recorded)

        tracker.onTrackPrepared(first, sessionA, forceReset = true)
        tracker.onPlaybackUpdate(first, sessionA, isPlaying = true)

        // Non-forced re-prepare of the same track (e.g. Dolby retry) must not duplicate.
        tracker.onTrackPrepared(first, sessionA, forceReset = false)
        tracker.onPlaybackUpdate(first, sessionA, isPlaying = true)
        assertEquals(listOf(10L), recorded)

        // Switching to a different track resets and records once.
        tracker.onTrackPrepared(second, sessionA, forceReset = false)
        tracker.onPlaybackUpdate(second, sessionA, isPlaying = true)
        tracker.onPlaybackUpdate(second, sessionA, isPlaying = true)
        assertEquals(listOf(10L, 20L), recorded)

        // Explicit replay (newPlayback = true) records the same song again.
        tracker.onTrackPrepared(second, sessionA, forceReset = true)
        tracker.onPlaybackUpdate(second, sessionA, isPlaying = true)
        assertEquals(listOf(10L, 20L, 20L), recorded)

        // Session change while playing resets and records under the new session.
        tracker.onPlaybackUpdate(second, sessionB, isPlaying = true)
        assertEquals(listOf(10L, 20L, 20L, 20L), recorded)

        // Direct reset (e.g. gapless transition promotion) allows recording the promoted track.
        tracker.reset(first, sessionB)
        tracker.onPlaybackUpdate(first, sessionB, isPlaying = true)
        assertEquals(listOf(10L, 20L, 20L, 20L, 10L), recorded)
    }
}
