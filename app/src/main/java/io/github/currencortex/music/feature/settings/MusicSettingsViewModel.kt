package io.github.currencortex.music.feature.settings

import io.github.currencortex.music.core.logging.DiagnosticEvents
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.currencortex.music.AppContainer
import io.github.currencortex.music.core.media.AudioQuality
import io.github.currencortex.music.core.network.*
import io.github.currencortex.music.data.auth.UserDto
import io.github.currencortex.music.data.lx.LxPlatform
import io.github.currencortex.music.data.settings.AudioProvider
import io.github.currencortex.music.data.settings.MusicPlatform
import io.github.currencortex.music.data.song.AudioQualityProbeReport
import io.github.currencortex.music.data.song.MusicSource
import io.github.currencortex.music.data.song.QualityProbeQuotaStatus
import io.github.currencortex.music.data.song.QualityProbeTargetMode
import io.github.currencortex.music.data.song.ServerAudioSource
import io.github.currencortex.music.data.song.ServerAudioSourceOwner
import io.github.currencortex.music.data.song.Song
import io.github.currencortex.music.data.song.eligibleProbeSong
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*

data class NetworkSettingsState(val busy: Boolean = false, val message: String? = null)
data class AudioCacheSettingsState(val busy: Boolean = false, val message: String? = null)
internal data class ServerAudioCatalogState(val server: String, val busy: Boolean = false,
    val sources: List<ServerAudioSource> = emptyList(), val message: String? = null, val needsLogin: Boolean = false)
internal data class AudioQualityProbeUiState(
    val sourceLabel: String = "",
    val targetMode: QualityProbeTargetMode = QualityProbeTargetMode.FIXED,
    val report: AudioQualityProbeReport = AudioQualityProbeReport(),
    val quota: QualityProbeQuotaStatus = QualityProbeQuotaStatus(),
)

class MusicSettingsViewModel(private val container: AppContainer) : ViewModel() {
    val settings = container.musicSettings.state
    val audioOutput = container.audioOutput.state
    val volumeNormalizationRuntime = container.volumeNormalizationRuntime
    val state = MutableStateFlow(NetworkSettingsState())
    val cacheBytes = container.audioCache.bytes
    val cacheState = MutableStateFlow(AudioCacheSettingsState())
    val audioProvider = container.audioSettings.state
    val audioState = MutableStateFlow(NetworkSettingsState())
    internal val serverAudioCatalog = MutableStateFlow<ServerAudioCatalogState?>(null)
    private var serverCatalogJob: Job? = null
    private var catalogOwner: ServerAudioSourceOwner? = null
    private var catalogRevision = -1L
    internal val currentProbeSong: StateFlow<Song?> = container.playbackQueue.state
        .map { eligibleProbeSong(it.current) }
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), eligibleProbeSong(container.playbackQueue.state.value.current))
    internal val qualityProbe = MutableStateFlow(AudioQualityProbeUiState())
    private var qualityProbeJob: Job? = null
    private var qualityProbeTickerJob: Job? = null
    private var qualityProbeOpen = false
    val lxSources = container.lxSources.state
    internal val lxNeedsRecovery = container.lxSources.needsRecovery
    internal fun recoverLxLibrary() = audioEdit("recover LX library", "音源列表已恢复") { container.lxSources.recoverLibrary() }
    internal val lxHealth = container.lxSources.health
    internal val lxResolveTimes = container.lxSources.resolveTimes
    internal suspend fun checkLxSources(platform: LxPlatform) {
        val selected = audioProvider.value.lxSourceId
        lxSources.value.sortedBy { it.id != selected }.forEach {
            container.lxSources.checkAvailability(it.id, platform)
        }
    }
    val serverHealth = container.serverRouter.health
    val automaticServer = container.serverRouter.automatic
    val serverProbeBusy = MutableStateFlow(false)
    fun refreshServers() = viewModelScope.launch {
        if (serverProbeBusy.value) return@launch
        serverProbeBusy.value = true
        try {
            container.ready.await()
            container.serverRouter.refresh(container.musicSettings.snapshot().customServer)
        } catch (cancelled: CancellationException) { throw cancelled
        } catch (e: Exception) {
            DiagnosticEvents.failure("Settings", "refreshServers", e)
            state.value = state.value.copy(message = "线路检测失败，请重试")
        } finally { serverProbeBusy.value = false }
    }
    private fun audioEdit(operation: String, success: String = "音源设置已保存", change: suspend () -> Unit) = viewModelScope.launch {
        if (audioState.value.busy) return@launch
        val previous = container.audioSettings.access().identity
        audioState.value = NetworkSettingsState(busy = true)
        try {
            DiagnosticEvents.track("AudioSettings", operation) {
                change()
                container.audioSources.invalidate()
                val selected = container.audioSettings.access()
                val selectedSourceReady = selected.provider != AudioProvider.LX || container.lxSources.state.value.isNotEmpty()
                if (previous != selected.identity && selectedSourceReady &&
                    container.playerController.state.value.mode == io.github.currencortex.music.core.media.PlayerMode.LOCAL &&
                    container.playbackQueue.state.value.current?.video == false) {
                    val playback = container.playerController.state.value
                    val queue = container.playbackQueue.state.value
                    container.playerController.load(playback.showPause,
                        if (playback.song?.id == queue.current?.id) playback.positionMs else queue.positionMs)
                }
            }
            audioState.value = NetworkSettingsState(message = success)
        } catch (e: CancellationException) { throw e }
        catch (e: ApiException) { audioState.value = NetworkSettingsState(message = e.message) }
        catch (e: io.github.currencortex.music.data.lx.LxSourceException) { audioState.value = NetworkSettingsState(message = e.message) }
        catch (e: IllegalArgumentException) { audioState.value = NetworkSettingsState(message = e.message?.take(160) ?: "设置无效，请检查后重试") }
        catch (_: Exception) { audioState.value = NetworkSettingsState(message = "音源设置保存失败，请重试") }
    }
    fun audioProvider(value: AudioProvider) = audioEdit("audioProvider") { container.audioSettings.select(value) }
    fun lxSmartSwitch(enabled: Boolean) = audioEdit("lxSmartSwitch") { container.audioSettings.setLxSmartSwitch(enabled) }
    fun selectLxSource(id: String) = audioEdit("selectLxSource") { container.audioSettings.selectLxSource(id) }
    fun importLxFile(uri: android.net.Uri) = audioEdit("import LX file", "音源已导入") {
        container.audioSettings.selectLxSource(container.lxSources.importFile(uri).id)
    }
    fun importLxUrl(url: String) = audioEdit("import LX link", "音源已导入") {
        container.audioSettings.selectLxSource(container.lxSources.importUrl(url).id)
    }
    internal fun openServerAudioCatalog() {
        serverCatalogJob?.cancel()
        catalogOwner = null
        serverCatalogJob = viewModelScope.launch {
            val session = container.projectSession()
            val owner = container.serverAudioSourceOwner()
            val revision = container.accountRepository.sessionRevision.value
            val initial = ServerAudioCatalogState(session.server)
            if (owner == null) {
                serverAudioCatalog.value = initial.copy(needsLogin = true, message = "请先登录当前 CurrentMusic 服务器")
                return@launch
            }
            serverAudioCatalog.value = initial.copy(busy = true)
            val result = appResult { container.serverAudioSources.catalog(session) }
            if (!isCurrentCatalogOwner(owner, revision)) {
                val needsLogin = container.serverAudioSourceOwner() == null
                serverAudioCatalog.value = initial.copy(needsLogin = needsLogin, message =
                    if (needsLogin) "请登录当前 CurrentMusic 服务器后重试" else "账号或服务器已变更，请重新加载音源")
                return@launch
            }
            serverAudioCatalog.value = when (result) {
                is AppResult.Success -> {
                    catalogOwner = owner
                    catalogRevision = revision
                    val existing = container.audioSettings.state.value.serverSource
                    if (existing != null) {
                        result.value.firstOrNull { it.id == existing.id }?.let { updated ->
                            appResult {
                                container.audioSettings.updateImportedServerSource(owner, updated) {
                                    isCurrentCatalogOwner(owner, revision)
                                }
                            }
                        }
                    }
                    initial.copy(sources = result.value,
                        message = "当前服务器没有可导入的音源".takeIf { result.value.isEmpty() })
                }
                is AppResult.Failure -> initial.copy(
                    message = if (result.status == 404) "当前服务器暂不支持音源导入" else result.message,
                    needsLogin = result.kind == ErrorKind.Unauthorized,
                )
            }
        }
    }

    internal fun closeServerAudioCatalog() {
        serverCatalogJob?.cancel()
        catalogOwner = null
        serverAudioCatalog.value = null
    }

    private fun activeSourceLabel(): String {
        val current = audioProvider.value
        return when (current.provider) {
            AudioProvider.NETEASE -> AudioProvider.NETEASE.label
            AudioProvider.SERVER -> current.serverSource?.name?.let { "服务器音源 · $it" } ?: AudioProvider.SERVER.label
            AudioProvider.LX -> lxSources.value.firstOrNull { it.id == current.lxSourceId }
                ?.let { "落雪音源 · ${it.name}" } ?: AudioProvider.LX.label
        }
    }

    internal fun openQualityProbe() {
        qualityProbeOpen = true
        val currentIdentity = audioProvider.value.identity
        val currentSong = eligibleProbeSong(container.playbackQueue.state.value.current)
        val quota = container.audioQualityProbe.quotaStatus()
        qualityProbe.update { state ->
            val resetReport = state.report.sourceIdentity.isNotEmpty() && state.report.sourceIdentity != currentIdentity
            val nextMode = if (state.targetMode == QualityProbeTargetMode.CURRENT_SONG && currentSong == null) {
                QualityProbeTargetMode.FIXED
            } else {
                state.targetMode
            }
            state.copy(
                sourceLabel = activeSourceLabel(),
                targetMode = nextMode,
                report = if (resetReport) AudioQualityProbeReport() else state.report,
                quota = quota,
            )
        }
        startQualityProbeTickerIfNeeded()
    }

    internal fun selectQualityProbeMode(mode: QualityProbeTargetMode) {
        if (qualityProbe.value.report.running) return
        if (mode == QualityProbeTargetMode.CURRENT_SONG &&
            eligibleProbeSong(container.playbackQueue.state.value.current) == null) return
        qualityProbe.update { it.copy(targetMode = mode) }
    }

    internal fun startQualityProbe() {
        if (qualityProbeJob?.isActive == true) return
        val song = eligibleProbeSong(container.playbackQueue.state.value.current)
        val mode = if (qualityProbe.value.targetMode == QualityProbeTargetMode.CURRENT_SONG && song == null) {
            QualityProbeTargetMode.FIXED
        } else {
            qualityProbe.value.targetMode
        }
        val label = activeSourceLabel()
        qualityProbe.update { it.copy(sourceLabel = label, targetMode = mode, quota = container.audioQualityProbe.quotaStatus()) }
        qualityProbeJob = viewModelScope.launch {
            try {
                container.audioQualityProbe.run(mode, song) { updated ->
                    qualityProbe.update { state ->
                        state.copy(
                            sourceLabel = updated.sourceLabel.ifBlank { label },
                            report = updated,
                            quota = container.audioQualityProbe.quotaStatus(),
                        )
                    }
                }
            } catch (cancelled: CancellationException) {
                qualityProbe.update { state ->
                    val current = state.report
                    state.copy(
                        report = if (current.running) current.copy(running = false, notice = "已停止检测") else current,
                        quota = container.audioQualityProbe.quotaStatus(),
                    )
                }
                throw cancelled
            } finally {
                qualityProbe.update { it.copy(quota = container.audioQualityProbe.quotaStatus()) }
                startQualityProbeTickerIfNeeded()
            }
        }
    }

    internal fun stopQualityProbe() {
        qualityProbeJob?.cancel()
        qualityProbeJob = null
        qualityProbe.update { state ->
            val current = state.report
            state.copy(
                report = if (current.running) current.copy(running = false, notice = "已停止检测") else current,
                quota = container.audioQualityProbe.quotaStatus(),
            )
        }
        startQualityProbeTickerIfNeeded()
    }

    internal fun closeQualityProbe() {
        qualityProbeOpen = false
        qualityProbeJob?.cancel()
        qualityProbeJob = null
        qualityProbeTickerJob?.cancel()
        qualityProbeTickerJob = null
        qualityProbe.update { state ->
            val current = state.report
            state.copy(
                report = if (current.running) current.copy(running = false) else current,
                quota = container.audioQualityProbe.quotaStatus(),
            )
        }
    }

    private fun startQualityProbeTickerIfNeeded() {
        qualityProbeTickerJob?.cancel()
        if (!qualityProbeOpen) return
        val currentQuota = container.audioQualityProbe.quotaStatus()
        if (currentQuota.canStart) return
        qualityProbeTickerJob = viewModelScope.launch {
            while (qualityProbeOpen) {
                val next = container.audioQualityProbe.quotaStatus()
                qualityProbe.update { it.copy(quota = next) }
                if (next.canStart) break
                delay(1_000L)
            }
        }
    }

    internal fun importServerAudioSource(source: ServerAudioSource) {
        val owner = catalogOwner ?: return
        val revision = catalogRevision
        if (audioState.value.busy || source !in serverAudioCatalog.value?.sources.orEmpty()) return
        closeServerAudioCatalog()
        audioEdit("import server source", "音源已导入并启用") {
            container.audioSettings.importServerSource(owner, source) { isCurrentCatalogOwner(owner, revision) }
        }
    }

    private fun isCurrentCatalogOwner(owner: ServerAudioSourceOwner, revision: Long): Boolean =
        owner == container.serverAudioSourceOwner() && revision == container.accountRepository.sessionRevision.value

    internal fun removeServerAudioSource() = audioEdit("remove server source", "音源已移除") { container.audioSettings.removeServerSource() }

    fun removeLxSource(id: String) = audioEdit("removeLxSource") {
        if (container.audioSettings.access().lxSourceId == id) {
            container.audioSettings.selectLxSource("")
        }
        container.lxSources.remove(id)
    }
    fun refreshCache() = viewModelScope.launch(Dispatchers.IO) {
        runCatching { container.audioCache.refreshUsage() }.onFailure {
            cacheState.value = AudioCacheSettingsState(message = "歌曲缓存暂不可用")
        }
    }
    private fun saveSetting(operation: String, failureMessage: String, change: suspend () -> Unit) = viewModelScope.launch {
        try { change() }
        catch (e: CancellationException) { throw e }
        catch (e: Exception) {
            DiagnosticEvents.failure("Settings", operation, e)
            container.errorNotices.show(failureMessage)
        }
    }
    fun preload(value: Boolean) = viewModelScope.launch { container.musicSettings.setPreload(value) }
    fun listeningSource(value: io.github.currencortex.music.data.settings.ListeningSource) = saveSetting("listeningSource", "听歌足迹数据来源保存失败，请重试") {
        container.musicSettings.setListeningSource(value)
    }
    fun bluetoothLyrics(value: Boolean) = saveSetting("bluetoothLyrics", "蓝牙歌词设置保存失败，请重试") {
        container.musicSettings.setBluetoothLyrics(value)
    }
    fun lyriconStatusBar(value: Boolean) = saveSetting("lyriconStatusBar", "词幕歌词设置保存失败，请重试") {
        container.musicSettings.setLyriconStatusBar(value)
    }
    fun downloadLyricsFile(value: Boolean) = saveSetting("downloadLyricsFile", "下载文件设置保存失败，请重试") {
        container.musicSettings.setDownloadLyricsFile(value)
    }
    fun downloadCoverFile(value: Boolean) = saveSetting("downloadCoverFile", "下载文件设置保存失败，请重试") {
        container.musicSettings.setDownloadCoverFile(value)
    }
    fun mvMobileQuality(value: Int) = saveSetting("mvQuality", "MV 画质设置保存失败，请重试") { container.musicSettings.setMvMobileQuality(value) }
    fun mvWirelessQuality(value: Int) = saveSetting("mvQuality", "MV 画质设置保存失败，请重试") { container.musicSettings.setMvWirelessQuality(value) }
    fun openCopiedSongLinks(value: Boolean) = saveSetting("openCopiedSongLinks", "剪贴板设置保存失败，请重试") {
        container.musicSettings.setOpenCopiedSongLinks(value)
    }
    fun volumeNormalizationEnabled(value: Boolean) = saveSetting("volumeNormalizationEnabled", "音量均衡设置保存失败，请重试") {
        container.musicSettings.setVolumeNormalizationEnabled(value)
    }
    fun volumeNormalizationTarget(value: io.github.currencortex.music.data.settings.VolumeNormalizationTarget) = saveSetting("volumeNormalizationTarget", "音量均衡目标响度保存失败，请重试") {
        container.musicSettings.setVolumeNormalizationTarget(value)
    }
    fun volumeNormalizationAdaptive(value: Boolean) = saveSetting("volumeNormalizationAdaptive", "自适应响度设置保存失败，请重试") {
        container.musicSettings.setVolumeNormalizationAdaptive(value)
    }
    fun volumeNormalizationAlbumGain(value: Boolean) = saveSetting("volumeNormalizationAlbumGain", "专辑响度设置保存失败，请重试") {
        container.musicSettings.setVolumeNormalizationAlbumGain(value)
    }
    fun notificationFavoriteMode(value: io.github.currencortex.music.data.settings.NotificationFavoriteMode) = saveSetting("notificationFavoriteMode", "通知栏收藏设置保存失败，请重试") {
        container.musicSettings.setNotificationFavoriteMode(value)
    }
    fun notificationPlayerStyle(value: io.github.currencortex.music.data.settings.NotificationPlayerStyle) = saveSetting("notificationPlayerStyle", "通知栏样式设置保存失败，请重试") {
        container.musicSettings.setNotificationPlayerStyle(value)
    }
    fun lyricsSource(value: io.github.currencortex.music.data.settings.LyricsSource) = saveSetting("lyricsSource", "歌词来源保存失败，请重试") {
        container.musicSettings.setLyricsSource(value)
    }
    fun lyricsStyle(value: io.github.currencortex.music.data.settings.LyricsStyle) = saveSetting("lyricsStyle", "歌词样式保存失败，请重试") {
        container.musicSettings.editLyricsDisplay { it.copy(style = value) }
    }
    fun lyricsDisplay(transform: (io.github.currencortex.music.data.settings.LyricsDisplayOptions) -> io.github.currencortex.music.data.settings.LyricsDisplayOptions) = saveSetting("lyricsDisplay", "歌词效果保存失败，请重试") {
        container.musicSettings.editLyricsDisplay(transform)
    }
    fun lyricsFontSize(value: Float) = saveSetting("lyricsFontSize", "歌词字号保存失败，请重试") {
        container.musicSettings.setLyricsFontSize(value)
    }
    fun preloadMetered(value: Boolean) = viewModelScope.launch { container.musicSettings.setPreloadMetered(value) }
    fun clearCache() = viewModelScope.launch {
        if (cacheState.value.busy) return@launch
        cacheState.value = AudioCacheSettingsState(busy = true)
        try {
            container.audioSources.invalidate()
            container.audioCache.clear()
            cacheState.value = AudioCacheSettingsState(message = "歌曲缓存已清理")
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) {
            DiagnosticEvents.failure("Settings", "clearCache", e)
            cacheState.value = AudioCacheSettingsState(message = "缓存清理失败，请重试") }
    }
    fun server(value: String) = selectServer(CurrentMusicServer.CUSTOM, value)
    fun selectServer(mode: CurrentMusicServer, custom: String = "") = viewModelScope.launch {
        if (state.value.busy) return@launch
        state.value = NetworkSettingsState(busy = true)
        try {
            container.ready.await()
            val previous = container.musicSettings.snapshot()
            // Presets share an account. Keep its logical server stable when changing only transport.
            val normalized = if (mode == CurrentMusicServer.CUSTOM) ServerUrl.normalize(custom)
                else previous.server.takeIf(CurrentMusicServer::builtIn) ?: mode.url ?: io.github.currencortex.music.core.config.ServerDefaults.URL
            val changedAccountServer = normalized != container.accountRepository.server
            if (changedAccountServer) {
                container.playerController.clear()
                container.database.music().clearLyrics()
                container.authRepository.resetServer(normalized)
            }
            container.musicSettings.setServerSelection(mode, normalized)
            container.serverRouter.configure(mode, normalized)
            container.accountRepository.server = normalized
            state.value = NetworkSettingsState(message = if (changedAccountServer)
                "服务器已更新，请在新服务器重新登录" else "服务器线路已更新")
            if (mode == CurrentMusicServer.AUTO || mode == CurrentMusicServer.CUSTOM) refreshServers()
        } catch (cancelled: CancellationException) { throw cancelled
        } catch (failure: IllegalArgumentException) {
            state.value = NetworkSettingsState(message = failure.message)
        } catch (e: Exception) {
            DiagnosticEvents.failure("Settings", "selectServer", e)
            state.value = NetworkSettingsState(message = "服务器设置保存失败，请重试")
        }
    }
    fun test() = viewModelScope.launch {
        if (state.value.busy) return@launch
        state.value = NetworkSettingsState(busy = true)
        val result = appResult { container.apiClient.get<UserDto>("auth/me", authenticated = true) }
        state.value = NetworkSettingsState(message = when (result) {
            is AppResult.Success -> "连接成功"
            is AppResult.Failure -> if (result.kind == ErrorKind.Unauthorized) "服务器可达，请登录" else result.kind.message
        })
    }
    fun mobileQuality(value: AudioQuality) = viewModelScope.launch {
        val platform = settings.value.musicPlatform
        container.musicSettings.setMobileQuality(value, qq = platform == MusicPlatform.QQ_MUSIC,
            kugou = platform == MusicPlatform.KUGOU, qishui = platform == MusicPlatform.QISHUI,
            bilibili = platform == MusicPlatform.BILIBILI)
    }
    fun wirelessQuality(value: AudioQuality) = viewModelScope.launch {
        val platform = settings.value.musicPlatform
        container.musicSettings.setWirelessQuality(value, qq = platform == MusicPlatform.QQ_MUSIC,
            kugou = platform == MusicPlatform.KUGOU, qishui = platform == MusicPlatform.QISHUI,
            bilibili = platform == MusicPlatform.BILIBILI)
    }
    fun downloadQuality(value: AudioQuality) = viewModelScope.launch {
        val platform = settings.value.musicPlatform
        container.musicSettings.setDownloadQuality(value, qq = platform == MusicPlatform.QQ_MUSIC,
            kugou = platform == MusicPlatform.KUGOU, qishui = platform == MusicPlatform.QISHUI)
    }
    fun restore(value: Boolean) = viewModelScope.launch { container.musicSettings.setRestore(value) }
    fun autoplayOnLaunch(value: Boolean) = viewModelScope.launch { container.musicSettings.setAutoplayOnLaunch(value) }
    fun autoSkipShortOrFailed(value: Boolean) = viewModelScope.launch { container.musicSettings.setAutoSkipShortOrFailed(value) }
    fun concurrentPlayback(value: Boolean) = viewModelScope.launch { container.musicSettings.setConcurrentPlayback(value) }
    fun playerKeepScreenOn(value: Boolean) = viewModelScope.launch { container.musicSettings.setPlayerKeepScreenOn(value) }
    fun transition(value: io.github.currencortex.music.data.settings.MusicTransitionMode) = viewModelScope.launch { container.musicSettings.setTransitionMode(value) }
    fun crossfadeSeconds(value: Int) = viewModelScope.launch { container.musicSettings.setCrossfadeSeconds(value) }
}
