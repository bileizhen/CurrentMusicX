package io.github.currencortex.music.core.media

import android.app.AppOpsManager
import android.app.PendingIntent
import android.content.Intent
import android.os.Bundle
import android.os.Binder
import android.os.IBinder
import android.os.SystemClock
import android.provider.Settings
import androidx.media3.ui.PlayerView
import io.github.currencortex.music.data.song.MusicSource
import io.github.currencortex.music.data.song.Song
import androidx.media3.common.*
import androidx.media3.exoplayer.ExoPlaybackException
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.session.*
import androidx.media3.common.util.UnstableApi
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.Futures
import io.github.currencortex.music.CurrentMusicApplication
import io.github.currencortex.music.MainActivity
import io.github.currencortex.music.R
import io.github.currencortex.music.core.network.*
import io.github.currencortex.music.data.local.QueueSnapshotEntity
import io.github.currencortex.music.data.lx.LxPlatform
import io.github.currencortex.music.data.lx.LxSourceException
import io.github.currencortex.music.data.profile.ListeningStatusPayload
import io.github.currencortex.music.data.settings.AudioProvider
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.guava.future
import kotlinx.serialization.encodeToString
import kotlinx.serialization.decodeFromString
import io.github.currencortex.music.core.media.engine.*
import io.github.currencortex.music.feature.mv.mvRendition
import io.github.currencortex.music.feature.mv.resolveMvVideo
import io.github.currencortex.music.feature.mv.withMvFraming
import io.github.currencortex.music.feature.lyrics.domain.LyricsSynchronizer
import io.github.currencortex.music.feature.lyrics.model.LyricsDocument
import io.github.currencortex.music.feature.lyrics.timeline.LyricCaptionTimeline
import io.github.currencortex.music.feature.lyrics.timeline.LyricsPlaybackClock
import io.github.currencortex.music.feature.lyrics.timeline.PlaybackAnchor

@androidx.annotation.OptIn(UnstableApi::class)
class MusicService : MediaSessionService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val queueCheckpoints = QueueCheckpoints()
    private val container get() = (application as CurrentMusicApplication).container
    private lateinit var transitions: PlaybackTransitions
    private lateinit var engine: AudioEngineManager
    private val outputRouter by lazy { AudioOutputRouter(container.audioDiagnostics) }
    private val outputBuffers = AudioBufferController()
    private val player get() = transitions.player
    private fun directOutput() = container.audioOutput.state.value.mode.bypassProcessing
    private lateinit var audioFocus: PlaybackAudioFocus
    private lateinit var audioFocusReady: Deferred<Unit>
    private var refreshSession: () -> Unit = {}
    private var userVolume = 1f
    private var userMuted = false
    private var transportGain = 1f
    private val deckVolumes = mutableMapOf<ExoPlayer, Float>()
    private var roomPausePosition: Long? = null
    private val pauseFade = PlaybackPauseFade(scope, applyGain = { gain ->
        transportGain = gain; applyVolumes()
    }, pausePlayer = {
        val roomAnchor = roomPausePosition
        roomPausePosition = null
        transitions.pauseCompanion()
        transitions.cancel()
        player.pause()
        // The audible tail must not accumulate 200 ms of room drift on every pause.
        if (roomAnchor != null && container.playerController.state.value.mode == PlayerMode.ROOM)
            player.seekTo(roomAnchor)
    }, changed = { refreshSession() })
    private fun resetPauseFade() { roomPausePosition = null; pauseFade.reset() }
    private fun applyVolumes() {
        deckVolumes.toList().forEach { (source, gain) -> source.volume = if (userMuted) 0f else gain * userVolume * transportGain }
    }
    private fun deckVolume(source: ExoPlayer, gain: Float) {
        deckVolumes[source] = gain
        source.volume = if (userMuted) 0f else gain * userVolume * transportGain
    }
    private val musicHaptics by lazy { MusicHapticDriver(this) }
    private data class PlayerSlot(val meter: DockAudioLevel, val equalizer: PlaybackEqualizer, val formats: AudioFormatState,
        val haptics: MusicHapticTimeline,
        val loudness: java.util.concurrent.atomic.AtomicReference<TrackLoudnessSpec> =
            java.util.concurrent.atomic.AtomicReference(TrackLoudnessSpec()),
        var loudnessJob: Job? = null,
        var lastLoudnessRuntime: VolumeNormalizationRuntime = VolumeNormalizationRuntime(),
        var originalProcessed: NeteaseOriginalPreset? = null,
        var originalFailed: Pair<NeteaseOriginalPreset, String>? = null,
        /** Set once the real length of the item this deck was handed has been examined. */
        var durationChecked: Boolean = false,
        var startPositionMs: Long = 0,
        var startedPlayback: Boolean = false,
        var spatialFallbackAttempted: Boolean = false,
        var kugouProcessed: KugouOriginalPreset? = null,
        var kugouFailed: Pair<KugouOriginalPreset, String>? = null)
    private val playerSlots = mutableMapOf<ExoPlayer, PlayerSlot>()
    private val outputManager by lazy { getSystemService(android.media.AudioManager::class.java) }
    private val usbHostManager by lazy { getSystemService(android.hardware.usb.UsbManager::class.java) }
    private var usbAttachReceiver: android.content.BroadcastReceiver? = null
    private val playbackAttributes get() = container.playbackAttributes
    private data class StagedSpatialFailure(val offer: TransitionOffer, val dolby: Boolean, val vivid: Boolean)
    private val dolbyPlayback get() = container.dolbyPlayback
    private val dtsXPlayback get() = container.dtsXPlayback
    private var failedStagedSpatial: StagedSpatialFailure? = null
    private fun applyOutputDevice() {
        val requested = container.audioOutput.state.value
        val device = outputManager.preferredOutput(requested.deviceKey)
        playerSlots.keys.toList().forEach { it.setPreferredAudioDevice(device) }
        if (requested.deviceKey.isNotBlank() && device == null && !requested.mode.rawPcm) {
            val reason = "首选音频设备未连接，使用系统默认输出"
            if (outputRouter.fallback(reason)) reconfigureOutput()
            else if (requested.mode == io.github.currencortex.music.data.settings.AudioOutputMode.AUDIO_TRACK)
                container.audioDiagnostics.update { it.copy(fallbackReason = reason) }
        } else if (requested.mode.rawPcm && outputRouter.fallbackReason() != null) {
            val usbList = NeteaseUsbDevices.devices(this)
            val hasAuthorizedUsb = usbList.any { runCatching { usbHostManager.hasPermission(it) }.getOrDefault(false) }
            val hasBuiltInDac = outputManager.builtInDacOutputs(usbList.size).isNotEmpty()
            val hasCandidate = if (requested.mode == io.github.currencortex.music.data.settings.AudioOutputMode.NETEASE_USB) {
                hasAuthorizedUsb || hasBuiltInDac
            } else {
                outputManager.getDevices(android.media.AudioManager.GET_DEVICES_OUTPUTS).any { it.isExclusiveDacCandidate() }
            }
            if (hasCandidate) {
                outputRouter.retry()
                reconfigureOutput()
            }
        }
        updateDtsXSupport()
        checkDolbyRoute()
    }
    private fun reportOutput(message: String) {
        val fallback = outputRouter.fallbackReason()
        container.audioOutput.status.value = if (fallback == null) message else "$message · 已回退 AudioTrack：$fallback"
    }
    private fun reconfigureOutput() {
        if (container.playerController.state.value.resolving || player.currentMediaItem == null) return
        if (directOutput()) player.setPlaybackSpeed(1f)
        if (checkDolbyRoute()) return
        transitions.cancel(); resetPauseFade()
        val position = player.currentPosition
        val playing = player.playWhenReady
        engine.stop(); engine.seek(position); player.prepare(); player.playWhenReady = playing
    }
    private fun updateEffectDiagnostics() {
        val requested = buildList {
            if (container.musicSettings.state.value.volumeNormalizationEnabled) add("音量均衡")
            if (container.adaptiveAudio.state.value.enabled) add("动态音频处理系统")
            if (container.smartTuning.effective.value.enabled) add("Android EQ / 智能调音")
            if (container.originalProcessingPreset.value != null) add("网易云原版 PCM 音效")
            if (container.kugouProcessingPreset.value != null) add("酷狗原版 PCM 音效")
            if (container.originalAiMasterEffects.state.value.requestedEnabled) add("MNN / AI 调音")
            if (container.originalSpeakerEffects.state.value.requestedEnabled) add("网易云扬声器音效")
        }
        val plan = AudioEffectPipeline.plan(container.audioOutput.state.value.mode, requested)
        val applied = if (plan.bypass) emptyList() else buildList {
            if (container.volumeNormalizationRuntime.value.active) add("音量均衡（PCM）")
            if (container.adaptiveAudioRuntime.value.processing) add("动态音频处理系统（PCM）")
            if (container.equalizer.state.value.active) add("Android EQ")
            if (playerSlots[player]?.originalProcessed != null) add("网易云原版 PCM 音效（已观察处理回调）")
            if (playerSlots[player]?.kugouProcessed != null) add("酷狗原版 PCM 音效（已观察处理回调）")
        }
        container.audioDiagnostics.update { it.copy(requestedEffects = plan.requested, appliedEffects = applied, processingBypass = plan.reason) }
    }
    private fun recoverOutput(error: PlaybackException): Boolean {
        val requested = container.audioOutput.state.value.mode
        if (requested == io.github.currencortex.music.data.settings.AudioOutputMode.AUDIO_TRACK) return false
        val causes = generateSequence<Throwable>(error) { it.cause }.take(12).toList()
        val outputFailure = error.errorCode in setOf(PlaybackException.ERROR_CODE_AUDIO_TRACK_INIT_FAILED,
            PlaybackException.ERROR_CODE_AUDIO_TRACK_WRITE_FAILED, PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED) ||
            causes.any { it is BitPerfectFailure || it is androidx.media3.exoplayer.audio.AudioSink.ConfigurationException }
        // In raw/exclusive modes, never silently fall back to Android's AudioTrack mixer when
        // a DAC IS connected and failed (e.g. missing USB permission, format/write/disconnect error).
        // Only fall back when no exclusive DAC hardware is attached.
        if (requested.rawPcm) {
            val missingDevice = causes.any {
                (it is BitPerfectFailure && it.code == BitPerfectFailureCode.USB_MISSING) ||
                    it.message.orEmpty().let { msg -> msg.startsWith("[USB_MISSING]") || msg.startsWith("[DAC_MISSING]") }
            }
            if (!missingDevice) return false
        }
        // Only expose our bounded hardware errors, never arbitrary decoder/network messages or URLs.
        val hardwareReason = causes.firstOrNull {
            it is BitPerfectFailure || it.message.orEmpty().startsWith("[USB_") || it.message.orEmpty().startsWith("[DAC_")
        }?.message?.lineSequence()?.firstOrNull()?.take(220)
        if (!outputFailure || !outputRouter.fallback("${requested.label} 不可用：${hardwareReason ?: "输出错误 ${error.errorCode}"}")) return false
        val item = player.currentMediaItem ?: return false
        val position = player.currentPosition.coerceAtLeast(0)
        reportOutput("标准音频路径")
        container.playerController.state.value = container.playerController.state.value.copy(error = null, loading = true)
        scope.launch {
            yield()
            if (player.currentMediaItem != item) return@launch
            // Respect a pause/duck received after the error rather than replaying a stale intent.
            val play = player.playWhenReady && !pauseFade.pausedIntent
            transitions.cancel(); resetPauseFade()
            engine.stop(); engine.seek(position); player.prepare(); player.playWhenReady = play
        }
        return true
    }
    private var desktopLyrics: AutoCloseable? = null
    private val appOpsManager by lazy { getSystemService(AppOpsManager::class.java) }
    private val overlayPermissionListener = AppOpsManager.OnOpChangedListener { _, pkg ->
        if (pkg == packageName) scope.launch { updateNotificationButtons() }
    }
    private var session: MediaSession? = null
    /** Current lyric line exposed through the session metadata; null keeps the song title. */
    private var sessionLyric: SessionLyricLine? = null
    private val sessionWindow = Timeline.Window()
    private val notificationFavorite get() = container.notificationFavorite
    private var loading: Job? = null
    /** How the track being loaded was reached; decides whether a skip may move on by itself. */
    private var loadDirection = SKIP_EXPLICIT
    private var loadStartedAt = 0L
    private var lxRetrySongId: Long? = null
    private val lxRetrySources = mutableSetOf<String>()
    private var lxRetryJob: Job? = null
    private var lxRetryExhausted = false
    private data class ActiveCacheTarget(
        val songId: Long,
        val key: String,
        val source: io.github.currencortex.music.data.song.AudioSource,
        val request: AudioRequest,
    )
    private val activeCacheTarget = MutableStateFlow<ActiveCacheTarget?>(null)
    private val resolvedTransitionCacheTargets = java.util.Collections.synchronizedMap(
        object : java.util.LinkedHashMap<String, ActiveCacheTarget>(8, 0.75f, true) {
            override fun removeEldestEntry(
                eldest: MutableMap.MutableEntry<String, ActiveCacheTarget>?,
            ): Boolean = size > 8
        }
    )
    private var streamRecoveryLoadStartedAt = -1L
    private var streamRecoveryJob: Job? = null
    private val listening = ListeningTracker()
    private val recentPlayback = RecentPlaybackTracker(::recordRecentPlayback)
    private var trackedSong: Song? = null
    private var trackedSession = RequestSession("", null)
    private var recorded = false
    private var lastFlush = 0L
    private var preparingPlayback = false
    private var videoView: PlayerView? = null
    private val readyForPreload = MutableStateFlow(false)
    private val dolbyAvailable = MutableStateFlow(false)
    private val dtsXAvailable = MutableStateFlow(false)
    private data class PreloadPlan(val request: AudioRequest, val metered: Boolean, val analyzeLoudness: Boolean)
    // Keep only a startup estimate for the last analyzed rendition, separate from the track-level store.
    private data class PreloadRendition(val key: String, val level: String, val format: String,
        val sampleRate: Int, val channels: Int, val md5: String)
    private data class PreloadedLoudness(val rendition: PreloadRendition, val lufs: Float)
    private var preloadedLoudness: PreloadedLoudness? = null
    private fun ResolvedAudio.preloadRendition() = PreloadRendition(key, source.level, source.format,
        source.sampleRate, source.channelCount, source.md5)

    private fun ResolvedAudio.toPlaybackItem(song: Song, autoDolby: Boolean, autoVivid: Boolean = false, positionMs: Long = 0): MediaItem {
        val startupLufs = preloadedLoudness?.takeIf { positionMs <= 0 && it.rendition == preloadRendition() }?.lufs
        return MediaItemFactory.create(song, source.url, key.takeIf(String::isNotBlank), source, autoDolby, autoVivid, startupLufs)
    }
    private fun currentSession(song: Song? = container.playbackQueue.state.value.current) =
        if (song?.musicSource == io.github.currencortex.music.data.song.MusicSource.QQ_MUSIC) container.qqMusic.session()
        else if (song?.musicSource == io.github.currencortex.music.data.song.MusicSource.KUGOU) container.kugou.session()
        else if (song?.musicSource == io.github.currencortex.music.data.song.MusicSource.QISHUI) container.qishui.session()
        else if (song?.musicSource == io.github.currencortex.music.data.song.MusicSource.BILIBILI)
            RequestSession("https://api.bilibili.com/", null, container.biliSession.revision.value)
        else if (song?.musicSource == io.github.currencortex.music.data.song.MusicSource.NAVIDROME) container.navidrome.session()
        else if (song?.musicSource == io.github.currencortex.music.data.song.MusicSource.EMBY) container.emby.session()
        else container.musicSession()
    private fun updateDolbySupport() = dolbyPlayback.supports(container.playerController.state.value.mode,
        container.audioOutput.state.value).also { dolbyAvailable.value = it }
    private fun updateDtsXSupport() = dtsXPlayback.supports(container.playerController.state.value.mode,
        container.audioOutput.state.value).also { dtsXAvailable.value = it }
    private fun audioRequest(song: Song, quality: AudioQuality, allowDolby: Boolean = dolbyAvailable.value,
        allowVivid: Boolean = supportsVividPlayback(), allowDtsX: Boolean = dtsXAvailable.value,
        canDecodeDtsX: Boolean = dtsXPlayback.canDecode()) =
        container.audioRequest(song, quality, supportsDolby = allowDolby, supportsVivid = allowVivid,
            supportsDtsX = allowDtsX, canDecodeDtsX = canDecodeDtsX)
    private fun playbackQuality(song: Song? = container.playbackQueue.state.value.current) =
        container.musicSettings.state.value.qualityFor(song?.musicSource, container.playbackNetworkStatus.value.kind)

    private fun checkDolbyRoute(): Boolean = playbackQuality() in setOf(AudioQuality.AUTO, AudioQuality.DOLBY) &&
        !updateDolbySupport() && retryAutoSpatial()

    private fun retryAutoSpatial(vivid: Boolean = false, positionMs: Long = player.currentPosition): Boolean {
        val item = player.currentMediaItem ?: return false
        val current = container.playbackQueue.state.value.current
        val sameTrack = current == trackedSong && item.mediaId == current?.id?.toString()
        val resume = dolbyResume(if (vivid) item.autoVivid else item.autoDolby, sameTrack, container.playerController.state.value,
            playbackQuality(), positionMs, player.playWhenReady && !pauseFade.pausedIntent)
            ?: return false
        container.logger.info("Player", if (vivid) "Retrying playback without Vivid" else "Retrying playback without Dolby")
        prepareSong(resume.play, resume.positionMs, retryWithoutDolby = true, retryWithoutVivid = vivid, direction = loadDirection)
        return true
    }

    private fun retryFixedSpatial(positionMs: Long = player.currentPosition): Boolean {
        val item = player.currentMediaItem ?: return false
        val current = container.playbackQueue.state.value.current
        val sameTrack = current == trackedSong && item.mediaId == current?.id?.toString()
        val info = AudioStreamInfo.decode(item.mediaMetadata.extras?.getString("cm.audio.info"))
        val requested = playbackQuality(current)
        val fallback = fixedSpatialFallbackQuality(
            musicSource = current?.musicSource,
            requestedQuality = requested,
            playingLevel = info?.level,
            sameTrack = sameTrack,
            state = container.playerController.state.value,
            alreadyRetried = playerSlots[player]?.spatialFallbackAttempted == true,
        ) ?: return false
        val failedLabel = info?.label?.takeIf(String::isNotBlank) ?: requested.label
        container.logger.info("Player", "Retrying NetEase playback without spatial ($failedLabel -> ${fallback.value})")
        container.errorNotices.showMessage("当前设备暂不支持$failedLabel，已自动回退到可用最高音质")
        prepareSong(
            play = player.playWhenReady && !pauseFade.pausedIntent,
            position = positionMs.coerceAtLeast(0),
            retryWithoutDolby = true,
            retryWithoutVivid = true,
            retryWithoutSpatial = true,
            direction = loadDirection,
        )
        return true
    }
    private fun flushListening() {
        val ms = listening.drain(SystemClock.elapsedRealtime())
        if (trackedSong?.video == false && ms > 0) container.todayListening.add(ms, song = trackedSong)
        trackedSong?.takeIf { recorded && ms > 0 && !it.video }?.let { container.listeningReports.report(it, trackedSession, ms) }
    }
    private fun recordRecentPlayback(song: Song) {
        when (song.musicSource) {
            MusicSource.BILIBILI -> container.biliRecent.add(song, container.biliSession.profile?.mid?.toString().orEmpty())
            MusicSource.QQ_MUSIC -> container.qqRecent.add(song, container.qqMusic.state.value.uin)
            MusicSource.KUGOU -> container.kugouRecent.add(song,
                container.kugou.state.value.userId.takeIf { it > 0 }?.toString().orEmpty())
            else -> Unit
        }
    }
    private var indexedItem: MediaItem? = null

    private fun indexPlayingItem(song: Song) {
        val item = player.currentMediaItem ?: return
        if (item === indexedItem || item.mediaId != song.id.toString() || song.video ||
            container.playerController.state.value.mode != PlayerMode.LOCAL) return
        val key = item.localConfiguration?.customCacheKey ?: return
        indexedItem = item
        scope.launch {
            try {
                container.audioCache.recordCachedPlay(key, song)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (indexedItem === item) indexedItem = null
                container.logger.warn("Player", "Cache playlist update failed: ${e.javaClass.simpleName}")
            }
        }
    }

    private fun updateListening(isPlaying: Boolean) {
        val song = trackedSong
        val owner = currentSession(song)
        if (song != null && owner != trackedSession) {
            flushListening()
            trackedSession = owner
            recorded = false
        }
        listening.update(SystemClock.elapsedRealtime(), isPlaying)
        if (isPlaying && song != null) indexPlayingItem(song)
        recentPlayback.onPlaybackUpdate(song, owner, isPlaying)
        if (isPlaying && !recorded && song != null && !song.video &&
            (if (song.musicSource == io.github.currencortex.music.data.song.MusicSource.BILIBILI) false
            else if (song.musicSource == io.github.currencortex.music.data.song.MusicSource.QISHUI) container.qishui.accepts(song)
            else if (song.musicSource == io.github.currencortex.music.data.song.MusicSource.NAVIDROME) container.navidrome.accepts(song)
            else container.accountRepository.token != null ||
                container.nativeNetease != null && container.neteaseSessions.state.value.loggedIn && !container.neteaseSessions.state.value.stale)) {
            recorded = true
            if (song.musicSource == io.github.currencortex.music.data.song.MusicSource.QISHUI)
                container.qishuiRecent.add(song, container.qishui.state.value.effectiveUserId)
            container.listeningReports.report(song, trackedSession)
        }
        if (!isPlaying) flushListening()
        syncListeningStatus(isPlaying)
    }
    private fun syncListeningStatus(isPlaying: Boolean, forceClear: Boolean = false) {
        val projectOwner = container.projectSession()
        val hasAccount = container.accountRepository.state.value.account != null && !projectOwner.token.isNullOrBlank()
        val activeSong = trackedSong?.takeUnless { it.video }
        val transitioning = !forceClear && !isPlaying &&
            (preparingPlayback || (loading?.isActive == true && container.playerController.state.value.playRequested))
        if (isPlaying && hasAccount && activeSong != null) {
            val fallbackDurationMs = if (player.currentMediaItem?.mediaId == activeSong.id.toString()) {
                player.duration.takeIf { it > 0L } ?: 0L
            } else 0L
            ListeningStatusPayload.fromSong(activeSong, fallbackDurationMs)?.let { payload ->
                container.listeningReports.syncListening(payload, projectOwner, SystemClock.elapsedRealtime())
            }
        } else if (!transitioning) {
            container.listeningReports.clearListening(projectOwner, SystemClock.elapsedRealtime())
        }
    }
    inner class VideoBinder : Binder() {
        fun attach(view: PlayerView) {
            if (videoView !== view) { videoView?.player = null; videoView = view }
            if (view.player !== player) view.player = player
        }
        fun detach(view: PlayerView) { if (videoView === view) { view.player = null; videoView = null } }
    }
    override fun onBind(intent: Intent?): IBinder? = if (intent?.action == VIDEO_SURFACE) VideoBinder() else super.onBind(intent)
    override fun onCreate() {
        super.onCreate()
        desktopLyrics = io.github.currencortex.music.feature.lyrics.desktop.DesktopLyricsHosts.acquire(this, container)
        val probe = TrackEnergyProbe()
        transitions = PlaybackTransitions(createPlaybackPlayer(probe), probe, scope, ::createPlaybackPlayer,
            ::transitionOffer, resolve = { offer ->
                val isNetease = offer.next.musicSource == MusicSource.NETEASE || offer.next.neteaseCloud
                val (request, resolved) = if (offer.offlineOnly) {
                    val local = container.audioSources.resolveOfflineFallback(offer.request) ?: return@PlaybackTransitions null
                    offer.request to local
                } else resolveWithNeteaseSessionRecovery(
                    isNetease = isNetease,
                    ensureLoaded = container.neteaseSessions::ensureLoaded,
                ) {
                    val effective = if (isNetease && offer.request.session.neteaseRevision != null &&
                        offer.request.session.neteaseRevision != container.neteaseSessions.state.value.revision) {
                        audioRequest(offer.next, offer.request.quality,
                            allowDolby = offer.request.supportsDolby, allowVivid = offer.request.supportsVivid,
                            allowDtsX = offer.request.supportsDtsX, canDecodeDtsX = offer.request.canDecodeDtsX)
                    } else offer.request
                    effective to container.audioSources.resolve(effective)
                }
                resolvedTransitionSongs[offer.next.id.toString()] = offer.next
                resolvedTransitionSongs[trackLoudnessKey(offer.next, resolved.source)] = offer.next
                val fullyLocal = resolved.source.url.startsWith("cache://audio/") ||
                    resolved.source.source == io.github.currencortex.music.core.download.DownloadedSongRecord.DOWNLOAD_SOURCE_TAG ||
                    resolved.source.level == "local"
                if (!fullyLocal && !resolved.source.preview && resolved.key.isNotBlank()) {
                    resolvedTransitionCacheTargets[offer.next.id.toString()] =
                        ActiveCacheTarget(offer.next.id, resolved.key, resolved.source, request)
                } else {
                    resolvedTransitionCacheTargets.remove(offer.next.id.toString())
                }
                val autoDolby = request.selectedDolby(resolved.source)
                if (autoDolby && !updateDolbySupport()) null
                else resolved.toPlaybackItem(offer.next, autoDolby, request.selectedVivid(resolved.source))
            }, promote = ::promoteTransition, discard = { playerSlots.remove(it)?.let { slot -> slot.loudnessJob?.cancel(); slot.equalizer.close() }; deckVolumes.remove(it) },
            currentSong = { container.playbackQueue.state.value.current },
            readVolume = { deckVolumes[it] ?: 1f }, writeVolume = ::deckVolume)
        engine = AudioEngineManager({ player }, container.audioDevices, outputRouter, outputBuffers, container.audioDiagnostics,
            reconfigure = ::reconfigureOutput, releaseOwner = {
                transitions.close()
                playerSlots.remove(player)?.let { slot -> slot.loudnessJob?.cancel(); slot.equalizer.close() }
                player.release()
            }).also { it.initialize() }
        audioFocus = PlaybackAudioFocus(player, container.musicSettings.concurrentPlaybackEnabled, scope)
        audioFocusReady = audioFocus.ready
        scope.launch { container.audioDevices.devices.collect { applyOutputDevice() } }
        usbAttachReceiver = object : android.content.BroadcastReceiver() {
            override fun onReceive(context: android.content.Context, intent: Intent) {
                NeteaseUsbDevices.refresh()
                if (intent.action == android.hardware.usb.UsbManager.ACTION_USB_DEVICE_ATTACHED &&
                    container.audioOutput.state.value.mode == io.github.currencortex.music.data.settings.AudioOutputMode.NETEASE_USB) {
                    container.audioOutputRetry.tryEmit(Unit)
                }
            }
        }.also { receiver ->
            val filter = android.content.IntentFilter(android.hardware.usb.UsbManager.ACTION_USB_DEVICE_ATTACHED).apply {
                addAction(android.hardware.usb.UsbManager.ACTION_USB_DEVICE_DETACHED)
            }
            androidx.core.content.ContextCompat.registerReceiver(this, receiver, filter, androidx.core.content.ContextCompat.RECEIVER_NOT_EXPORTED)
        }
        scope.launch {
            container.audioOutputRetry.collect {
                container.playerController.state.value = container.playerController.state.value.copy(error = null)
                outputRouter.retry()
                reconfigureOutput()
            }
        }
        scope.launch { container.equalizer.state.collect { updateEffectDiagnostics() } }
        scope.launch { container.adaptiveAudioRuntime.collect { updateEffectDiagnostics() } }
        scope.launch { container.adaptiveAudio.state.collect { updateEffectDiagnostics() } }
        scope.launch { container.volumeNormalizationRuntime.collect { updateEffectDiagnostics() } }
        scope.launch {
            var lastNormSettings: VolumeNormalizationSettings? = null
            container.musicSettings.state.collect { settings ->
                val norm = VolumeNormalizationSettings.from(settings)
                if (norm == lastNormSettings) return@collect
                lastNormSettings = norm
                if (!norm.enabled) {
                    container.volumeNormalizationRuntime.value = VolumeNormalizationRuntime()
                } else if (::transitions.isInitialized) {
                    playerSlots[player]?.let { slot -> scheduleLoudnessEnrichment(player.currentMediaItem, slot) }
                }
                updateEffectDiagnostics()
            }
        }
        scope.launch {
            var lastFrameAt = 0L
            var lastDeck: ExoPlayer? = null
            var lastPeriod: Any? = null
            while (isActive) {
                val options = container.adaptiveAudio.effective.value
                val source = player
                val timeline = source.currentTimeline
                val period = if (!timeline.isEmpty && source.currentPeriodIndex in 0 until timeline.periodCount)
                    timeline.getUidOfPeriod(source.currentPeriodIndex) else null
                if (source !== lastDeck || period != lastPeriod) {
                    lastDeck?.let { playerSlots[it]?.haptics?.stopPolling() }
                    musicHaptics.stop(); lastFrameAt = 0; lastDeck = source; lastPeriod = period
                }
                val slot = playerSlots[source]
                val allowed = options.enabled && options.haptics && options.hapticStrength > 0 && !directOutput() && source.isPlaying &&
                    !pauseFade.pausedIntent && source.volume > 0f &&
                    outputManager.getStreamVolume(android.media.AudioManager.STREAM_MUSIC) > 0
                if (allowed) {
                    val frame = slot?.haptics?.poll(source.currentPosition * 1000L, period)
                    if (frame != null) {
                        val splBoostDb = slot.lastLoudnessRuntime
                            .takeIf { it.active && it.gainDb < 0f }
                            ?.let { -it.gainDb } ?: 0f
                        musicHaptics.play(frame, options, source.volume, splBoostDb)
                        lastFrameAt = SystemClock.elapsedRealtime()
                    } else if (lastFrameAt != 0L && SystemClock.elapsedRealtime() - lastFrameAt > 350) musicHaptics.stop()
                } else {
                    slot?.haptics?.stopPolling()
                    musicHaptics.stop(); lastFrameAt = 0
                }
                if (!options.enabled || !options.haptics || options.hapticStrength <= 0) {
                    container.adaptiveAudio.effective.first { it.enabled && it.haptics && it.hapticStrength > 0 }
                } else delay(if (allowed) MusicHapticTimeline.POLL_INTERVAL_MS else 80)
            }
        }
        scope.launch {
            var previous: io.github.currencortex.music.data.settings.AudioOutputSettings? = null
            container.audioOutput.state.collect { output ->
                playerSlots.keys.toList().forEach {
                    it.setHandleAudioBecomingNoisy(output.mode != io.github.currencortex.music.data.settings.AudioOutputMode.NETEASE_USB)
                }
                updateDtsXSupport()
                engine.configureOutput(output, restart = previous != null)
                applyOutputDevice()
                updateEffectDiagnostics()
                previous = output
            }
        }
        container.notificationFavoriteChanged = { updateNotificationButtons() }
        setMediaNotificationProvider(
            MusicNotificationProvider(
                context = this,
                styleProvider = { container.musicSettings.state.value.notificationPlayerStyle },
                favoriteStateProvider = { notificationFavorite.state.value },
                desktopLyricsEnabledProvider = { container.desktopLyrics.state.value.enabled },
            )
        )
        val bitmapLoader = CacheBitmapLoader(
            androidx.media3.datasource.DataSourceBitmapLoader.Builder(this)
                .setDataSourceFactory(
                    androidx.media3.datasource.DefaultDataSource.Factory(
                        this,
                        androidx.media3.datasource.okhttp.OkHttpDataSource.Factory(container.navidromeMedia),
                    )
                )
                .build()
        )
        session = MediaSession.Builder(this, sessionPlayer())
            .setSessionActivity(
                PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            )
            .setBitmapLoader(bitmapLoader)
            .setMediaButtonPreferences(sessionButtonPreferences())
            .setCallback(MusicSessionCallback())
            .build()
        startSessionLyrics()
        scope.launch {
            container.musicSettings.state.map { it.notificationPlayerStyle }.distinctUntilChanged().drop(1).collect {
                triggerNotificationUpdate()
            }
        }
        scope.launch {
            container.desktopLyrics.state.map { it.enabled }.distinctUntilChanged().drop(1).collect {
                updateNotificationButtons()
            }
        }
        runCatching {
            appOpsManager.startWatchingMode(
                AppOpsManager.OPSTR_SYSTEM_ALERT_WINDOW,
                packageName,
                overlayPermissionListener,
            )
        }
        scope.launch {
            var wasExternal = false
            container.playerController.state.collect { state ->
                val external = state.mode != PlayerMode.LOCAL
                if (external || wasExternal) {
                    updateDtsXSupport()
                    refreshSession()
                }
                wasExternal = external
            }
        }
        scope.launch { combine(container.smartTuning.effective, container.originalProcessingPreset, container.kugouProcessingPreset,
            container.originalSpeakerEffects.state, container.originalEffectsReady) { settings, original, kugou, speaker, ready ->
            if (original == null && kugou == null && !(ready && speaker.requestedEnabled)) settings else settings.copy(enabled = false)
        }.combine(container.audioOutput.state) { settings, output ->
            if (output.mode != io.github.currencortex.music.data.settings.AudioOutputMode.AUDIO_TRACK) settings.copy(enabled = false) else settings
        }.collect { settings ->
            container.equalizer.configure(settings)
            playerSlots.values.forEach { it.equalizer.configure(settings) }
        } }
        scope.launch {
            while (isActive) {
                val settings = container.musicSettings.state.value
                val metering = container.dockAudioLevel.enabled
                // A fading pause must not arm or promote an automatic next track.
                val transitionsOff = settings.transitionMode == io.github.currencortex.music.data.settings.MusicTransitionMode.OFF
                if (transitionsOff || (!pauseFade.pausedIntent && !directOutput())) {
                    transitions.tick(settings.transitionMode, settings.crossfadeSeconds)
                }
                playerSlots.forEach { (source, slot) ->
                    slot.meter.enabled = source === player && metering
                    if (source === player) slot.meter.sample.let {
                        container.dockAudioLevel.publish(it.energy, it.bass, it.timestampNanos, it.bpm, it.pulse)
                    }
                }
                if (metering || !transitionsOff) {
                    delay(if (metering) 40L else transitions.pollDelayMs())
                } else {
                    // No periodic timer when neither a transition nor a visible meter needs samples.
                    combine(container.musicSettings.state, container.dockAudioLevel.requested) { config, requested ->
                        requested || config.transitionMode != io.github.currencortex.music.data.settings.MusicTransitionMode.OFF
                    }.first { it }
                }
            }
        }
        scope.launch {
            while (isActive) {
                delay(1500)
                checkDolbyRoute()
                val now = SystemClock.elapsedRealtime()
                updateListening(player.isPlaying)
                // A track that really played re-arms automatic skipping.
                if (player.isPlaying && player.currentPosition >= 5_000) container.autoSkip.reset()
                if (now - lastFlush >= 15_000) { flushListening(); lastFlush = now }
                val queue = container.playbackQueue
                if (player.currentMediaItem?.mediaId == queue.state.value.current?.id?.toString())
                    queue.state.value = queue.state.value.copy(positionMs = player.currentPosition.coerceAtLeast(0), quality = playbackQuality())
                val item = player.currentMediaItem
                val cacheKey = item?.localConfiguration?.customCacheKey
                if (container.playerController.state.value.mode == PlayerMode.LOCAL && cacheKey != null &&
                    item.mediaId == queue.state.value.current?.id?.toString()) {
                    // Inspect disk on IO, then reject the result if the track changed during the read.
                    val complete = withContext(Dispatchers.IO) {
                        !container.audioCache.clearing.value && container.audioCache.completeSource(cacheKey) != null
                    }
                    val state = container.playerController.state.value
                    if (player.currentMediaItem == item && item.mediaId == queue.state.value.current?.id?.toString() &&
                        state.mode == PlayerMode.LOCAL && !state.resolving)
                        container.playerController.state.value = state.copy(audioFullyCached = complete)
                }
                requestQueueCheckpoint()
            }
        }
        scope.launch {
            container.ready.await()
            container.playbackQueue.state.collect { requestQueueCheckpoint() }
        }
        scope.launch {
            container.ready.await()
            combine(container.musicSettings.state, container.playbackNetworkStatus,
                container.playbackQueue.state.map { it.current?.musicSource }.distinctUntilChanged()) { settings, network, source ->
                network.kind.takeIf { network.connected }
                    ?.let { settings.qualityFor(source, it) }
            }.distinctUntilChanged().drop(1).collect {
                val song = container.playbackQueue.state.value.current
                val playback = container.playerController.state.value
                val currentInfo = playback.audioInfo
                val alreadySatisfied = it != null && playback.audioFullyCached && currentInfo != null &&
                    (song?.privateLibrary == true || isOriginalLibraryLevel(currentInfo.level) ||
                        currentInfo.fromDownload && (it == AudioQuality.AUTO ||
                            audioQualityRank(currentInfo.level) >= audioQualityRank(it.value)) ||
                        !currentInfo.fromDownload && it != AudioQuality.AUTO &&
                        !isSpatialAudioLevel(it.value) && !isSpatialAudioLevel(currentInfo.level) &&
                        audioQualityRank(currentInfo.level) >= audioQualityRank(it.value))
                if (it != null && !alreadySatisfied && playback.mode == PlayerMode.LOCAL &&
                    song?.video == false && song.musicSource != io.github.currencortex.music.data.song.MusicSource.LOCAL)
                    container.playerController.qualityChanged()
            }
        }
        scope.launch {
            container.ready.await()
            container.qishui.state.map { it.revision }.distinctUntilChanged().drop(1).collect {
                if (container.playbackQueue.state.value.current?.musicSource ==
                    io.github.currencortex.music.data.song.MusicSource.QISHUI) {
                    container.playerController.qualityChanged()
                }
            }
        }
        scope.launch {
            container.ready.await()
            container.biliSession.profileRevision.map { container.biliSession.audioIdentity }.distinctUntilChanged().drop(1).collect {
                if (container.playbackQueue.state.value.current?.musicSource ==
                    io.github.currencortex.music.data.song.MusicSource.BILIBILI) {
                    container.playerController.qualityChanged()
                }
            }
        }
        scope.launch {
            container.ready.await()
            container.neteaseSessions.state.map { Triple(it.loggedIn, it.stale, it.profile?.uid ?: 0L) }
                .distinctUntilChanged().drop(1).collect { (loggedIn, stale, _) ->
                    val current = container.playbackQueue.state.value.current
                    val playback = container.playerController.state.value
                    if (loggedIn && !stale &&
                        current?.musicSource == io.github.currencortex.music.data.song.MusicSource.NETEASE &&
                        playback.mode == PlayerMode.LOCAL && playback.audioInfo?.preview == true) {
                        container.playerController.qualityChanged()
                    }
                }
        }
        scope.launch(Dispatchers.Default) {
            queueCheckpoints.writeTo(
                save = { snapshot ->
                    val payload = ApiJson.encodeToString(snapshot)
                    container.database.music().saveQueue(QueueSnapshotEntity(payload = payload))
                },
                onFailure = { error -> container.logger.warn("Player", "Queue checkpoint failed: ${error.javaClass.simpleName}") },
            )
        }
        scope.launch {
            val activePlayback = container.playerController.state
                .map { state ->
                    if (state.mode == PlayerMode.LOCAL && state.playing && !state.resolving) state.song?.id else null
                }
                .distinctUntilChanged()
            combine(activeCacheTarget, readyForPreload, activePlayback, container.playbackNetworkStatus, container.audioCache.clearing) { target, ready, playingSongId, network, clearing ->
                if (target != null && ready && playingSongId == target.songId && network.online && !clearing) {
                    target to network.metered
                } else null
            }.distinctUntilChanged().collectLatest { entry ->
                if (entry == null) return@collectLatest
                val (target, metered) = entry
                // Only cache after active playback continues past quick track-skipping.
                delay(if (metered) 4_000L else 1_500L)
                val latestState = container.playerController.state.value
                if (activeCacheTarget.value != target || latestState.mode != PlayerMode.LOCAL ||
                    !latestState.playing || latestState.resolving || latestState.song?.id != target.songId) {
                    return@collectLatest
                }
                val cached = try {
                    container.audioCache.cacheFullTrack(target.key, target.source)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    if (container.playbackNetworkStatus.value.online && activeCacheTarget.value == target) {
                        runCatching {
                            val refreshed = container.audioSources.resolve(target.request, refresh = true)
                            if (refreshed.key == target.key && !refreshed.source.url.startsWith("cache://audio/")) {
                                container.audioCache.cacheFullTrack(refreshed.key, refreshed.source)
                            } else {
                                refreshed.source.url.startsWith("cache://audio/")
                            }
                        }.getOrDefault(false)
                    } else false
                }
                if (cached && activeCacheTarget.value == target) {
                    activeCacheTarget.value = null
                    val item = player.currentMediaItem
                    val state = container.playerController.state.value
                    if (item?.localConfiguration?.customCacheKey == target.key &&
                        item.mediaId == target.songId.toString() &&
                        state.mode == PlayerMode.LOCAL && !state.resolving) {
                        container.playerController.state.value = state.copy(audioFullyCached = true)
                    }
                }
            }
        }
        scope.launch {
            combine(container.playbackQueue.state, container.musicSettings.state, container.accountRepository.state) { _, settings, account ->
                settings to account.account
            }.combine(container.playbackNetworkStatus) { data, _ -> data }
            .combine(container.audioSettings.state) { data, _ -> data }
            .combine(container.neteaseSessions.state) { data, _ -> data }
            .combine(container.biliSession.profileRevision.map { container.biliSession.audioIdentity }.distinctUntilChanged()) { data, _ -> data }
            .combine(container.navidrome.state) { data, _ -> data }
            .combine(container.emby.state) { data, _ -> data }
            .combine(dolbyAvailable) { data, _ -> data }
            .combine(dtsXAvailable) { data, _ -> data }
            .combine(container.playerController.state) { (settings, account), state ->
                val next = if (!container.playbackQueue.state.value.completeCacheOnly && settings.preloadAudio && state.song?.video != true && (account != null || container.nativeNetease != null || container.navidrome.state.value.configured || container.emby.state.value.configured) && state.mode == PlayerMode.LOCAL && state.playing &&
                    !state.loading && !state.resolving &&
                    player.currentMediaItem?.mediaId == container.playbackQueue.state.value.current?.id?.toString()) container.playbackQueue.previewNext()?.takeUnless(container.autoSkip::skips) else null
                if (next == null || next.video || next.musicSource == MusicSource.LOCAL) null else {
                    val quality = playbackQuality(next)
                    val request = audioRequest(next, quality,
                        allowDolby = (quality == AudioQuality.AUTO || quality == AudioQuality.DOLBY) && dolbyAvailable.value)
                    PreloadPlan(request, settings.preloadMetered, settings.volumeNormalizationEnabled && settings.volumeNormalizationAdaptive)
                }
            }.combine(readyForPreload) { plan, ready -> plan.takeIf { ready } }
                .combine(container.playbackNetworkStatus) { plan, network ->
                    plan?.takeIf { network.allowsPreload(it.metered) }
                }
                .combine(container.audioOutput.state) { plan, output ->
                    if (plan?.analyzeLoudness == true && output.mode.bypassProcessing) plan.copy(analyzeLoudness = false) else plan
                }
                .combine(container.audioCache.clearing) { plan, clearing -> plan.takeUnless { clearing } }
                .distinctUntilChanged().collectLatest { plan ->
                    if (plan == null) return@collectLatest
                    delay(150)
                    val budget = AudioPreloadBudget()
                    val key = plan.request.key
                    fun canWrite(state: PlayerState) =
                        budget.allow(key, state.positionMs, state.bufferedPositionMs, state.durationMs)
                    // Resolve once while the foreground player fills its buffer. Re-enter the
                    // resolver at write time to recheck expiry, downloads and session ownership.
                    if (!canWrite(container.playerController.state.value)) {
                        try { container.audioSources.warm(plan.request) }
                        catch (e: CancellationException) { throw e }
                        catch (_: Exception) { /* Retry once the buffer permits the normal preload. */ }
                    }
                    var attempted: PreloadRendition? = null
                    container.playerController.state.map(::canWrite).distinctUntilChanged().collectLatest writer@{ allowed ->
                        if (!allowed) return@writer
                        NextAudioPreloader(
                            resolve = { refresh ->
                                if (refresh) container.audioSources.resolve(plan.request, refresh = true)
                                else container.audioSources.warm(plan.request)
                            },
                            preload = { resolved ->
                                if (resolved.source.url.startsWith("cache://audio/") ||
                                    resolved.source.url.startsWith("content://") ||
                                    resolved.source.url.startsWith("file://")) {
                                    false
                                } else {
                                    container.audioCache.preload(resolved.key, resolved.source)
                                    if (plan.analyzeLoudness) {
                                        val rendition = resolved.preloadRendition()
                                        val next = plan.request.song
                                        if (next != null && attempted != rendition && preloadedLoudness?.rendition != rendition) {
                                            attempted = rendition
                                            measurePreloadedLoudness(next, resolved)?.let { lufs ->
                                                preloadedLoudness = PreloadedLoudness(rendition, lufs)
                                            }
                                        }
                                    }
                                    true
                                }
                            },
                            onFailure = { container.logger.info("Player", "Next audio preload unavailable; foreground playback is unaffected") },
                        ).run()
                    }
                }
        }
    }
    private fun createPlaybackPlayer(probe: TrackEnergyProbe): ExoPlayer {
        var created: ExoPlayer? = null
        fun primary() = created != null && ::transitions.isInitialized && created === player
        val meter = DockAudioLevel()
        val formats = AudioFormatState()
        val hapticTimeline = MusicHapticTimeline()
        val loudnessRef = java.util.concurrent.atomic.AtomicReference(TrackLoudnessSpec())
        val secondaryEqualizer = PlaybackEqualizer().apply {
            val settings = container.smartTuning.effective.value
            configure(if (container.audioOutput.state.value.mode == io.github.currencortex.music.data.settings.AudioOutputMode.AUDIO_TRACK &&
                container.originalProcessingPreset.value == null &&
                container.kugouProcessingPreset.value == null &&
                !(container.originalEffectsReady.value && container.originalSpeakerEffects.state.value.requestedEnabled)) settings
            else settings.copy(enabled = false))
        }
        val source = ExoPlayer.Builder(this, DockRenderersFactory(this, meter, probe,
            originalPreset = { container.originalProcessingPreset.value },
            originalFailure = { failedPreset, message -> scope.launch {
                val slot = playerSlots.values.firstOrNull { it.meter === meter } ?: return@launch
                if (failedPreset != null) {
                    slot.originalFailed = failedPreset to message
                    if (slot.originalProcessed === failedPreset) slot.originalProcessed = null
                    if (::transitions.isInitialized && playerSlots[player] === slot)
                        reportOriginalFailure(failedPreset, message)
                }
            } },
            originalProcessing = { processedPreset -> scope.launch {
                val slot = playerSlots.values.firstOrNull { it.meter === meter }
                if (slot != null) {
                    slot.originalProcessed = processedPreset
                    slot.originalFailed = null
                    if (::transitions.isInitialized && playerSlots[player] === slot)
                        acknowledgeOriginalProcessing(processedPreset)
                }
            } },
            kugouPreset = { container.kugouProcessingPreset.value },
            kugouFailure = { failedPreset, message -> scope.launch {
                val slot = playerSlots.values.firstOrNull { it.meter === meter } ?: return@launch
                if (failedPreset != null) {
                    slot.kugouFailed = failedPreset to message
                    if (slot.kugouProcessed == failedPreset) slot.kugouProcessed = null
                    if (::transitions.isInitialized && playerSlots[player] === slot)
                        reportKugouFailure(failedPreset, message)
                }
            } },
            kugouProcessing = { processedPreset -> scope.launch {
                val slot = playerSlots.values.firstOrNull { it.meter === meter }
                if (slot != null) {
                    slot.kugouProcessed = processedPreset
                    slot.kugouFailed = null
                    if (::transitions.isInitialized && playerSlots[player] === slot)
                        acknowledgeKugouProcessing(processedPreset)
                }
            } }, outputSampleRate = { container.audioOutput.state.value.sampleRate },
            outputSettings = { outputRouter.effective(container.audioOutput.state.value) }, outputStatus = { if (primary()) reportOutput(it) },
            diagnostics = container.audioDiagnostics, primary = ::primary, router = outputRouter,
            processingSettings = { container.audioOutput.state.value }, formatState = formats,
            adaptiveSettings = { container.adaptiveAudio.effective.value }, hapticTimeline = hapticTimeline,
            adaptiveReport = { state -> scope.launch { if (primary()) container.adaptiveAudioRuntime.value = state } },
            volumeNormalizationSettings = {
                VolumeNormalizationSettings.from(
                    container.musicSettings.state.value,
                    container.audioOutput.state.value.mode.bypassProcessing,
                )
            },
            volumeNormalizationTrack = loudnessRef::get,
            volumeNormalizationMeasured = container.trackLoudnessStore::record,
            volumeNormalizationReport = { state ->
                scope.launch {
                    playerSlots.values.firstOrNull { it.loudness === loudnessRef }?.lastLoudnessRuntime = state
                    if (primary()) container.volumeNormalizationRuntime.value = state
                }
            }))
            .setLoadControl(outputBuffers.createLoadControl())
            .setMediaSourceFactory(DefaultMediaSourceFactory(container.audioCache.dataSourceFactory)).build().apply {
                setAudioAttributes(playbackAttributes, false)
                setHandleAudioBecomingNoisy(container.audioOutput.state.value.mode != io.github.currencortex.music.data.settings.AudioOutputMode.NETEASE_USB)
                setWakeMode(C.WAKE_MODE_LOCAL)
                setPreferredAudioDevice(outputManager.preferredOutput(container.audioOutput.state.value.deviceKey))
            }
        created = source
        val slot = PlayerSlot(meter, secondaryEqualizer, formats, hapticTimeline, loudness = loudnessRef)
        playerSlots[source] = slot
        deckVolume(source, 1f)
        source.addAnalyticsListener(object : androidx.media3.exoplayer.analytics.AnalyticsListener {
            private fun primary() = ::transitions.isInitialized && source === player
            override fun onAudioDecoderInitialized(
                eventTime: androidx.media3.exoplayer.analytics.AnalyticsListener.EventTime,
                decoderName: String,
                initializedTimestampMs: Long,
                initializationDurationMs: Long,
            ) {
                formats.decoder(decoderName, isHardwareAudioDecoder(decoderName))
                if (primary()) formats.publish(container.audioDiagnostics)
            }
            override fun onAudioInputFormatChanged(
                eventTime: androidx.media3.exoplayer.analytics.AnalyticsListener.EventTime,
                format: Format,
                decoderReuseEvaluation: androidx.media3.exoplayer.DecoderReuseEvaluation?,
            ) {
                val mime = format.sampleMimeType?.takeIf(String::isNotBlank)
                    ?: format.containerMimeType?.takeIf(String::isNotBlank)
                val bitrate = format.bitrate.takeIf { it > 0 }?.toLong()
                    ?: format.averageBitrate.takeIf { it > 0 }?.toLong()
                    ?: format.peakBitrate.takeIf { it > 0 }?.toLong()
                formats.input(
                    mimeType = mime,
                    bitrate = bitrate,
                    source = AudioPcmFormat(
                        sampleRate = format.sampleRate.takeIf { it > 0 },
                        encoding = format.pcmEncoding.takeIf { it > 0 },
                        channels = format.channelCount.takeIf { it > 0 },
                    ),
                )
                decoderReuseEvaluation?.decoderName?.takeIf(String::isNotBlank)?.let { reused ->
                    formats.decoder(reused, isHardwareAudioDecoder(reused))
                }
                if (primary()) formats.publish(container.audioDiagnostics)
            }
            override fun onAudioDisabled(
                eventTime: androidx.media3.exoplayer.analytics.AnalyticsListener.EventTime,
                decoderCounters: androidx.media3.exoplayer.DecoderCounters,
            ) {
                formats.decoder(null, null)
            }
        })
        source.addListener(object : Player.Listener {
            private fun primary() = ::transitions.isInitialized && source === player
            override fun onMediaItemTransition(mediaItem: androidx.media3.common.MediaItem?, reason: Int) {
                if (reason != Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT) formats.clearTrack()
                slot.startedPlayback = false
                slot.startPositionMs = source.currentPosition.coerceAtLeast(0)
                scheduleLoudnessEnrichment(mediaItem, slot)
            }
            override fun onPositionDiscontinuity(oldPosition: Player.PositionInfo, newPosition: Player.PositionInfo, reason: Int) {
                if (reason == Player.DISCONTINUITY_REASON_SEEK) slot.startPositionMs = newPosition.positionMs.coerceAtLeast(0)
                if (!primary()) return
                musicHaptics.stop()
                if (reason == Player.DISCONTINUITY_REASON_SEEK) hapticTimeline.clear()
            }
            override fun onTimelineChanged(timeline: Timeline, reason: Int) {
                // Only a prepared source knows the real length; the placeholder repeats the metadata.
                if (reason == Player.TIMELINE_CHANGE_REASON_SOURCE_UPDATE) decodedDurationKnown(source)
            }
            override fun onAudioSessionIdChanged(audioSessionId: Int) {
                if (primary()) container.equalizer.attach(audioSessionId) else secondaryEqualizer.attach(audioSessionId)
            }
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                if (isPlaying && source.isPlaying) slot.startedPlayback = true
                if (!primary()) return
                if (!isPlaying) musicHaptics.stop()
                container.audioDiagnostics.update { it.copy(playing = isPlaying) }
                updateEffectDiagnostics()
                if (!isPlaying) transitions.pauseCompanion()
                if (!isPlaying && source.playbackSuppressionReason != Player.PLAYBACK_SUPPRESSION_REASON_NONE)
                    pauseFade.finishPause()
                updateListening(isPlaying)
            }
            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                // Android's focus/noisy safety pauses remain immediate, even during a user fade.
                if (primary() && !playWhenReady && reason != Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST)
                    pauseFade.finishPause()
            }
            override fun onPlaybackStateChanged(state: Int) {
                // A listener may already have replaced the item while Media3 is dispatching events.
                if (!::transitions.isInitialized || state != source.playbackState) return
                val item = source.currentMediaItem
                if (state == Player.STATE_READY && !source.currentTracks.isTypeSelected(C.TRACK_TYPE_AUDIO)) {
                    if (item?.autoDolby == true || item?.autoVivid == true) {
                        if (primary()) {
                            if (retryAutoSpatial(vivid = item.autoVivid)) return
                        } else if (transitions.failed(source) {
                            failedStagedSpatial = StagedSpatialFailure(it, dolby = item.autoDolby, vivid = item.autoVivid)
                        }) return
                    } else if (primary() && retryFixedSpatial(positionMs = slot.startPositionMs)) {
                        return
                    }
                }
                if (primary()) readyForPreload.value = state == Player.STATE_READY
                if (state != Player.STATE_ENDED) return
                if (pauseFade.pausedIntent) { pauseFade.finishPause(); return }
                if (transitions.ended(source) || !primary()) return
                when (container.playerController.state.value.mode) {
                    PlayerMode.ROOM -> container.playerController.external?.ended()
                    PlayerMode.LOCAL -> finishLocalTrack(source, slot)
                    else -> Unit
                }
            }
            override fun onPlayerError(error: PlaybackException) {
                if (primary() && container.playerController.state.value.mode == PlayerMode.LOCAL && !failedTrackIsLoaded()) return
                val formatFailure = isDolbyPlaybackFailure(error.errorCode) ||
                    error is ExoPlaybackException && error.type == ExoPlaybackException.TYPE_RENDERER
                val item = source.currentMediaItem
                val failedDolby = formatFailure && item?.autoDolby == true
                val failedVivid = formatFailure && item?.autoVivid == true
                if ((failedDolby || failedVivid) && primary() && retryAutoSpatial(vivid = failedVivid)) return
                if (formatFailure && primary() && retryFixedSpatial(positionMs = if (slot.startedPlayback) player.currentPosition else slot.startPositionMs)) return
                if (primary() && recoverOutput(error)) return
                if (!::transitions.isInitialized || transitions.failed(source) {
                    if (failedDolby || failedVivid) {
                        failedStagedSpatial = StagedSpatialFailure(it, dolby = failedDolby, vivid = failedVivid)
                    }
                }) return
                if (retryFailedLxSource(source, error)) return
                if (retryFromLocalOrRefreshStream(source, error)) return
                if (!container.playbackQueue.state.value.completeCacheOnly &&
                    AutoSkipPolicy.isTrackFailure(error.errorCode) && leaveFailedTrack()) return
                if (container.audioOutput.state.value.mode.rawPcm)
                    CurrentMusicAudioDiagnostics.record("player.finalState=ERROR errorCode=${error.errorCode}")
                if (container.audioOutput.state.value.mode.rawPcm &&
                    !container.audioOutput.status.value.contains("已停止"))
                    container.audioOutput.status.value = "${container.audioOutput.state.value.mode.label} 已停止：音源解码或输出失败，请检查设备与音源格式"
                player.playWhenReady = false
                pauseFade.finishPause()
                container.playerController.state.value = container.playerController.state.value.copy(playing = false, playRequested = false,
                    loading = false, resolving = false, error = if (container.audioOutput.state.value.mode.rawPcm)
                        container.audioOutput.status.value else if (container.playbackQueue.state.value.current?.video == true)
                        "MV 播放失败，请重试或降低清晰度" else "音频播放失败，请重试或降低音质")
                val errorType = (error as? ExoPlaybackException)?.type
                val causeChain = generateSequence<Throwable>(error.cause) { it.cause }
                    .take(4)
                    .joinToString("->") { it.javaClass.simpleName }
                container.logger.warn(
                    "Player",
                    "Playback failed errorCode=${error.errorCode}" +
                        (errorType?.let { " type=$it" }.orEmpty()) +
                        (causeChain.takeIf { it.isNotEmpty() }?.let { " causes=$it" }.orEmpty()),
                )
                if (container.playerController.state.value.mode == PlayerMode.ROOM) container.playerController.external?.failed()
            }
        })
        return source
    }
    private fun acknowledgeOriginalProcessing(preset: NeteaseOriginalPreset) {
        if (container.originalProcessingPreset.value !== preset) return
        when {
            container.originalAiMasterEffects.selection.value === preset -> container.originalAiMasterEffects.reportProcessing(preset.id)
            container.originalSpeakerEffects.selection.value === preset -> container.originalSpeakerEffects.reportProcessing(preset.id)
            container.originalMoodEffects.selection.value === preset -> container.originalMoodEffects.reportProcessing(preset.id)
            container.originalSmartEffects.selection.value === preset -> container.originalSmartEffects.reportProcessing(preset.id)
            container.originalSoundEffects.selection.value === preset -> container.originalSoundEffects.reportProcessing(preset.id)
        }
        updateEffectDiagnostics()
    }
    private fun reportOriginalFailure(preset: NeteaseOriginalPreset, message: String) {
        if (container.originalProcessingPreset.value !== preset) return
        when {
            container.originalAiMasterEffects.selection.value === preset -> container.originalAiMasterEffects.reportFailure(message)
            container.originalSpeakerEffects.selection.value === preset -> container.originalSpeakerEffects.reportFailure(message)
            container.originalMoodEffects.selection.value === preset -> container.originalMoodEffects.reportFailure(message)
            container.originalSmartEffects.selection.value === preset -> container.originalSmartEffects.reportFailure(message)
            container.originalSoundEffects.selection.value === preset -> container.originalSoundEffects.reportFailure(message)
        }
    }
    private fun acknowledgeKugouProcessing(preset: KugouOriginalPreset) {
        if (container.kugouProcessingPreset.value != preset) return
        container.kugouSoundEffects.reportProcessing(preset.id)
        updateEffectDiagnostics()
    }
    private fun reportKugouFailure(preset: KugouOriginalPreset, message: String) {
        if (container.kugouProcessingPreset.value != preset) return
        container.kugouSoundEffects.reportFailure(message)
    }
    private fun transitionOffer(): TransitionOffer? {
        val state = container.playerController.state.value
        val from = container.playbackQueue.state.value.current ?: return null
        if (container.playbackQueue.state.value.completeCacheOnly || state.mode != PlayerMode.LOCAL ||
            state.resolving || state.error != null || from.video || !from.samePlaybackTrack(trackedSong) ||
            container.sleepTimer.state.value.waitingForSongEnd || container.audioCache.clearing.value ||
            player.currentMediaItem?.mediaId != from.id.toString()) return null
        val next = container.playbackQueue.previewNext()?.takeUnless { it.video || container.autoSkip.skips(it) } ?: return null
        val settings = container.musicSettings.state.value
        val network = container.playbackNetworkStatus.value
        val offlineOnly = next.musicSource == MusicSource.LOCAL || !settings.preloadAudio ||
            !network.allowsPreload(settings.preloadMetered)
        return TransitionOffer(from, next, audioRequest(next, playbackQuality(next),
            allowDtsX = updateDtsXSupport(), canDecodeDtsX = dtsXPlayback.canDecode()), offlineOnly)
    }
    private fun promoteTransition(song: Song, outgoing: ExoPlayer, incoming: ExoPlayer) {
        failedStagedSpatial = null
        loadDirection = SKIP_FORWARD; loadStartedAt = SystemClock.elapsedRealtime()
        container.audioDiagnostics.resetTrack()
        playerSlots[incoming]?.formats?.publish(container.audioDiagnostics)
        flushListening()
        trackedSong = song; trackedSession = currentSession(song); recorded = false
        recentPlayback.reset(song, trackedSession)
        container.playbackQueue.next(automatic = true)
        container.playbackQueue.state.value = container.playbackQueue.state.value.copy(positionMs = incoming.currentPosition)
        audioFocus.replace(incoming)
        playerSlots[incoming]?.equalizer?.close()
        container.equalizer.attach(incoming.audioSessionId)
        playerSlots[outgoing]?.equalizer?.attach(outgoing.audioSessionId)
        videoView?.player = incoming
        readyForPreload.value = incoming.playbackState == Player.STATE_READY
        activeCacheTarget.value = resolvedTransitionCacheTargets.remove(song.id.toString())
        val promotedInfo = AudioStreamInfo.decode(incoming.currentMediaItem?.mediaMetadata?.extras?.getString("cm.audio.info"))
        container.playerController.state.value = PlayerState(song = song, playing = incoming.isPlaying,
            playRequested = incoming.playWhenReady, positionMs = incoming.currentPosition,
            durationMs = incoming.duration.coerceAtLeast(0), bufferedPositionMs = incoming.bufferedPosition,
            audioFullyCached = promotedInfo?.let { it.fromDownload || it.fromCache } == true,
            audioInfo = promotedInfo,
            anchorRealtimeMs = SystemClock.elapsedRealtime())
        session?.setPlayer(sessionPlayer())
        // A staged sink can produce its first native PCM before becoming primary.
        // Reuse that exact-preset evidence on promotion, including a staged failure.
        playerSlots[incoming]?.let { slot ->
            slot.originalFailed?.let { (preset, message) -> reportOriginalFailure(preset, message) }
            slot.originalProcessed?.let(::acknowledgeOriginalProcessing)
            container.volumeNormalizationRuntime.value = slot.lastLoudnessRuntime
            slot.kugouFailed?.let { (preset, message) -> reportKugouFailure(preset, message) }
            slot.kugouProcessed?.let(::acknowledgeKugouProcessing)
        }
        container.audioDiagnostics.update { it.copy(playing = incoming.isPlaying) }
        updateEffectDiagnostics()
        // Media3 publishes this timeline handoff as AUTO; PlayerController counts that event once.
        updateListening(incoming.isPlaying)
    }
    private fun sessionPlayer(): Player {
        val forwarding = object : ForwardingSimpleBasePlayer(player) {
            // Rebuild listener state as well as getters: ExoPlayer's single-item timeline
            // must not remove the transport commands for the independent business queue.
            override fun getState(): State {
                val state = super.getState()
                val builder = state.buildUpon().setAvailableCommands(state.availableCommands.buildUpon()
                    .add(Player.COMMAND_SEEK_TO_NEXT).add(Player.COMMAND_SEEK_TO_PREVIOUS)
                    .add(Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM).add(Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM).build())
                val remote = container.playerController.state.value
                builder.setVolume(if (userMuted) 0f else userVolume)
                if (pauseFade.pausedIntent)
                    builder.setPlayWhenReady(false, Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST)
                if (remote.mode == PlayerMode.ROOM && !remote.canControlPlayback) {
                    builder.setAvailableCommands(builder.build().availableCommands.buildUpon().removeAll(
                        Player.COMMAND_PLAY_PAUSE, Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM,
                        Player.COMMAND_SEEK_TO_DEFAULT_POSITION, Player.COMMAND_SEEK_TO_MEDIA_ITEM,
                        Player.COMMAND_SEEK_BACK, Player.COMMAND_SEEK_FORWARD,
                        Player.COMMAND_SEEK_TO_NEXT, Player.COMMAND_SEEK_TO_PREVIOUS,
                        Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM, Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM
                    ).build())
                }
                // Bluetooth AVRCP, the lockscreen and media cards read this combined metadata.
                // A caption for another song must never overwrite the item still being replaced.
                val lyric = sessionLyric
                if (lyric != null && !state.timeline.isEmpty) {
                    val index = state.currentMediaItemIndex.takeIf { it in 0 until state.timeline.windowCount } ?: 0
                    if (state.timeline.getWindow(index, sessionWindow).mediaItem.mediaId == lyric.songId.toString()) {
                        val metadata = state.currentMetadata
                        builder.setPlaylist(state.timeline, state.currentTracks, metadata.buildUpon()
                            .setTitle(lyric.title)
                            .setArtist(sessionLyricArtist(metadata.title, metadata.artist)).build())
                    }
                }
                return builder.build()
            }
            fun remoteChanged() { invalidateState() }
            override fun handleSeek(mediaItemIndex: Int, positionMs: Long, seekCommand: Int): ListenableFuture<*> {
                container.playerController.noteSessionTransport()
                container.playerController.external?.let {
                    when (seekCommand) {
                        Player.COMMAND_SEEK_TO_NEXT, Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM -> it.next()
                        Player.COMMAND_SEEK_TO_PREVIOUS, Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM -> it.previous()
                        else -> it.seek(positionMs)
                    }
                    return Futures.immediateVoidFuture()
                }
                transitions.cancel()
                if (pauseFade.fadingOut) pauseFade.finishPause()
                when (seekCommand) {
                    Player.COMMAND_SEEK_TO_NEXT, Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM -> nextSong()
                    Player.COMMAND_SEEK_TO_PREVIOUS, Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM -> previousSong()
                    else -> return super.handleSeek(mediaItemIndex, positionMs, seekCommand)
                }
                return Futures.immediateVoidFuture()
            }
            override fun handleSetPlayWhenReady(playWhenReady: Boolean): ListenableFuture<*> {
                container.playerController.noteSessionTransport()
                container.playerController.external?.let { it.play(playWhenReady); return Futures.immediateVoidFuture() }
                if (!playWhenReady) {
                    loading?.cancel()
                    container.playerController.state.value = container.playerController.state.value.copy(playing = false, playRequested = false, loading = false, resolving = false)
                    pauseFade.pause(!directOutput() && player.isPlaying && container.playbackQueue.state.value.current?.video != true)
                    if (!player.isPlaying) syncListeningStatus(false, forceClear = true)
                    return Futures.immediateVoidFuture()
                }
                val queue = container.playbackQueue.state.value
                val song = queue.current
                val matchesItem = player.currentMediaItem?.mediaId == song?.id?.toString()
                if (matchesItem && song != null && player.currentMediaItem?.previewAudio != true &&
                    container.autoSkip.isShort(player.duration))
                    container.autoSkip.learnShort(song)
                if (!matchesItem || song?.let(container.autoSkip::skips) == true) {
                    container.autoSkip.reset()
                    val state = container.playerController.state.value
                    val position = if (song?.video == true && state.song == song) state.positionMs else queue.positionMs
                    prepareSong(true, position)
                    return Futures.immediateVoidFuture()
                }
                if (directOutput()) resetPauseFade() else pauseFade.resume()
                return super.handleSetPlayWhenReady(playWhenReady)
            }
            override fun handleSetVolume(volume: Float, volumeOperationType: Int): ListenableFuture<*> {
                when (volumeOperationType) {
                    C.VOLUME_OPERATION_TYPE_SET_VOLUME -> {
                        val target = volume.coerceIn(0f, 1f)
                        if (target > 0f) userVolume = target
                        userMuted = target == 0f
                    }
                    C.VOLUME_OPERATION_TYPE_MUTE -> userMuted = true
                    C.VOLUME_OPERATION_TYPE_UNMUTE -> userMuted = false
                }
                applyVolumes(); refreshSession()
                return Futures.immediateVoidFuture()
            }
            override fun handleStop(): ListenableFuture<*> {
                container.playerController.noteSessionTransport()
                container.playerController.external?.let { it.stop(); return Futures.immediateVoidFuture() }
                loading?.cancel()
                transitions.cancel()
                player.stop(); resetPauseFade()
                syncListeningStatus(false, forceClear = true)
                return Futures.immediateVoidFuture()
            }
        }
        refreshSession = { forwarding.remoteChanged() }
        return forwarding
    }

    /**
     * Mirrors the mini-player caption into the session metadata. AVRCP has no lyric attribute, so
     * the current line replaces the title that Bluetooth, the lockscreen and system media cards read;
     * the song name moves to the artist line meanwhile.
     */
    private fun startSessionLyrics() {
        scope.launch {
            val clock = LyricsPlaybackClock()
            var captionSongKey: String? = null
            var captionDocument: LyricsDocument? = null
            var caption = LyricCaptionTimeline(LyricsDocument())
            combine(container.musicSettings.state, container.playbackLyrics.state,
                container.playerController.state) { settings, lyrics, playback ->
                SessionLyricInput(settings.bluetoothLyrics, lyrics.loading, lyrics.songId,
                    settings.lyricsOffsetMs - lyrics.songOffsetMs, lyrics.songKey,
                    lyrics.document.takeIf {
                        !lyrics.loading && it.lines.isNotEmpty() && lyrics.matches(playback.song)
                    }, PlaybackAnchor(playback.positionMs, playback.anchorRealtimeMs,
                        playback.playing && !playback.loading, playback.durationMs,
                        playback.playbackSpeed, playback.timelineRevision))
            }.collectLatest { input ->
                val document = when {
                    input.document != null -> input.document
                    // A reload of the same song keeps its caption instead of flashing the song title.
                    input.enabled && input.loading && input.songKey != null && input.songKey == captionSongKey -> captionDocument
                    else -> null
                }
                if (!input.enabled || document == null) { setSessionLyric(null, null); return@collectLatest }
                if (captionDocument !== document) {
                    captionSongKey = input.songKey
                    captionDocument = document
                    caption = LyricCaptionTimeline(document)
                }
                clock.update(input.songKey, input.anchor, SystemClock.elapsedRealtime())
                while (true) {
                    val now = SystemClock.elapsedRealtime()
                    setSessionLyric(input.songId,
                        caption.textAt(LyricsSynchronizer.lyricPosition(clock.positionAt(now), input.offsetMs)))
                    val wait = caption.nextCheckMs(clock, now, input.offsetMs) ?: break
                    delay((now + wait - SystemClock.elapsedRealtime()).coerceAtLeast(1L))
                }
            }
        }
    }

    private data class SessionLyricInput(val enabled: Boolean, val loading: Boolean, val songId: Long?,
        val offsetMs: Long, val songKey: String?, val document: LyricsDocument?, val anchor: PlaybackAnchor)

    private data class SessionLyricLine(val songId: Long, val title: String)

    private fun setSessionLyric(songId: Long?, text: String?) {
        val next = if (songId == null) null else sessionLyricTitle(text)?.let { SessionLyricLine(songId, it) }
        if (next == sessionLyric) return
        sessionLyric = next
        refreshSession()
    }

    private fun requestQueueCheckpoint() {
        // Capture the controller's local queue on Main, after startup has restored it.
        if (container.ready.isCompleted) queueCheckpoints.offer(container.playerController.queueForPersistence())
    }
    private fun finishLocalTrack(source: ExoPlayer, slot: PlayerSlot) {
        val queue = container.playbackQueue
        val song = queue.state.value.current
        val item = source.currentMediaItem
        val owner = trackedSong
        val matchesQueue = song != null && item?.mediaId == song.id.toString() && song.samePlaybackTrack(owner)
        val state = container.playerController.state
        if (song?.video == true) {
            if (matchesQueue && !state.value.resolving) source.pause()
            return
        }
        val position = source.currentPosition
        val hasAudio = source.currentTracks.isTypeSelected(C.TRACK_TYPE_AUDIO)
        val duration = song?.durationMs?.takeIf { it > 0 } ?: source.duration
        val vivid = item?.autoVivid == true
        val autoSpatial = vivid || item?.autoDolby == true
        when (localPlaybackEnd(matchesQueue, state.value.resolving, source.playWhenReady, hasAudio,
            position, duration, slot.startPositionMs, unstartedAutoSpatial = autoSpatial && !slot.startedPlayback)) {
            LocalPlaybackEnd.IGNORE -> Unit
            LocalPlaybackEnd.PREMATURE -> {
                val audioInfo = AudioStreamInfo.decode(item?.mediaMetadata?.extras?.getString("cm.audio.info"))
                container.logger.warn("Player", "Audio ended early: selected=$hasAudio started=${slot.startedPlayback} " +
                    "positionMs=$position durationMs=${source.duration} autoSpatial=$autoSpatial " +
                    "source=${song?.musicSource} level=${audioInfo?.level} req=${audioInfo?.requestedLevel} fmt=${audioInfo?.format}")
                // An ended spatial stream may report its full duration as the position. Retry from
                // the original start/seek target, not that synthetic end position.
                if (autoSpatial && retryAutoSpatial(vivid = vivid, positionMs = slot.startPositionMs)) return
                if (retryFixedSpatial(positionMs = slot.startPositionMs)) return
                transitions.cancel()
                source.pause()
                state.value = state.value.copy(playing = false, playRequested = false, loading = false,
                    resolving = false, error = "音频提前结束，已停止自动切歌。请重试或降低音质")
            }
            LocalPlaybackEnd.ADVANCE -> {
                container.logger.info("Player", "Track ended; advancing local queue")
                if (queue.nextSkipping(container.autoSkip::skips, automatic = true)) {
                    prepareSong(true, 0, newPlayback = true, direction = SKIP_FORWARD)
                } else if (queue.state.value.radioSession != null) container.playerController.onRadioBoundary?.invoke()
                else source.pause()
                // The next item is prepared separately, so Media3 reports no repeat transition for the same
                // song. Signal after advancing: a listener may pause what has just been requested.
                container.playerController.completedTracks.value += 1
            }
        }
    }

    private fun nextSong() {
        container.logger.info("Player", "Next track requested by media session")
        container.autoSkip.reset()
        if (container.playbackQueue.nextSkipping(container.autoSkip::skips)) prepareSong(true, 0, direction = SKIP_FORWARD)
        else if (container.playbackQueue.state.value.radioSession != null) container.playerController.onRadioBoundary?.invoke()
    }
    private fun previousSong() {
        container.autoSkip.reset()
        if (container.playbackQueue.previousSkipping(container.autoSkip::skips))
            prepareSong(true, 0, direction = SKIP_BACKWARD)
    }
    private fun retryFailedLxSource(failedPlayer: ExoPlayer, error: PlaybackException): Boolean {
        if (container.playbackQueue.state.value.completeCacheOnly) return false
        if (failedPlayer !== player || container.playerController.state.value.mode != PlayerMode.LOCAL) return false
        val access = container.audioSettings.access()
        if (access.provider != AudioProvider.LX || !access.lxSmartSwitch) return false
        if (lxRetryExhausted) return false
        if (lxRetryJob?.isActive == true) return true
        if (error.errorCode in setOf(PlaybackException.ERROR_CODE_AUDIO_TRACK_INIT_FAILED,
                PlaybackException.ERROR_CODE_AUDIO_TRACK_WRITE_FAILED)) return false
        val song = container.playbackQueue.state.value.current ?: return false
        if (song.video || song.directPlaybackOnly) return false
        val failedId = player.currentMediaItem?.lxSourceId ?: return false
        if (lxRetrySongId != song.id) {
            lxRetrySongId = song.id
            lxRetrySources.clear()
        }
        lxRetrySources += failedId
        if (container.lxSources.state.value.none { it.id !in lxRetrySources }) {
            lxRetryExhausted = true
            container.audioSources.invalidate()
            scope.launch { container.lxSources.reportPlaybackFailure(failedId, LxPlatform.from(song)) }
            return false
        }
        val position = player.currentPosition.coerceAtLeast(0)
        val play = player.playWhenReady && !pauseFade.pausedIntent
        player.pause()
        resetPauseFade()
        container.audioSources.invalidate()
        container.playerController.state.value = container.playerController.state.value.copy(
            playing = false, loading = true, resolving = true, playRequested = play, positionMs = position, error = null)
        container.logger.info("Player", "LX source playback failed; trying another imported source")
        val job = scope.launch {
            try {
                container.lxSources.reportPlaybackFailure(failedId, LxPlatform.from(song))
                val quality = container.musicSettings.snapshot()
                    .qualityFor(song.musicSource, container.playbackNetworkStatus.value.kind)
                val fallback = withContext(Dispatchers.IO) {
                    container.lxSources.source(song, quality, access.lxSourceId,
                        smartSwitch = true, excludeIds = lxRetrySources.toSet())
                }
                if (container.audioSettings.access().identity != access.identity) return@launch
                if (container.playbackQueue.state.value.current?.id != song.id ||
                    container.playerController.state.value.mode != PlayerMode.LOCAL) return@launch
                if (failedPlayer.currentMediaItem?.lxSourceId != failedId) return@launch
                lxRetryExhausted = false
                val resolved = container.audioSources.register(audioRequest(song, quality), fallback)
                val fullyLocal = resolved.source.url.startsWith("cache://audio/") ||
                    resolved.source.source == io.github.currencortex.music.core.download.DownloadedSongRecord.DOWNLOAD_SOURCE_TAG ||
                    resolved.source.level == "local"
                activeCacheTarget.value = if (!fullyLocal && !resolved.source.preview && resolved.key.isNotBlank()) {
                    ActiveCacheTarget(song.id, resolved.key, resolved.source, audioRequest(song, quality))
                } else null
                container.playerController.state.value = container.playerController.state.value.copy(
                    playing = false, loading = false, resolving = false, error = null, playRequested = play,
                    audioFullyCached = fullyLocal, audioInfo = AudioStreamInfo.from(resolved.source))
                handOff(resolved.toPlaybackItem(song, false, positionMs = position), position, play)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                if (container.playbackQueue.state.value.current?.id != song.id) return@launch
                if (container.audioSettings.access().identity != access.identity) return@launch
                lxRetryExhausted = true
                if (failure is LxSourceException && failureBlamesTrack(ErrorKind.Network) && leaveFailedTrack(play = play)) return@launch
                player.playWhenReady = false
                pauseFade.finishPause()
                container.playerController.state.value = container.playerController.state.value.copy(
                    playing = false, playRequested = false, loading = false, resolving = false,
                    error = (failure as? LxSourceException)?.message ?: "已尝试其他落雪音源，仍无法播放")
                syncListeningStatus(false, forceClear = true)
                container.logger.warn("Player", "LX source fallback failed")
            }
        }
        lxRetryJob = job
        loading = job
        job.invokeOnCompletion { if (lxRetryJob === job) lxRetryJob = null }
        return true
    }
    private fun retryFromLocalOrRefreshStream(failedPlayer: ExoPlayer, error: PlaybackException): Boolean {
        if (container.playbackQueue.state.value.completeCacheOnly) return false
        if (failedPlayer !== player || container.playerController.state.value.mode != PlayerMode.LOCAL) return false
        if (streamRecoveryJob?.isActive == true) return true
        if (streamRecoveryLoadStartedAt == loadStartedAt) return false
        if (error.errorCode in setOf(
                PlaybackException.ERROR_CODE_AUDIO_TRACK_INIT_FAILED,
                PlaybackException.ERROR_CODE_AUDIO_TRACK_WRITE_FAILED,
                PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED,
                PlaybackException.ERROR_CODE_DECODER_INIT_FAILED,
                PlaybackException.ERROR_CODE_DECODER_QUERY_FAILED,
            )) return false
        val song = container.playbackQueue.state.value.current ?: return false
        if (song.video || song.musicSource == MusicSource.LOCAL) return false
        val failedItem = player.currentMediaItem ?: return false
        if (failedItem.mediaId != song.id.toString()) return false
        val currentUri = failedItem.localConfiguration?.uri?.toString().orEmpty()
        if (currentUri.startsWith("content://") || currentUri.startsWith("file://")) return false
        val isIoError = error.errorCode in setOf(
            PlaybackException.ERROR_CODE_IO_UNSPECIFIED,
            PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
            PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT,
            PlaybackException.ERROR_CODE_IO_INVALID_HTTP_CONTENT_TYPE,
            PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS,
            PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND,
            PlaybackException.ERROR_CODE_IO_CLEARTEXT_NOT_PERMITTED,
            PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE,
        )
        if (!isIoError && !currentUri.startsWith("cache://audio/")) return false

        streamRecoveryLoadStartedAt = loadStartedAt
        val position = player.currentPosition.coerceAtLeast(0)
        val play = player.playWhenReady && !pauseFade.pausedIntent
        val online = container.playbackNetworkStatus.value.online
        activeCacheTarget.value = null
        player.pause()
        resetPauseFade()
        container.playerController.state.value = container.playerController.state.value.copy(
            playing = false, loading = true, resolving = true, playRequested = play, positionMs = position, error = null,
        )
        container.logger.info("Player", "Attempting local/cache fallback or stream refresh after errorCode=${error.errorCode}")
        val job = scope.launch {
            try {
                container.ready.await()
                container.sessionRestored.await()
                val quality = container.musicSettings.snapshot()
                    .qualityFor(song.musicSource, container.playbackNetworkStatus.value.kind)
                val isNetease = song.musicSource == MusicSource.NETEASE || song.neteaseCloud
                val (request, recovered) = resolveWithNeteaseSessionRecovery(
                    isNetease = isNetease,
                    ensureLoaded = container.neteaseSessions::ensureLoaded,
                ) {
                    val candidate = audioRequest(song, quality,
                        allowDolby = quality in setOf(AudioQuality.AUTO, AudioQuality.DOLBY) && updateDolbySupport(),
                        allowVivid = supportsVividPlayback(),
                        allowDtsX = updateDtsXSupport(),
                        canDecodeDtsX = dtsXPlayback.canDecode())
                    val offline = runCatching { container.audioSources.resolveOfflineFallback(candidate) }.getOrNull()
                        ?.takeUnless { currentUri.startsWith("cache://audio/") && it.source.url == currentUri }
                    val resolved = offline ?: if (online) {
                        container.audioSources.resolve(candidate, refresh = true)
                    } else null
                    candidate to resolved
                }
                if (container.playbackQueue.state.value.current?.id != song.id ||
                    container.playerController.state.value.mode != PlayerMode.LOCAL) return@launch
                if (recovered != null) {
                    val source = recovered.source
                    val targetPosition = translateStreamTransitionPosition(
                        positionMs = position,
                        outgoingPreview = failedItem.previewAudio,
                        outgoingClipStartMs = failedItem.previewClipStartMs,
                        incomingPreview = source.preview,
                        incomingClipStartMs = source.clipStartMs,
                        incomingDurationMs = source.durationMs.takeIf { it > 0 }
                            ?: if (source.preview) 0L else song.durationMs.takeIf { it > 0 } ?: 0L,
                    )
                    val autoDolby = request.selectedDolby(source)
                    val autoVivid = request.selectedVivid(source)
                    val fullyLocal = source.url.startsWith("cache://audio/") ||
                        source.source == io.github.currencortex.music.core.download.DownloadedSongRecord.DOWNLOAD_SOURCE_TAG ||
                        source.level == "local"
                    activeCacheTarget.value = if (!fullyLocal && !source.preview && recovered.key.isNotBlank()) {
                        ActiveCacheTarget(song.id, recovered.key, source, request)
                    } else null
                    if (targetPosition != position) {
                        container.playbackQueue.state.value = container.playbackQueue.state.value.copy(positionMs = targetPosition)
                    }
                    container.playerController.state.value = container.playerController.state.value.copy(
                        playing = false, loading = false, resolving = false, error = null, playRequested = play,
                        positionMs = targetPosition,
                        audioFullyCached = fullyLocal, audioInfo = AudioStreamInfo.from(source),
                    )
                    handOff(recovered.toPlaybackItem(song, autoDolby, autoVivid, targetPosition), targetPosition, play)
                    return@launch
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
            }
            if (container.playbackQueue.state.value.current?.id != song.id ||
                container.playerController.state.value.mode != PlayerMode.LOCAL) return@launch
            player.playWhenReady = false
            pauseFade.finishPause()
            container.playerController.state.value = container.playerController.state.value.copy(
                playing = false, playRequested = false, loading = false, resolving = false,
                error = "音频播放失败，请重试或降低音质",
            )
            syncListeningStatus(false, forceClear = true)
        }
        streamRecoveryJob = job
        loading = job
        job.invokeOnCompletion { if (streamRecoveryJob === job) streamRecoveryJob = null }
        return true
    }
    private fun prepareSong(play: Boolean, position: Long, newPlayback: Boolean = false, refreshSource: Boolean = false,
        retryWithoutDolby: Boolean = false, retryWithoutVivid: Boolean = false, retryWithoutSpatial: Boolean = false,
        direction: Int = SKIP_EXPLICIT, translatePreviewPosition: Boolean = false) {
        if (container.playerController.state.value.mode != PlayerMode.LOCAL) return
        loadDirection = direction; loadStartedAt = SystemClock.elapsedRealtime()
        loading?.cancel()
        lxRetryJob?.cancel()
        lxRetryJob = null
        lxRetrySongId = null
        lxRetrySources.clear()
        lxRetryExhausted = false
        streamRecoveryJob?.cancel()
        streamRecoveryJob = null
        activeCacheTarget.value = null
        musicHaptics.close()
        container.adaptiveAudioRuntime.value = AdaptiveAudioRuntime()
        container.volumeNormalizationRuntime.value = VolumeNormalizationRuntime()
        transitions.cancel()
        val snapshot = container.playbackQueue.state.value
        val nextSong = snapshot.current
        val completeCacheOnly = snapshot.completeCacheOnly
        preparingPlayback = play && nextSong?.video == false
        try {
            player.pause()
            resetPauseFade()
            val song = nextSong ?: run {
                syncListeningStatus(false, forceClear = true)
                return
            }
            // A real switch makes older press warmups irrelevant. Keep the selected song's
            // lookup alive so playback can join it through AudioSourceResolver's track lock.
            container.cancelPressWarmupsExcept(song.id)
            val previousItem = player.currentMediaItem
            val sameOutgoingTrack = !newPlayback &&
                song.samePlaybackTrack(trackedSong) &&
                trackedSong?.directPlaybackOnly == song.directPlaybackOnly &&
                previousItem?.mediaId == song.id.toString()
            val outgoingPreview = translatePreviewPosition && sameOutgoingTrack && previousItem.previewAudio
            val outgoingClipStartMs = if (outgoingPreview) previousItem.previewClipStartMs else 0L
            val stagedFailure = failedStagedSpatial?.takeIf { newPlayback && it.offer.from == trackedSong && it.offer.next == song }
            failedStagedSpatial = null
            if (newPlayback || !song.samePlaybackTrack(trackedSong) ||
                trackedSong?.directPlaybackOnly != song.directPlaybackOnly ||
                trackedSession != currentSession(song)) {
                flushListening(); trackedSong = song; trackedSession = currentSession(); recorded = false
            }
            recentPlayback.onTrackPrepared(song, trackedSession, forceReset = newPlayback)
            container.playerController.state.value = PlayerState(song = song, loading = true, resolving = true,
                playRequested = play, positionMs = position, durationMs = song.durationMs)
            if ((song.video || completeCacheOnly) && player.currentMediaItem != null) {
                // A stopped MV or cache-only request must not resume an old stream with the same ID.
                player.stop()
                player.clearMediaItems()
            }
            if (song.video || !play) syncListeningStatus(false, forceClear = true)
            if (play && container.autoSkip.skips(song)) {
                skipShortTrack(song, charge = false)
                return
            }
            if (retryWithoutDolby || retryWithoutSpatial) {
                container.playbackQueue.state.value = container.playbackQueue.state.value.copy(positionMs = position)
                player.clearForDolbyRetry()
            }
            loading = scope.launch {
            audioFocusReady.await()
            container.ready.await()
            container.sessionRestored.await()
            var resolvedRequest: AudioRequest? = null
            when (val result = appResult {
                if (completeCacheOnly) {
                    if (song.video || song.musicSource == MusicSource.LOCAL)
                        throw ApiException(ErrorKind.NotFound, userMessage = "该歌曲没有完整的在线音频缓存")
                    val request = audioRequest(song, AudioQuality.AUTO,
                        allowDolby = !retryWithoutDolby && !retryWithoutSpatial && updateDolbySupport(),
                        allowVivid = !retryWithoutVivid && !retryWithoutSpatial && supportsVividPlayback(),
                        allowDtsX = !retryWithoutSpatial && updateDtsXSupport(),
                        canDecodeDtsX = !retryWithoutSpatial && dtsXPlayback.canDecode())
                    // Fixed spatial fallback must not select the failed rendition again.
                    val preferredQuality = if (retryWithoutSpatial) AudioQuality.JYMASTER else playbackQuality(song)
                    val resolved = container.audioSources.resolveCompleteCache(
                        request, preferredQuality, excludeSpatial = retryWithoutSpatial)
                    Triple(resolved, request.selectedDolby(resolved.source), request.selectedVivid(resolved.source))
                } else if (song.video) {
                    val url = container.resolveMvVideo(song)
                    Triple(ResolvedAudio(io.github.currencortex.music.data.song.AudioSource(url, "video", 0, 0), ""), false, false)
                } else {
                    val configuredQuality = container.musicSettings.snapshot()
                        .qualityFor(song.musicSource, container.playbackNetworkStatus.value.kind)
                    val quality = if (retryWithoutSpatial && song.musicSource == MusicSource.NETEASE) {
                        AudioQuality.JYMASTER
                    } else configuredQuality
                    val isNetease = song.musicSource == MusicSource.NETEASE || song.neteaseCloud
                    resolveWithNeteaseSessionRecovery(
                        isNetease = isNetease,
                        ensureLoaded = container.neteaseSessions::ensureLoaded,
                    ) {
                        val request = audioRequest(song, quality,
                            allowDolby = !retryWithoutDolby && quality in setOf(AudioQuality.AUTO, AudioQuality.DOLBY) && updateDolbySupport(),
                            allowVivid = !retryWithoutVivid && supportsVividPlayback(),
                            allowDtsX = !retryWithoutSpatial && updateDtsXSupport(),
                            canDecodeDtsX = !retryWithoutSpatial && dtsXPlayback.canDecode())
                            .let { candidate ->
                                if (stagedFailure != null &&
                                    candidate.copy(supportsDolby = stagedFailure.offer.request.supportsDolby) == stagedFailure.offer.request) {
                                    candidate.copy(
                                        supportsDolby = if (stagedFailure.dolby || stagedFailure.vivid) false else candidate.supportsDolby,
                                        supportsVivid = if (stagedFailure.vivid) false else candidate.supportsVivid,
                                    )
                                } else candidate
                            }
                        resolvedRequest = request
                        val resolved = container.audioSources.resolve(request, refresh = refreshSource)
                        val autoDolby = request.selectedDolby(resolved.source)
                        // The route can change during a CDN lookup or while the device is unplugged.
                        if (autoDolby && !updateDolbySupport()) {
                            val fallback = request.copy(supportsDolby = false)
                            resolvedRequest = fallback
                            val retry = container.audioSources.resolve(fallback, refresh = refreshSource)
                            Triple(retry, false, fallback.selectedVivid(retry.source))
                        } else Triple(resolved, autoDolby, request.selectedVivid(resolved.source))
                    }
                }
            }) {
                is AppResult.Failure -> if (!completeCacheOnly && failureBlamesTrack(result.kind) &&
                    leaveFailedTrack(play = container.playerController.state.value.playRequested)) return@launch
                else {
                    container.playerController.state.value = container.playerController.state.value.copy(playing = false,
                        playRequested = false, loading = false, resolving = false, error = result.message)
                    syncListeningStatus(false, forceClear = true)
                }
                is AppResult.Success -> {
                    if (container.playbackQueue.state.value.current?.id != song.id) return@launch
                    val (resolved, autoDolby, autoVivid) = result.value
                    val source = resolved.source
                    val targetPosition = if (translatePreviewPosition && sameOutgoingTrack) {
                        translateStreamTransitionPosition(
                            positionMs = position,
                            outgoingPreview = outgoingPreview,
                            outgoingClipStartMs = outgoingClipStartMs,
                            incomingPreview = source.preview,
                            incomingClipStartMs = source.clipStartMs,
                            incomingDurationMs = source.durationMs.takeIf { it > 0 }
                                ?: if (source.preview) 0L else song.durationMs.takeIf { it > 0 } ?: 0L,
                        )
                    } else position
                    val item = resolved.toPlaybackItem(song, autoDolby, autoVivid, targetPosition)
                    val framing = if (song.video) {
                        container.mvCrop.framing(song.mvRendition(), item)
                    } else null
                    val current = container.playbackQueue.state.value.current
                    if (!isActive || current?.id != song.id || current?.musicSource != song.musicSource ||
                        current?.neteaseCloud != song.neteaseCloud ||
                        // Queueing an online song can lift the restriction mid-load; a cached result stays valid.
                        !completeCacheOnly && container.playbackQueue.state.value.completeCacheOnly || (song.video &&
                            (current?.video != true || current.mvRendition() != song.mvRendition()))) return@launch
                    val fullyLocal = source.url.startsWith("cache://audio/") ||
                        source.source == io.github.currencortex.music.core.download.DownloadedSongRecord.DOWNLOAD_SOURCE_TAG ||
                        source.level == "local"
                    activeCacheTarget.value = if (!song.video && !fullyLocal && !source.preview && resolved.key.isNotBlank()) {
                        resolvedRequest?.let { ActiveCacheTarget(song.id, resolved.key, source, it) }
                    } else null
                    if (targetPosition != position) {
                        container.playbackQueue.state.value = container.playbackQueue.state.value.copy(positionMs = targetPosition)
                    }
                    container.playerController.state.value = container.playerController.state.value.copy(resolving = false, error = null,
                        positionMs = targetPosition,
                        audioFullyCached = fullyLocal, audioInfo = AudioStreamInfo.from(source),
                        mvCroppedAspectRatio = framing?.croppedAspectRatio ?: 0f)
                    handOff(item.withMvFraming(framing), targetPosition, play, spatialFallbackAttempted = retryWithoutSpatial)
                }
            }
            }
        } finally {
            preparingPlayback = false
        }
    }
    private fun handOff(item: MediaItem, position: Long, play: Boolean, spatialFallbackAttempted: Boolean = false) {
        playerSlots[player]?.durationChecked = false
        playerSlots[player]?.spatialFallbackAttempted = spatialFallbackAttempted
        engine.prepare(item, position, play)
    }
    /** LX reports a song it cannot resolve as a plain I/O failure; offline, that is no evidence against the song. */
    private fun failureBlamesTrack(kind: ErrorKind): Boolean = if (kind != ErrorKind.Network)
        AutoSkipPolicy.isTrackFailure(kind)
    else container.playbackNetworkStatus.value.online &&
        container.playbackQueue.state.value.current?.directPlaybackOnly != true &&
        container.audioSettings.access().provider == AudioProvider.LX &&
        SystemClock.elapsedRealtime() - loadStartedAt < SLOW_FAILURE_MS
    private fun failedTrackIsLoaded(): Boolean =
        player.currentMediaItem?.mediaId == container.playbackQueue.state.value.current?.id.toString()
    /**
     * A clip shorter than its metadata claims is only recognisable once the source is prepared.
     * A staged one is dropped, so the ordinary end-of-track path steps over it instead.
     */
    private fun decodedDurationKnown(source: ExoPlayer) {
        val slot = playerSlots[source] ?: return
        val duration = source.duration
        if (slot.durationChecked || duration <= 0) return
        slot.durationChecked = true
        val policy = container.autoSkip
        if (!policy.active || !policy.isShort(duration) ||
            container.playerController.state.value.mode != PlayerMode.LOCAL) return
        val item = source.currentMediaItem ?: return
        if (item.previewAudio) return
        val queue = container.playbackQueue.state.value
        val song = if (source === player) queue.current?.takeIf { it.id.toString() == item.mediaId }
            else resolvedTransitionSongs[item.mediaId]
        if (song == null || song.video) return
        policy.learnShort(song)
        if (source !== player) { transitions.failed(source); return }
        if (source.playWhenReady && !pauseFade.pausedIntent) skipShortTrack(song, charge = true)
    }

    private fun skipShortTrack(song: Song, charge: Boolean) {
        if (leaveTrack("《${song.name}》时长不超过 ${AutoSkipPolicy.SHORT_TRACK_MS / 1000} 秒，已跳过", charge)) return
        player.pause()
        player.stop()
        player.clearMediaItems()
        container.playerController.state.value = container.playerController.state.value.copy(playing = false,
            playRequested = false, loading = false, resolving = false, error = getString(R.string.playback_auto_skip_no_track))
    }

    private fun leaveFailedTrack(play: Boolean = player.playWhenReady && !pauseFade.pausedIntent): Boolean {
        val failed = container.playbackQueue.state.value.current ?: return false
        if (!play || failed.video || !container.autoSkip.active ||
            container.playerController.state.value.mode != PlayerMode.LOCAL) return false
        container.autoSkip.markFailed(failed)
        return leaveTrack("《${failed.name}》播放失败，已跳过", charge = true)
    }

    /** Leaves the current track in the direction of travel, or asks the station for more tracks. */
    private fun leaveTrack(notice: String, charge: Boolean): Boolean {
        val queue = container.playbackQueue
        val snapshot = queue.state.value
        val policy = container.autoSkip
        val radio = snapshot.radioSession != null
        if (charge && !policy.canSpend(snapshot.songs.size, radio)) return false
        val leaving: (Song) -> Boolean = { policy.skips(it) || policy.alreadyFailed(it) || sameTrack(it, snapshot.current) }
        val backwards = loadDirection == SKIP_BACKWARD
        val moved = if (backwards) queue.previousSkipping(leaving) else queue.nextSkipping(leaving)
        if (moved) {
            if (charge) policy.spend()
            container.errorNotices.showMessage(notice)
            prepareSong(true, 0, newPlayback = true, direction = loadDirection)
            return true
        }
        if (!radio || backwards || !policy.canSpend(snapshot.songs.size, radio)) return false
        val refill = container.playerController.onRadioBoundary ?: return false
        policy.spend()
        container.errorNotices.showMessage(notice)
        player.pause()
        container.playerController.state.value = container.playerController.state.value.copy(playing = false,
            playRequested = false, loading = false, resolving = false, error = null)
        refill()
        return true
    }

    private fun sessionButtonPreferences(
        favorite: NotificationFavoriteState = notificationFavorite.state.value,
        desktopLyricsEnabled: Boolean = container.desktopLyrics.state.value.enabled,
    ): List<CommandButton> = buildList(2) {
        if (favorite.supported) add(MusicNotificationProvider.buildFavoriteCommandButton(favorite))
        add(MusicNotificationProvider.buildDesktopLyricsCommandButton(desktopLyricsEnabled))
    }

    private fun updateNotificationButtons() {
        session?.setMediaButtonPreferences(sessionButtonPreferences())
        triggerNotificationUpdate()
    }

    private suspend fun toggleDesktopLyrics() {
        container.desktopLyrics.ready.await()
        if (container.desktopLyrics.state.value.enabled) {
            container.desktopLyrics.edit { it.copy(enabled = false) }
            return
        }
        if (!Settings.canDrawOverlays(this)) {
            container.desktopLyricsStatus.value =
                io.github.currencortex.music.feature.lyrics.desktop.DesktopWindowStatus(
                    error = "悬浮窗权限未开启，请先授权悬浮窗权限",
                )
            container.errorNotices.show("请先开启悬浮窗权限以显示桌面歌词")
            updateNotificationButtons()
            if (container.appForeground.value) {
                runCatching {
                    startActivity(
                        Intent(this, MainActivity::class.java).apply {
                            action = MainActivity.ACTION_REQUEST_DESKTOP_LYRICS_OVERLAY
                            addFlags(
                                Intent.FLAG_ACTIVITY_NEW_TASK or
                                    Intent.FLAG_ACTIVITY_SINGLE_TOP or
                                    Intent.FLAG_ACTIVITY_CLEAR_TOP
                            )
                        }
                    )
                }
            }
            return
        }
        container.desktopLyrics.edit { it.copy(enabled = true) }
    }

    inner class MusicSessionCallback : MediaSession.Callback {
        override fun onConnect(session: MediaSession, controller: MediaSession.ControllerInfo): MediaSession.ConnectionResult {
            val baseCommands = MediaSession.ConnectionResult.DEFAULT_SESSION_COMMANDS.buildUpon()
                .add(SessionCommand(TOGGLE_FAVORITE, Bundle.EMPTY))
                .add(SessionCommand(TOGGLE_DESKTOP_LYRICS, Bundle.EMPTY))
            val commands = if (controller.packageName == packageName) {
                baseCommands
                    .add(SessionCommand(LOAD, Bundle.EMPTY))
                    .add(SessionCommand(QUIESCE, Bundle.EMPTY))
                    .add(SessionCommand(ROOM_TRACK, Bundle.EMPTY))
                    .add(SessionCommand(ROOM_SYNC, Bundle.EMPTY))
                    .build()
            } else {
                baseCommands.build()
            }
            return MediaSession.ConnectionResult.AcceptedResultBuilder(session)
                .setAvailableSessionCommands(commands)
                .setMediaButtonPreferences(sessionButtonPreferences())
                .build()
        }
        override fun onCustomCommand(session: MediaSession, controller: MediaSession.ControllerInfo,
                                     command: SessionCommand, args: Bundle): ListenableFuture<SessionResult> = scope.future {
            if (command.customAction == TOGGLE_FAVORITE) {
                notificationFavorite.toggleCurrent()
                return@future SessionResult(SessionResult.RESULT_SUCCESS)
            }
            if (command.customAction == TOGGLE_DESKTOP_LYRICS) {
                toggleDesktopLyrics()
                return@future SessionResult(SessionResult.RESULT_SUCCESS)
            }
            // Queue mutation commands are reserved for this application's controller.
            if (controller.packageName != packageName) return@future SessionResult(SessionError.ERROR_PERMISSION_DENIED)
            audioFocusReady.await()
            when (command.customAction) {
                QUIESCE -> {
                    loading?.cancel(); streamRecoveryJob?.cancel(); streamRecoveryJob = null; activeCacheTarget.value = null
                    transitions.cancel(); player.pause(); resetPauseFade()
                    // Removing a prepared last item can emit STATE_ENDED unless stopped first.
                    player.stop(); player.clearMediaItems(); player.setPlaybackSpeed(1f)
                    flushListening(); trackedSong = null; recentPlayback.reset()
                    syncListeningStatus(false, forceClear = true)
                }
                ROOM_TRACK -> if (container.playerController.state.value.mode == PlayerMode.ROOM) {
                    val song = ApiJson.decodeFromString<Song>(args.getString("song") ?: return@future SessionResult(SessionError.ERROR_BAD_VALUE))
                    val url = args.getString("url") ?: return@future SessionResult(SessionError.ERROR_BAD_VALUE)
                    loading?.cancel(); transitions.cancel(); player.pause(); resetPauseFade(); flushListening()
                    trackedSong = song; trackedSession = currentSession(song); recorded = false
                    recentPlayback.reset(song, trackedSession)
                    player.setPlaybackSpeed(1f); handOff(MediaItemFactory.create(song, url), args.getLong("position"), args.getBoolean("play"))
                    container.playerController.state.value = container.playerController.state.value.copy(resolving = false)
                    player.playWhenReady = args.getBoolean("play")
                }
                ROOM_SYNC -> if (container.playerController.state.value.mode == PlayerMode.ROOM && player.currentMediaItem != null) {
                    player.setPlaybackSpeed(if (directOutput()) 1f else args.getFloat("speed", 1f))
                    val position = args.getLong("position", player.currentPosition).coerceAtLeast(0)
                    if (args.getBoolean("play")) {
                        roomPausePosition = null
                        if (args.getBoolean("seek") && player.playbackState == Player.STATE_READY) player.seekTo(position)
                        if (directOutput()) resetPauseFade() else pauseFade.resume()
                        player.play()
                    } else if (!pauseFade.pausedIntent || pauseFade.fadingOut) {
                        roomPausePosition = position
                        pauseFade.pause(!directOutput() && player.isPlaying)
                    } else if (args.getBoolean("seek") && player.playbackState == Player.STATE_READY) player.seekTo(position)
                }
                LOAD -> if (args.getBoolean(EXTRA_LAUNCH_AUTOPLAY)) {
                    container.playerController.takeLaunchAutoplayPosition()?.let { prepareSong(play = true, position = it) }
                } else {
                    val direction = args.getInt("direction", SKIP_EXPLICIT)
                    if (direction == SKIP_EXPLICIT) container.autoSkip.reset()
                    prepareSong(args.getBoolean("play", true), args.getLong("position", 0),
                        refreshSource = args.getBoolean("refreshSource"), direction = direction,
                        translatePreviewPosition = args.getBoolean("translatePreviewPosition"))
                }
                else -> return@future SessionResult(SessionError.ERROR_NOT_SUPPORTED)
            }
            SessionResult(SessionResult.RESULT_SUCCESS)
        }
    }
    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo) = session
    override fun onTaskRemoved(rootIntent: Intent?) {
        if (container.playerController.state.value.mode == PlayerMode.LOCAL && !player.playWhenReady) { container.playerController.disconnect(); stopSelf() }
    }
    private val resolvedTransitionSongs = java.util.Collections.synchronizedMap(
        object : java.util.LinkedHashMap<String, io.github.currencortex.music.data.song.Song>(16, 0.75f, true) {
            override fun removeEldestEntry(
                eldest: MutableMap.MutableEntry<String, io.github.currencortex.music.data.song.Song>?,
            ): Boolean = size > 16
        }
    )

    private suspend fun measurePreloadedLoudness(song: Song, audio: ResolvedAudio): Float? = withContext(Dispatchers.IO) {
        try {
            val trackKey = trackLoudnessKey(song, audio.source)
            val metadata = LoudnessMetadataMapper.fromSongAndSource(song, audio.source)
            if (trackKey.isBlank() || (metadata?.authoritative == true && metadata.trackLufs != null) ||
                container.trackLoudnessStore.lookup(trackKey) != null) return@withContext null
            val prefix = container.audioCache.readPreloadedPrefix(audio) ?: return@withContext null
            analyzeStartupLoudness(prefix)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // A truncated container, cache eviction or unsupported decoder must not affect playback or URL renewal.
            null
        }
    }

    private fun scheduleLoudnessEnrichment(mediaItem: androidx.media3.common.MediaItem?, slot: PlayerSlot) {
        slot.loudnessJob?.cancel()
        slot.lastLoudnessRuntime = VolumeNormalizationRuntime()
        if (mediaItem == null) {
            slot.loudness.set(TrackLoudnessSpec())
            return
        }
        val baseSpec = mediaItem.loudnessSpec ?: TrackLoudnessSpec()
        val cached = if (baseSpec.trackKey.isNotEmpty()) container.trackLoudnessStore.lookup(baseSpec.trackKey) else null
        val initialSpec = if (cached != null) {
            baseSpec.copy(
                cachedLufs = cached.lufs,
                cachedPeak = cached.peak,
                cachedGatedBlocks = cached.gatedBlocks,
            )
        } else {
            baseSpec
        }
        slot.loudness.set(initialSpec)

        val normSettings = VolumeNormalizationSettings.from(
            container.musicSettings.state.value,
            container.audioOutput.state.value.mode.bypassProcessing,
        )
        if (!normSettings.enabled) return
        val meta = initialSpec.metadata
        if (meta != null && meta.authoritative && (meta.trackLufs != null || meta.albumLufs != null)) return
        val song = findSongForMediaItem(mediaItem, initialSpec.trackKey, slot === playerSlots[player]) ?: return
        val expectedKey = initialSpec.trackKey
        val expectedMediaId = mediaItem.mediaId
        slot.loudnessJob = scope.launch {
            val enriched = enrichLoudnessMetadata(song, expectedKey, meta) ?: return@launch
            val latest = slot.loudness.get()
            if (latest.trackKey == expectedKey && (expectedKey.isNotEmpty() || expectedMediaId.isNotEmpty())) {
                slot.loudness.set(latest.copy(metadata = enriched))
            }
        }
    }

    private fun findSongForMediaItem(
        mediaItem: androidx.media3.common.MediaItem,
        trackKey: String,
        primary: Boolean,
    ): Song? {
        // Both decks can have the same numeric media ID but belong to different providers.
        val id = mediaItem.mediaId
        if (primary) container.playbackQueue.state.value.current?.takeIf { it.id.toString() == id }?.let { return it }
        if (trackKey.isNotEmpty()) resolvedTransitionSongs[trackKey]?.takeIf { it.id.toString() == id }?.let { return it }
        return resolvedTransitionSongs[id] ?: container.playbackQueue.previewNext()?.takeIf { it.id.toString() == id }
    }

    private suspend fun enrichLoudnessMetadata(
        song: io.github.currencortex.music.data.song.Song,
        trackKey: String,
        existing: TrackLoudnessMetadata?,
    ): TrackLoudnessMetadata? = when (song.musicSource) {
        io.github.currencortex.music.data.song.MusicSource.LOCAL -> container.localLoudnessTags.read(song)
        io.github.currencortex.music.data.song.MusicSource.NETEASE -> {
            if (song.neteaseCloud) {
                null
            } else {
                val neteaseId = song.id.takeIf { it > 0L } ?: return null
                val analysis = try {
                    container.neteaseSoundEffects.analyze(neteaseId)
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (_: Exception) {
                    null
                }
                val lufs = analysis?.loudnessLufs?.takeIf { it.isFinite() && it in -60f..6f } ?: return null
                val substitutedAudio = trackKey.removePrefix("netease:").contains(':')
                TrackLoudnessMetadata(
                    trackLufs = lufs,
                    trackPeak = existing?.trackPeak,
                    authoritative = !substitutedAudio,
                    sourceLabel = if (substitutedAudio) "网易云响度参考" else "网易云响度分析",
                )
            }
        }
        else -> null
    }

    override fun onDestroy() {
        usbAttachReceiver?.let { runCatching { unregisterReceiver(it) } }
        usbAttachReceiver = null
        playerSlots.values.forEach { it.loudnessJob?.cancel() }
        musicHaptics.close()
        container.adaptiveAudioRuntime.value = AdaptiveAudioRuntime()
        container.volumeNormalizationRuntime.value = VolumeNormalizationRuntime()
        runCatching { appOpsManager.stopWatchingMode(overlayPermissionListener) }
        desktopLyrics?.close(); desktopLyrics = null
        listening.update(SystemClock.elapsedRealtime(), false)
        flushListening(); trackedSong = null; recentPlayback.reset(); videoView?.player = null; videoView = null
        syncListeningStatus(false, forceClear = true)
        activeCacheTarget.value = null
        streamRecoveryJob?.cancel()
        loading?.cancel()
        scope.cancel()
        container.notificationFavoriteChanged = null
        resetPauseFade()
        session?.release(); session = null
        engine.release()
        container.equalizer.close()
        container.dockAudioLevel.reset()
        super.onDestroy()
    }
    companion object {
        const val LOAD = "currentmusic.load"
        internal const val EXTRA_LAUNCH_AUTOPLAY = "launchAutoplay"
        const val TOGGLE_FAVORITE = "currentmusic.toggleFavorite"
        const val TOGGLE_DESKTOP_LYRICS = "currentmusic.toggleDesktopLyrics"
        const val QUIESCE = "currentmusic.quiesce"; const val ROOM_TRACK = "currentmusic.roomTrack"; const val ROOM_SYNC = "currentmusic.roomSync"
        const val VIDEO_SURFACE = "io.github.currencortex.music.VIDEO_SURFACE"
    }
}

/** Trims a caption and keeps it within the AVRCP element budget. */
internal fun sessionLyricTitle(text: String?): String? =
    text?.trim()?.takeIf { it.isNotEmpty() }?.let(::truncateAvrcpTitle)

/** While a lyric occupies the title, the artist line carries both the song name and the artist. */
internal fun sessionLyricArtist(title: CharSequence?, artist: CharSequence?): String? =
    listOfNotNull(title, artist).map { it.toString().trim() }.filter { it.isNotEmpty() }.distinct()
        .joinToString(" - ").takeIf { it.isNotEmpty() }?.let(::truncateAvrcpTitle)

/** AVRCP element values share the L2CAP MTU; stay within 240 UTF-8 bytes on a character boundary. */
private fun truncateAvrcpTitle(text: String): String {
    val bytes = text.toByteArray(Charsets.UTF_8)
    if (bytes.size <= SESSION_LYRIC_MAX_BYTES) return text
    var end = SESSION_LYRIC_MAX_BYTES
    while (end > 0 && (bytes[end].toInt() and 0xC0) == 0x80) end--
    return String(bytes, 0, end, Charsets.UTF_8)
}

/** Leave room for the AVRCP protocol header within the L2CAP MTU. */
private const val SESSION_LYRIC_MAX_BYTES = 240

/** Below the shortest transport timeout, so a stalled connection is never mistaken for a bad track. */
private const val SLOW_FAILURE_MS = 8_000L

private fun sameTrack(first: Song?, second: Song?): Boolean = first?.samePlaybackTrack(second) == true
