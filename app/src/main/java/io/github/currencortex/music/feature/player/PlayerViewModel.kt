package io.github.currencortex.music.feature.player

import androidx.compose.foundation.text.input.TextFieldState
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.currencortex.music.AppContainer
import io.github.currencortex.music.feature.lyrics.model.LyricsDocument
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import io.github.currencortex.music.core.media.PlayerMode
import io.github.currencortex.music.core.media.PlaybackMode
import io.github.currencortex.music.core.media.PlaybackNetworkKind
import io.github.currencortex.music.core.media.QueueSnapshot
import io.github.currencortex.music.core.network.*
import io.github.currencortex.music.data.song.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

typealias LyricsUiState = io.github.currencortex.music.feature.lyrics.data.PlaybackLyricsState

data class NavigationPlayback(val mode: PlayerMode, val error: String?)
data class PlayerSongActions(val songId: Long? = null, val likeCount: Long? = null, val likeCountLabel: String? = null,
    val commentCount: Long? = null,
    val liked: Boolean? = null, val liking: Boolean = false, val error: String? = null)
data class PlayerLikePreview(val song: Song, val liked: Boolean)
data class PlayerComments(val songId: Long? = null, val total: Long? = null, val hot: List<NeteaseComment> = emptyList(),
    val latest: List<NeteaseComment> = emptyList(), val more: Boolean = false, val nextOffset: Int = 0,
    val loading: Boolean = false, val error: String? = null, val enhanced: Boolean? = null,
    val sort: CommentSort = CommentSort.RECOMMENDED, val nextPage: Int = 1, val cursor: String? = null,
    val previewNotice: String? = null, val meUid: Long = 0, val replies: Map<String, CommentReplies> = emptyMap(),
    val busy: Set<String> = emptySet(), val actionError: String? = null, val retryMore: Boolean = false)
data class CommentReplies(val comments: List<NeteaseComment> = emptyList(), val total: Long = 0,
    val cursor: String? = null, val more: Boolean = false, val loading: Boolean = false, val error: String? = null,
    val nextPage: Int = 1)
data class PlayerCommentComposer(val input: TextFieldState = TextFieldState(), val replyTo: NeteaseComment? = null,
    val sending: Boolean = false, val error: String? = null, val message: String? = null) {
    val draft: String get() = input.text.toString()
}
class PlayerViewModel(internal val container: AppContainer) : ViewModel() {
    val player = container.playerController
    val sleepTimer = container.sleepTimer
    val state = player.state
    val queue = player.queue.state
    val together = container.listenTogether
    suspend fun queuePlaylists() = container.neteaseLibrary.playlists(fresh = true).filter { it.nativeOwned }
    suspend fun collectQueue(playlistId: Long, songs: List<Song>) = container.neteaseLibrary.addAll(playlistId, songs)
    // The navigation host needs only low-frequency state, never the playback position.
    val navigation = state.map { NavigationPlayback(it.mode, it.error) }.distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), NavigationPlayback(state.value.mode, state.value.error))
    val currentSong = queue.map { it.current }.distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), queue.value.current)
    val settings = container.musicSettings.state
    val ai = PlayerAiController(io.github.currencortex.music.data.profile.PlayerAiRepository(session = { container.projectSession() },
        routeServer = container.serverRouter::resolve), viewModelScope) { container.projectSession() }
    fun openAi() { queue.value.current?.let(ai::open) }
    fun playAiCard(card: io.github.currencortex.music.data.profile.PostAttachment) {
        val song = Song(card.id, card.name, card.sub, cover = card.pic)
        if (player.external != null) player.external?.request(song) else player.playList(listOf(song), 0)
    }
    val libraryStatuses = container.libraryRepository.statuses
    val usesNeteaseLibrary = container.primaryLibrary.likesUseNetease
    val lyrics = container.playbackLyrics.state
    private val _actions = MutableStateFlow(PlayerSongActions())
    val actions = _actions.asStateFlow()
    private val _comments = MutableStateFlow(PlayerComments())
    val comments = _comments.asStateFlow()
    val commentComposer = MutableStateFlow(PlayerCommentComposer())
    private val _heartLoading = MutableStateFlow(false)
    val heartLoading = _heartLoading.asStateFlow()
    private val _likePreview = MutableStateFlow<PlayerLikePreview?>(null)
    val likePreview = _likePreview.asStateFlow()
    private class LikeWrite(val song: Song, val owner: List<Any?>, val session: RequestSession,
        var confirmed: Boolean, var desired: Boolean) {
        var revision = 0L
    }
    private var likeWrite: LikeWrite? = null
    private val likeMutex = Mutex()
    private var actionsOwner: List<Any?>? = null
    private fun likeOwner(): List<Any?> = listOf(queue.value.current?.id, queue.value.current?.musicSource,
        queue.value.current?.privateIdentity, container.musicSession(),
        container.emby.state.value.revision.takeIf { queue.value.current?.emby != null },
        usesNeteaseLibrary.value, container.primaryLibrary.identity.value.second,
        container.qqMusic.audioIdentity.takeIf { queue.value.current?.musicSource == MusicSource.QQ_MUSIC },
        container.kugou.audioIdentity.takeIf { queue.value.current?.musicSource == MusicSource.KUGOU },
        container.qishui.audioIdentity.takeIf { queue.value.current?.musicSource == MusicSource.QISHUI },
        container.biliSession.revision.value.takeIf { queue.value.current?.musicSource == MusicSource.BILIBILI })
    private fun heartAccountIdentity(): HeartAccountIdentity {
        val local = container.nativeNetease?.sessions?.state?.value
        val localLoggedIn = local?.loggedIn == true
        val localStale = local != null && local.loggedIn && local.stale
        val baseSession = container.musicSession()
        val session = RequestSession(baseSession.server, baseSession.token, local?.revision)
        val cloudBinding = if (localLoggedIn) null else container.bindingRepository.state.value?.let {
            HeartCloudBinding(it.profile?.uid, it.bound, it.stale)
        }
        val bindingRevision = if (localLoggedIn) 0L else container.bindingRepository.sessionRevision.value
        return HeartAccountIdentity(
            session = session,
            localNeteaseLoggedIn = localLoggedIn,
            localNeteaseStale = localStale,
            cloudBinding = cloudBinding,
            bindingRevision = bindingRevision,
        )
    }
    private fun heartAccountIdentityFlow(): Flow<HeartAccountIdentity> = combine(
        container.accountRepository.sessionRevision,
        settings.map { it.server }.distinctUntilChanged(),
        container.neteaseSessions.state.map { Triple(it.revision, it.loggedIn, it.stale) }.distinctUntilChanged(),
        container.bindingRepository.state.map { state ->
            state?.let { HeartCloudBinding(it.profile?.uid, it.bound, it.stale) }
        }.distinctUntilChanged(),
        container.bindingRepository.sessionRevision,
    ) { _, _, _, _, _ -> heartAccountIdentity() }.distinctUntilChanged()
    private var commentsJob: Job? = null
    private var commentSendJob: Job? = null
    private var commentsEpoch = 0L
    private var commentsOwner: Triple<Long?, MusicSource?, RequestSession>? = null
    private var heartStartJob: Job? = null
    private var heartStartRevision = 0L
    private val heartMutex = Mutex()
    private val netease = container.neteaseSongActions
    private val songComments = SongCommentsRepository(container.apiClient) { container.musicSession() }
    private val commentOperations = mutableListOf<Job>()
    init {
        viewModelScope.launch { container.accountRepository.sessionRevision.drop(1).collect { ai.close() } }
        viewModelScope.launch { settings.map { it.server }.distinctUntilChanged().drop(1).collect { ai.close() } }
        viewModelScope.launch {
            combine(queue.map { if (it.current?.privateLibrary == true || it.current?.musicSource in setOf(
                    MusicSource.QQ_MUSIC, MusicSource.KUGOU, MusicSource.QISHUI, MusicSource.BILIBILI)) it.current?.id
                else NeteaseSongActionsRepository.songId(it.current) }.distinctUntilChanged(),
                container.accountRepository.sessionRevision, container.musicSettings.state.map { it.server }.distinctUntilChanged(),
                netease.revision, container.libraryRepository.revision, container.primaryLibrary.identity,
                container.navidrome.likes.map { if (queue.value.current?.musicSource == MusicSource.NAVIDROME) it else emptyMap() }.distinctUntilChanged(),
                container.navidrome.state.map { if (queue.value.current?.musicSource == MusicSource.NAVIDROME) it.revision else "" }.distinctUntilChanged(),
                container.emby.likes, container.emby.state.map { it.revision }.distinctUntilChanged(),
                container.neteaseSessions.state.map { it.revision }.distinctUntilChanged(),
                container.qqMusic.state, container.qqMusic.likedState,
                container.kugou.state, container.kugou.likedState,
                container.qishui.state, container.qishui.likedState, container.biliSession.revision) { values ->
                    values.first() as Long? to values.drop(1)
                }.collectLatest { (id, _) ->
                val source = queue.value.current?.musicSource
                val session = when (source) {
                    MusicSource.QISHUI -> container.qishui.session()
                    MusicSource.BILIBILI -> RequestSession("https://api.bilibili.com/", null, container.biliSession.revision.value)
                    else -> container.musicSession()
                }
                val owner = Triple(id, source, session)
                if (owner != commentsOwner) {
                    commentsOwner = owner; commentsEpoch++
                    commentsJob?.cancel(); commentSendJob?.cancel()
                    commentOperations.forEach(Job::cancel); commentOperations.clear()
                    _comments.value = PlayerComments(songId = id,
                        sort = if (source == MusicSource.QISHUI || source == MusicSource.BILIBILI) CommentSort.HOT else CommentSort.RECOMMENDED)
                    commentComposer.value = PlayerCommentComposer()
                }
                val nextOwner = likeOwner()
                if (actionsOwner != nextOwner) {
                    _actions.value = PlayerSongActions(songId = id)
                    if (likeWrite?.owner != nextOwner) _likePreview.value = null
                }
                actionsOwner = nextOwner
                if (id == null) return@collectLatest
                if (source == MusicSource.BILIBILI) {
                    val song = queue.value.current ?: return@collectLatest
                    val revision = container.biliSession.revision.value
                    val stats = async(Dispatchers.IO) {
                        song.externalIds.bilibiliBvid?.let { io.github.currencortex.music.core.alt.BiliPlayback.stats(it, container.biliSession.cookieHeader()) }
                    }
                    appResult { container.bilibili.refreshVideo(song, revision) }
                    val counts = stats.await()
                    if (nextOwner == likeOwner() && counts != null) {
                        _actions.update { it.copy(commentCount = counts.reply, likeCount = counts.like) }
                    }
                    return@collectLatest
                }
                if (queue.value.current?.musicSource == MusicSource.KUGOU) {
                    val song = queue.value.current!!
                    val results = supervisorScope {
                        val liked = async { appResult { container.kugou.refreshLiked(song) } }
                        val comments = async { appResult { container.kugou.commentCount(song) } }
                        val count = async { appResult { container.kugou.favoriteCount(song) } }
                        val qualities = async { appResult { container.kugou.qualities(song) } }
                        listOf(liked.await(), comments.await(), count.await(), qualities.await())
                    }
                    @Suppress("UNCHECKED_CAST")
                    val likedResult = results[0] as AppResult<Boolean>
                    @Suppress("UNCHECKED_CAST")
                    val commentsResultTyped = results[1] as AppResult<Long>
                    @Suppress("UNCHECKED_CAST")
                    val countResultTyped = results[2] as AppResult<io.github.currencortex.music.data.kugou.KugouFavoriteCount>
                    @Suppress("UNCHECKED_CAST")
                    val qualitiesTyped = results[3] as AppResult<Set<io.github.currencortex.music.core.media.AudioQuality>>
                    (qualitiesTyped as? AppResult.Success)?.value?.takeIf { it.isNotEmpty() }?.let { supported ->
                        val nativeKugou = container.audioSettings.state.value.provider !=
                            io.github.currencortex.music.data.settings.AudioProvider.LX
                        val selected = container.musicSettings.state.value
                            .qualityFor(song.musicSource, container.playbackNetworkStatus.value.kind)
                        if (nativeKugou && selected != io.github.currencortex.music.core.media.AudioQuality.AUTO && selected !in supported) {
                            val wireless = container.playbackNetworkStatus.value.kind == PlaybackNetworkKind.WIRELESS
                            if (wireless) container.musicSettings.setWirelessQuality(io.github.currencortex.music.core.media.AudioQuality.AUTO, kugou = true)
                            else container.musicSettings.setMobileQuality(io.github.currencortex.music.core.media.AudioQuality.AUTO, kugou = true)
                        }
                    }
                    if (nextOwner == likeOwner()) _actions.value = PlayerSongActions(songId = id,
                        liked = (likedResult as? AppResult.Success)?.value ?: false,
                        likeCount = (countResultTyped as? AppResult.Success)?.value?.count,
                        likeCountLabel = (countResultTyped as? AppResult.Success)?.value?.display
                            ?.takeIf(String::isNotBlank),
                        commentCount = (commentsResultTyped as? AppResult.Success)?.value,
                        error = (likedResult as? AppResult.Failure)?.message)
                    return@collectLatest
                }
                if (queue.value.current?.musicSource == MusicSource.QQ_MUSIC) {
                    val song = queue.value.current!!
                    val results = supervisorScope {
                        val liked = async { appResult { container.qqMusic.refreshLiked(song) } }
                        val comments = async { appResult { container.qqMusic.commentCount(song) } }
                        val count = async { appResult { container.qqMusic.favoriteCount(song) } }
                        val qualities = async { appResult { container.qqMusic.qualities(song) } }
                        listOf(liked.await(), comments.await(), count.await(), qualities.await())
                    }
                    @Suppress("UNCHECKED_CAST")
                    val likedResult = results[0] as AppResult<Boolean>
                    @Suppress("UNCHECKED_CAST")
                    val commentsResultTyped = results[1] as AppResult<Int>
                    @Suppress("UNCHECKED_CAST")
                    val countResultTyped = results[2] as AppResult<io.github.currencortex.music.data.qqmusic.QqFavoriteCount>
                    @Suppress("UNCHECKED_CAST")
                    val qualitiesTyped = results[3] as AppResult<Set<io.github.currencortex.music.core.media.AudioQuality>>
                    (likedResult as? AppResult.Failure)?.let {
                        container.logger.warn("Player", "QQ like state failed: ${it.kind} ${it.message}")
                    }
                    (qualitiesTyped as? AppResult.Success)?.value?.takeIf { it.isNotEmpty() }?.let { supported ->
                        val nativeQq = container.audioSettings.state.value.provider !=
                            io.github.currencortex.music.data.settings.AudioProvider.LX
                        val selected = container.musicSettings.state.value
                            .qualityFor(song.musicSource, container.playbackNetworkStatus.value.kind)
                        if (nativeQq && selected != io.github.currencortex.music.core.media.AudioQuality.AUTO && selected !in supported) {
                            val wireless = container.playbackNetworkStatus.value.kind == PlaybackNetworkKind.WIRELESS
                            if (wireless) container.musicSettings.setWirelessQuality(io.github.currencortex.music.core.media.AudioQuality.AUTO, qq = true)
                            else container.musicSettings.setMobileQuality(io.github.currencortex.music.core.media.AudioQuality.AUTO, qq = true)
                        }
                    }
                    if (nextOwner == likeOwner()) _actions.value = PlayerSongActions(songId = id,
                        liked = (likedResult as? AppResult.Success)?.value,
                        likeCount = (countResultTyped as? AppResult.Success)?.value?.count,
                        likeCountLabel = (countResultTyped as? AppResult.Success)?.value?.display
                            ?.takeIf(String::isNotBlank),
                        commentCount = (commentsResultTyped as? AppResult.Success)?.value?.toLong(),
                        error = (likedResult as? AppResult.Failure)?.message)
                    return@collectLatest
                }
                if (queue.value.current?.musicSource == MusicSource.QISHUI) {
                    val song = queue.value.current!!
                    val results = supervisorScope {
                        val liked = async {
                            if (!container.qishui.state.value.hasAccountSession) null
                            else appResult { container.qishui.refreshLiked(song) }
                        }
                        val social = async { appResult { container.qishui.social(song) } }
                        liked.await() to social.await()
                    }
                    val liked = results.first
                    val social = (results.second as? AppResult.Success)?.value
                    if (nextOwner == likeOwner()) _actions.value = PlayerSongActions(songId = id,
                        liked = (liked as? AppResult.Success)?.value,
                        likeCount = social?.likeCount,
                        commentCount = social?.commentCount,
                        error = (liked as? AppResult.Failure)?.message)
                    return@collectLatest
                }
                if (queue.value.current?.musicSource == MusicSource.EMBY) {
                    val song = queue.value.current!!
                    val result = if (id !in container.emby.likes.value) appResult { container.emby.detail(song) } else null
                    if (nextOwner == likeOwner()) _actions.value = PlayerSongActions(songId = id,
                        liked = container.emby.likes.value[id], error = (result as? AppResult.Failure)?.message)
                    return@collectLatest
                }
                if (queue.value.current?.musicSource == MusicSource.NAVIDROME) {
                    _actions.value = PlayerSongActions(songId = id, liked = container.navidrome.likes.value[id] == true)
                    return@collectLatest
                }
                supervisorScope {
                    if (container.accountRepository.token != null)
                        launch { appResult { container.libraryRepository.refreshStatus(listOf(queue.value.current?.id ?: id)) } }
                    launch { val result = appResult { netease.likeCount(id) }; if (result is AppResult.Success) _actions.update { it.copy(likeCount = result.value) } }
                    launch { val result = appResult { netease.comments(id, limit = 1) }; if (result is AppResult.Success) _actions.update { it.copy(commentCount = result.value.total?.takeIf { n -> n >= 0 }) } }
                    launch { val result = appResult { netease.isLiked(id) }; if (result is AppResult.Success) _actions.update { it.copy(liked = result.value) } }
                }
            }
        }
        viewModelScope.launchHeartRefillObserver(
            queue = queue,
            playerModeFlow = state.map { it.mode }.distinctUntilChanged(),
            currentPlayerMode = { state.value.mode },
            accountIdentityFlow = heartAccountIdentityFlow(),
            currentAccountIdentity = ::heartAccountIdentity,
            mutex = heartMutex,
            onLoadingChange = { _heartLoading.value = it },
            fetchHeartList = { id, playlistId -> netease.heartList(id, playlistId) },
            appendHeart = { songs, playlistId -> player.queue.appendHeart(songs, playlistId) },
            onError = { message -> _actions.update { it.copy(error = message) } },
        )
    }
    fun togglePrimaryLike() {
        val song = queue.value.current?.takeUnless { it.video || it.musicSource == MusicSource.LOCAL } ?: return
        if (song.musicSource == MusicSource.BILIBILI) {
            if (_actions.value.liking) return
            val revision = container.biliSession.revision.value
            val expected = likeOwner()
            _actions.update { it.copy(liking = true, error = null) }
            viewModelScope.launch {
                val result = appResult { container.bilibili.toggleLike(song, revision) }
                if (likeOwner() == expected) {
                    _actions.update { state ->
                        val count = if (result is AppResult.Success)
                            state.likeCount?.let { (it + if (result.value) 1 else -1).coerceAtLeast(0L) }
                        else state.likeCount
                        state.copy(liking = false, likeCount = count)
                    }
                    if (result is AppResult.Failure) container.errorNotices.show(result.message)
                }
            }
            return
        }
        val owner = likeOwner()
        likeWrite?.takeIf { it.owner == owner }?.let { pending ->
            pending.desired = !pending.desired; pending.revision++
            _likePreview.value = PlayerLikePreview(song, pending.desired)
            _actions.update { it.copy(liked = pending.desired, liking = true, error = null) }
            return
        }
        val qqMusic = song.musicSource == MusicSource.QQ_MUSIC
        val kugou = song.musicSource == MusicSource.KUGOU
        val qishui = song.musicSource == MusicSource.QISHUI
        val actionId = if (song.privateLibrary || qqMusic || kugou || qishui) song.id else NeteaseSongActionsRepository.songId(song)
        if ((qqMusic || kugou || qishui) && _actions.value.takeIf { it.songId == actionId }?.liked == null) return
        if (song.musicSource == MusicSource.EMBY && _actions.value.takeIf { it.songId == actionId }?.liked == null) return
        if (song.musicSource == MusicSource.NETEASE && _actions.value.takeIf { it.songId == actionId }?.liked == null) return
        val before = if (song.privateLibrary || qqMusic || kugou || qishui || song.musicSource == MusicSource.NETEASE || usesNeteaseLibrary.value)
            _actions.value.takeIf { it.songId == actionId }?.liked == true else libraryStatuses.value[song.id]?.liked == true
        val sourceSession = when {
            song.emby != null -> container.emby.session()
            qishui -> container.qishui.session()
            else -> container.musicSession()
        }
        val write = LikeWrite(song, owner, sourceSession, before, !before)
        likeWrite = write
        _likePreview.value = PlayerLikePreview(song, write.desired)
        _actions.update { it.copy(liked = write.desired, liking = true, error = null) }
        viewModelScope.launch {
            try {
                likeMutex.withLock {
                    while (likeWrite === write) {
                        val desired = write.desired
                        val revision = write.revision
                        val result = appResult {
                            if (write.session != (when {
                                    song.emby != null -> container.emby.session()
                                    qishui -> container.qishui.session()
                                    else -> container.musicSession()
                                }))
                                throw ApiException(ErrorKind.Unauthorized)
                            if (song.musicSource == MusicSource.EMBY) return@appResult container.emby.setLiked(song, desired)
                            if (song.musicSource == MusicSource.NAVIDROME) return@appResult container.navidrome.setLiked(song, desired)
                            if (kugou) {
                                if (owner != likeOwner()) throw ApiException(ErrorKind.Unauthorized)
                                container.kugou.setLiked(song, desired)
                                container.aggregateSync.mirrorFavoriteAsync(song, desired, origin = "direct")
                                return@appResult desired
                            }
                            if (qqMusic) {
                                if (owner != likeOwner()) throw ApiException(ErrorKind.Unauthorized)
                                container.qqMusic.setLiked(song, desired)
                                container.aggregateSync.mirrorFavoriteAsync(song, desired, origin = "direct")
                                return@appResult desired
                            }
                            if (qishui) {
                                if (owner != likeOwner()) throw ApiException(ErrorKind.Unauthorized)
                                container.qishui.setLiked(song, desired)
                                container.aggregateSync.mirrorFavoriteAsync(song, desired, origin = "direct")
                                return@appResult desired
                            }
                            if (write.session != (if (song.emby != null) container.emby.session() else container.musicSession()))
                                throw ApiException(ErrorKind.Unauthorized)
                            if (song.musicSource == MusicSource.NETEASE) {
                                if (owner != likeOwner()) throw ApiException(ErrorKind.Unauthorized)
                                val id = NeteaseSongActionsRepository.songId(song) ?: throw ApiException(ErrorKind.NotFound)
                                val uid = netease.boundUid(write.session)
                                netease.setLiked(id, desired, write.session, song, expectedUid = uid)
                                container.aggregateSync.mirrorFavoriteAsync(song, desired, origin = "direct")
                                desired
                            } else when (val saved = container.libraryRepository.setLiked(song, desired)) {
                                is AppResult.Success -> container.libraryRepository.statuses.value[song.id]?.liked == true
                                is AppResult.Failure -> throw ApiException(saved.kind)
                            }
                        }
                        if (result is AppResult.Success) write.confirmed = result.value
                        if (likeWrite !== write) break
                        // A response to an earlier tap cannot undo a newer visible choice.
                        if (revision != write.revision) continue
                        if (owner == likeOwner()) _actions.update { it.copy(liked = write.confirmed,
                            error = (result as? AppResult.Failure)?.kind?.message) }
                        break
                    }
                }
            } finally {
                if (likeWrite === write) {
                    likeWrite = null; _likePreview.value = null
                    if (owner == likeOwner()) _actions.update { it.copy(liking = false) }
                }
            }
            if (owner == likeOwner()) {
                container.libraryRepository.invalidate()
                if (kugou) {
                    val count = appResult { container.kugou.favoriteCount(song) }
                    if (owner == likeOwner() && count is AppResult.Success) _actions.update {
                        it.copy(likeCount = count.value.count,
                            likeCountLabel = count.value.display.takeIf(String::isNotBlank))
                    }
                } else if (qqMusic) {
                    val count = appResult { container.qqMusic.favoriteCount(song) }
                    if (owner == likeOwner() && count is AppResult.Success) _actions.update {
                        it.copy(likeCount = count.value.count,
                            likeCountLabel = count.value.display.takeIf(String::isNotBlank))
                    }
                } else if (qishui) {
                    val social = appResult { container.qishui.social(song, fresh = true) }
                    if (owner == likeOwner() && social is AppResult.Success) _actions.update {
                        it.copy(likeCount = social.value.likeCount, commentCount = social.value.commentCount)
                    }
                } else {
                    val count = NeteaseSongActionsRepository.songId(song)?.let {
                        appResult { netease.likeCount(it, fresh = true) }
                    }
                    if (owner == likeOwner() && count is AppResult.Success) _actions.update {
                        it.copy(likeCount = count.value, likeCountLabel = null)
                    }
                }
            }
        }
    }
    private fun io.github.currencortex.music.data.qqmusic.QqComment.toPlayerComment() = NeteaseComment(
        commentId = id.toLongOrNull() ?: id.hashCode().toLong(),
        content = text,
        time = time,
        likedCount = likes,
        user = NeteaseCommentUser(nickname, avatar),
        beReplied = quotedContent?.let { listOf(NeteaseCommentReply(it, NeteaseCommentUser(quotedNickname))) }.orEmpty(),
        id = id,
        userId = if (isMine) 1L else 0L,
        likedByMe = likedByMe,
        replyCount = replyCount,
    )
    private fun io.github.currencortex.music.data.kugou.KugouComment.toPlayerComment() = NeteaseComment(
        commentId = id.toLongOrNull() ?: id.hashCode().toLong(),
        content = text,
        time = time,
        likedCount = likes,
        user = NeteaseCommentUser(nickname, avatar),
        beReplied = quotedContent?.let { listOf(NeteaseCommentReply(it, NeteaseCommentUser(quotedNickname))) }.orEmpty(),
        id = id,
        userId = userId,
        likedByMe = likedByMe,
        replyCount = replyCount,
    )
    private fun io.github.currencortex.music.data.qishui.QishuiSocialComment.toPlayerComment() = NeteaseComment(
        commentId = id.toLongOrNull() ?: id.hashCode().toLong(),
        content = content,
        time = createdAt,
        likedCount = likedCount,
        user = NeteaseCommentUser(nickname, avatar),
        beReplied = if (replyToContent.isNotBlank() || replyToNickname.isNotBlank()) {
            listOf(NeteaseCommentReply(replyToContent, NeteaseCommentUser(replyToNickname)))
        } else emptyList(),
        id = id,
        userId = userId.toLongOrNull()
            ?: io.github.currencortex.music.data.qishui.QishuiParsing.localId(userId.ifBlank { id }),
        likedByMe = likedByMe,
        replyCount = replyCount,
    )
    fun loadComments(more: Boolean = false) {
        val song = queue.value.current?.takeUnless { it.video } ?: return
        if (song.musicSource == MusicSource.BILIBILI) {
            val id = song.id
            if (_comments.value.loading || commentComposer.value.sending ||
                _comments.value.busy.isNotEmpty() || more && !_comments.value.more) return
            if (!more) {
                commentsEpoch++
                commentOperations.forEach(Job::cancel)
                commentOperations.clear()
            }
            val epoch = commentsEpoch
            val previous = _comments.value
            _comments.value = previous.copy(songId = id, loading = true, error = null,
                actionError = null, retryMore = more, replies = if (more) previous.replies else emptyMap())
            commentsJob = viewModelScope.launch {
                val pageNumber = if (more) previous.nextPage else 1
                when (val result = appResult { container.bilibili.comments(song, previous.sort, pageNumber, previous.cursor.takeIf { more }) }) {
                    is AppResult.Success -> if (epoch == commentsEpoch) {
                        val page = result.value
                        val rows = ((if (more) previous.latest else emptyList()) + page.comments).distinctBy { it.id }
                        _comments.value = previous.copy(songId = id, total = page.total, latest = rows, hot = emptyList(),
                            more = page.more && (!more || previous.cursor != page.nextCursor), nextOffset = rows.size,
                            nextPage = pageNumber + 1, cursor = page.nextCursor, meUid = page.meUid,
                            enhanced = true, loading = false, error = null,
                            replies = if (more) previous.replies else emptyMap())
                        _actions.update { it.copy(commentCount = page.total) }
                    }
                    is AppResult.Failure -> if (epoch == commentsEpoch)
                        _comments.update { it.copy(loading = false, error = result.message) }
                }
            }
            return
        }
        if (song.musicSource == MusicSource.QISHUI) {
            val id = song.id
            if (_comments.value.loading || commentComposer.value.sending ||
                _comments.value.busy.isNotEmpty() || more && !_comments.value.more) return
            if (!more) {
                commentsEpoch++
                commentOperations.forEach(Job::cancel)
                commentOperations.clear()
            }
            val epoch = commentsEpoch
            val previous = _comments.value
            _comments.value = previous.copy(
                songId = id,
                loading = true,
                error = null,
                actionError = null,
                retryMore = more,
                replies = if (more) previous.replies else emptyMap(),
            )
            commentsJob = viewModelScope.launch {
                suspend fun loadPublic(error: String? = null) {
                    when (val social = appResult { container.qishui.social(song, fresh = true) }) {
                        is AppResult.Success -> if (epoch == commentsEpoch) {
                            val value = social.value
                            val rows = value.comments.map { it.toPlayerComment() }.distinctBy { it.id }
                            _comments.value = previous.copy(
                                songId = id,
                                total = value.commentCount,
                                hot = emptyList(),
                                latest = rows,
                                more = false,
                                nextOffset = 0,
                                nextPage = 1,
                                cursor = null,
                                meUid = 0L,
                                enhanced = false,
                                previewNotice = if (error == null) "仅显示汽水分享页热评，登录后可查看完整评论"
                                    else "完整评论加载失败，当前显示汽水分享页热评",
                                loading = false,
                                error = error,
                                replies = if (more) previous.replies else emptyMap(),
                            )
                            _actions.update {
                                it.copy(likeCount = value.likeCount, commentCount = value.commentCount)
                            }
                        }
                        is AppResult.Failure -> if (epoch == commentsEpoch) {
                            _comments.update {
                                it.copy(loading = false, error = error ?: social.message)
                            }
                        }
                    }
                }
                if (container.qishui.state.value.hasAccountSession) {
                    when (val result = appResult {
                        container.qishui.comments(
                            song,
                            previous.sort.value,
                            if (more) previous.cursor.orEmpty() else "",
                            limit = 20,
                        )
                    }) {
                        is AppResult.Success -> if (epoch == commentsEpoch) {
                            val page = result.value
                            val rows = ((if (more) previous.latest else emptyList()) +
                                page.comments.map { it.toPlayerComment() }).distinctBy { it.id }
                            val total = maxOf(page.total ?: 0, if (more) previous.total ?: 0 else 0, rows.size.toLong())
                            _comments.value = previous.copy(
                                songId = id,
                                total = total,
                                hot = emptyList(),
                                latest = rows,
                                more = page.hasMore,
                                nextOffset = page.comments.size,
                                nextPage = (if (more) previous.nextPage else 1) + 1,
                                cursor = page.nextCursor.takeIf(String::isNotBlank),
                                meUid = container.qishui.state.value.effectiveUserId.toLongOrNull() ?: 0L,
                                enhanced = true,
                                previewNotice = null,
                                loading = false,
                                error = null,
                                replies = if (more) previous.replies else emptyMap(),
                            )
                            _actions.update { it.copy(commentCount = total) }
                        }
                        is AppResult.Failure -> if (more) {
                            if (epoch == commentsEpoch) {
                                _comments.update { it.copy(loading = false, error = result.message) }
                            }
                        } else {
                            loadPublic(result.message)
                        }
                    }
                } else {
                    loadPublic()
                }
            }
            return
        }
        val qqMusic = song.musicSource == MusicSource.QQ_MUSIC
        val kugou = song.musicSource == MusicSource.KUGOU
        val id = if (qqMusic || kugou) song.id else NeteaseSongActionsRepository.songId(song) ?: return
        if (_comments.value.loading || commentComposer.value.sending || _comments.value.busy.isNotEmpty() || more && !_comments.value.more) return
        if (!more) {
            commentsEpoch++
            commentOperations.forEach(Job::cancel); commentOperations.clear()
        }
        val epoch = commentsEpoch
        val previous = _comments.value
        _comments.value = previous.copy(songId = id, loading = true, error = null, actionError = null,
            replies = if (more) previous.replies else emptyMap(), retryMore = more)
        commentsJob = viewModelScope.launch {
            if (kugou) {
                val pageNumber = if (more) previous.nextPage else 1
                when (val result = appResult {
                    container.kugou.comments(song, if (previous.sort == CommentSort.LATEST) "latest" else "hot", pageNumber, limit = 20)
                }) {
                    is AppResult.Success -> if (epoch == commentsEpoch) {
                        val page = result.value
                        _comments.value = previous.copy(total = page.total,
                            hot = emptyList(),
                            latest = ((if (more) previous.latest else emptyList()) +
                                page.comments.map { it.toPlayerComment() }).distinctBy { it.id },
                            more = page.hasMore,
                            nextPage = pageNumber + 1, cursor = null, meUid = 0L, enhanced = true,
                            loading = false, error = null, replies = if (more) previous.replies else emptyMap())
                        _actions.update { it.copy(commentCount = page.total) }
                    }
                    is AppResult.Failure -> if (epoch == commentsEpoch)
                        _comments.update { it.copy(loading = false, error = result.message) }
                }
                return@launch
            }
            if (qqMusic) {
                val pageNumber = if (more) previous.nextPage else 1
                when (val result = appResult {
                    container.qqMusic.comments(song, previous.sort.value, pageNumber,
                        if (more) previous.cursor.orEmpty() else "", limit = 20)
                }) {
                    is AppResult.Success -> if (epoch == commentsEpoch) {
                        val page = result.value
                        _comments.value = previous.copy(total = page.total.toLong(),
                            hot = emptyList(),
                            latest = ((if (more) previous.latest else emptyList()) +
                                page.comments.map { it.toPlayerComment() }).distinctBy { it.id },
                            more = page.hasMore && page.nextSeq.isNotBlank() && page.nextSeq != previous.cursor,
                            nextPage = pageNumber + 1, cursor = page.nextSeq, meUid = 1L, enhanced = true,
                            loading = false, error = null, replies = if (more) previous.replies else emptyMap())
                        _actions.update { it.copy(commentCount = page.total.toLong()) }
                    }
                    is AppResult.Failure -> if (epoch == commentsEpoch)
                        _comments.update { it.copy(loading = false, error = result.message) }
                }
                return@launch
            }
            if (previous.enhanced != false) {
                val pageNumber = if (more) previous.nextPage else 1
                val result = appResult { songComments.comments(id, previous.sort, pageNumber, if (more) previous.cursor else null) }
                if (epoch != commentsEpoch) return@launch
                if (result is AppResult.Success) {
                    val page = result.value
                    val current = _comments.value
                    _comments.value = current.copy(total = page.total, hot = emptyList(),
                        latest = ((if (more) current.latest else emptyList()) + page.comments).distinctBy { it.id },
                        more = page.more && (previous.sort != CommentSort.LATEST ||
                            (!page.nextCursor.isNullOrBlank() && page.nextCursor != (if (more) previous.cursor else null))),
                        cursor = page.nextCursor, nextPage = pageNumber + 1, meUid = page.meUid, enhanced = true,
                        loading = false, error = null, replies = if (more) current.replies else emptyMap())
                    _actions.update { it.copy(commentCount = page.total) }
                    return@launch
                }
                if ((result as AppResult.Failure).kind != ErrorKind.NotFound || more || previous.enhanced == true) {
                    _comments.update { it.copy(loading = false, error = result.message) }
                    return@launch
                }
            }
            val offset = if (more) previous.nextOffset else 0
            when (val result = appResult { netease.comments(id, offset, fresh = true) }) {
                is AppResult.Success -> if (epoch == commentsEpoch) {
                    val page = result.value
                    _comments.value = PlayerComments(id, page.total, if (more) previous.hot else page.hotComments,
                        ((if (more) previous.latest else emptyList()) + page.comments).distinctBy { it.commentId },
                        page.more && page.comments.isNotEmpty(), offset + page.comments.size, enhanced = false)
                    _actions.update { it.copy(commentCount = page.total?.takeIf { n -> n >= 0 }) }
                }
                is AppResult.Failure -> if (epoch == commentsEpoch) _comments.update { it.copy(loading = false, error = result.kind.message) }
            }
        }
    }
    fun selectCommentSort(sort: CommentSort) {
        if (sort == _comments.value.sort || commentComposer.value.sending || _comments.value.busy.isNotEmpty()) return
        commentsEpoch++
        commentsJob?.cancel(); commentOperations.forEach(Job::cancel); commentOperations.clear()
        _comments.value = PlayerComments(songId = _comments.value.songId, enhanced = _comments.value.enhanced, sort = sort)
        loadComments()
    }
    fun loadCommentReplies(comment: NeteaseComment, more: Boolean = false) {
        val current = _comments.value
        val song = queue.value.current ?: return
        val qqMusic = song.musicSource == MusicSource.QQ_MUSIC
        val kugou = song.musicSource == MusicSource.KUGOU
        val qishui = song.musicSource == MusicSource.QISHUI
        val bilibili = song.musicSource == MusicSource.BILIBILI
        val id = current.songId ?: return
        val old = current.replies[comment.id] ?: CommentReplies()
        if (current.loading || current.busy.isNotEmpty() || old.loading || more && !old.more) return
        val epoch = commentsEpoch
        _comments.update { it.copy(replies = it.replies + (comment.id to old.copy(loading = true, error = null))) }
        commentOperations.removeAll { it.isCompleted }
        commentOperations += viewModelScope.launch {
            val result = appResult {
                if (kugou) {
                    val page = container.kugou.commentReplies(song, comment.id, if (more) old.nextPage else 1, limit = 20)
                    io.github.currencortex.music.data.song.SongCommentsPage(
                        page.comments.map { it.toPlayerComment() }, page.total, page.hasMore,
                        nextCursor = (if (more) old.nextPage else 1).toString(), meUid = 0L)
                } else if (qqMusic) {
                    val page = container.qqMusic.commentReplies(song, comment.id,
                        if (more) old.nextPage else 1, if (more) old.cursor.orEmpty() else "", limit = 20)
                    io.github.currencortex.music.data.song.SongCommentsPage(
                        page.comments.map { it.toPlayerComment() }, page.total.toLong(), page.hasMore,
                        page.nextSeq.takeIf(String::isNotBlank), meUid = 1L)
                } else if (qishui) {
                    val page = container.qishui.commentReplies(
                        song,
                        comment.id,
                        if (more) old.cursor.orEmpty() else "",
                        limit = 20,
                    )
                    io.github.currencortex.music.data.song.SongCommentsPage(
                        page.comments.map { it.toPlayerComment() },
                        maxOf(page.total ?: 0, if (more) old.total else 0, page.comments.size.toLong()),
                        page.hasMore,
                        nextCursor = page.nextCursor.takeIf(String::isNotBlank),
                        meUid = container.qishui.state.value.effectiveUserId.toLongOrNull() ?: 0L,
                    )
                } else if (bilibili) {
                    container.bilibili.replies(song, comment.id, if (more) old.nextPage else 1)
                } else songComments.replies(id, comment.id, if (more) old.cursor else null)
            }
            if (epoch != commentsEpoch) return@launch
            _comments.update { state ->
                val latest = state.replies[comment.id] ?: old
                val next = when (result) {
                    is AppResult.Success -> result.value.let { page -> CommentReplies(
                        ((if (more) latest.comments else emptyList()) + page.comments).distinctBy { it.id },
                        page.total,
                        page.nextCursor, page.more && !page.nextCursor.isNullOrBlank() && page.nextCursor != (if (more) old.cursor else null),
                        nextPage = (if (more) old.nextPage else 1) + 1) }
                    is AppResult.Failure -> latest.copy(loading = false, error = result.message)
                }
                state.copy(replies = state.replies + (comment.id to next))
            }
        }
    }
    fun likeComment(comment: NeteaseComment) = changeComment(comment, delete = false)
    fun deleteComment(comment: NeteaseComment) = changeComment(comment, delete = true)
    private fun ownsBiliComments(song: Song, revision: Long): Boolean {
        val owner = commentsOwner ?: return false
        return owner.first == song.id && owner.second == MusicSource.BILIBILI &&
            owner.third.neteaseRevision == revision
    }

    private fun changeComment(comment: NeteaseComment, delete: Boolean) {
        val current = _comments.value
        val song = queue.value.current ?: return
        if (song.musicSource in setOf(MusicSource.KUGOU, MusicSource.QISHUI, MusicSource.BILIBILI) &&
            (delete || song.musicSource != MusicSource.BILIBILI)) {
            val sourceName = when (song.musicSource) {
                MusicSource.QISHUI -> "汽水音乐"
                MusicSource.KUGOU -> "酷狗音乐"
                else -> "哔哩哔哩"
            }
            _comments.update { it.copy(actionError = "${sourceName}暂不支持此评论操作") }
            return
        }
        val qqMusic = song.musicSource == MusicSource.QQ_MUSIC
        val id = current.songId ?: return
        if (current.busy.isNotEmpty() || commentComposer.value.sending || current.loading || current.replies.values.any { it.loading }) return
        if (delete && (current.meUid == 0L || comment.userId != current.meUid)) return
        val epoch = commentsEpoch
        val biliRevision = container.biliSession.revision.value
        if (song.musicSource == MusicSource.BILIBILI && !ownsBiliComments(song, biliRevision)) return
        _comments.update { it.copy(busy = it.busy + comment.id, actionError = null) }
        commentOperations.removeAll { it.isCompleted }
        commentOperations += viewModelScope.launch {
            val result = appResult {
                if (qqMusic) {
                    if (delete) container.qqMusic.deleteComment(song, comment.id)
                    else container.qqMusic.setCommentLiked(song, comment.id, !comment.likedByMe)
                } else if (song.musicSource == MusicSource.BILIBILI) container.bilibili.likeComment(song, comment, !comment.likedByMe, biliRevision)
                else if (delete) songComments.delete(id, comment.id)
                else songComments.like(id, comment.id, !comment.likedByMe)
            }
            if (epoch != commentsEpoch) return@launch
            _comments.update { state ->
                fun List<NeteaseComment>.updated() = if (result !is AppResult.Success) this else
                    if (delete) filterNot { it.id == comment.id } else map { row ->
                        if (row.id != comment.id) row else row.copy(likedByMe = !comment.likedByMe,
                            likedCount = (row.likedCount + if (comment.likedByMe) -1 else 1).coerceAtLeast(0))
                    }
                state.copy(latest = state.latest.updated(), hot = state.hot.updated(),
                    replies = state.replies.mapValues { (_, replies) -> replies.copy(comments = replies.comments.updated()) },
                    busy = state.busy - comment.id, actionError = (result as? AppResult.Failure)?.let {
                        if (it.kind in setOf(ErrorKind.Timeout, ErrorKind.Network, ErrorKind.Server)) "操作结果未确认，请刷新后核对" else it.message
                    })
            }
            if (delete && result is AppResult.Success) loadComments()
        }
    }
    fun onCommentEdited() { if (!commentComposer.value.sending) commentComposer.update { it.copy(error = null, message = null) } }
    fun replyTo(comment: NeteaseComment?) { if (!commentComposer.value.sending) commentComposer.update { it.copy(replyTo = comment, error = null, message = null) } }
    fun sendComment() {
        val song = queue.value.current?.takeUnless { it.video } ?: return
        if (song.musicSource in setOf(MusicSource.KUGOU, MusicSource.QISHUI)) {
            commentComposer.update { it.copy(error = "${if (song.musicSource == MusicSource.QISHUI) "汽水音乐" else "酷狗音乐"}暂仅支持查看评论") }
            return
        }
        val qqMusic = song.musicSource == MusicSource.QQ_MUSIC
        val id = if (qqMusic || song.musicSource == MusicSource.BILIBILI) song.id else NeteaseSongActionsRepository.songId(song) ?: return
        val draft = commentComposer.value
        val content = draft.draft
        if (draft.sending || content.isBlank() || content.length > 1000 || _comments.value.loading || _comments.value.busy.isNotEmpty()) return
        val epoch = commentsEpoch
        val biliRevision = container.biliSession.revision.value
        if (song.musicSource == MusicSource.BILIBILI && !ownsBiliComments(song, biliRevision)) return
        commentComposer.update { it.copy(sending = true, error = null, message = null) }
        commentSendJob = viewModelScope.launch {
            val result = appResult {
                if (song.musicSource == MusicSource.BILIBILI) container.bilibili.sendComment(song, content, draft.replyTo, biliRevision)
                else if (qqMusic) container.qqMusic.sendComment(song, content, draft.replyTo?.id)
                else if (_comments.value.enhanced == true) songComments.send(id, content, draft.replyTo?.id)
                else netease.sendComment(id, content, draft.replyTo?.commentId)
            }
            if (epoch != commentsEpoch) return@launch
            when (result) {
                is AppResult.Success -> {
                    commentComposer.value = PlayerCommentComposer(message = "评论已发送")
                    commentsJob?.cancel(); _comments.update { it.copy(loading = false, sort = CommentSort.LATEST) }; loadComments()
                }
                is AppResult.Failure -> commentComposer.update { it.copy(sending = false, error =
                    if (result.kind in setOf(ErrorKind.Timeout, ErrorKind.Network, ErrorKind.Server))
                        "发送结果未确认，请先刷新评论核对后再重试"
                    else "发送失败：${result.kind.message}") }
            }
        }
    }
    fun cyclePlaybackMode() {
        if (together.state.value.active) {
            together.setQueueMode(when (together.queue.value.mode) {
                PlaybackMode.LIST -> PlaybackMode.ONE; PlaybackMode.ONE -> PlaybackMode.SHUFFLE; else -> PlaybackMode.LIST
            })
            return
        }
        setPlaybackMode(when (queue.value.mode) {
            PlaybackMode.LIST -> PlaybackMode.ONE
            PlaybackMode.ONE -> PlaybackMode.SHUFFLE
            PlaybackMode.SHUFFLE -> PlaybackMode.LIST
            PlaybackMode.HEART -> PlaybackMode.LIST
        })
    }
    // Select immediately; recommendations fill the queue later or restore the previous mode on failure.
    fun setPlaybackMode(mode: PlaybackMode) {
        if (together.state.value.active) { together.setQueueMode(mode); return }
        if (state.value.mode != PlayerMode.LOCAL) { _actions.update { it.copy(error = "请先退出一起听") }; return }
        if (mode != PlaybackMode.HEART) {
            heartStartRevision++
            heartStartJob?.cancel()
            player.setMode(mode)
            _actions.update { it.copy(error = null) }
            return
        }
        if (queue.value.mode == PlaybackMode.HEART) return
        val id = NeteaseSongActionsRepository.songId(queue.value.current) ?: return
        val expected = heartAccountIdentity()
        val previousMode = queue.value.mode
        val revision = ++heartStartRevision
        heartStartJob?.cancel()
        player.setMode(PlaybackMode.HEART)
        _actions.update { it.copy(error = null) }
        heartStartJob = viewModelScope.launch {
            heartMutex.withLock {
                if (!expected.acceptsFailure(heartAccountIdentity())) {
                    if (revision == heartStartRevision && queue.value.mode == PlaybackMode.HEART) player.setMode(previousMode)
                    return@withLock
                }
                _heartLoading.value = true
                try {
                    when (val result = appResult { netease.heartList(id) }) {
                        is AppResult.Success -> if (revision == heartStartRevision && state.value.mode == PlayerMode.LOCAL && queue.value.mode == PlaybackMode.HEART) {
                            val uid = result.value.uid.takeIf { it > 0 }
                            if (expected.acceptsResult(heartAccountIdentity(), uid)) player.startHeartMode(result.value.songs, result.value.playlistId)
                            else player.setMode(previousMode)
                        }
                        is AppResult.Failure -> if (revision == heartStartRevision && queue.value.mode == PlaybackMode.HEART) {
                            player.setMode(previousMode)
                            if (expected.acceptsFailure(heartAccountIdentity())) _actions.update { it.copy(error = result.kind.message) }
                        }
                    }
                } finally { _heartLoading.value = false }
            }
        }
    }
    fun quality(value: io.github.currencortex.music.core.media.AudioQuality) = viewModelScope.launch {
        val current = queue.value.current
        val qq = current?.musicSource == MusicSource.QQ_MUSIC
        val kugou = current?.musicSource == MusicSource.KUGOU
        val qishui = current?.musicSource == MusicSource.QISHUI
        val bilibili = current?.musicSource == MusicSource.BILIBILI
        // An LX script resolves its own qualities; direct tracks always need the native session.
        val viaLx = current?.directPlaybackOnly != true &&
            container.audioSettings.access().provider == io.github.currencortex.music.data.settings.AudioProvider.LX
        val selected = if (qishui && !viaLx && !container.qishui.state.value.hasPlaybackSession &&
            value != io.github.currencortex.music.core.media.AudioQuality.STANDARD)
            io.github.currencortex.music.core.media.AudioQuality.STANDARD else value
        if (container.playbackNetworkStatus.value.kind == PlaybackNetworkKind.WIRELESS)
            container.musicSettings.setWirelessQuality(selected, qq = qq, kugou = kugou, qishui = qishui, bilibili = bilibili)
        else container.musicSettings.setMobileQuality(selected, qq = qq, kugou = kugou, qishui = qishui, bilibili = bilibili)
    }
    fun lyricsFontSize(value: Float) = viewModelScope.launch { container.musicSettings.setLyricsFontSize(value) }
    fun lyricsFont(value: io.github.currencortex.music.data.settings.LyricsFont) = viewModelScope.launch { container.musicSettings.setLyricsFont(value) }
    suspend fun lyricsFontFile(value: String) = container.musicSettings.setLyricsFontFile(value)
    fun lyricsWeight(value: io.github.currencortex.music.data.settings.LyricsWeight) = viewModelScope.launch { container.musicSettings.setLyricsWeight(value) }
    fun lyricsDisplay(transform: (io.github.currencortex.music.data.settings.LyricsDisplayOptions) -> io.github.currencortex.music.data.settings.LyricsDisplayOptions) =
        viewModelScope.launch { container.musicSettings.editLyricsDisplay(transform) }
    fun playerKeepScreenOn(value: Boolean) = viewModelScope.launch { container.musicSettings.setPlayerKeepScreenOn(value) }
}

internal data class HeartCloudBinding(
    val uid: Long?,
    val bound: Boolean,
    val stale: Boolean,
) {
    val usable: Boolean get() = bound && !stale && (uid ?: 0L) > 0L
}

internal data class HeartAccountIdentity(
    val session: RequestSession,
    val localNeteaseLoggedIn: Boolean,
    val localNeteaseStale: Boolean,
    val cloudBinding: HeartCloudBinding?,
    val bindingRevision: Long,
) {
    fun canAutoRefill(): Boolean = if (localNeteaseLoggedIn) !localNeteaseStale
    else !session.token.isNullOrBlank() && (cloudBinding == null || cloudBinding.usable)

    fun acceptsResult(current: HeartAccountIdentity, resolvedUid: Long? = null): Boolean {
        if (session != current.session) return false
        if (localNeteaseLoggedIn != current.localNeteaseLoggedIn || localNeteaseStale != current.localNeteaseStale) return false
        // An expired login that did not change is still the same account: the request fails with the
        // sign-in message, which must reach the user. canAutoRefill() keeps automatic refills off.
        if (localNeteaseLoggedIn) return true
        if (bindingRevision != current.bindingRevision) return false
        if (cloudBinding == current.cloudBinding) return true
        val hydrated = current.cloudBinding
        return cloudBinding == null && hydrated != null && hydrated.usable &&
            (resolvedUid == null || hydrated.uid == resolvedUid)
    }

    /**
     * Whether a failed request still belongs to this account. The binding status may finish its first
     * load meanwhile and turn out unbound or expired; nobody unbound anything, so the sign-in message
     * must still reach the user.
     */
    fun acceptsFailure(current: HeartAccountIdentity): Boolean = acceptsResult(current) ||
        (cloudBinding == null && session == current.session && !localNeteaseLoggedIn &&
            !current.localNeteaseLoggedIn && bindingRevision == current.bindingRevision)
}

internal fun CoroutineScope.launchHeartRefillObserver(
    queue: StateFlow<QueueSnapshot>,
    playerModeFlow: Flow<PlayerMode>,
    currentPlayerMode: () -> PlayerMode,
    accountIdentityFlow: Flow<HeartAccountIdentity>,
    currentAccountIdentity: () -> HeartAccountIdentity,
    mutex: Mutex,
    onLoadingChange: (Boolean) -> Unit,
    fetchHeartList: suspend (songId: Long, playlistId: Long) -> NeteaseHeartList,
    appendHeart: (List<Song>, Long) -> Unit,
    onError: (String) -> Unit,
): Job = launch {
    combine(
        queue.map {
            Triple(
                it.mode,
                it.heartPlaylistId,
                if (it.songs.lastIndex - it.index <= 2) NeteaseSongActionsRepository.songId(it.current) else null,
            )
        }.distinctUntilChanged(),
        playerModeFlow.distinctUntilChanged(),
        accountIdentityFlow.distinctUntilChanged(),
    ) { context, mode, account -> Triple(context, mode, account) }
        .collectLatest { (context, observedPlayerMode, emittedAccount) ->
            val (mode, playlistId, id) = context
            if (mode != PlaybackMode.HEART || playlistId <= 0 || id == null || observedPlayerMode != PlayerMode.LOCAL) {
                return@collectLatest
            }
            // Liking the current song refreshes its actions, but the songs requested here still fit.
            // Track both the music session and cloud NetEase binding identity so unbinding or rebinding
            // cancels/discards in-flight recommendations without dropping them on like refreshes.
            val expected = currentAccountIdentity()
            if (!emittedAccount.acceptsResult(expected) || !expected.canAutoRefill()) return@collectLatest
            mutex.withLock {
                if (!expected.acceptsResult(currentAccountIdentity())) return@withLock
                onLoadingChange(true)
                try {
                    when (val result = appResult { fetchHeartList(id, playlistId) }) {
                        is AppResult.Success -> {
                            val uid = result.value.uid.takeIf { it > 0 }
                            if (expected.acceptsResult(currentAccountIdentity(), uid) &&
                                currentPlayerMode() == PlayerMode.LOCAL
                            ) {
                                appendHeart(result.value.songs, playlistId)
                            }
                        }
                        is AppResult.Failure -> {
                            val currentQueue = queue.value
                            if (expected.acceptsResult(currentAccountIdentity()) &&
                                currentPlayerMode() == PlayerMode.LOCAL &&
                                currentQueue.mode == PlaybackMode.HEART &&
                                currentQueue.heartPlaylistId == playlistId
                            ) {
                                onError("心动推荐：${result.kind.message}")
                            }
                        }
                    }
                } finally {
                    onLoadingChange(false)
                }
            }
        }
}
