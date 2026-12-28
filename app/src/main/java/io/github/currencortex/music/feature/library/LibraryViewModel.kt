package io.github.currencortex.music.feature.library

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.currencortex.music.AppContainer
import io.github.currencortex.music.core.media.AudioQuality
import io.github.currencortex.music.core.network.*
import io.github.currencortex.music.data.library.*
import io.github.currencortex.music.data.settings.MusicPlatform
import io.github.currencortex.music.data.song.Song
import io.github.currencortex.music.data.song.MusicSource
import io.github.currencortex.music.ui.component.distinctSelectedTracks
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import java.time.LocalDate

data class LibraryHomeState(val loading: Boolean = false, val daily: List<Song> = emptyList(), val forYou: List<Song> = emptyList(),
    val recent: List<Song> = emptyList(), val playlists: List<Playlist> = emptyList(), val errors: Map<String, String> = emptyMap(),
    val loaded: Boolean = false, val pendingSections: Set<String> = emptySet(),
    val recommendedPlaylists: List<Playlist> = emptyList())

class LibraryViewModel(val container: AppContainer) : ViewModel() {
    private companion object {
        val homeCache = mutableMapOf<String, LibraryHomeState>()
    }
    val home = MutableStateFlow(LibraryHomeState())
    val message = MutableStateFlow<String?>(null)
    val busy = MutableStateFlow(false)
    val selectedSong = MutableStateFlow<Song?>(null)
    val selectedSongs = MutableStateFlow<List<Song>>(emptyList())
    val availablePlaylists = MutableStateFlow<List<Playlist>>(emptyList())
    val playlistError = MutableStateFlow<String?>(null)
    val primaryLikeBusy = MutableStateFlow(false)
    val batchFavorites = MutableStateFlow(BatchFavoriteState())
    val statuses = container.libraryRepository.statuses
    private val refreshRequest = MutableStateFlow(0)
    private var prefetchJob: Job? = null
    private var playlistLoad: Job? = null
    private var onPlaylistAdded: (() -> Unit)? = null
    private var homeDay = LocalDate.now()
    init {
        viewModelScope.launch {
            container.sessionRestored.await()
            launch {
                combine(container.musicSettings.state.map { it.musicPlatform }.distinctUntilChanged(),
                    container.qqMusic.state) { platform, account -> account.takeIf { platform == MusicPlatform.QQ_MUSIC && it.loggedIn } }
                    .distinctUntilChangedBy { it?.revision }
                    .collectLatest { account ->
                        if (account != null) appResult { container.qqMusic.likedSongs() }
                    }
            }
            launch {
                combine(container.musicSettings.state.map { it.musicPlatform }.distinctUntilChanged(),
                    container.kugou.state) { platform, account -> account.takeIf { platform == MusicPlatform.KUGOU && it.loggedIn } }
                    .distinctUntilChangedBy { it?.revision }
                    .collectLatest { account ->
                        if (account != null) appResult { container.kugou.likedSongs() }
                    }
            }
            launch {
                combine(container.musicSettings.state.map { it.musicPlatform }.distinctUntilChanged(),
                    container.qishui.state) { platform, account -> account.takeIf { platform == MusicPlatform.QISHUI && it.hasAccountSession } }
                    .distinctUntilChangedBy { it?.revision }
                    .collectLatest { account -> if (account != null) appResult { container.qishui.likedSongs() } }
            }
            launch { container.accountRepository.sessionRevision.drop(1).collect {
                dismissPlaylistPicker()
            } }
            var identity: List<Any?>? = null
            combine(container.accountRepository.state.map { it.account?.id }.distinctUntilChanged(),
                container.musicSettings.state.map { it.server }.distinctUntilChanged(), container.libraryRepository.revision,
                refreshRequest, container.primaryLibrary.identity) { id, server, revision, refresh, primary -> listOf(id, server, revision, refresh, primary) }
                .combine(container.neteaseLibrary.revision) { keys, revision -> keys + revision }
                .combine(container.neteaseSessions.state.map { it.profile?.uid }.distinctUntilChanged()) { keys, uid -> keys + uid }
                .collectLatest { keys ->
                    prefetchJob?.cancel()
                    // Clear personalized cards when either the project or bound NetEase account changes.
                    val nextIdentity = keys.take(2) + listOf(keys[4], keys.last())
                    val sameAccount = identity == nextIdentity
                    identity = nextIdentity
                    val cacheKey = nextIdentity.joinToString("|")
                    val cached = synchronized(homeCache) { homeCache[cacheKey] }
                    val pending = setOf("每日推荐", "每日推荐歌单", "最近播放", "我的歌单")
                    home.value = (cached ?: if (sameAccount) home.value else LibraryHomeState())
                        .copy(loading = true, errors = emptyMap(), pendingSections = pending)
                    loadHome()
                    synchronized(homeCache) { homeCache[cacheKey] = home.value }
                    if (container.accountRepository.token != null || container.nativeNetease != null) prefetchJob = viewModelScope.launch {
                        launch { appResult { container.primaryLibrary.likedPlaylist() } }
                        home.value.playlists.firstOrNull()?.let { playlist -> launch { appResult {
                            if (playlist.source == "netease") container.neteaseLibrary.playlist(playlist.id)
                            else container.libraryRepository.playlist(playlist.id)
                        } } }
                    }
                }
        }
    }
    fun refresh() {
        if (home.value.loading) return
        home.update { it.copy(loading = true, errors = emptyMap(), pendingSections = setOf("每日推荐", "每日推荐歌单", "最近播放", "我的歌单")) }
        container.bindingRepository.clearOutageFallback()
        container.libraryRepository.clearReads(); container.neteaseLibrary.invalidate(); refreshRequest.update { it + 1 }
    }
    fun refreshForNewDay() { if (homeDay != LocalDate.now()) refresh() }
    private suspend fun loadHome() = coroutineScope {
        homeDay = LocalDate.now()
        if (container.accountRepository.token == null && container.nativeNetease == null) { home.value = LibraryHomeState(loaded = true); return@coroutineScope }
        suspend fun <T> section(name: String, request: suspend () -> T, update: (LibraryHomeState, T) -> LibraryHomeState) {
            when (val r = appResult { request() }) {
                is AppResult.Success -> home.update { update(it, r.value).copy(pendingSections = it.pendingSections - name) }
                is AppResult.Failure -> home.update { it.copy(errors = it.errors + (name to r.kind.message), pendingSections = it.pendingSections - name) }
            }
        }
        listOf(
            launch { section("每日推荐", { container.libraryRepository.daily() }) { s, d -> s.copy(daily = d.songs, forYou = d.forYou) } },
            launch { section("每日推荐歌单", { container.neteaseLibrary.recommendedPlaylists() }) { s, d -> s.copy(recommendedPlaylists = d) } },
            launch { section("最近播放", { container.libraryRepository.recent() }) { s, d -> s.copy(recent = d) } },
            launch { section("我的歌单", { container.primaryLibrary.playlists() }) { s, d -> s.copy(playlists = d) } },
        ).joinAll()
        home.update { it.copy(loading = false, loaded = true, pendingSections = emptySet()) }
        val snapshot = home.value
        synchronized(homeCache) {
            homeCache.entries.removeIf { it.value === snapshot }
            homeCache[homeCacheKey()] = snapshot
        }
    }

    private fun homeCacheKey(): String = listOf(
        container.accountRepository.state.value.account?.id,
        container.musicSettings.state.value.server,
        container.primaryLibrary.identity.value,
        container.neteaseSessions.state.value.profile?.uid,
    ).joinToString("|")
    fun dismissPlaylistPicker() {
        playlistLoad?.cancel()
        playlistLoad = null
        selectedSong.value = null
        selectedSongs.value = emptyList()
        availablePlaylists.value = emptyList()
        playlistError.value = null
        onPlaylistAdded = null
    }

    internal fun notifyPlaylistAdded() {
        val callback = onPlaylistAdded
        dismissPlaylistPicker()
        callback?.invoke()
    }

    fun choosePlaylist(song: Song) = choosePlaylist(listOf(song))

    fun choosePlaylist(songs: List<Song>, onAdded: (() -> Unit)? = null) {
        val distinct = distinctSelectedTracks(songs)
        if (distinct.isEmpty()) return
        if (distinct.all { it.emby != null }) {
            message.value = "Emby 歌单当前仅支持浏览"
            return
        }
        val source = singlePlaylistTargetSource(distinct)
        if (source == null) {
            message.value = if (distinct.any { !supportsAddToPlaylist(it) }) {
                "所选歌曲暂不支持加入歌单"
            } else {
                "请只选择同一音源的歌曲加入歌单"
            }
            return
        }
        val anchor = distinct.first()
        if (source == MusicSource.BILIBILI) {
            playlistLoad?.cancel()
            availablePlaylists.value = emptyList()
            playlistError.value = null
            onPlaylistAdded = onAdded
            selectedSongs.value = distinct
            selectedSong.value = anchor
            return
        }
        if (busy.value) return
        playlistLoad?.cancel()
        onPlaylistAdded = onAdded
        selectedSongs.value = distinct
        selectedSong.value = anchor
        availablePlaylists.value = emptyList()
        playlistError.value = null
        busy.value = true
        val expected = container.musicSession()
        playlistLoad = viewModelScope.launch {
            try {
                if (source == MusicSource.KUGOU) {
                    val owner = container.kugou.audioIdentity
                    val result = appResult { container.kugou.playlists().filter { it.nativeOwned && !it.nativeLiked } }
                    if (owner == container.kugou.audioIdentity && selectedSongs.value == distinct) when (result) {
                        is AppResult.Success -> availablePlaylists.value = result.value
                        is AppResult.Failure -> playlistError.value = result.message
                    }
                    return@launch
                }
                if (source == MusicSource.QQ_MUSIC) {
                    val owner = container.qqMusic.audioIdentity
                    val result = appResult { container.qqMusic.playlists().filter { it.nativeOwned } }
                    if (owner == container.qqMusic.audioIdentity && selectedSongs.value == distinct) when (result) {
                        is AppResult.Success -> availablePlaylists.value = result.value
                        is AppResult.Failure -> playlistError.value = result.message
                    }
                    return@launch
                }
                if (source == MusicSource.QISHUI) {
                    val owner = container.qishui.audioIdentity
                    val result = appResult {
                        if (!container.qishui.state.value.hasAccountSession) throw ApiException(ErrorKind.Unauthorized)
                        container.qishui.ownedPlaylists().filterNot { it.nativeLiked }
                    }
                    if (owner == container.qishui.audioIdentity && selectedSongs.value == distinct) when (result) {
                        is AppResult.Success -> availablePlaylists.value = result.value
                        is AppResult.Failure -> playlistError.value = result.message
                    }
                    return@launch
                }
                // Direct NetEase is the primary destination. Do not hold its picker behind a
                // slow legacy library; custom CurrentMusic playlists remain available with
                // the explicitly selected CurrentMusic library.
                if (source == MusicSource.NAVIDROME) {
                    val expectedNav = container.navidrome.session()
                    val result = appResult { container.navidrome.playlists().filter { it.owned }.map {
                        Playlist(it.id.hashCode().toLong(), it.name, "", it.cover, "navidrome", 0, it.count, emptyList(), remoteId = it.id)
                    } }
                    if (expectedNav == container.navidrome.session() && selectedSongs.value == distinct) when (result) {
                        is AppResult.Success -> availablePlaylists.value = result.value
                        is AppResult.Failure -> playlistError.value = result.kind.message
                    }
                    return@launch
                }
                val (current, native) = coroutineScope {
                    val cloudDeferred = async {
                        if (container.accountRepository.token == null) AppResult.Success(emptyList())
                        else appResult { container.libraryRepository.playlists().filter { it.editable(container.accountRepository.state.value.account?.id ?: 0) } }
                    }
                    val nativeDeferred = async {
                        appResult {
                            if (container.bindingRepository.cachedStatus().bound) container.neteaseLibrary.playlists(fresh = true).filter { it.nativeOwned }
                            else emptyList()
                        }
                    }
                    cloudDeferred.await() to nativeDeferred.await()
                }
                if (expected != container.musicSession() || selectedSongs.value != distinct) return@launch
                val combined = (native as? AppResult.Success)?.value.orEmpty() + (current as? AppResult.Success)?.value.orEmpty()
                availablePlaylists.value = combined
                playlistError.value = if (combined.isNotEmpty() && native is AppResult.Success) null
                    else listOfNotNull((native as? AppResult.Failure)?.kind?.message,
                        (current as? AppResult.Failure)?.kind?.message).distinct().joinToString("；").ifBlank { null }
            }
            finally { busy.value = false }
        }
    }
    fun addToPlaylist(playlist: Playlist) {
        val raw = selectedSongs.value.ifEmpty { listOfNotNull(selectedSong.value) }
        val distinct = distinctSelectedTracks(raw)
        if (distinct.isEmpty() || playlist !in availablePlaylists.value || busy.value) return
        busy.value = true
        val expected = container.musicSession()
        val expectedQq = container.qqMusic.audioIdentity
        val expectedKugou = container.kugou.audioIdentity
        val expectedQishui = container.qishui.audioIdentity
        val expectedNav = container.navidrome.session()
        val successText = if (distinct.size == 1) "已添加到「${playlist.name}」"
            else "已添加 ${distinct.size} 首到「${playlist.name}」"
        viewModelScope.launch {
            try {
                when (val result = appResult {
                    when (playlist.source) {
                        "kugou" -> {
                            if (expectedKugou != container.kugou.audioIdentity) throw ApiException(ErrorKind.Unauthorized)
                            val listId = playlist.remoteId.toIntOrNull() ?: throw ApiException(ErrorKind.NotFound)
                            container.kugou.addToPlaylist(listId, distinct)
                        }
                        "qqmusic" -> {
                            if (expectedQq != container.qqMusic.audioIdentity) throw ApiException(ErrorKind.AudioSourceChanged)
                            container.qqMusic.addToPlaylist(playlist.remoteId, distinct)
                        }
                        "qishui" -> {
                            if (expectedQishui != container.qishui.audioIdentity) throw ApiException(ErrorKind.Unauthorized)
                            if (!playlist.nativeOwned || playlist.nativeLiked) throw ApiException(ErrorKind.Forbidden)
                            container.qishui.addToPlaylist(playlist.remoteId, distinct)
                        }
                        "navidrome" -> {
                            if (expectedNav != container.navidrome.session()) throw ApiException(ErrorKind.Unauthorized)
                            container.navidrome.addAll(playlist.remoteId, distinct)
                        }
                        "netease" -> {
                            if (expected != container.musicSession()) throw ApiException(ErrorKind.Unauthorized)
                            container.neteaseLibrary.addAll(playlist.id, distinct)
                        }
                        else -> {
                            if (expected != container.musicSession()) throw ApiException(ErrorKind.Unauthorized)
                            container.libraryRepository.add(playlist.id, distinct)
                        }
                    }
                    if (distinct.any { !it.privateLibrary }) container.libraryRepository.invalidate()
                }) {
                    is AppResult.Success -> {
                        val sameOwner = when (playlist.source) {
                            "kugou" -> expectedKugou == container.kugou.audioIdentity
                            "qqmusic" -> expectedQq == container.qqMusic.audioIdentity
                            "qishui" -> expectedQishui == container.qishui.audioIdentity
                            "navidrome" -> expectedNav == container.navidrome.session()
                            else -> expected == container.musicSession()
                        }
                        if (sameOwner) {
                            container.errorNotices.showMessage(successText)
                            notifyPlaylistAdded()
                        } else {
                            dismissPlaylistPicker()
                        }
                    }
                    is AppResult.Failure -> container.errorNotices.show(result.message)
                }
            } finally { busy.value = false }
        }
    }
    private var likeUndoNotice: Long? = null
    fun clearBatchFavoriteResult() {
        if (!batchFavorites.value.running) batchFavorites.value = BatchFavoriteState()
    }

    fun setSelectedFavorites(songs: List<Song>, liked: Boolean, onSuccess: () -> Unit = {}) {
        if (primaryLikeBusy.value) return
        val selected = distinctSelectedTracks(songs).filter(::supportsBatchLike)
        if (selected.isEmpty()) return
        val sources = selected.mapTo(mutableSetOf()) { it.musicSource }
        val actionLabel = if (sources == setOf(MusicSource.BILIBILI)) {
            if (liked) "点赞" else "取消点赞"
        } else {
            if (liked) "喜欢" else "取消喜欢"
        }
        val expectedMusic = container.musicSession()
        val expectedQq = container.qqMusic.audioIdentity
        val expectedKugou = container.kugou.audioIdentity
        val expectedQishui = container.qishui.audioIdentity
        val expectedBili = container.biliSession.revision.value
        val expectedNav = container.navidrome.session()
        val expectedEmby = container.emby.session()
        var touchedNonPrivate = false
        primaryLikeBusy.value = true
        batchFavorites.value = BatchFavoriteState(running = true, completed = 0, total = selected.size, label = actionLabel)
        likeUndoNotice?.let(container.errorNotices::clear); likeUndoNotice = null
        viewModelScope.launch {
            try {
                when (val result = dispatchBatchLikeBySource(
                    songs = selected,
                    liked = liked,
                    dispatchGroup = { source, group, reportGroupDone ->
                        when (source) {
                            MusicSource.NETEASE -> {
                                val native = container.primaryLibrary.resolveLikeNetease()
                                if (!native) throw ApiException(ErrorKind.NeteaseBindingRequired)
                                val uid = container.neteaseSongActions.boundUid(expectedMusic)
                                val outcome = setBatchFavorites(
                                    songs = group,
                                    liked = liked,
                                    checkOwner = {
                                        currentCoroutineContext().ensureActive()
                                        if (expectedMusic != container.musicSession() ||
                                            native != container.primaryLibrary.resolveLikeNetease()
                                        ) throw ApiException(ErrorKind.NeteaseSessionChanged)
                                    },
                                    write = { song, desired ->
                                        val id = io.github.currencortex.music.data.song.NeteaseSongActionsRepository.songId(song)
                                            ?: throw ApiException(ErrorKind.NotFound)
                                        container.neteaseSongActions.setLiked(id, desired, expectedMusic, song, expectedUid = uid)
                                        container.aggregateSync.mirrorFavoriteAsync(song, desired, origin = "direct")
                                    },
                                    progress = reportGroupDone,
                                )
                                if (outcome is AppResult.Failure) throw ApiException(outcome.kind, outcome.status, outcome.message)
                                touchedNonPrivate = true
                            }
                            MusicSource.QQ_MUSIC -> {
                                if (expectedQq != container.qqMusic.audioIdentity) throw ApiException(ErrorKind.AudioSourceChanged)
                                container.qqMusic.setLikedBatch(
                                    group,
                                    liked,
                                    onProgress = { done, _ -> reportGroupDone(done) },
                                    onSongWritten = { song -> container.aggregateSync.mirrorFavoriteAsync(song, liked, origin = "direct") },
                                )
                                touchedNonPrivate = true
                            }
                            MusicSource.KUGOU -> {
                                if (expectedKugou != container.kugou.audioIdentity) throw ApiException(ErrorKind.Unauthorized)
                                container.kugou.setLikedBatch(
                                    group,
                                    liked,
                                    onProgress = { done, _ -> reportGroupDone(done) },
                                    onSongWritten = { song -> container.aggregateSync.mirrorFavoriteAsync(song, liked, origin = "direct") },
                                )
                                touchedNonPrivate = true
                            }
                            MusicSource.QISHUI -> {
                                if (expectedQishui != container.qishui.audioIdentity) throw ApiException(ErrorKind.Unauthorized)
                                container.qishui.setLikedBatch(
                                    group,
                                    liked,
                                    onProgress = { done, _ -> reportGroupDone(done) },
                                    onSongWritten = { song -> container.aggregateSync.mirrorFavoriteAsync(song, liked, origin = "direct") },
                                )
                                touchedNonPrivate = true
                            }
                            MusicSource.BILIBILI -> {
                                container.bilibili.setLikedBatch(
                                    group,
                                    liked,
                                    expectedBili,
                                    onProgress = { done, _ -> reportGroupDone(done) },
                                    onSongWritten = { song -> container.aggregateSync.mirrorFavoriteAsync(song, liked, origin = "direct") },
                                )
                                touchedNonPrivate = true
                            }
                            MusicSource.NAVIDROME -> {
                                if (expectedNav != container.navidrome.session()) throw ApiException(ErrorKind.Unauthorized)
                                container.navidrome.setLikedBatch(group, liked)
                                reportGroupDone(group.size)
                            }
                            MusicSource.EMBY -> {
                                val access = container.emby.client.current()
                                group.forEachIndexed { index, song ->
                                    currentCoroutineContext().ensureActive()
                                    if (expectedEmby != container.emby.session()) throw ApiException(ErrorKind.Unauthorized)
                                    container.emby.setLiked(song, liked, access)
                                    reportGroupDone(index + 1)
                                }
                            }
                            else -> Unit
                        }
                    },
                    onProgress = { completed, total ->
                        batchFavorites.update { it.copy(completed = completed, total = total) }
                    },
                )) {
                    is AppResult.Success -> {
                        val sessionsStillMatch =
                            (MusicSource.NETEASE !in sources || expectedMusic == container.musicSession()) &&
                                (MusicSource.QQ_MUSIC !in sources || expectedQq == container.qqMusic.audioIdentity) &&
                                (MusicSource.KUGOU !in sources || expectedKugou == container.kugou.audioIdentity) &&
                                (MusicSource.QISHUI !in sources || expectedQishui == container.qishui.audioIdentity) &&
                                (MusicSource.BILIBILI !in sources || container.biliSession.isSameAuthSession(expectedBili)) &&
                                (MusicSource.NAVIDROME !in sources || expectedNav == container.navidrome.session()) &&
                                (MusicSource.EMBY !in sources || expectedEmby == container.emby.session())
                        if (sessionsStillMatch) {
                            container.errorNotices.showMessage("已${actionLabel} ${result.value} 首歌曲")
                            onSuccess()
                        }
                    }
                    is AppResult.Failure -> {
                        batchFavorites.update { it.copy(error = result.message) }
                        container.errorNotices.show(result.message)
                    }
                }
            } finally {
                if (touchedNonPrivate) container.libraryRepository.invalidate()
                batchFavorites.update { it.copy(running = false) }
                primaryLikeBusy.value = false
            }
        }
    }

    fun togglePrimaryLike(song: Song, undoable: Boolean = false, desiredLiked: Boolean? = null) {
        if (song.musicSource == MusicSource.BILIBILI) {
            if (primaryLikeBusy.value) return
            val revision = container.biliSession.revision.value
            primaryLikeBusy.value = true
            viewModelScope.launch {
                try {
                    val result = appResult { container.bilibili.toggleLike(song, revision, desiredLiked) }
                    if (container.biliSession.isSameAuthSession(revision)) {
                        if (result is AppResult.Success) {
                            container.aggregateSync.mirrorFavoriteAsync(song, result.value, origin = "direct")
                        }
                        message.value = when (result) {
                            is AppResult.Success -> if (result.value) "已点赞" else "已取消点赞"
                            is AppResult.Failure -> result.message
                        }
                    }
                } finally { primaryLikeBusy.value = false }
            }
            return
        }
        if (primaryLikeBusy.value || song.video) return
        primaryLikeBusy.value = true
        likeUndoNotice?.let(container.errorNotices::clear); likeUndoNotice = null
        val expected = container.musicSession()
        val expectedQq = container.qqMusic.audioIdentity
        val expectedKugou = container.kugou.audioIdentity
        val expectedQishui = container.qishui.audioIdentity
        var restore: (suspend () -> Unit)? = null
        viewModelScope.launch {
            try {
                when (val result = appResult {
                    if (song.musicSource == io.github.currencortex.music.data.song.MusicSource.KUGOU) {
                        val kugouIdentity = container.kugou.audioIdentity
                        restore = {
                            if (kugouIdentity != container.kugou.audioIdentity) throw ApiException(ErrorKind.Unauthorized)
                            container.kugou.toggleLiked(song, true)
                            container.aggregateSync.mirrorFavoriteAsync(song, true, origin = "direct")
                            Unit
                        }
                        return@appResult container.kugou.toggleLiked(song, desiredLiked).also {
                            container.aggregateSync.mirrorFavoriteAsync(song, it, origin = "direct")
                        }
                    }
                    if (song.musicSource == io.github.currencortex.music.data.song.MusicSource.QQ_MUSIC) {
                        val qqIdentity = container.qqMusic.audioIdentity
                        restore = {
                            if (qqIdentity != container.qqMusic.audioIdentity) throw ApiException(ErrorKind.Unauthorized)
                            container.qqMusic.toggleLiked(song, true)
                            container.aggregateSync.mirrorFavoriteAsync(song, true, origin = "direct")
                            Unit
                        }
                        return@appResult container.qqMusic.toggleLiked(song, desiredLiked).also {
                            container.aggregateSync.mirrorFavoriteAsync(song, it, origin = "direct")
                        }
                    }
                    if (song.musicSource == io.github.currencortex.music.data.song.MusicSource.QISHUI) {
                        val qishuiIdentity = container.qishui.audioIdentity
                        restore = {
                            if (qishuiIdentity != container.qishui.audioIdentity) throw ApiException(ErrorKind.Unauthorized)
                            container.qishui.setLiked(song, true)
                            container.aggregateSync.mirrorFavoriteAsync(song, true, origin = "direct")
                            Unit
                        }
                        return@appResult container.qishui.toggleLiked(song, desiredLiked).also {
                            container.aggregateSync.mirrorFavoriteAsync(song, it, origin = "direct")
                        }
                    }
                    if (song.musicSource == io.github.currencortex.music.data.song.MusicSource.EMBY) {
                        val embySession = container.emby.session()
                        restore = {
                            if (embySession != container.emby.session()) throw ApiException(ErrorKind.Unauthorized)
                            container.emby.setLiked(song, true); Unit
                        }
                        return@appResult container.emby.toggleLike(song)
                    }
                    if (song.musicSource == io.github.currencortex.music.data.song.MusicSource.NAVIDROME) {
                        val navSession = container.navidrome.session()
                        restore = {
                            if (navSession != container.navidrome.session()) throw ApiException(ErrorKind.Unauthorized)
                            container.navidrome.setLiked(song, true); Unit
                        }
                        return@appResult container.navidrome.toggleLike(song)
                    }
                    if (expected != container.musicSession()) throw ApiException(ErrorKind.Unauthorized)
                    if (song.musicSource == io.github.currencortex.music.data.song.MusicSource.NETEASE) {
                        val id = io.github.currencortex.music.data.song.NeteaseSongActionsRepository.songId(song) ?: throw ApiException(ErrorKind.NotFound)
                        val uid = container.neteaseSongActions.boundUid(expected)
                        restore = {
                            container.neteaseSongActions.setLiked(id, true, expected, song, expectedUid = uid)
                            container.aggregateSync.mirrorFavoriteAsync(song, true, origin = "direct")
                        }
                        container.neteaseSongActions.toggleLiked(id, song).also {
                            container.aggregateSync.mirrorFavoriteAsync(song, it, origin = "direct")
                        }
                    } else {
                        restore = {
                            when (val write = container.libraryRepository.setLiked(song, true)) {
                                is AppResult.Failure -> throw ApiException(write.kind)
                                is AppResult.Success -> Unit
                            }
                        }
                        when (val write = container.libraryRepository.toggleLike(song)) {
                        is AppResult.Success -> container.libraryRepository.statuses.value[song.id]?.liked == true
                        is AppResult.Failure -> throw ApiException(write.kind)
                        }
                    }
                }) {
                    is AppResult.Success -> if (expected == container.musicSession() && expectedQq == container.qqMusic.audioIdentity &&
                        expectedKugou == container.kugou.audioIdentity && expectedQishui == container.qishui.audioIdentity) {
                        if (!song.privateLibrary) container.libraryRepository.invalidate()
                        if (undoable && !result.value) {
                            val restoreLike = requireNotNull(restore)
                            likeUndoNotice = container.errorNotices.showUndo("已取消喜欢") {
                                if (!primaryLikeBusy.value && expected == container.musicSession()) {
                                    primaryLikeBusy.value = true
                                    viewModelScope.launch {
                                        try {
                                            when (val undone = appResult {
                                                if (expected != container.musicSession()) throw ApiException(ErrorKind.Unauthorized)
                                                restoreLike()
                                            }) {
                                                is AppResult.Success -> if (expected == container.musicSession()) {
                                                    if (!song.privateLibrary) container.libraryRepository.invalidate()
                                                    container.errorNotices.showMessage("已恢复喜欢")
                                                }
                                                is AppResult.Failure -> if (expected == container.musicSession()) container.errorNotices.show(undone.kind.message)
                                            }
                                        } finally { primaryLikeBusy.value = false }
                                    }
                                }
                            }
                        } else message.value = if (result.value) "已加入我喜欢" else "已取消喜欢"
                    }
                    is AppResult.Failure -> if (expected == container.musicSession() && expectedQq == container.qqMusic.audioIdentity &&
                        expectedKugou == container.kugou.audioIdentity && expectedQishui == container.qishui.audioIdentity) container.errorNotices.show(result.message)
                }
            } finally { primaryLikeBusy.value = false }
        }
    }
    fun create(name: String, description: String, done: () -> Unit) = action("歌单已创建") {
        if (container.nativeNetease != null && container.primaryLibrary.resolveNetease()) container.neteaseLibrary.create(name)
        else container.libraryRepository.create(name, description)
        done()
    }
    fun action(success: String, block: suspend () -> Unit) {
        if (busy.value) return
        busy.value = true
        val expected = container.musicSession()
        val expectedQq = container.qqMusic.audioIdentity
        val expectedKugou = container.kugou.audioIdentity
        val expectedQishui = container.qishui.audioIdentity
        viewModelScope.launch {
            try {
                when (val r = appResult {
                    if (expected != container.musicSession() || expectedQq != container.qqMusic.audioIdentity ||
                        expectedKugou != container.kugou.audioIdentity || expectedQishui != container.qishui.audioIdentity)
                        throw ApiException(ErrorKind.Unauthorized)
                    block()
                }) {
                    is AppResult.Success -> if (expected == container.musicSession() && expectedQq == container.qqMusic.audioIdentity &&
                        expectedKugou == container.kugou.audioIdentity && expectedQishui == container.qishui.audioIdentity) message.value = success
                    is AppResult.Failure -> if (expected == container.musicSession() && expectedQq == container.qqMusic.audioIdentity &&
                        expectedKugou == container.kugou.audioIdentity && expectedQishui == container.qishui.audioIdentity) container.errorNotices.show(r.message)
                }
            } finally { busy.value = false }
        }
    }
    fun refreshSearchLikes(songs: List<Song>) = viewModelScope.launch { appResult {
        val qq = songs.filter { it.musicSource == io.github.currencortex.music.data.song.MusicSource.QQ_MUSIC }
        if (qq.isNotEmpty() && container.qqMusic.state.value.loggedIn) container.qqMusic.refreshLiked(qq)
        val kugou = songs.filter { it.musicSource == io.github.currencortex.music.data.song.MusicSource.KUGOU }
        if (kugou.isNotEmpty() && container.kugou.state.value.loggedIn) container.kugou.refreshLiked(kugou)
        val qishui = songs.filter { it.musicSource == io.github.currencortex.music.data.song.MusicSource.QISHUI }
        if (qishui.isNotEmpty() && container.qishui.state.value.hasAccountSession) container.qishui.refreshLiked(qishui)
        val online = songs.filter { !it.privateLibrary && it.musicSource == io.github.currencortex.music.data.song.MusicSource.NETEASE }
        if (online.isEmpty()) return@appResult
        if (container.primaryLibrary.resolveLikeNetease()) container.neteaseSongActions.likedIds()
    } }
    fun refreshStatuses(songs: List<Song>) = viewModelScope.launch { appResult {
        val legacySongs = songs.filterNot { it.musicSource in setOf(io.github.currencortex.music.data.song.MusicSource.EMBY, io.github.currencortex.music.data.song.MusicSource.NAVIDROME,
            io.github.currencortex.music.data.song.MusicSource.LOCAL, io.github.currencortex.music.data.song.MusicSource.QQ_MUSIC,
            io.github.currencortex.music.data.song.MusicSource.KUGOU, io.github.currencortex.music.data.song.MusicSource.QISHUI,
            io.github.currencortex.music.data.song.MusicSource.BILIBILI) }
        if (legacySongs.isEmpty()) return@appResult
        if (container.primaryLibrary.resolveLikeNetease()) container.neteaseSongActions.likedIds()
    } }
}

data class LibraryDetailState(val loading: Boolean = true, val title: String = "", val description: String = "", val cover: String = "",
    val songs: List<Song> = emptyList(), val playlist: Playlist? = null, val albums: List<Album> = emptyList(),
    val more: Boolean = false, val moreAlbums: Boolean = false, val mv: MvDto? = null, val error: String? = null,
    val loaded: Boolean = false, val refreshing: Boolean = false, val refreshError: String? = null,
    val qishuiNextOffset: Int = 0, val biliPage: Int = 0,
    val isAggregatePlaylist: Boolean = false,
    val providerCounts: Map<String, Int> = emptyMap(),
    val selectedProvider: String? = null)

class LibraryDetailViewModel(val container: AppContainer, val route: String) : ViewModel() {
    /** Explicit play intent: warm the shared URL/initial-byte cache without touching transport. */
    fun preloadForPlayback(song: Song): Job = viewModelScope.launch {
        if (song.video || container.playerController.state.value.mode != io.github.currencortex.music.core.media.PlayerMode.LOCAL) return@launch
        try {
            withTimeoutOrNull(5_000) {
                val settings = container.musicSettings.state.value
                if (container.audioCache.clearing.value) return@withTimeoutOrNull
                val quality = settings.qualityFor(song.musicSource, container.playbackNetworkStatus.value.kind)
                val audio = container.audioSources.resolve(container.prepareAudioRequest(song, quality))
                container.audioCache.preload(audio.key, audio.source)
            }
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { container.logger.info("Player", "Selected audio preload unavailable; playback will use the normal load path") }
    }

    fun hideRecommendation(song: Song) {
        state.update { current -> current.copy(songs = current.songs.filterNot {
            it.id == song.id && it.musicSource == song.musicSource
        }) }
    }

    private fun firstFrame(): LibraryDetailState {
        val empty = LibraryDetailState()
        if (!container.sessionRestored.isCompleted) return empty
        if (route == "lib/daily" || route == "lib/foryou") {
            val daily = container.libraryRepository.cachedDaily() ?: return empty
            val today = route == "lib/daily"
            return LibraryDetailState(loading = false, loaded = true, title = if (today) "每日推荐" else "猜你喜欢",
                songs = if (today) daily.songs else daily.forYou)
        }
        val key = route.substringAfterLast('/').toLongOrNull() ?: return empty
        val playlist = when (route) {
            "lib/playlist/$key" -> container.libraryRepository.cachedPlaylist(key)
            "lib/ncmplaylist/$key" -> container.neteaseLibrary.cachedPlaylist(key)
            else -> null
        } ?: return empty
        return LibraryDetailState(loading = false, loaded = true, title = playlist.name, description = playlist.description,
            cover = playlist.cover, songs = playlist.songs, playlist = playlist)
    }
    val state = MutableStateFlow(firstFrame())
    val playbackMode = container.playerController.state.map { it.mode }.distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), container.playerController.state.value.mode)
    private var task: Job? = null
    private var kugouUserPlaylistPage = 0
    private var kugouPagedOffset = 0
    private val kind = if (route == "qq/recently-played") "recent" else route.split('/')[1]
    val id = route.substringAfterLast('/').toLongOrNull() ?: 0
    private val qqPlaylist = route in setOf("qq/foryou", "qq/likes", "qq/recent", "qq/recently-played") || kind == "playlist" && route.startsWith("qq/")
    private val qqDaily = route == "qq/daily"
    private val qqChart = kind == "chart" && route.startsWith("qq/")
    private val qqMv = kind == "mv" && route.startsWith("qq/")
    private val qqNative = qqPlaylist || qqDaily || qqChart || qqMv
    private val qqLikedSongs = route == "qq/likes"
    private val kugouNative = route.startsWith("kugou/") && (
        kind in setOf("playlist", "user-playlist", "rank", "album", "mv") ||
            route in setOf("kugou/daily", "kugou/new", "kugou/likes", "kugou/recent")
        )
    private val kugouLikedSongs = route == "kugou/likes"
    private val qishuiNative = route.startsWith("qishui/") && (
        kind in setOf("playlist", "artist", "scene", "search") ||
            route in setOf("qishui/explore", "qishui/foryou", "qishui/likes", "qishui/recent")
        )
    private val aggregateFavorites = route == "lib/aggregate-favorites"
    private val aggregateCustom = route.startsWith("lib/aggregate/")
    private val aggregatePlaylist = aggregateFavorites || aggregateCustom
    private val biliNative = route.startsWith("bili/")
    private val qishuiLikedSongs = route == "qishui/likes"

    fun selectProviderFilter(provider: String?) {
        val next = provider?.takeIf(String::isNotBlank)
        state.update { it.copy(selectedProvider = next) }
    }
    val remotePlaylistId = java.net.URLDecoder.decode(route.substringAfterLast('/'), "UTF-8")
    fun editable(playlist: Playlist?, accountId: Long) = playlist?.let {
        if (it.source == "kugou") it.nativeOwned && !it.nativeLiked && container.kugou.state.value.loggedIn else
        if (it.source == "qqmusic") it.nativeOwned && !it.nativeLiked && container.qqMusic.state.value.loggedIn else
        if (it.source in setOf("qishui", "bilibili", "aggregate")) false else
        if (it.source == "netease") it.nativeOwned && !it.nativeLiked &&
            container.bindingRepository.state.value?.let { binding ->
                binding.bound && !binding.stale && it.ownerId == binding.profile?.uid
            } == true
        else it.editable(accountId)
    } == true
    fun removable(playlist: Playlist?, accountId: Long) = playlist?.let {
        if (it.source == "kugou") !it.nativeLiked && container.kugou.state.value.loggedIn && (it.nativeOwned || it.nativeSubscribed) else
        if (it.source == "qqmusic") it.nativeOwned && !it.nativeLiked && container.qqMusic.state.value.loggedIn else
        if (it.source in setOf("qishui", "bilibili", "aggregate")) false else
        if (it.source == "netease") !it.nativeLiked &&
            container.bindingRepository.state.value?.let { binding ->
                val uid = binding.profile?.uid ?: 0L
                binding.bound && !binding.stale && uid > 0 &&
                    (if (it.nativeOwned) it.ownerId == uid else it.nativeSubscribed)
            } == true
        else it.editable(accountId)
    } == true
    fun subscribable(playlist: Playlist?) = playlist?.takeUnless {
        qqLikedSongs || kugouLikedSongs || qqChart || it.source in setOf("qishui", "aggregate")
    }?.let {
        (it.source == "kugou" && !it.nativeOwned && !it.nativeLiked && container.kugou.state.value.loggedIn) ||
        (it.source == "qqmusic" && !it.nativeOwned && !it.nativeLiked && container.qqMusic.state.value.loggedIn) ||
        (it.source == "netease" && !it.nativeOwned && !it.nativeLiked &&
            container.bindingRepository.state.value?.let { binding ->
                binding.bound && !binding.stale && (binding.profile?.uid ?: 0L) > 0
            } == true)
    } == true
    suspend fun subscribe() {
        val playlist = state.value.playlist ?: throw ApiException(ErrorKind.NotFound)
        if (!subscribable(playlist)) throw ApiException(ErrorKind.Forbidden)
        if (playlist.source in setOf("qishui", "bilibili", "aggregate")) throw ApiException(ErrorKind.Forbidden)
        if (playlist.source == "kugou") container.kugou.subscribePlaylist(playlist)
        else if (playlist.source == "qqmusic") container.qqMusic.subscribePlaylist(playlist.remoteId, true)
        else container.neteaseLibrary.subscribe(playlist.id)
    }
    suspend fun unsubscribeQqPlaylist() {
        val playlist = state.value.playlist ?: throw ApiException(ErrorKind.NotFound)
        if (playlist.source != "qqmusic") throw ApiException(ErrorKind.Forbidden)
        container.qqMusic.subscribePlaylist(playlist.remoteId, false)
    }
    suspend fun rename(name: String) {
        val playlist = state.value.playlist ?: throw ApiException(ErrorKind.NotFound)
        if (playlist.source in setOf("qishui", "bilibili", "aggregate")) throw ApiException(ErrorKind.Forbidden)
        if (playlist.source == "kugou") {
            val listId = playlist.remoteId.toIntOrNull() ?: throw ApiException(ErrorKind.NotFound)
            container.kugou.renamePlaylist(listId, name)
        }
        else if (playlist.source == "qqmusic") container.qqMusic.renamePlaylist(playlist.remoteId, name)
        else if (playlist.source == "netease") container.neteaseLibrary.rename(id, name)
        else container.libraryRepository.rename(id, name)
    }
    suspend fun delete() {
        val playlist = state.value.playlist ?: throw ApiException(ErrorKind.NotFound)
        if (playlist.source in setOf("qishui", "bilibili", "aggregate")) throw ApiException(ErrorKind.Forbidden)
        if (playlist.source == "kugou") {
            if (playlist.nativeOwned) {
                val listId = playlist.remoteId.toIntOrNull() ?: playlist.id.toInt()
                container.kugou.deletePlaylist(listId)
            } else {
                container.kugou.unsubscribePlaylist(playlist)
            }
        }
        else if (playlist.source == "qqmusic") container.qqMusic.deletePlaylist(playlist.remoteId)
        else if (playlist.source == "netease") {
            if (playlist.nativeOwned) container.neteaseLibrary.delete(id)
            else container.neteaseLibrary.unsubscribe(id)
        }
        else container.libraryRepository.delete(id)
    }
    fun canRemoveSelectedSongs(
        playlist: Playlist?,
        accountId: Long = container.accountRepository.state.value.account?.id ?: 0L,
    ): Boolean {
        val target = playlist ?: return false
        if (target.nativeLiked) return false
        return when (target.source) {
            "qishui" -> route.startsWith("qishui/playlist/") &&
                container.qishui.state.value.hasAccountSession && target.nativeOwned
            "bilibili" -> route.startsWith("bili/folder/") &&
                container.biliSession.loggedIn && target.nativeOwned
            "kugou" -> route.startsWith("kugou/user-playlist/") && editable(target, accountId)
            "qqmusic" -> route.startsWith("qq/playlist/") && editable(target, accountId)
            "netease" -> route.startsWith("lib/ncmplaylist/") && editable(target, accountId)
            "aggregate" -> false
            else -> route.startsWith("lib/playlist/") && target.editable(accountId)
        }
    }

    suspend fun removeSelectedTracks(songs: List<Song>): AppResult<Unit> {
        if (songs.isEmpty()) return AppResult.Success(Unit)
        val playlist = state.value.playlist ?: return AppResult.Failure(ErrorKind.NotFound)
        val accountId = container.accountRepository.state.value.account?.id ?: 0L
        if (!canRemoveSelectedSongs(playlist, accountId)) return AppResult.Failure(ErrorKind.Forbidden)
        val distinct = distinctSelectedTracks(songs)
        val result = appResult<Unit> {
            when (playlist.source) {
                "qishui" -> container.qishui.removeFromPlaylist(playlist.remoteId.ifBlank { remotePlaylistId }, distinct)
                "bilibili" -> {
                    val mediaId = playlist.id.takeIf { it > 0L }
                        ?: route.substringAfterLast('/').toLongOrNull()
                        ?: throw ApiException(ErrorKind.NotFound)
                    container.bilibili.removeFromFolder(mediaId, distinct, container.biliSession.revision.value)
                }
                "kugou" -> {
                    val listId = playlist.remoteId.toIntOrNull()
                        ?: remotePlaylistId.toIntOrNull()
                        ?: throw ApiException(ErrorKind.NotFound)
                    container.kugou.removeSongsFromPlaylist(listId, songs)
                }
                "qqmusic" -> container.qqMusic.removeFromPlaylist(playlist.remoteId.ifBlank { remotePlaylistId }, distinct)
                "netease" -> container.primaryLibrary.removeAll(id, distinct, playlist.source)
                else -> container.primaryLibrary.removeAll(id, distinct, playlist.source)
            }
        }
        if (result is AppResult.Success) {
            if (playlist.source == "qqmusic" || task?.isActive != true) reload(force = true)
            val feedback = if (playlist.source == "bilibili") {
                "已从收藏夹移出 ${distinct.size} 个视频"
            } else {
                val removedCount = if (playlist.source == "kugou") songs.size else distinct.size
                "已从歌单移出 $removedCount 首歌曲"
            }
            container.errorNotices.showMessage(feedback)
        }
        return result
    }

    fun removeSelectedSongs(songs: List<Song>, onSuccess: () -> Unit = {}) {
        if (songs.isEmpty()) return
        viewModelScope.launch {
            when (val result = removeSelectedTracks(songs)) {
                is AppResult.Success -> onSuccess()
                is AppResult.Failure -> container.errorNotices.show(result.message)
            }
        }
    }

    suspend fun remove(song: Song) {
        val playlist = state.value.playlist ?: throw ApiException(ErrorKind.NotFound)
        if (playlist.source == "aggregate") throw ApiException(ErrorKind.Forbidden)
        if (playlist.source == "bilibili") {
            if (!canRemoveSelectedSongs(playlist)) throw ApiException(ErrorKind.Forbidden)
            val mediaId = playlist.id.takeIf { it > 0L }
                ?: route.substringAfterLast('/').toLongOrNull()
                ?: throw ApiException(ErrorKind.NotFound)
            container.bilibili.removeFromFolder(mediaId, listOf(song), container.biliSession.revision.value)
            return
        }
        if (playlist.source == "qishui") {
            if (!container.qishui.state.value.hasAccountSession || !playlist.nativeOwned || playlist.nativeLiked)
                throw ApiException(ErrorKind.Forbidden)
            container.qishui.removeFromPlaylist(playlist.remoteId, listOf(song))
            return
        }
        if (playlist.source == "kugou") {
            val listId = playlist.remoteId.toIntOrNull() ?: throw ApiException(ErrorKind.NotFound)
            container.kugou.removeSongFromPlaylist(listId, song)
        }
        else if (playlist.source == "qqmusic") container.qqMusic.removeFromPlaylist(playlist.remoteId, listOf(song))
        else if (playlist.source == "netease") container.neteaseLibrary.remove(id, song)
        else container.libraryRepository.remove(id, song)
    }
    private val recentStore = when (route) {
        "qq/recently-played" -> container.qqRecent
        "kugou/recent" -> container.kugouRecent
        "bili/recent" -> container.biliRecent
        "qishui/recent" -> container.qishuiRecent
        else -> null
    }
    private fun recentOwner() = when (route) {
        "qq/recently-played" -> container.qqMusic.state.value.uin
        "kugou/recent" -> container.kugou.state.value.userId.takeIf { it > 0 }?.toString().orEmpty()
        "bili/recent" -> container.biliSession.profile?.mid?.toString().orEmpty()
        "qishui/recent" -> container.qishui.state.value.effectiveUserId
        else -> ""
    }
    private val recentFeed = RecentPlaybackFeed()

    init {
        // LocalMusicScreen owns MediaStore scanning/permission state and uses the same
        // playlist renderer. Cloud account/library revisions must not trigger a lookup.
        if (biliNative) viewModelScope.launch {
            container.sessionRestored.await()
            combine(container.biliSession.revision, container.bilibili.changes) { revision, changes ->
                revision to if (kind == "folder") changes else 0L
            }.distinctUntilChanged().collect {
                task?.cancel()
                state.value = LibraryDetailState()
                recentFeed.reset()
                reload()
            }
        } else if (kind != "local" && kind != "cached" && !qishuiLikedSongs) viewModelScope.launch {
            container.sessionRestored.await()
            var identity: List<Any?>? = null
            combine(container.accountRepository.state.map { it.account?.id }.distinctUntilChanged(),
                container.musicSettings.state.map { it.server }.distinctUntilChanged(), container.libraryRepository.revision,
                container.primaryLibrary.identity, container.neteaseLibrary.revision,
                container.qqMusic.state.map { if (qqNative) it.revision to it.uin else 0L to "" }.distinctUntilChanged(),
                container.accountRepository.sessionRevision,
                // Native heart changes update the row icons directly. They do not change
                // a CurrentMusic playlist's membership, including during bulk imports.
                container.neteaseSongActions.revision.map { if (kind == "playlist") 0L else it }.distinctUntilChanged()) { keys -> keys.toList() }
                .combine(container.neteaseSessions.state.map { it.profile?.uid }.distinctUntilChanged()) { keys, uid -> keys + uid }
                .combine(container.kugou.state.map { if (kugouNative) it.revision to it.userId else 0L to 0L }.distinctUntilChanged()) { keys, rev -> keys + rev }
                .combine(container.kugou.playlistRevision.map { if (kugouNative) it else 0L }.distinctUntilChanged()) { keys, rev -> keys + rev }
                .combine(container.qishui.state.map { if (qishuiNative) it.revision to it.effectiveUserId else 0L to "" }.distinctUntilChanged()) { keys, rev -> keys + rev }
                .combine(container.qishui.playlistRevision.map { if (qishuiNative) it else 0L }.distinctUntilChanged()) { keys, rev -> keys + rev }
                .combine(container.aggregateLibrary.revision.map { if (aggregatePlaylist) it else 0L }.distinctUntilChanged()) { keys, rev -> keys + rev }
                .collectLatest { keys ->
                    val nextIdentity = when {
                        qqNative -> keys + container.qqMusic.audioIdentity
                        kugouNative -> keys + container.kugou.audioIdentity
                        qishuiNative -> keys + container.qishui.audioIdentity
                        else -> keys.take(2) + listOfNotNull(keys[5], keys.getOrNull(8))
                    }
                    if (identity != nextIdentity) {
                        task?.cancel()
                        aggregateBackfillJob = null
                        kugouUserPlaylistPage = 0
                        kugouPagedOffset = 0
                        state.value = firstFrame()
                        recentFeed.reset()
                    } else if (aggregateFavorites) {
                        // Defer revision-triggered reloads while an explicit multi-provider backfill is active.
                        while (aggregateBackfillJob?.isActive == true) {
                            aggregateBackfillJob?.join()
                        }
                    }
                    identity = nextIdentity
                    reload()
                }
        }
        if (qishuiLikedSongs) viewModelScope.launch {
            container.sessionRestored.await()
            var ownerRevision: Long? = null
            combine(
                container.qishui.state.map { it.revision }.distinctUntilChanged(),
                container.qishui.likedPlaylistRevision,
            ) { owner, likes -> owner to likes }.collectLatest { (owner, _) ->
                val ownerChanged = ownerRevision != owner
                if (ownerChanged) {
                    task?.cancel()
                    state.value = LibraryDetailState()
                    ownerRevision = owner
                } else {
                    // A foreground refresh can replace the task while this collector is waiting.
                    while (task?.isActive == true) task?.join()
                }
                reload(force = ownerChanged)
            }
        }
    }
    init {
        recentStore?.let { store ->
            viewModelScope.launch {
                store.revision.collect {
                    val owner = recentOwner()
                    val local = store.loadSongs(owner)
                    val merged = if (state.value.loaded) recentFeed.mergeIfCurrent(owner, local) else null
                    if (merged != null) {
                        state.update { it.copy(songs = merged, cover = merged.firstOrNull { song -> song.cover.isNotBlank() }?.cover.orEmpty()) }
                    } else if (task?.isActive != true && local.isNotEmpty()) reload()
                }
            }
        }
    }

    private var qishuiLikesRefreshingFromServer = false
    private var aggregateBackfillJob: Job? = null

    fun reload(more: Boolean = false, force: Boolean = false) {
        // An explicit refresh can replace a cache-only update, while repeated pulls share a network fetch.
        if (force && task?.isActive == true && (!qishuiLikedSongs || qishuiLikesRefreshingFromServer)) return
        task?.cancel()
        qishuiLikesRefreshingFromServer = qishuiLikedSongs && force
        val biliRevision = container.biliSession.revision.value
        val expectedQqIdentity = if (qqNative) container.qqMusic.audioIdentity else null
        val expectedKugouIdentity = if (kugouNative) container.kugou.audioIdentity else null
        val expectedQishuiIdentity = if (qishuiNative) container.qishui.audioIdentity else null
        val previous = state.value
        state.value = previous.copy(loading = !previous.loaded || more,
            refreshing = previous.loaded && !more, error = null, refreshError = null)
        var completedKugouUserPlaylistPage: Int? = null
        var completedKugouOffset: Int? = null
        var completedRemoteRecent: List<Song>? = null
        val expectedRecentOwner = recentOwner()
        val job = viewModelScope.launch(start = CoroutineStart.LAZY) {
            when (val result = appResult {
                when (kind) {
                    "aggregate-favorites" if aggregateFavorites -> {
                        if (force) {
                            runCatching { container.aggregateSync.syncAllLoggedInPlatforms(force = true) }
                        }
                        val page = container.aggregateLibrary.allFavorites()
                        val pl = Playlist(
                            id = page.resource.id.substringAfter(':').toLongOrNull() ?: 0L,
                            name = page.resource.name.ifBlank { "流声聚合歌单" },
                            description = page.resource.description.ifBlank { "全平台「我喜欢」自动聚合歌单" },
                            cover = page.resource.artwork.ifBlank { page.songs.firstOrNull { it.cover.isNotBlank() }?.cover.orEmpty() },
                            source = "aggregate",
                            ownerId = container.accountRepository.state.value.account?.id ?: 0L,
                            count = page.resource.trackCount.takeIf { it > 0 } ?: page.songs.size,
                            songs = page.songs,
                            nativeOwned = true,
                            nativeLiked = true,
                            remoteId = page.resource.id,
                        )
                        previous.copy(
                            title = pl.name,
                            description = pl.description,
                            cover = pl.cover,
                            songs = page.songs,
                            playlist = pl,
                            more = false,
                            isAggregatePlaylist = true,
                            providerCounts = page.providerCounts,
                        )
                    }
                    "aggregate" if aggregateCustom -> {
                        val aggId = route.removePrefix("lib/aggregate/")
                        val page = container.aggregateLibrary.playlistDetail(aggId)
                        val pl = Playlist(
                            id = page.resource.id.substringAfter(':').toLongOrNull() ?: 0L,
                            name = page.resource.name.ifBlank { "流声聚合歌单" },
                            description = page.resource.description,
                            cover = page.resource.artwork.ifBlank { page.songs.firstOrNull { it.cover.isNotBlank() }?.cover.orEmpty() },
                            source = "aggregate",
                            ownerId = container.accountRepository.state.value.account?.id ?: 0L,
                            count = page.resource.trackCount.takeIf { it > 0 } ?: page.songs.size,
                            songs = page.songs,
                            nativeOwned = true,
                            nativeLiked = page.resource.isFavorites,
                            remoteId = page.resource.id,
                        )
                        previous.copy(
                            title = pl.name,
                            description = pl.description,
                            cover = pl.cover,
                            songs = page.songs,
                            playlist = pl,
                            more = false,
                            isAggregatePlaylist = true,
                            providerCounts = page.providerCounts,
                        )
                    }
                    in setOf("daily", "chart", "new") if biliNative -> {
                        val songs = container.bilibili.homeSection(route, biliRevision, force)
                        val title = when (kind) {
                            "chart" -> "音乐热榜"
                            "new" -> "音乐区上新"
                            else -> "每日推荐"
                        }
                        previous.copy(title = title, cover = songs.firstOrNull()?.cover.orEmpty(), songs = songs)
                    }
                    in setOf("folder", "season", "later") if biliNative -> {
                        val number = if (more) previous.biliPage + 1 else 1
                        val page = container.bilibili.library(route, number, biliRevision)
                        val tracks = if (more) (previous.songs + page.songs).distinctBy(Song::id) else page.songs
                        val name = page.title.ifBlank { when (kind) {
                            "later" -> "稍后再看"
                            "season" -> "收藏的合集"
                            else -> "收藏夹"
                        } }
                        val cover = page.cover.ifBlank { tracks.firstOrNull()?.cover.orEmpty() }
                        val playlist = if (kind == "later") null else Playlist(id, name, page.description,
                            cover, "bilibili", 0L, maxOf(page.total, tracks.size), tracks,
                            nativeOwned = page.owned, remoteId = route)
                        previous.copy(title = name, description = page.description, cover = cover, songs = tracks,
                            more = page.hasMore, playlist = playlist, biliPage = number)
                    }
                    "daily" if qqDaily -> {
                        val songs = container.qqMusic.daily().songs
                        previous.copy(title = if (container.qqMusic.state.value.loggedIn) "每日推荐" else "新歌推荐",
                            description = if (container.qqMusic.state.value.loggedIn) "今天的专属歌单" else "QQ 音乐新歌推荐",
                            cover = songs.firstOrNull { it.cover.isNotBlank() }?.cover.orEmpty(),
                            songs = songs)
                    }
                    "daily" if kugouNative -> {
                        val songs = container.kugou.daily().songs
                        previous.copy(title = "每日推荐", description = "今天的专属酷狗推荐",
                            cover = songs.firstOrNull { it.cover.isNotBlank() }?.cover.orEmpty(),
                            songs = songs)
                    }
                    "new" if kugouNative -> {
                        val songs = container.kugou.newSongs()
                        previous.copy(title = "新歌速递", description = "酷狗音乐热门新歌",
                            cover = songs.firstOrNull { it.cover.isNotBlank() }?.cover.orEmpty(),
                            songs = songs)
                    }
                    "foryou" if route == "qq/foryou" -> {
                        val songs = if (container.qqMusic.state.value.loggedIn) container.qqMusic.guessYouLike() else emptyList()
                        previous.copy(title = "猜你喜欢", description = "沿着喜欢的旋律继续探索",
                            cover = songs.firstOrNull { it.cover.isNotBlank() }?.cover.orEmpty(), songs = songs)
                    }
                    "foryou" if route == "qishui/foryou" -> {
                        val fetched = container.qishui.personalFm(preference = "familiar", first = !more, limit = 100)
                        previous.copy(title = "猜你喜欢", description = "沿着喜欢的旋律继续探索",
                            cover = fetched.firstOrNull { it.cover.isNotBlank() }?.cover.orEmpty(),
                            songs = if (more) (previous.songs + fetched).distinctBy(Song::id) else fetched,
                            more = fetched.size >= 20)
                    }
                    "daily", "foryou" -> container.libraryRepository.daily(fresh = force).let { previous.copy(title = if (kind == "daily") "每日推荐" else "猜你喜欢", songs = if (kind == "daily") it.songs else it.forYou) }
                    "likes" if qqLikedSongs -> {
                        val songs = container.qqMusic.likedSongs(fresh = force)
                        val playlist = io.github.currencortex.music.data.library.Playlist(
                            0L, "我喜欢的音乐", "QQ 音乐收藏的歌曲", "", "qqmusic", 0, songs.size, songs,
                            nativeOwned = true, nativeLiked = true)
                        previous.copy(title = playlist.name, description = playlist.description,
                            cover = songs.firstOrNull { it.cover.isNotBlank() }?.cover.orEmpty(),
                            songs = songs, playlist = playlist, more = false)
                    }
                    "likes" if kugouLikedSongs -> {
                        if (!container.kugou.state.value.loggedIn) {
                            throw ApiException(ErrorKind.Unauthorized, userMessage = "请先登录酷狗音乐账号")
                        }
                        val songs = container.kugou.likedSongs(fresh = force)
                        val playlist = Playlist(
                            io.github.currencortex.music.data.kugou.KugouProtocol.LIKED_LIST_ID.toLong(),
                            "我喜欢", "酷狗音乐收藏的歌曲", "", "kugou",
                            container.kugou.state.value.userId, songs.size, songs,
                            nativeOwned = true, nativeLiked = true,
                            remoteId = io.github.currencortex.music.data.kugou.KugouProtocol.LIKED_LIST_ID.toString(),
                        )
                        previous.copy(title = playlist.name, description = playlist.description,
                            cover = songs.firstOrNull { it.cover.isNotBlank() }?.cover.orEmpty(),
                            songs = songs, playlist = playlist, more = false)
                    }
                    "likes" if qishuiLikedSongs -> {
                        if (!container.qishui.state.value.hasAccountSession) {
                            throw ApiException(ErrorKind.Unauthorized, userMessage = "请先登录汽水音乐账号")
                        }
                        val songs = container.qishui.likedSongs(fresh = force)
                        val playlist = Playlist(0L, "我喜欢", "汽水音乐收藏的歌曲", "", "qishui",
                            0L, songs.size, songs, nativeOwned = true, nativeLiked = true)
                        previous.copy(title = playlist.name, description = playlist.description,
                            cover = songs.firstOrNull { it.cover.isNotBlank() }?.cover.orEmpty(),
                            songs = songs, playlist = playlist, more = false)
                    }
                    "likes" -> container.primaryLibrary.likedPlaylist(force)?.let {
                        previous.copy(title = it.name, description = it.description, cover = it.cover, songs = it.songs, playlist = it)
                    } ?: throw ApiException(ErrorKind.NeteaseBindingRequired)
                    "recent" if recentStore != null -> {
                        if (expectedRecentOwner.isNotBlank()) {
                            recentStore.mergeGuestInto(expectedRecentOwner)
                        }
                        val local = recentStore.loadSongs(expectedRecentOwner)
                        val fallback = recentFeed.fallbackRemote(expectedRecentOwner)
                        val remote = try {
                            when {
                                route == "qq/recently-played" && container.qqMusic.state.value.loggedIn ->
                                    container.qqMusic.recentlyPlayed()
                                route == "kugou/recent" && container.kugou.state.value.loggedIn ->
                                    container.kugou.recentlyPlayed()
                                route == "bili/recent" && container.biliSession.loggedIn ->
                                    container.bilibili.library("bili/history", 1, biliRevision).songs
                                route == "qishui/recent" && container.qishui.state.value.hasAccountSession ->
                                    container.qishui.recent(limit = 100).songs
                                else -> emptyList()
                            }
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (failure: Exception) {
                            if (local.isEmpty() && fallback.isEmpty()) throw failure
                            fallback
                        }
                        completedRemoteRecent = remote
                        val description = when (route) {
                            "kugou/recent" -> "最近播放过的酷狗歌曲"
                            "bili/recent" -> "哔哩哔哩最近听过的歌曲"
                            "qishui/recent" -> "汽水音乐最近听过的歌曲"
                            else -> "按最近播放时间排序的 QQ 音乐"
                        }
                        previous.copy(title = "最近播放", description = description, more = false)
                    }
                    "recent" if route == "qq/recent" -> {
                        val songs = if (container.qqMusic.state.value.loggedIn)
                            container.qqMusic.listeningRankPage().entries.map { it.song }
                        else emptyList()
                        val playlist = io.github.currencortex.music.data.library.Playlist(
                            0L, "本周常听", "近 7 天按播放次数排序的 QQ 音乐", "", "qqmusic", 0, songs.size, songs,
                            nativeOwned = true, nativeLiked = true)
                        previous.copy(title = playlist.name, description = playlist.description,
                            cover = songs.firstOrNull { it.cover.isNotBlank() }?.cover.orEmpty(),
                            songs = songs, playlist = playlist)
                    }
                    "explore" if route == "qishui/explore" -> {
                        val fetched = container.qishui.personalFm(queue = "explore", first = !more, limit = 100)
                        previous.copy(title = "探索推荐", description = "逐步发现符合口味的新歌",
                            cover = fetched.firstOrNull { it.cover.isNotBlank() }?.cover.orEmpty(),
                            songs = if (more) (previous.songs + fetched).distinctBy(Song::id) else fetched,
                            more = fetched.size >= 20)
                    }
                    "scene" if qishuiNative -> {
                        val fetched = container.qishui.personalFm(scene = remotePlaylistId, first = !more, limit = 100)
                        previous.copy(title = previous.title.ifBlank { "场景电台" },
                            description = "汽水音乐场景电台", cover = fetched.firstOrNull { it.cover.isNotBlank() }?.cover.orEmpty(),
                            songs = if (more) (previous.songs + fetched).distinctBy(Song::id) else fetched,
                            more = fetched.size >= 20)
                    }
                    "recent" -> previous.copy(title = "最近播放", songs = container.libraryRepository.recent(fresh = force))
                    "cloud" -> previous.copy(title = "音乐云盘", description = "上传到网易云音乐的个人云盘歌曲",
                        songs = container.neteaseLibrary.cloudLibrary(fresh = force))
                    "ncmplaylist" -> container.neteaseLibrary.playlist(id, fresh = force).let { previous.copy(title = it.name,
                        description = it.description, cover = it.cover, songs = it.songs, playlist = it) }
                    "playlist" if qqPlaylist -> {
                        val knownPlaylist = previous.playlist
                            ?: if (container.qqMusic.state.value.loggedIn)
                                container.qqMusic.playlists().firstOrNull { it.remoteId == remotePlaylistId }
                            else null
                        val playlist = if (more && knownPlaylist?.nativeOwned == true && previous.playlist != null) {
                            val added = container.qqMusic.playlistPage(remotePlaylistId, previous.songs.size)
                            previous.playlist.copy(songs = (previous.songs + added).distinctBy(Song::id))
                        } else {
                            container.qqMusic.playlist(remotePlaylistId).let { fetched ->
                                if (more && previous.playlist != null)
                                    fetched.copy(songs = (previous.songs + fetched.songs).distinctBy(Song::id))
                                else fetched
                            }
                        }
                        previous.copy(title = playlist.name,
                            description = io.github.currencortex.music.feature.qqmusic.readableText(playlist.description),
                            cover = playlist.cover,
                            songs = playlist.songs, playlist = playlist, more = playlist.songs.size < playlist.count)
                    }
                    "chart" if qqNative -> {
                        val detail = container.qqMusic.chartDetail(remotePlaylistId)
                        val songs = detail.entries.map { it.song }
                        previous.copy(
                            title = detail.chart.name,
                            description = io.github.currencortex.music.feature.qqmusic.readableText(detail.chart.intro),
                            cover = detail.chart.headerCover.ifBlank { detail.chart.cover }
                                .ifBlank { songs.firstOrNull { it.cover.isNotBlank() }?.cover.orEmpty() },
                            songs = songs,
                            more = false,
                        )
                    }
                    "user-playlist" if kugouNative -> {
                        val listId = remotePlaylistId.toIntOrNull() ?: throw ApiException(ErrorKind.NotFound)
                        val nextPage = if (more) (kugouUserPlaylistPage + 1).coerceAtLeast(1) else 1
                        val pageResult = container.kugou.userPlaylistPage(listId, page = nextPage, pageSize = 300)
                        completedKugouUserPlaylistPage = nextPage
                        val fetched = pageResult.playlist
                        val combinedSongs = if (more && previous.playlist != null)
                            (previous.songs + fetched.songs).distinctBy(Song::id)
                        else fetched.songs
                        val playlist = fetched.copy(songs = combinedSongs)
                        previous.copy(title = playlist.name, description = playlist.description,
                            cover = playlist.cover.ifBlank { combinedSongs.firstOrNull { it.cover.isNotBlank() }?.cover.orEmpty() },
                            songs = combinedSongs, playlist = playlist,
                            more = pageResult.hasMore)
                    }
                    "playlist" if kugouNative -> {
                        if (more && previous.playlist != null) {
                            val offset = kugouPagedOffset
                            val page = container.kugou.playlistSongs(remotePlaylistId, offset)
                            completedKugouOffset = offset + 30
                            val combined = (previous.songs + page.songs).distinctBy(Song::id)
                            previous.copy(songs = combined, playlist = previous.playlist.copy(songs = combined),
                                more = page.hasMore && page.songs.isNotEmpty())
                        } else {
                            val playlist = container.kugou.playlist(remotePlaylistId)
                            completedKugouOffset = 30
                            previous.copy(title = playlist.name, description = playlist.description,
                                cover = playlist.cover.ifBlank { playlist.songs.firstOrNull { it.cover.isNotBlank() }?.cover.orEmpty() },
                                songs = playlist.songs, playlist = playlist, more = playlist.songs.size < playlist.count)
                        }
                    }
                    "rank" if kugouNative -> {
                        val offset = if (more) kugouPagedOffset else 0
                        val page = container.kugou.rankSongs(remotePlaylistId, offset)
                        completedKugouOffset = offset + 30
                        val rankMeta = if (!more || previous.title.isBlank() || previous.cover.isBlank()) {
                            container.kugou.cachedHome().ranks.firstOrNull { it.id == remotePlaylistId }
                                ?: runCatching { container.kugou.ranks().firstOrNull { it.id == remotePlaylistId } }.getOrNull()
                        } else null
                        val combined = if (more) (previous.songs + page.songs).distinctBy(Song::id) else page.songs
                        previous.copy(
                            title = rankMeta?.name?.takeIf(String::isNotBlank) ?: previous.title.ifBlank { "酷狗榜单" },
                            description = rankMeta?.intro?.ifBlank { rankMeta.updateText }?.takeIf(String::isNotBlank) ?: previous.description,
                            cover = rankMeta?.cover?.takeIf(String::isNotBlank)
                                ?: previous.cover.takeIf(String::isNotBlank)
                                ?: combined.firstOrNull { it.cover.isNotBlank() }?.cover.orEmpty(),
                            songs = combined,
                            more = page.hasMore && page.songs.isNotEmpty(),
                        )
                    }
                    "playlist" if qishuiNative -> {
                        val page = container.qishui.playlistTracks(remotePlaylistId,
                            offset = if (more) previous.qishuiNextOffset else 0)
                        val combined = if (more) (previous.songs + page.songs).distinctBy(Song::id) else page.songs
                        val playlist = (page.playlist ?: previous.playlist)?.copy(songs = combined)
                        previous.copy(title = playlist?.name?.ifBlank { "汽水歌单" } ?: "汽水歌单",
                            description = playlist?.description.orEmpty(),
                            cover = playlist?.cover?.ifBlank { combined.firstOrNull { it.cover.isNotBlank() }?.cover.orEmpty() }.orEmpty(),
                            songs = combined, playlist = playlist, more = page.hasMore, qishuiNextOffset = page.total)
                    }
                    "artist" if qishuiNative -> {
                        val artist = container.qishui.artist(remotePlaylistId,
                            offset = if (more) previous.songs.size else 0)
                        previous.copy(title = artist.name.ifBlank { "汽水音乐人" },
                            description = artist.intro, cover = artist.cover.ifBlank {
                                artist.songs.firstOrNull { it.cover.isNotBlank() }?.cover.orEmpty()
                            }, songs = if (more) (previous.songs + artist.songs).distinctBy(Song::id) else artist.songs,
                            more = artist.hasMoreSongs)
                    }
                    "search" if qishuiNative -> {
                        val songs = container.qishui.search(remotePlaylistId, type = "song").songs
                        previous.copy(title = remotePlaylistId.ifBlank { "汽水音乐人" },
                            description = "汽水歌曲搜索", cover = songs.firstOrNull { it.cover.isNotBlank() }?.cover.orEmpty(),
                            songs = songs, more = false)
                    }
                    "album" if kugouNative -> {
                        val album = container.kugou.album(remotePlaylistId)
                        previous.copy(
                            title = album.entry.name,
                            description = listOf(album.entry.subtitle, album.intro).filter(String::isNotBlank).joinToString("\n"),
                            cover = album.entry.cover.ifBlank { album.songs.firstOrNull { it.cover.isNotBlank() }?.cover.orEmpty() },
                            songs = album.songs,
                            more = false,
                        )
                    }
                    "playlist" -> container.libraryRepository.playlist(id, fresh = force).let { previous.copy(title = it.name, description = it.description,
                        cover = it.cover, songs = it.songs, playlist = it) }
                    "artist" -> container.libraryRepository.artist(id, if (more) previous.songs.size else 0).let { previous.copy(title = it.name,
                        description = it.description, cover = it.cover, songs = if (more) (previous.songs + it.songs).distinctBy(Song::id) else it.songs,
                        albums = if (more) previous.albums else it.albums, more = it.more, moreAlbums = if (more) previous.moreAlbums else it.albumTotal > it.albums.size) }
                    "album" -> container.libraryRepository.album(id).let { previous.copy(title = it.name, description = listOf(it.artist, it.description).filter(String::isNotBlank).joinToString("\n"),
                        cover = it.cover, songs = it.songs) }
                    "mv" if kugouNative -> container.kugou.mvDetail(remotePlaylistId).toMvDto().let {
                        previous.copy(title = it.name, cover = it.cover, description = listOf(it.artistName, it.desc.orEmpty()).filter(String::isNotBlank).joinToString("\n"), mv = it)
                    }
                    "mv" if qqMv -> container.qqMusic.mvDetail(remotePlaylistId).toMvDto().let {
                        previous.copy(title = it.name, cover = it.cover, description = listOf(it.artistName, it.desc.orEmpty()).filter(String::isNotBlank).joinToString("\n"), mv = it)
                    }
                    "mv" -> container.libraryRepository.mv(id).let { previous.copy(title = it.name, cover = it.cover, description = listOf(it.artistName, it.desc.orEmpty()).filter(String::isNotBlank).joinToString("\n"), mv = it) }
                    else -> throw ApiException(ErrorKind.NotFound)
                }
            }) {
                is AppResult.Success -> {
                    val merged = withContext(Dispatchers.Default) { previous.mergeFetched(result.value) }
                    ensureActive()
                    if (biliNative && biliRevision != container.biliSession.revision.value) return@launch
                    if (expectedQqIdentity != null && expectedQqIdentity != container.qqMusic.audioIdentity) return@launch
                    if (expectedKugouIdentity != null && expectedKugouIdentity != container.kugou.audioIdentity) return@launch
                    if (expectedQishuiIdentity != null && expectedQishuiIdentity != container.qishui.audioIdentity) return@launch
                    completedKugouUserPlaylistPage?.let { kugouUserPlaylistPage = it }
                    completedKugouOffset?.let { kugouPagedOffset = it }
                    val refreshed = if (recentStore != null && completedRemoteRecent != null) {
                        if (recentOwner() != expectedRecentOwner) return@launch
                        val songs = recentFeed.commit(
                            expectedRecentOwner,
                            recentStore.loadSongs(expectedRecentOwner),
                            completedRemoteRecent.orEmpty(),
                        )
                        merged.copy(songs = songs, cover = songs.firstOrNull { it.cover.isNotBlank() }?.cover.orEmpty())
                    } else merged
                    state.value = refreshed.copy(loading = false, loaded = true, refreshing = false, error = null, refreshError = null)
                }
                is AppResult.Failure -> {
                    ensureActive()
                    if (biliNative && biliRevision != container.biliSession.revision.value) return@launch
                    if (expectedQqIdentity != null && expectedQqIdentity != container.qqMusic.audioIdentity) return@launch
                    if (expectedKugouIdentity != null && expectedKugouIdentity != container.kugou.audioIdentity) return@launch
                    if (expectedQishuiIdentity != null && expectedQishuiIdentity != container.qishui.audioIdentity) return@launch
                    val errMsg = if (biliNative || kugouNative || qishuiLikedSongs) result.message else result.kind.message
                    state.update { it.copy(loading = false, refreshing = false,
                        error = errMsg.takeUnless { previous.loaded },
                        refreshError = errMsg.takeIf { previous.loaded }) }
                }
            }
        }
        task = job
        aggregateBackfillJob = if (aggregateFavorites && force) job else null
        job.start()
    }
    fun moreAlbums() {
        if (state.value.loading) return
        task = viewModelScope.launch {
            state.update { it.copy(loading = true) }
            when (val result = appResult { container.libraryRepository.artistAlbums(id, state.value.albums.size) }) {
                is AppResult.Success -> state.update { it.copy(loading = false, albums = (it.albums + result.value.first).distinctBy(Album::id), moreAlbums = result.value.second) }
                is AppResult.Failure -> state.update { it.copy(loading = false, error = result.kind.message) }
            }
        }
    }
    override fun onCleared() { task?.cancel() }
}

data class CatalogState(val query: String = "", val submitted: String = "", val albums: Boolean = false,
    val loading: Boolean = false, val entries: List<CatalogEntry> = emptyList(), val more: Boolean = false, val error: String? = null)
class CatalogViewModel(private val container: AppContainer, albums: Boolean, query: String) : ViewModel() {
    val state = MutableStateFlow(CatalogState(query = query, albums = albums))
    private var task: Job? = null
    private var kugouUserPlaylistPage = 0
    private var kugouPagedOffset = 0
    init {
        viewModelScope.launch { container.musicSettings.state.map { it.server }.distinctUntilChanged().drop(1).collect { task?.cancel(); state.value = CatalogState(albums = albums) } }
        if (query.isNotBlank()) search()
    }
    fun input(query: String) { state.update { it.copy(query = query) } }
    fun search(more: Boolean = false) {
        val before = state.value
        val query = if (more) before.submitted else before.query.trim()
        if (query.isBlank() || (more && before.loading)) return
        task?.cancel()
        state.update { it.copy(loading = true, error = null, submitted = query, entries = if (more) it.entries else emptyList()) }
        task = viewModelScope.launch {
            when (val result = appResult { container.libraryRepository.catalog(query, before.albums, if (more) before.entries.size else 0) }) {
                is AppResult.Success -> state.update { it.copy(loading = false, entries = (if (more) before.entries else emptyList()) + result.value.entries, more = result.value.more) }
                is AppResult.Failure -> state.update { it.copy(loading = false, error = result.kind.message) }
            }
        }
    }
}
