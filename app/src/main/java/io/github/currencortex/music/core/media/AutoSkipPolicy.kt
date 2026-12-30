package io.github.currencortex.music.core.media

import androidx.media3.common.PlaybackException
import io.github.currencortex.music.core.network.ErrorKind
import io.github.currencortex.music.data.song.MusicSource
import io.github.currencortex.music.data.song.Song

/**
 * Bookkeeping for the "自动跳过" playback switch. Main thread only.
 *
 * Passing over a track whose length is already known costs nothing, so it is never rationed. A track
 * that must be requested before it can be rejected (it failed, or its real length is only decoded
 * once loaded) spends the budget below, and a queue never spends more than one round of its own
 * tracks. That keeps an unreachable network, an expired login or a queue of previews from
 * turning into an endless run of requests.
 */
class AutoSkipPolicy(private val enabled: () -> Boolean) {
    private data class TrackKey(
        val source: MusicSource,
        val id: Long,
        val libraryIdentity: String?,
        val bilibiliCid: String?,
        val directPlaybackOnly: Boolean,
    )

    private val shortClips = object : LinkedHashMap<TrackKey, Boolean>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<TrackKey, Boolean>?): Boolean = size > MAX_REMEMBERED
    }
    private val failedTracks = mutableSetOf<TrackKey>()
    private var spent = 0

    val active: Boolean get() = enabled()

    /** True for audio tracks that stepping should pass over. Off switch, or a video: never. */
    fun skips(song: Song): Boolean = enabled() && !song.video &&
        (isShort(song.durationMs) || song.key in shortClips)

    fun isShort(durationMs: Long): Boolean = durationMs in 1..SHORT_TRACK_MS

    /** A clip whose metadata claims a full-length song is only recognisable once decoded. */
    fun learnShort(song: Song) { if (enabled() && !song.video) shortClips[song.key] = true }

    fun canSpend(queueSize: Int, radio: Boolean = false): Boolean =
        enabled() && spent < if (radio) MAX_CONSECUTIVE_SKIPS else minOf(queueSize - 1, MAX_CONSECUTIVE_SKIPS)

    fun spend() { spent++ }

    fun markFailed(song: Song) { failedTracks += song.key }
    fun alreadyFailed(song: Song): Boolean = enabled() && song.key in failedTracks

    /** Re-armed by a track that really played, or by the user picking where to go. */
    fun reset() {
        spent = 0
        failedTracks.clear()
    }

    private val Song.key: TrackKey
        get() = TrackKey(
            musicSource, id, privateIdentity,
            externalIds.bilibiliCid?.takeIf(String::isNotBlank),
            directPlaybackOnly,
        )

    companion object {
        /** 30 seconds, inclusive. */
        const val SHORT_TRACK_MS = 30_000L
        private const val MAX_CONSECUTIVE_SKIPS = 10
        private const val MAX_REMEMBERED = 256

        /**
         * Failures of the account, the connection, the server or the configuration would repeat on
         * every track. LX reports a song it cannot resolve as a network failure; the service tells
         * that case apart by provider and connectivity.
         */
        private val SHARED_FAILURES = setOf(ErrorKind.Network, ErrorKind.Timeout, ErrorKind.Server,
            ErrorKind.Unauthorized, ErrorKind.RateLimited, ErrorKind.NeteaseRateLimited,
            ErrorKind.AudioSourceChanged,
            ErrorKind.CurrentMusicAccountRequired, ErrorKind.NeteaseBindingRequired, ErrorKind.NeteaseSessionChanged)

        /** Only the content of this track is at fault: its address, container or encoding. */
        private val TRACK_FAILURE_CODES = setOf(PlaybackException.ERROR_CODE_IO_INVALID_HTTP_CONTENT_TYPE,
            PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS, PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND,
            PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE,
            PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED, PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED,
            PlaybackException.ERROR_CODE_PARSING_MANIFEST_MALFORMED, PlaybackException.ERROR_CODE_PARSING_MANIFEST_UNSUPPORTED,
            PlaybackException.ERROR_CODE_DECODER_INIT_FAILED, PlaybackException.ERROR_CODE_DECODER_QUERY_FAILED,
            PlaybackException.ERROR_CODE_DECODING_FAILED, PlaybackException.ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES,
            PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED)

        fun isTrackFailure(kind: ErrorKind): Boolean = kind !in SHARED_FAILURES

        fun isTrackFailure(errorCode: Int): Boolean = errorCode in TRACK_FAILURE_CODES
    }
}
