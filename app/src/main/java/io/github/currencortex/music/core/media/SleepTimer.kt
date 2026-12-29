package io.github.currencortex.music.core.media

import android.os.SystemClock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Sleep timer ("定时关闭"). Counts down on wall-clock deadlines rather than playback position, so it
 * keeps working while the player is paused, the sheet is closed or the app is backgrounded. The
 * player stays the only source of truth for what is playing.
 */
class SleepTimer internal constructor(
    private val playback: StateFlow<PlayerState>,
    private val completedTracks: StateFlow<Long>,
    private val scope: CoroutineScope,
    private val now: () -> Long = SystemClock::elapsedRealtime,
    private val pause: () -> Unit,
) {
    constructor(player: PlayerController, scope: CoroutineScope) :
        this(player.state, player.completedTracks, scope, pause = player::pause)

    data class State(
        val enabled: Boolean = false,
        val minutes: Int = 0,
        /** Keep playing until the current song ends instead of pausing the moment the timer runs out. */
        val extendToSongEnd: Boolean = false,
        val remainingMs: Long = 0L,
        /** True once the deadline passed and we are waiting for the current song to finish. */
        val waitingForSongEnd: Boolean = false,
        /** One-shot message for the UI; cleared by [consumeNotice]. */
        val notice: String? = null,
    )

    val state = MutableStateFlow(State())
    private var deadline = 0L
    private var job: Job? = null

    fun start(minutes: Int, extendToSongEnd: Boolean = state.value.extendToSongEnd) {
        val clamped = minutes.coerceIn(1, MAX_MINUTES)
        schedule(clamped * 60_000L, clamped, extendToSongEnd)
    }

    /** Short-duration entry point so tests do not have to wait a whole minute. */
    internal fun startForTesting(durationMs: Long, extendToSongEnd: Boolean = false) =
        schedule(durationMs, 1, extendToSongEnd)

    private fun schedule(durationMs: Long, minutes: Int, extendToSongEnd: Boolean) {
        job?.cancel()
        deadline = now() + durationMs
        state.value = State(enabled = true, minutes = minutes, extendToSongEnd = extendToSongEnd,
            remainingMs = durationMs)
        job = scope.launch {
            while (isActive) {
                val remaining = deadline - now()
                if (remaining <= 0) break
                state.update { it.copy(remainingMs = remaining) }
                delay(500)
            }
            expire()
        }
    }

    fun stop(notice: String? = null) {
        job?.cancel()
        job = null
        deadline = 0L
        state.value = State(notice = notice)
    }

    fun setExtendToSongEnd(value: Boolean) {
        state.update { it.copy(extendToSongEnd = value) }
    }

    fun consumeNotice() { state.update { it.copy(notice = null) } }

    private suspend fun expire() {
        // A paused player needs no pause, and there is no song to wait for.
        val waited = state.value.extendToSongEnd && playback.value.playing
        if (waited) {
            state.update { it.copy(remainingMs = 0L, waitingForSongEnd = true) }
            // A local song reports its own end, also when it repeats, so seeking back or buffering just
            // takes longer. A repeating room song does not, so there the wait stays bounded.
            if (playback.value.mode == PlayerMode.LOCAL) awaitSongEnd()
            else withTimeoutOrNull((playback.value.durationMs - playback.value.positionMs).coerceAtLeast(0L) + SONG_END_GRACE_MS) {
                awaitSongEnd()
            }
        }
        val extended = waited && state.value.extendToSongEnd
        pause()
        job = null
        state.value = State(notice = if (extended) "已播完当前歌曲，已暂停播放" else "定时关闭已生效，已暂停播放")
    }

    private suspend fun awaitSongEnd() {
        val anchor = playback.value.song?.id
        val boundary = completedTracks.value
        combine(playback, completedTracks, state) { playing, ended, timer ->
            !timer.extendToSongEnd || (!playing.playing && !playing.playRequested && !playing.loading) ||
                playing.song?.id != anchor || ended != boundary ||
                (playing.durationMs > 0 && playing.positionMs >= playing.durationMs)
        }.first { it }
    }

    companion object {
        const val MAX_MINUTES = 24 * 60
        private const val SONG_END_GRACE_MS = 30_000L
    }
}
