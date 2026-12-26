package io.github.currencortex.music.core.media

import android.content.ComponentName
import android.content.Context
import android.os.Bundle
import android.os.SystemClock
import androidx.media3.common.Player
import androidx.media3.session.*
import io.github.currencortex.music.data.song.Song
import io.github.currencortex.music.data.song.MusicSource
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.guava.await
import io.github.currencortex.music.core.network.ApiJson
import kotlinx.serialization.encodeToString

/** How the track was reached, so auto-skip can keep travelling in the same direction. */
internal const val SKIP_EXPLICIT = 0
internal const val SKIP_FORWARD = 1
internal const val SKIP_BACKWARD = -1

class PlayerController internal constructor(
    override val queue: PlaybackQueue,
    private val scope: CoroutineScope,
    private val autoSkip: AutoSkipPolicy? = null,
    private val createController: suspend () -> MediaController,
) : ExternalPlayer {
    constructor(
        context: Context,
        queue: PlaybackQueue,
        scope: CoroutineScope,
        autoSkip: AutoSkipPolicy? = null,
        createController: suspend () -> MediaController = {
            MediaController.Builder(context, SessionToken(context, ComponentName(context, MusicService::class.java))).buildAsync().await()
        },
    ) : this(queue, scope, autoSkip, createController)
    override val state = MutableStateFlow(PlayerState())
    /** Real automatic/repeat boundaries; seeking backward is not a finished song. */
    internal val completedTracks = MutableStateFlow(0L)
    private var controller: MediaController? = null
    private var connecting: Deferred<MediaController>? = null
    private var beforeVideo: QueueSnapshot? = null
    private var beforeExternal: QueueSnapshot? = null
    override var external: ExternalPlayback? = null
        private set

    /** Whether the current playback mode supports inserting tracks immediately after the active track. */
    val supportsEnqueueNext: Boolean
        get() = state.value.mode != PlayerMode.ROOM || external?.supportsEnqueueNext == true

    internal fun attachExternalForTest(mode: PlayerMode, controls: ExternalPlayback) {
        external = controls
        state.value = state.value.copy(mode = mode)
    }
    private var generation = 0L
    private var transportGeneration = 0L
    internal val commandRevision: Long get() = transportGeneration
    private var sessionTransportUsed = false
    private var launchAutoplayRequest: LaunchAutoplayRequest? = null
    internal var needsFrequentProgress: () -> Boolean = { true }
    internal var onRadioBoundary: (() -> Unit)? = null
    private var commandIntent: Boolean? = null
    fun queueForPersistence() = beforeExternal ?: beforeVideo ?: queue.state.value
    override suspend fun beginExternal(mode: PlayerMode, controls: ExternalPlayback): Boolean {
        if (state.value.mode != PlayerMode.LOCAL || queue.state.value.current?.video == true) return false
        val snapshot = queue.state.value
        val saved = snapshot.copy(positionMs = if (state.value.song?.id == snapshot.current?.id) state.value.positionMs else snapshot.positionMs)
        val epoch = ++generation
        ++transportGeneration; commandIntent = null
        beforeExternal = saved; external = controls
        state.value = state.value.copy(mode = mode, playing = false, playRequested = false, resolving = false, loading = false,
            canControlPlayback = mode != PlayerMode.ROOM, audioInfo = null, bufferedPositionMs = 0, audioFullyCached = false, listenTogether = null)
        // Quiesce local playback before joining a room, including pending source resolution.
        try { connect().sendCustomCommand(SessionCommand(MusicService.QUIESCE, Bundle.EMPTY), Bundle.EMPTY).await() }
        catch (e: Exception) { endExternal(controls); throw e }
        if (epoch != generation) return false
        return true
    }
    override fun endExternal(controls: ExternalPlayback) {
        if (external !== controls) return
        ++generation; external = null
        val saved = beforeExternal; beforeExternal = null
        state.value = PlayerState()
        if (saved != null) { queue.restore(saved); load(false, saved.positionMs) }
    }
    override suspend fun roomTrack(song: Song?, url: String?, position: Long, playing: Boolean) {
        if (state.value.mode != PlayerMode.ROOM) return
        val pair = state.value.listenTogether
        if (song == null || url == null) {
            connect().sendCustomCommand(SessionCommand(MusicService.QUIESCE, Bundle.EMPTY), Bundle.EMPTY).await()
            queue.clear(); state.value = PlayerState(mode = PlayerMode.ROOM, canControlPlayback = state.value.canControlPlayback,
                listenTogether = pair); return
        }
        queue.replace(listOf(song), 0)
        state.value = PlayerState(song = song, loading = true, mode = PlayerMode.ROOM, positionMs = position, durationMs = song.durationMs,
            canControlPlayback = state.value.canControlPlayback, listenTogether = pair)
        connect().sendCustomCommand(SessionCommand(MusicService.ROOM_TRACK, Bundle.EMPTY), Bundle().apply {
            putString("song", ApiJson.encodeToString(song)); putString("url", url); putLong("position", position); putBoolean("play", playing)
        }).await()
    }
    override suspend fun roomCorrection(position: Long, seek: Boolean, speed: Float, playing: Boolean) {
        if (state.value.mode != PlayerMode.ROOM) return
        connect().sendCustomCommand(SessionCommand(MusicService.ROOM_SYNC, Bundle.EMPTY), Bundle().apply {
            putLong("position", position); putBoolean("seek", seek); putFloat("speed", speed); putBoolean("play", playing)
        }).await()
    }
    private fun localOnly(): Boolean {
        if (state.value.mode == PlayerMode.LOCAL) return true
        state.value = state.value.copy(error = "请先退出一起听")
        return false
    }
    fun playVideo(song: Song) {
        if (!localOnly()) return
        if (queue.state.value.current?.video != true) beforeVideo = queue.state.value.copy(positionMs = state.value.positionMs)
        queue.replace(listOf(song), 0); load()
    }
    fun videoQuality(resolution: Int) {
        val song = queue.state.value.current?.takeIf { it.video } ?: return
        if (resolution !in listOf(240, 480, 720, 1080) || resolution == song.videoQuality) return
        val current = state.value
        queue.replace(listOf(song.copy(videoQuality = resolution)), 0)
        load(current.showPause, current.positionMs)
    }
    fun closeVideo() {
        if (queue.state.value.current?.video != true) return
        pause()
        val saved = beforeVideo
        beforeVideo = null
        if (saved == null || saved.songs.isEmpty()) clear()
        else { queue.restore(saved); load(false, saved.positionMs) }
    }
    suspend fun connect(): MediaController {
        controller?.let { return it }
        val pending = connecting ?: scope.async(Dispatchers.Main.immediate) {
            createController().also {
                controller = it
                it.addListener(object : Player.Listener {
                    override fun onMediaItemTransition(mediaItem: androidx.media3.common.MediaItem?, reason: Int) {
                        if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO || reason == Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT)
                            completedTracks.value += 1
                    }
                    override fun onPositionDiscontinuity(oldPosition: Player.PositionInfo, newPosition: Player.PositionInfo, reason: Int) {
                        state.value = state.value.copy(timelineRevision = state.value.timelineRevision + 1)
                        publish(it)
                    }
                    override fun onEvents(player: Player, events: Player.Events) { publish(player) }
                })
                scope.launch {
                    while (isActive && controller === it) {
                        publish(it)
                        // Transport, seek and track changes are still pushed immediately by Player.Listener.
                        val frequent = state.value.mode != PlayerMode.LOCAL || needsFrequentProgress()
                        delay(if (frequent) 300L else if (it.isPlaying) 1_000L else 2_000L)
                    }
                }
            }
        }.also { connecting = it }
        return try { pending.await() } finally { connecting = null }
    }
    internal fun publish(player: Player) {
        val matches = player.currentMediaItem?.mediaId == queue.state.value.current?.id?.toString()
        val old = state.value
        val next = old.copy(song = queue.state.value.current, playing = player.isPlaying && commandIntent != false,
            playbackSpeed = player.playbackParameters.speed,
            audioInfo = if (matches && !old.resolving && old.mode == PlayerMode.LOCAL)
                AudioStreamInfo.decode(player.currentMediaItem?.mediaMetadata?.extras?.getString("cm.audio.info")) else null,
            playRequested = commandIntent ?: if (state.value.resolving) state.value.playRequested else player.playWhenReady,
            loading = state.value.resolving || player.playbackState == Player.STATE_BUFFERING,
            bufferedPositionMs = if (matches && !state.value.resolving && player.playbackState != Player.STATE_IDLE)
                player.bufferedPosition.coerceAtLeast(0) else 0,
            audioFullyCached = state.value.audioFullyCached && state.value.song?.id == queue.state.value.current?.id &&
                state.value.mode == PlayerMode.LOCAL && !state.value.resolving,
            positionMs = if (matches && !state.value.resolving) player.currentPosition.coerceAtLeast(0)
                else if (state.value.song?.id == queue.state.value.current?.id) state.value.positionMs else queue.state.value.positionMs,
            durationMs = if (matches) player.duration.takeIf { it > 0 } ?: queue.state.value.current?.durationMs ?: 0
                else queue.state.value.current?.durationMs ?: 0)
        state.value = next.copy(anchorRealtimeMs = if (next.playing || old.song?.id != next.song?.id ||
            old.positionMs != next.positionMs || old.playing != next.playing || old.loading != next.loading ||
            old.playbackSpeed != next.playbackSpeed || old.anchorRealtimeMs == 0L) SystemClock.elapsedRealtime() else old.anchorRealtimeMs)
    }
    private val skips: (Song) -> Boolean = { autoSkip?.skips(it) == true }
    fun load(play: Boolean = true, position: Long = queue.state.value.positionMs, refreshSource: Boolean = false,
             direction: Int = SKIP_EXPLICIT, translatePreviewPosition: Boolean = false) = scope.launch(Dispatchers.Main.immediate) {
        val epoch = generation
        if (queue.state.value.current == null) return@launch
        val action = ++transportGeneration
        commandIntent = play
        state.value = state.value.copy(song = queue.state.value.current, playing = false, playRequested = play,
            loading = true, resolving = true, audioInfo = null, positionMs = position, error = null, bufferedPositionMs = 0, audioFullyCached = false)
        try {
            val connected = connect()
            if (epoch != generation || action != transportGeneration || state.value.mode != PlayerMode.LOCAL) return@launch
            connected.sendCustomCommand(SessionCommand(MusicService.LOAD, Bundle.EMPTY), Bundle().apply {
                putBoolean("play", play); putLong("position", position); putBoolean("refreshSource", refreshSource)
                putInt("direction", direction)
                if (translatePreviewPosition) putBoolean("translatePreviewPosition", true)
            }).await()
        } catch (e: CancellationException) { throw e } catch (_: Exception) {
            if (action == transportGeneration) state.value = state.value.copy(playRequested = false, loading = false, resolving = false, error = "无法连接播放器")
        } finally { if (action == transportGeneration) commandIntent = null }
    }
    /** The media session also handles transport directly, without changing commandRevision. */
    internal fun noteSessionTransport() { sessionTransportUsed = true }

    internal suspend fun playRestoredQueueOnLaunch(restored: QueueSnapshot) {
        val request = LaunchAutoplayRequest(restored, currentCoroutineContext().job)
        if (launchAutoplayPosition(request) == null) return
        launchAutoplayRequest = request
        try {
            val connected = connect()
            if (launchAutoplayPosition(request) == null) return
            connected.sendCustomCommand(SessionCommand(MusicService.LOAD, Bundle.EMPTY), Bundle().apply {
                putBoolean(MusicService.EXTRA_LAUNCH_AUTOPLAY, true)
            }).await()
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) {
            if (launchAutoplayPosition(request) != null) state.value = state.value.copy(error = "无法连接播放器")
        } finally {
            launchAutoplayRequest = null
        }
    }

    /** Commit only after the service is ready, so launcher cancellation or transport can still win. */
    internal fun takeLaunchAutoplayPosition(): Long? {
        val request = launchAutoplayRequest ?: return null
        launchAutoplayRequest = null
        val position = launchAutoplayPosition(request) ?: return null
        ++transportGeneration
        return position
    }

    private fun launchAutoplayPosition(request: LaunchAutoplayRequest): Long? =
        request.resumePosition(queue.state.value, state.value, commandRevision != 0L || sessionTransportUsed)

    fun playList(songs: List<Song>, index: Int) { if (!localOnly()) return; beforeVideo = null; queue.replace(songs, index); load() }
    fun playCompleteCache(songs: List<Song>) {
        if (!localOnly() || songs.isEmpty()) return
        beforeVideo = null
        queue.replace(songs, 0, completeCacheOnly = true)
        load()
    }
    fun playSong(song: Song) { if (!localOnly()) return; beforeVideo = null; queue.playSong(song); load() }
    fun toggle() = scope.launch(Dispatchers.Main.immediate) {
        if (!transportAllowed()) return@launch
        external?.let { it.play(!state.value.playing); return@launch }
        val current = queue.state.value.current ?: return@launch
        val play = !state.value.showPause
        val retryQishuiSource = play && current.musicSource == MusicSource.QISHUI &&
            state.value.song == current && state.value.error != null
        val needsSource = controller == null || controller?.playbackState in listOf(Player.STATE_IDLE, Player.STATE_ENDED) ||
            controller?.currentMediaItem?.mediaId != queue.state.value.current?.id?.toString()
        val action = ++transportGeneration
        commandIntent = play
        state.value = state.value.copy(playRequested = play, playing = if (play) state.value.playing else false,
            positionMs = if (play) state.value.positionMs else positionForPause(),
            anchorRealtimeMs = if (!play) SystemClock.elapsedRealtime() else state.value.anchorRealtimeMs,
            bufferedPositionMs = if (play && needsSource) 0 else state.value.bufferedPositionMs,
            audioFullyCached = if (play && needsSource) false else state.value.audioFullyCached,
            error = null, loading = play && (state.value.loading || needsSource), resolving = play && (state.value.resolving || needsSource))
        try {
            val player = connect()
            if (action != transportGeneration) return@launch
            if (!play) player.pause()
            else if (player.playbackState == Player.STATE_ENDED) load(position = 0)
            else if (player.playbackState == Player.STATE_IDLE) {
                if (state.value.song?.video == true) load(position = state.value.positionMs)
                else load(refreshSource = retryQishuiSource)
            } else player.play()
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { if (action == transportGeneration) state.value = state.value.copy(playing = false,
            playRequested = false, loading = false, resolving = false, error = "无法连接播放器") }
        finally { if (action == transportGeneration) commandIntent = null }
    }
    private fun transportAllowed(): Boolean {
        if (state.value.canControlPlayback) return true
        state.value = state.value.copy(error = "播放由房主或管理员控制")
        return false
    }
    fun pause() {
        if (!transportAllowed()) return
        external?.let { it.play(false); return }
        ++transportGeneration; commandIntent = false
        state.value = state.value.copy(playing = false, playRequested = false, loading = false, resolving = false,
            positionMs = positionForPause(), anchorRealtimeMs = SystemClock.elapsedRealtime())
        controller?.let { it.pause(); commandIntent = null }
    }

    private fun positionForPause(): Long {
        val current = state.value
        val player = controller ?: return current.positionMs
        val song = current.song
        if (song?.video == true && (current.resolving || player.currentMediaItem?.mediaId != song.id.toString())) {
            return current.positionMs
        }
        return player.currentPosition.coerceAtLeast(0)
    }
    internal suspend fun discardLoadedLocalAudio() {
        val playback = state.value
        val snapshot = queue.state.value
        if (playback.mode != PlayerMode.LOCAL || snapshot.current == null) return
        val position = if (playback.song == snapshot.current) playback.positionMs else snapshot.positionMs
        val action = ++transportGeneration
        commandIntent = false
        queue.state.value = snapshot.copy(positionMs = position)
        state.value = playback.copy(playing = false, playRequested = false, loading = false, resolving = false,
            audioInfo = null, bufferedPositionMs = 0, audioFullyCached = false, positionMs = position,
            anchorRealtimeMs = SystemClock.elapsedRealtime(), error = null)
        try {
            controller?.sendCustomCommand(SessionCommand(MusicService.QUIESCE, Bundle.EMPTY), Bundle.EMPTY)?.await()
        } finally {
            if (action == transportGeneration) commandIntent = null
        }
    }
    fun next(play: Boolean = true) {
        if (!transportAllowed()) return
        external?.let { it.next(); return }
        // Stepping by hand is the user's choice of where to go, so it re-arms automatic skipping.
        autoSkip?.reset()
        if (queue.nextSkipping(skips)) load(play, direction = SKIP_FORWARD)
        else if (queue.state.value.radioSession != null) onRadioBoundary?.invoke()
    }
    fun previous(play: Boolean = true) {
        if (!transportAllowed()) return
        external?.let { it.previous(); return }
        autoSkip?.reset()
        if (queue.previousSkipping(skips)) load(play, direction = SKIP_BACKWARD)
    }
    fun seek(position: Long) { if (!transportAllowed()) return; external?.let { it.seek(position.coerceAtLeast(0)); return }; val target = position.coerceAtLeast(0)
        state.value = state.value.copy(positionMs = target, anchorRealtimeMs = SystemClock.elapsedRealtime(), timelineRevision = state.value.timelineRevision + 1)
        controller?.seekTo(target)
    }
    /** Reports a local queue change or a dispatched room request. */
    fun add(song: Song, next: Boolean = false): Boolean {
        if (state.value.mode == PlayerMode.ROOM) {
            return addAll(listOf(song), next)
        }
        return queue.add(song, next)
    }
    /** Reports an atomic local batch queue change or dispatches an atomic/ordered room batch. */
    fun addAll(songs: List<Song>, next: Boolean = false): Boolean {
        if (songs.isEmpty()) return false
        if (state.value.mode == PlayerMode.ROOM) {
            val room = external ?: return false
            if (next && !room.supportsEnqueueNext) return false
            if (songs.any { !it.supportsRoomQueue() }) {
                state.value = state.value.copy(error = "一起听房间仅支持网易云歌曲")
                return false
            }
            return room.enqueueAll(songs, next)
        }
        return queue.addAll(songs, next)
    }
    fun move(from: Int, to: Int, expectedSongs: List<Song>) { if (localOnly()) queue.move(from, to, expectedSongs) }
    fun remove(index: Int) { if (!localOnly()) return; if (queue.remove(index)) { if (queue.state.value.current == null) clear() else load(state.value.playing) } }
    fun clear() { if (!localOnly()) return; ++transportGeneration; commandIntent = null; beforeVideo = null; queue.clear(); controller?.stop(); controller?.clearMediaItems(); state.value = PlayerState() }
    fun select(index: Int) { if (!localOnly()) return; queue.select(index); load() }
    fun setMode(mode: PlaybackMode) { if (!localOnly()) return; queue.setMode(mode) }
    fun startHeartMode(songs: List<Song>, playlistId: Long) {
        if (!localOnly()) return
        queue.startHeart(songs, playlistId, state.value.positionMs)
    }
    private fun currentPlaybackPosition(): Long {
        val current = state.value
        val matchesQueue = current.song?.id == queue.state.value.current?.id
        if (!matchesQueue) return queue.state.value.positionMs
        val live = controller?.takeIf {
            !current.resolving && it.currentMediaItem?.mediaId == current.song?.id?.toString()
        }?.currentPosition?.coerceAtLeast(0)
        return live ?: current.positionMs
    }
    fun qualityChanged() { if (localOnly()) load(state.value.showPause, currentPlaybackPosition(),
        refreshSource = queue.state.value.current?.musicSource == MusicSource.QISHUI,
        translatePreviewPosition = true) }
    fun refreshSource() { if (localOnly() && !state.value.resolving) load(state.value.showPause, currentPlaybackPosition(),
        refreshSource = true, translatePreviewPosition = true) }
    fun dismissError() { state.value = state.value.copy(error = null) }
    fun disconnect() { ++transportGeneration; commandIntent = null; controller?.release(); controller = null; connecting?.cancel(); connecting = null }
}

/** A launch request follows the Activity until the service takes ownership of playback. */
internal class LaunchAutoplayRequest(private val restored: QueueSnapshot, private val caller: Job) {
    fun resumePosition(queue: QueueSnapshot, playback: PlayerState, transportUsed: Boolean): Long? =
        if (caller.isActive && !transportUsed && playback.timelineRevision == 0L &&
            playback.mode == PlayerMode.LOCAL && !playback.showPause && !playback.loading &&
            queue === restored && restored.current?.video == false) restored.positionMs else null
}
