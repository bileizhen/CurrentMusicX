package io.github.currencortex.music.core.media

import io.github.currencortex.music.AppContainer
import io.github.currencortex.music.core.network.ApiException
import io.github.currencortex.music.core.network.AppResult
import io.github.currencortex.music.core.network.ErrorKind
import io.github.currencortex.music.core.network.appResult
import io.github.currencortex.music.data.settings.NotificationFavoriteMode
import io.github.currencortex.music.data.song.MusicSource
import io.github.currencortex.music.data.song.NeteaseSongActionsRepository
import io.github.currencortex.music.data.song.Song
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal enum class NotificationFavoriteTarget {
    UNSUPPORTED,
    CURRENT_MUSIC,
    NETEASE,
    QQ_MUSIC,
    KUGOU,
    QISHUI,
    NAVIDROME,
    EMBY,
}

internal data class NotificationFavoriteState(
    val songKey: String? = null,
    val target: NotificationFavoriteTarget = NotificationFavoriteTarget.UNSUPPORTED,
    val liked: Boolean = false,
    val busy: Boolean = false,
) {
    val supported: Boolean get() = target != NotificationFavoriteTarget.UNSUPPORTED
}

internal fun resolveNotificationFavoriteTarget(
    song: Song?,
    mode: NotificationFavoriteMode,
    neteaseAvailable: Boolean,
    hasCurrentMusicAccount: Boolean,
): NotificationFavoriteTarget {
    if (song == null || song.video || song.musicSource == MusicSource.LOCAL) {
        return NotificationFavoriteTarget.UNSUPPORTED
    }
    return when (mode) {
        NotificationFavoriteMode.APP_ONLY -> when (song.musicSource) {
            MusicSource.NETEASE -> NotificationFavoriteTarget.CURRENT_MUSIC
            MusicSource.BILIBILI -> NotificationFavoriteTarget.UNSUPPORTED
            MusicSource.QQ_MUSIC, MusicSource.KUGOU, MusicSource.QISHUI, MusicSource.NAVIDROME, MusicSource.EMBY -> NotificationFavoriteTarget.UNSUPPORTED
            else -> if (hasCurrentMusicAccount) NotificationFavoriteTarget.CURRENT_MUSIC else NotificationFavoriteTarget.UNSUPPORTED
        }
        NotificationFavoriteMode.SYNC_PLATFORM -> when (song.musicSource) {
            MusicSource.NETEASE -> when {
                neteaseAvailable -> NotificationFavoriteTarget.NETEASE
                hasCurrentMusicAccount -> NotificationFavoriteTarget.CURRENT_MUSIC
                else -> NotificationFavoriteTarget.NETEASE
            }
            MusicSource.QQ_MUSIC -> NotificationFavoriteTarget.QQ_MUSIC
            MusicSource.KUGOU -> NotificationFavoriteTarget.KUGOU
            MusicSource.QISHUI -> NotificationFavoriteTarget.QISHUI
            MusicSource.NAVIDROME -> NotificationFavoriteTarget.NAVIDROME
            MusicSource.EMBY -> NotificationFavoriteTarget.EMBY
            MusicSource.BILIBILI -> NotificationFavoriteTarget.UNSUPPORTED
            else -> if (hasCurrentMusicAccount) NotificationFavoriteTarget.CURRENT_MUSIC else NotificationFavoriteTarget.UNSUPPORTED
        }
    }
}

internal fun notificationSongKey(song: Song?): String? = song?.let {
    "${it.musicSource.name}:${it.id}:${it.privateIdentity.orEmpty()}:${it.video}"
}

internal fun notificationFavoriteRefreshKey(
    songKey: String?,
    target: NotificationFavoriteTarget,
    accountSessionRevision: Long,
    neteaseRevision: Long,
    qqAudioIdentity: String,
    kugouAudioIdentity: String,
    qishuiAudioIdentity: String,
    embyRevision: String,
): String? {
    if (songKey == null || target == NotificationFavoriteTarget.UNSUPPORTED || target == NotificationFavoriteTarget.NAVIDROME) {
        return null
    }
    return buildString {
        append(songKey)
        append('|').append(target.name)
        append('|').append(accountSessionRevision)
        append('|').append(neteaseRevision)
        append('|').append(qqAudioIdentity)
        append('|').append(kugouAudioIdentity)
        append('|').append(qishuiAudioIdentity)
        append('|').append(embyRevision)
    }
}

/**
 * Keeps the media notification's favorite button synchronized with the active track,
 * user-selected favorite sync mode, and platform/app repositories.
 */
internal class NotificationFavoriteController(
    private val container: AppContainer,
    private val scope: CoroutineScope,
    private val onStateChanged: (NotificationFavoriteState) -> Unit,
) {
    private val _state = MutableStateFlow(NotificationFavoriteState())
    val state: StateFlow<NotificationFavoriteState> = _state.asStateFlow()

    private data class PendingOverride(
        val songKey: String,
        val target: NotificationFavoriteTarget,
        val liked: Boolean,
    )

    private val toggleMutex = Mutex()
    private var pendingOverride: PendingOverride? = null
    private var refreshJob: Job? = null
    private var lastRefreshedKey: String? = null

    private data class ObservedFavorite(
        val state: NotificationFavoriteState,
        val refreshKey: String?,
    )

    init {
        scope.launch {
            combine(
                container.playbackQueue.state.map { it.current }.distinctUntilChanged(),
                container.musicSettings.state.map { it.notificationFavoriteMode }.distinctUntilChanged(),
                container.primaryLibrary.likesUseNetease,
                container.accountRepository.sessionRevision,
                container.neteaseSessions.state.map { it.revision }.distinctUntilChanged(),
                container.neteaseSongActions.likedState,
                container.neteaseSongActions.revision,
                container.libraryRepository.statuses,
                container.libraryRepository.revision,
                container.qqMusic.likedState,
                container.qqMusic.state,
                container.kugou.likedState,
                container.kugou.state,
                container.qishui.likedState,
                container.qishui.state,
                container.navidrome.likes,
                container.navidrome.state.map { it.revision }.distinctUntilChanged(),
                container.emby.likes,
                container.emby.state.map { it.revision }.distinctUntilChanged(),
            ) {
                val snapshot = buildCurrentState()
                ObservedFavorite(snapshot, buildRefreshKey(snapshot))
            }.distinctUntilChanged().collect { (snapshot, refreshKey) ->
                publish(snapshot)
                maybeRefreshAuthoritative(snapshot, refreshKey)
            }
        }
    }

    private fun isNeteaseAvailable(): Boolean {
        val local = container.neteaseSessions.state.value
        return container.primaryLibrary.likesUseNetease.value ||
            (container.nativeNetease != null && local.loggedIn && !local.stale)
    }

    private fun buildCurrentState(): NotificationFavoriteState {
        val song = container.playbackQueue.state.value.current
        val mode = container.musicSettings.state.value.notificationFavoriteMode
        val target = resolveNotificationFavoriteTarget(
            song = song,
            mode = mode,
            neteaseAvailable = isNeteaseAvailable(),
            hasCurrentMusicAccount = container.libraryRepository.hasCurrentMusicAccount,
        )
        val key = notificationSongKey(song)
        val pending = pendingOverride?.takeIf { it.songKey == key && it.target == target }
        val liked = pending?.liked ?: readCachedLiked(song, target)
        return NotificationFavoriteState(
            songKey = key,
            target = target,
            liked = liked,
            busy = pending != null,
        )
    }

    private fun readCachedLiked(song: Song?, target: NotificationFavoriteTarget): Boolean {
        if (song == null) return false
        return when (target) {
            NotificationFavoriteTarget.UNSUPPORTED -> false
            NotificationFavoriteTarget.CURRENT_MUSIC -> container.libraryRepository.statuses.value[song.id]?.liked == true
            NotificationFavoriteTarget.NETEASE ->
                NeteaseSongActionsRepository.songId(song)?.let { it in container.neteaseSongActions.likedState.value } == true
            NotificationFavoriteTarget.QQ_MUSIC -> song.id in container.qqMusic.likedState.value
            NotificationFavoriteTarget.KUGOU -> song.id in container.kugou.likedState.value
            NotificationFavoriteTarget.QISHUI -> song.id in container.qishui.likedState.value
            NotificationFavoriteTarget.NAVIDROME -> container.navidrome.likes.value[song.id] == true
            NotificationFavoriteTarget.EMBY -> container.emby.likes.value[song.id] == true
        }
    }

    private fun publish(next: NotificationFavoriteState) {
        if (_state.value != next) {
            _state.value = next
            onStateChanged(next)
        }
    }

    private fun buildRefreshKey(snapshot: NotificationFavoriteState): String? =
        notificationFavoriteRefreshKey(
            songKey = snapshot.songKey,
            target = snapshot.target,
            accountSessionRevision = container.accountRepository.sessionRevision.value,
            neteaseRevision = container.neteaseSessions.state.value.revision,
            qqAudioIdentity = container.qqMusic.audioIdentity,
            kugouAudioIdentity = container.kugou.audioIdentity,
            qishuiAudioIdentity = container.qishui.audioIdentity,
            embyRevision = container.emby.state.value.revision,
        )

    private fun maybeRefreshAuthoritative(snapshot: NotificationFavoriteState, refreshKey: String?) {
        val song = container.playbackQueue.state.value.current ?: run {
            lastRefreshedKey = null
            refreshJob?.cancel()
            return
        }
        val target = snapshot.target
        if (refreshKey == null) {
            lastRefreshedKey = null
            refreshJob?.cancel()
            return
        }
        if (refreshKey == lastRefreshedKey) return
        lastRefreshedKey = refreshKey
        refreshJob?.cancel()
        refreshJob = scope.launch {
            try {
                when (target) {
                    NotificationFavoriteTarget.NETEASE -> {
                        val id = NeteaseSongActionsRepository.songId(song) ?: return@launch
                        appResult { container.neteaseSongActions.isLiked(id) }
                    }
                    NotificationFavoriteTarget.CURRENT_MUSIC -> {
                        if (container.libraryRepository.hasCurrentMusicAccount) {
                            appResult { container.libraryRepository.refreshStatus(listOf(song.id)) }
                        }
                    }
                    NotificationFavoriteTarget.QQ_MUSIC -> {
                        appResult { container.qqMusic.refreshLiked(song) }
                    }
                    NotificationFavoriteTarget.KUGOU -> {
                        appResult { container.kugou.refreshLiked(song) }
                    }
                    NotificationFavoriteTarget.QISHUI -> {
                        appResult { container.qishui.refreshLiked(song) }
                    }
                    NotificationFavoriteTarget.EMBY -> {
                        if (song.id !in container.emby.likes.value) {
                            appResult { container.emby.detail(song) }
                        }
                    }
                    NotificationFavoriteTarget.NAVIDROME, NotificationFavoriteTarget.UNSUPPORTED -> Unit
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            }
            publish(buildCurrentState())
        }
    }

    suspend fun toggleCurrent(): Boolean = toggleMutex.withLock {
        val song = container.playbackQueue.state.value.current ?: return@withLock false
        val mode = container.musicSettings.state.value.notificationFavoriteMode
        val target = resolveNotificationFavoriteTarget(
            song = song,
            mode = mode,
            neteaseAvailable = isNeteaseAvailable(),
            hasCurrentMusicAccount = container.libraryRepository.hasCurrentMusicAccount,
        )
        if (target == NotificationFavoriteTarget.UNSUPPORTED) return@withLock false
        val songKey = notificationSongKey(song) ?: return@withLock false

        if (target == NotificationFavoriteTarget.CURRENT_MUSIC && !container.libraryRepository.hasCurrentMusicAccount) {
            container.errorNotices.show("请先登录 CurrentMusic 账号，或在播放设置中切换为同步到对应音乐平台")
            return@withLock false
        }

        // Wait for an in-flight track status lookup so a stale cached false doesn't misread an existing like.
        refreshJob?.takeIf { it.isActive }?.join()
        if (notificationSongKey(container.playbackQueue.state.value.current) != songKey) return@withLock false

        val currentLiked = readCachedLiked(song, target)
        val desired = !currentLiked
        pendingOverride = PendingOverride(songKey, target, desired)
        publish(buildCurrentState())

        val expectedSession = container.musicSession()
        val expectedQq = container.qqMusic.audioIdentity
        val expectedKugou = container.kugou.audioIdentity
        val expectedQishui = container.qishui.audioIdentity
        val expectedNav = container.navidrome.session()
        val expectedEmby = container.emby.session()

        val result = try {
            appResult {
                when (target) {
                    NotificationFavoriteTarget.NETEASE -> {
                        if (expectedSession != container.musicSession()) throw ApiException(ErrorKind.Unauthorized)
                        val id = NeteaseSongActionsRepository.songId(song) ?: throw ApiException(ErrorKind.NotFound)
                        val uid = container.neteaseSongActions.boundUid(expectedSession)
                        container.neteaseSongActions.setLiked(id, desired, expectedSession, song, expectedUid = uid)
                        container.libraryRepository.invalidate()
                        container.aggregateSync.mirrorFavoriteAsync(song, desired, origin = "direct")
                    }
                    NotificationFavoriteTarget.CURRENT_MUSIC -> {
                        if (expectedSession != container.musicSession()) throw ApiException(ErrorKind.Unauthorized)
                        when (val saved = container.libraryRepository.setLiked(song, desired, expectedSession)) {
                            is AppResult.Success -> container.libraryRepository.invalidate()
                            is AppResult.Failure -> throw ApiException(saved.kind)
                        }
                    }
                    NotificationFavoriteTarget.QQ_MUSIC -> {
                        if (expectedQq != container.qqMusic.audioIdentity) throw ApiException(ErrorKind.Unauthorized)
                        container.qqMusic.setLiked(song, desired)
                        container.aggregateSync.mirrorFavoriteAsync(song, desired, origin = "direct")
                    }
                    NotificationFavoriteTarget.KUGOU -> {
                        if (expectedKugou != container.kugou.audioIdentity) throw ApiException(ErrorKind.Unauthorized)
                        container.kugou.setLiked(song, desired)
                        container.aggregateSync.mirrorFavoriteAsync(song, desired, origin = "direct")
                    }
                    NotificationFavoriteTarget.QISHUI -> {
                        if (expectedQishui != container.qishui.audioIdentity) throw ApiException(ErrorKind.Unauthorized)
                        container.qishui.setLiked(song, desired)
                        container.aggregateSync.mirrorFavoriteAsync(song, desired, origin = "direct")
                    }
                    NotificationFavoriteTarget.NAVIDROME -> {
                        if (expectedNav != container.navidrome.session()) throw ApiException(ErrorKind.Unauthorized)
                        container.navidrome.setLiked(song, desired)
                    }
                    NotificationFavoriteTarget.EMBY -> {
                        if (expectedEmby != container.emby.session()) throw ApiException(ErrorKind.Unauthorized)
                        container.emby.setLiked(song, desired)
                    }
                    NotificationFavoriteTarget.UNSUPPORTED -> Unit
                }
            }
        } finally {
            pendingOverride = null
            publish(buildCurrentState())
        }

        when (result) {
            is AppResult.Success -> true
            is AppResult.Failure -> {
                container.logger.warn("Notification", "Favorite toggle failed (${target.name}): ${result.kind}")
                container.errorNotices.show(result.message.ifBlank { if (desired) "收藏失败，请重试" else "取消收藏失败，请重试" })
                false
            }
        }
    }
}
