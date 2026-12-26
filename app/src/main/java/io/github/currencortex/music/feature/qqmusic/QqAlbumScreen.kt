package io.github.currencortex.music.feature.qqmusic

import androidx.compose.foundation.background
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.text.style.TextAlign
import io.github.currencortex.music.feature.library.PosterControls
import io.github.currencortex.music.feature.library.posterInk
import io.github.currencortex.music.feature.library.rememberPlaylistPullMotion
import io.github.currencortex.music.feature.style.rememberStyleTint
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import io.github.currencortex.music.AppContainer
import io.github.currencortex.music.core.media.PlaybackMode
import io.github.currencortex.music.core.media.PlayerMode
import io.github.currencortex.music.core.network.AppResult
import io.github.currencortex.music.core.network.appResult
import io.github.currencortex.music.data.qqmusic.QqAlbumDetail
import io.github.currencortex.music.data.song.MusicSource
import io.github.currencortex.music.data.song.Song
import io.github.currencortex.music.data.library.FavoriteAlbum
import io.github.currencortex.music.feature.library.FavoriteAlbumAction
import io.github.currencortex.music.feature.library.LibraryViewModel
import io.github.currencortex.music.feature.library.PlaylistPageLayout
import io.github.currencortex.music.feature.library.PlaylistTrack
import io.github.currencortex.music.feature.library.SongMultiSelectHost
import io.github.currencortex.music.ui.component.*
import io.github.currencortex.music.ui.component.nativeui.*
import io.github.currencortex.music.ui.theme.MusicInk
import io.github.currencortex.music.ui.theme.MusicTextFormat
import io.github.currencortex.music.ui.theme.MusicTheme
import io.github.currencortex.music.ui.theme.MusicTypographySpacing
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import io.github.suqi8.coui.kmp.basic.Text
import io.github.suqi8.coui.kmp.theme.COUITheme

data class QqAlbumUiState(
    val loading: Boolean = true,
    val detail: QqAlbumDetail? = null,
    val error: String? = null,
    val subscribed: Boolean? = null,
    val subscriptionLoading: Boolean = false,
    val writeLoading: Boolean = false,
    val actionMessage: String? = null,
    val actionError: String? = null,
    val songsLoading: Boolean = false,
    val songsError: String? = null,
)

class QqAlbumViewModel(val container: AppContainer, val mid: String) : ViewModel() {
    val state = MutableStateFlow(QqAlbumUiState())
    private var detailJob: Job? = null
    private var subscriptionJob: Job? = null
    private var writeJob: Job? = null
    private var songsJob: Job? = null

    init {
        viewModelScope.launch {
            container.ready.await()
            reload()
            combine(
                container.accountRepository.sessionRevision,
                container.musicSettings.state.map { it.server }.distinctUntilChanged(),
                container.qqMusic.state.map { it.revision }.distinctUntilChanged(),
            ) { _, _, _ -> Unit }.drop(1).collect { reload() }
        }
    }

    fun reload() {
        if (state.value.writeLoading) return
        detailJob?.cancel()
        subscriptionJob?.cancel()
        songsJob?.cancel()
        state.value = QqAlbumUiState()
        detailJob = viewModelScope.launch {
            when (val result = appResult { container.qqMusic.albumDetail(mid) }) {
                is AppResult.Success -> {
                    state.update {
                        it.copy(loading = false, detail = result.value, error = null)
                    }
                    reloadSubscription()
                }
                is AppResult.Failure -> state.update {
                    it.copy(loading = false, error = result.message)
                }
            }
        }
    }

    fun reloadSubscription(explicit: Boolean = false) {
        if (state.value.writeLoading) return
        subscriptionJob?.cancel()
        val loggedIn = container.qqMusic.state.value.loggedIn
        if (!loggedIn) {
            state.update {
                it.copy(subscribed = null, subscriptionLoading = false, actionError = null)
            }
            return
        }
        state.update {
            it.copy(subscriptionLoading = true, actionError = null,
                actionMessage = if (explicit) null else it.actionMessage)
        }
        subscriptionJob = viewModelScope.launch {
            when (val result = appResult { container.qqMusic.albumSubscription(mid) }) {
                is AppResult.Success -> state.update {
                    it.copy(
                        subscribed = result.value,
                        subscriptionLoading = false,
                        actionMessage = if (explicit && result.value == null)
                            "暂时无法确认专辑收藏状态，请稍后重试" else it.actionMessage,
                    )
                }
                is AppResult.Failure -> state.update {
                    it.copy(
                        subscribed = null,
                        subscriptionLoading = false,
                        actionError = result.message.takeIf { explicit },
                    )
                }
            }
        }
    }

    fun setSubscribed(subscribed: Boolean) {
        if (state.value.writeLoading) return
        if (!container.qqMusic.state.value.loggedIn) {
            state.update { it.copy(actionError = "请先扫码登录 QQ 音乐") }
            return
        }
        state.update {
            it.copy(writeLoading = true, actionMessage = null, actionError = null)
        }
        writeJob = viewModelScope.launch {
            when (val write = appResult { container.qqMusic.subscribeAlbum(mid, subscribed) }) {
                is AppResult.Success -> {
                    // The write API echoes the requested state. Confirm it with the
                    // read-only subscription query instead of trusting that echo.
                    when (val confirmed = appResult { container.qqMusic.albumSubscription(mid) }) {
                        is AppResult.Success -> state.update {
                            when (val value = confirmed.value) {
                                null -> it.copy(
                                    subscribed = null,
                                    writeLoading = false,
                                    actionMessage = "收藏请求已提交，状态暂无法确认",
                                )
                                subscribed -> it.copy(
                                    subscribed = value,
                                    writeLoading = false,
                                    actionMessage = if (value) "已收藏专辑" else "已取消收藏专辑",
                                )
                                else -> it.copy(
                                    subscribed = value,
                                    writeLoading = false,
                                    actionError = "QQ 音乐未确认专辑收藏变更，请刷新后重试",
                                )
                            }
                        }
                        is AppResult.Failure -> state.update {
                            it.copy(
                                subscribed = null,
                                writeLoading = false,
                                actionMessage = "收藏请求已提交，状态暂无法确认",
                            )
                        }
                    }
                }
                is AppResult.Failure -> state.update {
                    it.copy(writeLoading = false, actionError = write.message)
                }
            }
        }
    }

    fun loadMoreSongs() {
        val detail = state.value.detail ?: return
        if (state.value.songsLoading || !detail.hasMoreSongs) return
        state.update { it.copy(songsLoading = true, songsError = null) }
        songsJob = viewModelScope.launch {
            when (val result = appResult { container.qqMusic.albumSongs(mid, detail.songs.size, 300) }) {
                is AppResult.Success -> state.update { current ->
                    val active = current.detail ?: return@update current
                    val merged = (active.songs + result.value.songs).distinctBy(Song::id)
                    current.copy(
                        detail = active.copy(
                            songs = merged,
                            hasMoreSongs = result.value.hasMore && merged.size > active.songs.size,
                        ),
                        songsLoading = false,
                        songsError = null,
                    )
                }
                is AppResult.Failure -> state.update {
                    it.copy(songsLoading = false, songsError = result.message)
                }
            }
        }
    }

    override fun onCleared() {
        detailJob?.cancel()
        subscriptionJob?.cancel()
        writeJob?.cancel()
        songsJob?.cancel()
    }
}

@Composable
fun QqAlbumScreen(
    vm: QqAlbumViewModel,
    library: LibraryViewModel,
    onBack: () -> Unit,
    navigate: (String) -> Unit,
    play: (List<Song>, Int) -> Unit,
) {
    val state by vm.state.collectAsStateWithLifecycle()
    val account by vm.container.qqMusic.state.collectAsStateWithLifecycle()
    val qqLikes by vm.container.qqMusic.likedState.collectAsStateWithLifecycle()
    val playback by vm.container.playerController.state.collectAsStateWithLifecycle()
    val queue by vm.container.playbackQueue.state.collectAsStateWithLifecycle()
    val batch by library.batchFavorites.collectAsStateWithLifecycle()
    val bottom = LocalMusicBottomInset.current
    val detail = state.detail
    val list = rememberLazyListState()
    val menuScope = rememberCoroutineScope()
    var heroHeightPx by remember { mutableIntStateOf(0) }
    var searching by rememberSaveable(vm.mid) { mutableStateOf(false) }
    var query by rememberSaveable(vm.mid) { mutableStateOf("") }
    var menuOpen by rememberSaveable(vm.mid) { mutableStateOf(false) }
    var infoOpen by rememberSaveable(vm.mid) { mutableStateOf(false) }
    var accountRevision by rememberSaveable(vm.mid) { mutableLongStateOf(account.revision) }
    val origin = LocalPlaylistContainerMotion.current
    val cover = detail?.cover.orEmpty().ifBlank { origin?.cover.orEmpty() }
        .ifBlank { detail?.songs?.firstOrNull { it.cover.isNotBlank() }?.cover.orEmpty() }
    val songs = remember(detail?.songs, query) {
        val source = detail?.songs.orEmpty()
        if (query.isBlank()) source else {
            val needle = MusicSearchQuery(query)
            source.filter { needle.matches(*it.displayNames.toTypedArray(), it.artists, it.album) }
        }
    }
    val selection = rememberMultiSelectState(vm.mid, account.revision)
    val selectionBusy = selection.busy || batch.running
    val rowKeys = remember(songs) { buildSongSelectionKeys(songs) }
    LaunchedEffect(rowKeys) { selection.retain(rowKeys.toSet()) }
    LaunchedEffect(detail?.songs.orEmpty().isEmpty(), selectionBusy) {
        if (detail?.songs.orEmpty().isEmpty() && selection.active && !selectionBusy) selection.exit()
    }
    val selectionTitle = if (selection.selectedCount > 0) "已选择 ${selection.selectedCount} 首" else "选择歌曲"
    val allSelected = selection.allSelected(rowKeys)
    fun enterMultiSelect(initialKey: String? = null) {
        if (songs.isEmpty() || selectionBusy) return
        library.clearBatchFavoriteResult()
        selection.enter(initialKey)
    }
    val canPlay = playback.mode == PlayerMode.LOCAL
    val current = queue.current
    LaunchedEffect(detail?.songs) {
        detail?.songs?.takeIf { it.isNotEmpty() }?.let(library::refreshSearchLikes)
    }
    LaunchedEffect(account.revision, detail != null) {
        if (accountRevision != account.revision) {
            accountRevision = account.revision
            if (detail != null) vm.reloadSubscription()
        }
    }
    val songCovers = remember(songs) { songs.take(12).map(Song::cover) }
    PreloadMusicCovers(songCovers)
    fun start(shuffle: Boolean) {
        if (!canPlay || songs.isEmpty()) return
        vm.container.playerController.setMode(if (shuffle) PlaybackMode.SHUFFLE else PlaybackMode.LIST)
        play(songs, if (shuffle) songs.indices.random() else 0)
    }
    fun subscriptionAction() {
        if (!account.loggedIn) {
            navigate("qq/account")
            return
        }
        when (state.subscribed) {
            null -> vm.reloadSubscription(explicit = true)
            true -> vm.setSubscribed(false)
            false -> vm.setSubscribed(true)
        }
    }
    val subscriptionLabel = when {
        !account.loggedIn -> "登录后收藏"
        state.subscriptionLoading || state.writeLoading -> "处理中…"
        state.subscribed == null -> "检查收藏状态"
        state.subscribed == true -> "已收藏"
        else -> "收藏专辑"
    }
    val pull = rememberPlaylistPullMotion(state.loading, vm::reload)
    val tint = rememberStyleTint(cover)
    val title = detail?.title.orEmpty().ifBlank { origin?.title.orEmpty() }.ifBlank { "QQ 专辑" }
    BoxWithConstraints(Modifier.fillMaxSize()) {
    val space = (maxHeight * .30f).coerceIn(60.dp, 300.dp)
    PlaylistPageLayout(cover, list, heroHeightPx, "qq_album_page", poster = true, posterPull = pull,
        posterTint = tint, initialHeroHeight = space + 178.dp, toolbar = { progress ->
        GlassSearchToolbar(
            title,
            ((progress - .35f) / .65f).coerceIn(0f, 1f),
            onBack,
            searching,
            {
                searching = it
                if (!it) query = ""
            },
            query,
            { query = it },
            GlassToolbarAction(MusicIcons.Update, "刷新专辑", vm::reload, "qq_album_refresh"),
            GlassToolbarAction(MusicIcons.More, "专辑操作", { menuOpen = true }, "qq_album_more"),
            Modifier.testTag("qq_album_toolbar"),
            inputTag = "qq_album_query",
            searchTag = "qq_album_search",
            placeholder = "搜索专辑歌曲",
            selectionMode = selection.active,
            selectionTitle = selectionTitle,
            allSelected = allSelected,
            selectionBusy = selectionBusy,
            onSelectionClose = { if (!selectionBusy) selection.exit() },
            onSelectionToggleAll = { selection.toggleSelectAll(rowKeys) },
        )
    }) { topInset ->
        val multiSelectClearance = if (selection.active) MultiSelectBottomBarClearance else 0.dp
        SongMultiSelectHost(
            selection = selection,
            songs = songs,
            rowKeys = rowKeys,
            library = library,
            play = play,
            modifier = Modifier.fillMaxSize(),
            isLikesCollection = false,
            canRemove = false,
            allowLike = true,
            allowAddToPlaylist = true,
            allowDownload = true,
            scrimColor = COUITheme.colorScheme.background,
        ) {
        LazyColumn(Modifier.fillMaxSize().nestedScroll(pull).testTag("qq_album_tracks"),
            state = list, overscrollEffect = null,
            contentPadding = musicScrollPadding(PaddingValues(top = topInset + 8.dp, bottom = 32.dp + bottom + multiSelectClearance))) {
            item("hero") {
                Column(Modifier.fillMaxWidth().onSizeChanged { heroHeightPx = it.height }
                    .padding(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 24.dp).testTag("qq_album_hero"),
                    horizontalAlignment = Alignment.CenterHorizontally) {
                    Spacer(Modifier.height(space))
                    Text(title, Modifier.clickable(enabled = detail != null) { infoOpen = true }.testTag("qq_album_info"),
                        style = MusicTheme.typography.heroDisplay, color = MusicInk.MediaPrimary,
                        textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    val mid = detail?.singerMids?.firstOrNull().orEmpty()
                    Text(detail?.singerNames.orEmpty().ifBlank { "QQ 音乐" },
                        Modifier.padding(top = 6.dp).clickable(enabled = mid.isNotBlank()) { navigate(qqRoute("artist", mid)) },
                        style = MusicTheme.typography.bodySecondary, color = MusicInk.MediaPrimary,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                    qqAlbumMeta(detail).takeIf(String::isNotBlank)?.let {
                        Text(it, Modifier.clickable { infoOpen = true }, color = MusicInk.PosterSubtitle,
                            style = MusicTheme.typography.numericCounter, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    PosterControls(canPlay && songs.isNotEmpty() && !selection.active, { start(false) }, { start(true) }, posterInk(tint.value),
                        if (state.subscribed == true) MusicIcons.StarFilled else MusicIcons.Add, subscriptionLabel,
                        !account.loggedIn || (!state.subscriptionLoading && !state.writeLoading && !state.loading),
                        ::subscriptionAction, "qq_album_subscribe", tagPrefix = "qq_album")
                }
            }
            item("playback") {
                Text(when {
                    query.isNotBlank() -> "找到 ${MusicTextFormat.valueWithUnit(songs.size, "首")} / 已加载 ${MusicTextFormat.valueWithUnit(detail?.songs?.size ?: 0, "首")}"
                    detail == null -> ""
                    else -> MusicTextFormat.joinMetadata(MusicTextFormat.valueWithUnit(detail.songs.size, "首"), qqAlbumDurationLabel(detail.songs))
                }, Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp),
                    style = MusicTheme.typography.bodyCompact.copy(fontFeatureSettings = "tnum, lnum, kern"),
                    color = COUITheme.colorScheme.labelSecondaryVariant)
            }
                if (state.loading && detail == null) item("loading") {
                    Box(Modifier.fillMaxWidth().padding(20.dp)) { LoadingSongList(5) }
                }
                state.error?.let { message ->
                    item("error") {
                        Column(Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(message, style = MusicTheme.typography.bodySecondary)
                            MusicTextAction("重试专辑", vm::reload, enabled = !state.loading)
                        }
                    }
                }
                state.actionMessage?.let { message ->
                    item("action_message") { SettingsHint(message) }
                }
                state.actionError?.let { message ->
                    item("action_error") { SettingsHint(message, error = true) }
                }
                if (detail != null && !state.loading && songs.isEmpty() && state.error == null) item("empty") {
                    Text(
                        if (query.isNotBlank()) "没有找到匹配的歌曲" else "这张专辑还没有可播放歌曲",
                        Modifier.fillMaxWidth().padding(24.dp),
                        style = MusicTheme.typography.bodySecondary,
                        color = COUITheme.colorScheme.labelSecondaryVariant,
                    )
                }
                itemsIndexed(songs, key = { index, _ -> "qq_album_song_${rowKeys[index]}" }) { index, song ->
                    val rowKey = rowKeys[index]
                    Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
                        PlaylistTrack(
                            song = song,
                            selected = current?.let {
                                it.id == song.id && it.musicSource == MusicSource.QQ_MUSIC
                            } == true,
                            liked = song.id in qqLikes,
                            play = { play(songs, index) },
                            next = { vm.container.playerController.add(song, true) },
                            enqueue = { vm.container.playerController.add(song) },
                            onMultiSelect = { enterMultiSelect(rowKey) },
                            selectionMode = selection.active,
                            selectionChecked = selection.isSelected(rowKey),
                            selectionPrevChecked = rowKeys.getOrNull(index - 1)?.let(selection::isSelected) == true,
                            selectionNextChecked = rowKeys.getOrNull(index + 1)?.let(selection::isSelected) == true,
                            selectionEnabled = !selectionBusy,
                            onSelect = { selection.toggle(rowKey) },
                        ) {
                            QqSongMenuActions(vm.container, library, song, navigate, menuScope)
                        }
                    }
                }
                if (state.songsLoading) item("songs_loading") { LoadingSongList(3) }
                state.songsError?.let { message ->
                    item("songs_error") {
                        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(message, style = MusicTheme.typography.bodyCompact, color = COUITheme.colorScheme.labelSecondaryVariant)
                            MusicTextAction("重试加载更多", vm::loadMoreSongs, enabled = !state.songsLoading)
                        }
                    }
                }
                if (detail?.hasMoreSongs == true && query.isBlank() &&
                    state.songsError == null && !state.songsLoading) item("songs_more") {
                    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
                        if (detail.songs.size >= 300) {
                            Text(
                                "QQ 音乐专辑接口每批最多读取 300\u00A0首",
                                style = MusicTheme.typography.numericCounter,
                                color = COUITheme.colorScheme.labelSecondaryVariant,
                            )
                        }
                        MusicTextAction(
                            "加载更多歌曲",
                            vm::loadMoreSongs,
                            Modifier.fillMaxWidth().testTag("qq_album_more_songs"),
                            enabled = !state.songsLoading,
                        )
                    }
                } else if (detail != null && query.isBlank() &&
                    detail.totalSongs > detail.songs.size && !state.songsLoading) {
                    item("songs_limit") {
                        SettingsHint("接口未返回更多歌曲，最多可读取 ${MusicTextFormat.valueWithUnit(detail.songs.size, "首")}")
                    }
                }
            }
        }
        }
    }
    if (menuOpen) MusicChoiceDialog("专辑操作", onDismiss = { menuOpen = false }) {
        if (songs.isNotEmpty()) {
            MusicDestinationRow(
                "多选",
                {
                    menuOpen = false
                    enterMultiSelect()
                },
                modifier = Modifier.testTag("qq_album_menu_multi_select"),
                enabled = !selectionBusy,
                chevron = false,
            )
        }
        FavoriteAlbumAction(vm.container, detail?.takeIf { it.mid.isNotBlank() }?.let {
            FavoriteAlbum(
                MusicSource.QQ_MUSIC, it.mid, it.title, it.singerNames, cover,
            )
        }, onSuccess = { menuOpen = false })
        MusicDestinationRow("刷新专辑", {
            menuOpen = false
            vm.reload()
        }, chevron = false)
        MusicDestinationRow("重新检查收藏状态", {
            menuOpen = false
            if (account.loggedIn) vm.reloadSubscription(explicit = true) else navigate("qq/account")
        }, enabled = account.loggedIn && !state.subscriptionLoading, chevron = false)
        if (account.loggedIn) {
            MusicDestinationRow(if (state.subscribed == true) "取消收藏专辑" else "收藏专辑", {
                menuOpen = false
                vm.setSubscribed(state.subscribed != true)
            }, enabled = !state.writeLoading && !state.subscriptionLoading, chevron = false)
        }
        MusicDestinationRow("专辑信息", {
            menuOpen = false
            infoOpen = true
        }, enabled = detail != null, chevron = false)
        detail?.singerMids?.firstOrNull()?.takeIf(String::isNotBlank)?.let { mid ->
            MusicDestinationRow("查看歌手", {
                menuOpen = false
                navigate(qqRoute("artist", mid))
            }, chevron = false)
        }
    }
    if (infoOpen) MusicDialog("专辑信息", { infoOpen = false }) {
        Column(verticalArrangement = Arrangement.spacedBy(MusicTypographySpacing.InnerGapDefault)) {
            Text(detail?.title ?: "QQ 专辑", style = MusicTheme.typography.dialogTitle)
            detail?.singerNames?.takeIf(String::isNotBlank)?.let {
                Text(it, style = MusicTheme.typography.bodyCompact, color = COUITheme.colorScheme.labelSecondaryVariant)
            }
            qqAlbumMeta(detail).takeIf(String::isNotBlank)?.let {
                Text(it, style = MusicTheme.typography.numericCounter, color = COUITheme.colorScheme.labelSecondaryVariant)
            }
        }
        Text(
            detail?.description?.takeIf(String::isNotBlank)?.let(::readableText) ?: "暂无专辑简介",
            Modifier.widthIn(max = MusicTypographySpacing.ProseMaxWidth).heightIn(max = 320.dp).verticalScroll(rememberScrollState()),
            style = MusicTheme.typography.bodyReading,
        )
        MusicDialogButton("关闭", onClick = { infoOpen = false })
    }
}

private fun qqAlbumMeta(detail: QqAlbumDetail?): String = detail?.let {
    MusicTextFormat.joinMetadata(it.publishDate, it.company, it.language, it.albumType)
}.orEmpty()

private fun qqAlbumDurationLabel(songs: List<Song>): String {
    if (songs.isEmpty() || songs.any { it.durationMs <= 0 }) return "专辑歌曲"
    val minutes = songs.sumOf(Song::durationMs) / 60_000
    return if (minutes >= 60) "${minutes / 60}\u00A0小时\u00A0${minutes % 60}\u00A0分钟"
    else if (minutes > 0) MusicTextFormat.valueWithUnit(minutes, "分钟") else "不足 1\u00A0分钟"
}
