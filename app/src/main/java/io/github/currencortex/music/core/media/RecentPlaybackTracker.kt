package io.github.currencortex.music.core.media

import io.github.currencortex.music.core.network.RequestSession
import io.github.currencortex.music.data.song.Song

/**
 * Tracks whether the currently playing audio track has already been appended to local recent
 * playback, ensuring one entry per play session and resetting when switching tracks or sessions.
 */
internal class RecentPlaybackTracker(
    private val record: (Song) -> Unit,
) {
    private var trackedSong: Song? = null
    private var trackedSession: RequestSession? = null
    private var recorded = false

    fun reset(song: Song? = null, session: RequestSession? = null) {
        trackedSong = song
        trackedSession = session
        recorded = false
    }

    fun onTrackPrepared(song: Song, session: RequestSession, forceReset: Boolean = false) {
        if (forceReset || trackedSong?.id != song.id || trackedSong?.musicSource != song.musicSource ||
            trackedSong?.externalIds?.bilibiliCid != song.externalIds.bilibiliCid ||
            trackedSong?.directPlaybackOnly != song.directPlaybackOnly ||
            trackedSong?.video != song.video || trackedSession != session
        ) {
            reset(song, session)
        }
    }

    fun onPlaybackUpdate(song: Song?, session: RequestSession?, isPlaying: Boolean) {
        if (song != null && session != trackedSession) {
            trackedSong = song
            trackedSession = session
            recorded = false
        }
        if (isPlaying && !recorded && song != null && !song.video) {
            recorded = true
            record(song)
        }
    }
}
