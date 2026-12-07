package io.github.currencortex.music.core.media

import io.github.currencortex.music.data.song.*

enum class PlayerMode { LOCAL, ROOM }
data class ListenTogetherParticipant(val userId: Long, val nickname: String, val avatarUrl: String)
data class ListenTogetherPair(val participants: List<ListenTogetherParticipant>)
data class PlayerState(val song: Song? = null, val playing: Boolean = false, val loading: Boolean = false,
                       val resolving: Boolean = false,
                       val positionMs: Long = 0, val durationMs: Long = 0, val error: String? = null,
                       val mode: PlayerMode = PlayerMode.LOCAL,
                       val canControlPlayback: Boolean = true, val playRequested: Boolean = false,
                       val playbackSpeed: Float = 1f, val bufferedPositionMs: Long = 0,
                       val audioFullyCached: Boolean = false,
                       val anchorRealtimeMs: Long = 0, val timelineRevision: Long = 0,
                       val listenTogether: ListenTogetherPair? = null, val audioInfo: AudioStreamInfo? = null,
                       val mvCroppedAspectRatio: Float = 0f) {
    val showPause get() = playing || playRequested
    fun bufferedProgress(duration: Long = durationMs): Float =
        if (resolving || duration <= 0) 0f
        else if (mode == PlayerMode.LOCAL && audioFullyCached) 1f
        else (bufferedPositionMs.coerceAtLeast(0).toDouble() / duration).coerceIn(0.0, 1.0).toFloat()
}
