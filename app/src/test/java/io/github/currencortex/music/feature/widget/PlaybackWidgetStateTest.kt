package io.github.currencortex.music.feature.widget

import io.github.currencortex.music.core.media.NotificationFavoriteState
import io.github.currencortex.music.core.media.NotificationFavoriteTarget
import io.github.currencortex.music.core.media.PlayerMode
import io.github.currencortex.music.core.media.PlayerState
import io.github.currencortex.music.core.media.QueueSnapshot
import io.github.currencortex.music.core.media.notificationSongKey
import io.github.currencortex.music.data.song.MusicSource
import io.github.currencortex.music.data.song.Song
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import io.github.currencortex.music.R
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackWidgetStateTest {
    private val track = Song(1, "Track", artists = "Artist", cover = "https://example.test/cover")

    @Test fun restoredQueueShowsMetadataBeforeTheServiceLoads() {
        assertEquals(
            PlaybackWidgetState("Track", "Artist", track.cover, MusicSource.NETEASE, canControl = true),
            PlaybackWidgetState.from(track, PlayerState()),
        )
    }

    @Test fun clearedQueueDiscardsStalePlayerMetadataAndDisablesControls() {
        val state = PlaybackWidgetState.from(null, PlayerState(song = track, playing = true))
        assertEquals(PlaybackWidgetState(), state)
    }

    @Test fun bufferingPlayRequestShowsPauseAndPositionTicksDoNotChangeTheWidget() {
        val buffering = PlayerState(loading = true, playRequested = true)
        val state = PlaybackWidgetState.from(track, buffering)
        assertTrue(state.showPause)
        assertEquals(state, PlaybackWidgetState.from(track, buffering.copy(positionMs = 500)))
        assertFalse(PlaybackWidgetState.from(track, PlayerState()).showPause)
    }

    @Test fun readOnlyRoomShowsTrackButCannotSendTransportCommands() {
        val state = PlaybackWidgetState.from(
            track,
            PlayerState(mode = PlayerMode.ROOM, canControlPlayback = false, playing = true),
        )
        assertEquals(track.name, state.title)
        assertTrue(state.showPause)
        assertFalse(state.canControl)
    }

    @Test fun favoriteStateOnlyAppliesToTheTrackItBelongsTo() {
        val liked = NotificationFavoriteState(
            songKey = notificationSongKey(track),
            target = NotificationFavoriteTarget.KUGOU,
            liked = true,
        )
        val state = PlaybackWidgetState.from(track, PlayerState(), liked)
        assertTrue(state.favoriteSupported)
        assertTrue(state.favoriteLiked)

        val stale = liked.copy(songKey = "NETEASE:99::false")
        assertFalse(PlaybackWidgetState.from(track, PlayerState(), stale).favoriteSupported)
        assertFalse(PlaybackWidgetState.from(track, PlayerState(), stale).favoriteLiked)
    }

    @Test fun localTrackUsesGenericMarkAndHasNoFavoriteTarget() {
        val local = track.copy(musicSource = MusicSource.LOCAL)
        val state = PlaybackWidgetState.from(local, PlayerState(), NotificationFavoriteState())
        assertFalse(state.favoriteSupported)
        assertEquals(R.drawable.ic_lucide_audio_lines, sourceMark(local.musicSource))
        assertEquals(MusicSource.LOCAL, state.source)
    }

    @Test fun sourceBadgeUsesBundledPlatformMarks() {
        assertEquals(R.drawable.widget_mark_kugou, sourceMark(MusicSource.KUGOU))
        assertEquals(R.drawable.widget_mark_netease, sourceMark(MusicSource.NETEASE))
        assertEquals(R.drawable.widget_mark_qq_music, sourceMark(MusicSource.QQ_MUSIC))
        assertEquals(R.drawable.widget_mark_qishui, sourceMark(MusicSource.QISHUI))
        assertEquals(R.drawable.ic_lucide_audio_lines, sourceMark(MusicSource.NAVIDROME))
    }

    @Test fun progressIgnoresPositionFromTheTrackThatJustEnded() {
        val current = track.copy(id = 2, durationMs = 120_000)
        val queue = QueueSnapshot(songs = listOf(current), index = 0, positionMs = 12_000)
        val oldPlayer = PlayerState(song = track, positionMs = 82_000, durationMs = 90_000)
        assertEquals(PlaybackWidgetProgress(12, 120), PlaybackWidgetProgress.from(queue, oldPlayer))
    }

    @Test fun playingAndPausedProgressShowWholeSecondsAndClampAtTheEnd() {
        val current = track.copy(durationMs = 126_000)
        val queue = QueueSnapshot(songs = listOf(current), index = 0)
        val playing = PlayerState(song = current, playing = true, positionMs = 18_900)
        assertEquals(PlaybackWidgetProgress(18, 126), PlaybackWidgetProgress.from(queue, playing))
        assertEquals(PlaybackWidgetProgress(18, 126), PlaybackWidgetProgress.from(queue, playing.copy(playing = false)))
        assertEquals(PlaybackWidgetProgress(126, 126), PlaybackWidgetProgress.from(queue, playing.copy(positionMs = 130_000)))
    }
}
