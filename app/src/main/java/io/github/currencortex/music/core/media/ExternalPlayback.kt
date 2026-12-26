package io.github.currencortex.music.core.media

import io.github.currencortex.music.data.song.MusicSource
import io.github.currencortex.music.data.song.Song

/** Rooms only accept non-video, non-private NetEase tracks with a positive NetEase id. */
fun Song.supportsRoomQueue(): Boolean =
    musicSource == MusicSource.NETEASE &&
        !video &&
        !privateLibrary &&
        navidrome == null &&
        emby == null &&
        ((externalIds.neteaseId?.toLongOrNull() ?: id) > 0L)

/** Commands go to the room authority or renderer; they never play another local engine. */
interface ExternalPlayback {
    /** Whether this backend supports inserting tracks immediately after the active track. */
    val supportsEnqueueNext: Boolean get() = false

    fun play(playing: Boolean)
    fun seek(position: Long)
    fun next()
    fun previous()
    fun request(song: Song)
    fun enqueue(song: Song, next: Boolean = false) { request(song) }

    /**
     * Enqueues [songs] in exact selection order as one batch.
     * Returns `true` only when the batch was accepted for dispatch.
     */
    fun enqueueAll(songs: List<Song>, next: Boolean = false): Boolean {
        if (songs.isEmpty()) return false
        if (next && !supportsEnqueueNext) return false
        if (songs.any { !it.supportsRoomQueue() }) return false
        val ordered = if (next) songs.asReversed() else songs
        ordered.forEach { enqueue(it, next) }
        return true
    }

    fun stop()
    fun ended() {}
    fun failed() {}
}
