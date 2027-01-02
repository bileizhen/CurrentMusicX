package io.github.currencortex.music.feature.qqmusic

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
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
import io.github.currencortex.music.data.qqmusic.QqArtistDetail
import io.github.currencortex.music.data.qqmusic.QqCatalogEntry
import io.github.currencortex.music.data.song.Song
import io.github.currencortex.music.feature.artist.ArtistFollowButton
import io.github.currencortex.music.data.library.FollowedArtist
import io.github.currencortex.music.data.song.MusicSource
import io.github.currencortex.music.feature.library.LibraryViewModel
import io.github.currencortex.music.feature.library.SongMultiSelectHost
import io.github.currencortex.music.ui.component.*
import io.github.currencortex.music.ui.component.nativeui.*
import io.github.currencortex.music.ui.theme.MusicTextFormat
import io.github.currencortex.music.ui.theme.MusicTheme
import io.github.currencortex.music.ui.theme.MusicTypographySpacing
import kotlinx.coroutines.CancellationException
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

data class QqArtistUiState(
    val loading: Boolean = true,
    val detail: QqArtistDetail? = null,
    val error: String? = null,
    val songsLoading: Boolean = false,
    val songsError: String? = null,
    val albumsLoading: Boolean = false,
    val albumsError: String? = null,
    val mvsLoading: Boolean = false,
    val mvsError: String? = null,
)

class QqArtistViewModel(val container: AppContainer, val mid: String) : ViewModel() {
    val state = MutableStateFlow(QqArtistUiState())
    private var mainJob: Job? = null
    private var songsJob: Job? = null
    private var albumsJob: Job? = null
    private var mvsJob: Job? = null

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
        mainJob?.cancel()
        songsJob?.cancel()
        albumsJob?.cancel()
        mvsJob?.cancel()
        state.value = QqArtistUiState()
        mainJob = viewModelScope.launch {
            when (val result = appResult { container.qqMusic.artistDetail(mid) }) {
                is AppResult.Success -> state.update {
                    it.copy(
                        loading = false,
                        detail = result.value,
                        error = null,
                        albumsError = if (result.value.albumsFailed) "专辑列表暂时加载失败" else null,
                        mvsError = if (result.value.mvsFailed) "MV 列表暂时加载失败" else null,
                    )
                }
                is AppResult.Failure -> state.update {
                    it.copy(loading = false, error = result.message)
                }
            }
        }
    }

    fun loadMoreSongs() {
        val detail = state.value.detail ?: return
        if (state.value.songsLoading || !detail.hasMoreSongs) return
        state.update { it.copy(songsLoading = true, songsError = null) }
        songsJob = viewModelScope.launch {
            try {
                when (val result = appResult { container.qqMusic.artistSongs(mid, detail.songs.size) }) {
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
            } catch (cancelled: CancellationException) {
                throw cancelled
            }
        }
    }

    fun loadMoreAlbums() {
        val detail = state.value.detail ?: return
        if (state.value.albumsLoading || !detail.hasMoreAlbums) return
        state.update { it.copy(albumsLoading = true, albumsError = null) }
        albumsJob = viewModelScope.launch {
            when (val result = appResult { container.qqMusic.artistAlbums(mid, detail.albums.size) }) {
                is AppResult.Success -> state.update { current ->
                    val active = current.detail ?: return@update current
                    val merged = (active.albums + result.value.entries)
                        .distinctBy(QqCatalogEntry::id)
                    current.copy(
                        detail = active.copy(
                            albums = merged,
                            totalAlbum = maxOf(active.totalAlbum, result.value.total),
                            hasMoreAlbums = result.value.hasMore && merged.size > active.albums.size,
                        ),
                        albumsLoading = false,
                        albumsError = null,
                    )
                }
                is AppResult.Failure -> state.update {
                    it.copy(albumsLoading = false, albumsError = result.message)
                }
            }
        }
    }

    fun loadMoreMvs() {
        val detail = state.value.detail ?: return
        if (state.value.mvsLoading || (!detail.hasMoreMvs && !detail.mvsFailed)) return
        state.update { it.copy(mvsLoading = true, mvsError = null) }
        mvsJob = viewModelScope.launch {
            when (val result = appResult {
                container.qqMusic.artistMvs(mid, detail.mvs.size, artistName = detail.name)
            }) {
                is AppResult.Success -> state.update { current ->
                    val active = current.detail ?: return@update current
                    val merged = (active.mvs + result.value.mvs)
                        .distinctBy(io.github.currencortex.music.data.library.MvDto::videoKey)
                    current.copy(
                        detail = active.copy(
                            mvs = merged,
                            totalMv = maxOf(active.totalMv, result.value.total),
                            hasMoreMvs = result.value.hasMore && merged.size > active.mvs.size,
                            mvsFailed = false,
                        ),
                        mvsLoading = false,
                        mvsError = null,
                    )
                }
                is AppResult.Failure -> state.update {
                    it.copy(mvsLoading = false, mvsError = result.message)
                }
            }
        }
    }

    override fun onCleared() {
        mainJob?.cancel()
        songsJob?.cancel()
        albumsJob?.cancel()
        mvsJob?.cancel()
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun QqArtistScreen(
    vm: QqArtistViewModel,
    library: LibraryViewModel,
    onBack: () -> Unit,
    navigate: (String) -> Unit,
    play: (List<Song>, Int) -> Unit,
    initialTab: String = "home",
) {
    val state by vm.state.collectAsStateWithLifecycle()
    val playback by vm.container.playerController.state.collectAsStateWithLifecycle()
    val detail = state.detail
    val room = LocalRoomSongRequest.current
    val canPlay = room == null && playback.mode == PlayerMode.LOCAL
    var tab by rememberSaveable(vm.mid, initialTab) { mutableStateOf(initialTab) }
    var briefOpen by rememberSaveable(vm.mid) { mutableStateOf(false) }
    val homeScroll = rememberLazyListState()
    val songsScroll = rememberLazyListState()
    val albumsScroll = rememberLazyListState()
    val mvsScroll = rememberLazyListState()
    val menuScope = rememberCoroutineScope()
    val scroll = when (tab) {
        "songs" -> songsScroll
        "albums" -> albumsScroll
        "mvs" -> mvsScroll
        else -> homeScroll
    }
    val playingSongs = if (tab == "home") detail?.songs?.take(5).orEmpty() else detail?.songs.orEmpty()
    val batch by library.batchFavorites.collectAsStateWithLifecycle()
    val selection = rememberMultiSelectState(vm.mid, tab)
    val selectionBusy = selection.busy || batch.running
    val visibleSongs = remember(tab, detail?.songs) {
        when (tab) {
            "home" -> detail?.songs?.take(5).orEmpty()
            "songs" -> detail?.songs.orEmpty()
            else -> emptyList()
        }
    }
    val rowKeys = remember(visibleSongs) { buildSongSelectionKeys(visibleSongs) }
    val canMultiSelect = (tab == "home" || tab == "songs") && visibleSongs.isNotEmpty()
    LaunchedEffect(rowKeys) {
        selection.retain(rowKeys.toSet())
    }
    LaunchedEffect(visibleSongs.isEmpty(), selectionBusy) {
        if (visibleSongs.isEmpty() && selection.active && !selectionBusy) selection.exit()
    }
    LaunchedEffect(tab, briefOpen) {
        if ((tab != "home" && tab != "songs") || briefOpen) selection.exit()
    }
    LaunchedEffect(detail?.songs) {
        detail?.songs?.takeIf { it.isNotEmpty() }?.let(library::refreshSearchLikes)
    }
    val covers = remember(tab, detail) {
        when (tab) {
            "albums" -> detail?.albums.orEmpty().take(10).map(QqCatalogEntry::cover)
            "mvs" -> detail?.mvs.orEmpty().take(10).map(io.github.currencortex.music.data.library.MvDto::cover)
            else -> detail?.songs.orEmpty().take(12).map(Song::cover)
        }
    }
    PreloadMusicCovers(covers)
    val summary = detail?.let {
        MusicTextFormat.joinMetadata(
            if (it.fans > 0) "${qqCount(it.fans)}\u00A0粉丝" else null,
            "${it.totalSong}\u00A0首歌曲",
            "${it.totalAlbum}\u00A0张专辑",
            "${it.totalMv}\u00A0支\u00A0MV",
        )
    }.orEmpty()
    val release = detail?.albums?.firstOrNull { it.id.isNotBlank() }?.let {
        io.github.currencortex.music.feature.artist.ArtistRelease(readableText(it.name), it.cover, qqRoute("album", it.id))
    }
    io.github.currencortex.music.feature.artist.ArtistStage(
        home = tab == "home",
        title = detail?.name.orEmpty().ifBlank { "QQ 歌手" },
        image = detail?.cover.orEmpty(),
        follow = { enabled ->
            if (detail != null && detail.name.isNotBlank()) ArtistFollowButton(vm.container,
                FollowedArtist(MusicSource.QQ_MUSIC, detail.mid.ifBlank { vm.mid }, detail.name, detail.cover), enabled)
        },
        summary = summary,
        scroll = scroll,
        back = { if (selection.active) { if (!selectionBusy) selection.exit() } else onBack() },
        reload = vm::reload,
        about = { briefOpen = true },
        enabled = canPlay && playingSongs.isNotEmpty(),
        start = { shuffle ->
            if (playingSongs.isNotEmpty()) {
                vm.container.playerController.setMode(if (shuffle) PlaybackMode.SHUFFLE else PlaybackMode.LIST)
                play(playingSongs, if (shuffle) playingSongs.indices.random() else 0)
            }
        },
        release = release,
        navigate = navigate,
        prefix = "qq_artist",
        selectionMode = selection.active,
        selectionCount = selection.selectedCount,
        allSelected = selection.allSelected(rowKeys),
        selectionBusy = selectionBusy,
        onSelectionClose = { if (!selectionBusy) selection.exit() },
        onSelectionToggleAll = { selection.toggleSelectAll(rowKeys) },
        onMultiSelect = if (canMultiSelect) ({
            library.clearBatchFavoriteResult()
            selection.enter()
        }) else null,
    ) { topInset, hero ->
        val multiSelectClearance = if (selection.active) MultiSelectBottomBarClearance else 0.dp
        SongMultiSelectHost(
            selection = selection,
            songs = visibleSongs,
            rowKeys = rowKeys,
            library = library,
            play = play,
            modifier = Modifier.fillMaxSize(),
            scrimColor = COUITheme.colorScheme.background,
        ) {
        MusicPullToRefresh(state.loading, vm::reload, Modifier.fillMaxSize().padding(top = topInset)) {
            SpringLazyColumn(
                Modifier.fillMaxSize().testTag("qq_artist_home"),
                state = scroll,
                contentPadding = musicScrollPadding(PaddingValues(16.dp, 8.dp, 16.dp, 32.dp + multiSelectClearance)),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                if (tab == "home") item("hero") { hero() }
                stickyHeader("tabs") {
                    MusicCategoryTabs(
                        listOf("home" to "音乐", "songs" to "歌曲", "albums" to "专辑", "mvs" to "MV"),
                        tab,
                        { nextTab ->
                            if (!selectionBusy) {
                                if (selection.active) selection.exit()
                                tab = nextTab
                            }
                        },
                        "qq_artist_tab",
                        Modifier.background(COUITheme.colorScheme.background),
                    )
                }
                state.error?.let { message ->
                    item("main_error") {
                        QqArtistSectionError(message, "重试歌手主页", vm::reload, state.loading)
                    }
                }
                if (state.loading && detail == null) item("loading") { LoadingSongList(5) }
                if (detail != null && (tab == "home" || tab == "songs")) {
                    if (tab != "home" && playingSongs.isNotEmpty()) item("play_header") {
                        QqArtistPlayHeader(
                            if (tab == "home") "播放热门歌曲" else "播放已加载歌曲",
                            playingSongs.size,
                            canPlay && !selection.active,
                        ) {
                            vm.container.playerController.setMode(PlaybackMode.LIST)
                            play(playingSongs, 0)
                        }
                    }
                    if (room != null) item("room_hint") {
                        Text(
                            "一起听房间内暂不支持直接播放 QQ 歌手歌曲",
                            style = MusicTheme.typography.bodyCompact,
                            color = COUITheme.colorScheme.labelSecondaryVariant,
                        )
                    }
                    itemsIndexed(visibleSongs, key = { _, song -> "${tab}_song_${song.id}" }) { index, song ->
                        val rowKey = rowKeys[index]
                        SongRow(
                            SongRowUi(song),
                            onPlay = { if (canPlay) play(visibleSongs, index) },
                            onNext = { vm.container.playerController.add(song, true) },
                            onQueue = { vm.container.playerController.add(song) },
                            selectionMode = selection.active,
                            selectionChecked = selection.isSelected(rowKey),
                            selectionPrevChecked = rowKeys.getOrNull(index - 1)?.let(selection::isSelected) == true,
                            selectionNextChecked = rowKeys.getOrNull(index + 1)?.let(selection::isSelected) == true,
                            selectionInnerCorner = 4.dp,
                            selectionEnabled = !selectionBusy,
                            onSelect = { selection.toggle(rowKey) },
                            onMultiSelect = {
                                library.clearBatchFavoriteResult()
                                selection.enter(rowKey)
                            },
                        ) {
                            QqSongMenuActions(vm.container, library, song, navigate, menuScope)
                        }
                    }
                    if (!state.loading && playingSongs.isEmpty() && state.error == null) {
                        item("songs_empty") { QqArtistEmpty("暂无歌曲") }
                    }
                    if (tab == "songs") {
                        if (state.songsLoading) item("songs_loading") { LoadingSongList(2) }
                        state.songsError?.let { message ->
                            item("songs_error") {
                                QqArtistSectionError(message, "重试歌曲", vm::loadMoreSongs, state.songsLoading)
                            }
                        }
                        if (detail.hasMoreSongs && state.songsError == null) item("songs_more") {
                            MusicTextAction(
                                "加载更多歌曲",
                                vm::loadMoreSongs,
                                Modifier.fillMaxWidth().testTag("qq_artist_more_songs"),
                                enabled = !state.songsLoading && !selectionBusy,
                            )
                        } else if (!state.songsLoading && detail.songs.isNotEmpty()) {
                            item("songs_end") {
                                QqArtistHint("已加载全部 ${detail.songs.size}\u00A0首歌曲")
                            }
                        }
                    } else {
                        if (detail.songs.isNotEmpty()) item("all_songs") {
                            MusicTextAction(
                                "全部 ${maxOf(detail.totalSong, detail.songs.size)}\u00A0首歌曲 ›",
                                { if (!selectionBusy) { if (selection.active) selection.exit(); tab = "songs" } },
                                Modifier.fillMaxWidth().testTag("qq_artist_all_songs"),
                                enabled = !selectionBusy,
                            )
                        }
                        item("albums_preview") {
                            QqArtistSectionTitle("专辑", "查看全部") { if (!selectionBusy) { if (selection.active) selection.exit(); tab = "albums" } }
                            when {
                                state.albumsLoading && detail.albums.isEmpty() -> LoadingTextList(2)
                                detail.albums.isNotEmpty() -> LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                    items(detail.albums.take(6), key = QqCatalogEntry::id) { album ->
                                        MusicArtworkCard(
                                            album.cover,
                                            readableText(album.name),
                                            readableText(album.subtitle),
                                            { navigate(qqRoute("album", album.id)) },
                                            Modifier.width(152.dp).testTag("qq_artist_album_${album.id}"),
                                            enabled = album.id.isNotBlank(), playlistTransition = true,
                                            pixels = 480,
                                        )
                                    }
                                }
                                state.albumsError == null -> QqArtistEmpty("暂无专辑")
                            }
                            state.albumsError?.let { message ->
                                QqArtistSectionError(message, "重试专辑", vm::loadMoreAlbums, state.albumsLoading)
                            }
                        }
                        item("mvs_preview") {
                            QqArtistSectionTitle("MV", "查看全部") { if (!selectionBusy) { if (selection.active) selection.exit(); tab = "mvs" } }
                            when {
                                state.mvsLoading && detail.mvs.isEmpty() -> LoadingTextList(2)
                                detail.mvs.isNotEmpty() -> LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                    items(detail.mvs.take(6), key = { it.videoKey() }) { mv ->
                                        io.github.currencortex.music.feature.artist.ArtistMvCard(
                                            mv,
                                            Modifier.width(256.dp),
                                            navigate,
                                        )
                                    }
                                }
                                state.mvsError == null -> QqArtistEmpty("暂无 MV")
                            }
                            state.mvsError?.let { message ->
                                QqArtistSectionError(message, "重试 MV", vm::loadMoreMvs, state.mvsLoading)
                            }
                        }
                        item("biography") {
                            QqArtistBiography(detail) { if (!selectionBusy) briefOpen = true }
                        }
                    }
                }
                if (detail != null && tab == "albums") {
                    item("album_summary") {
                        QqArtistHint(
                            if (detail.totalAlbum > 0) "共 ${detail.totalAlbum}\u00A0张专辑"
                            else "共 ${detail.albums.size}\u00A0张专辑",
                        )
                    }
                    items(detail.albums, key = { "album_row_${it.id}" }) { album ->
                        QqArtistAlbumRow(album) { navigate(qqRoute("album", album.id)) }
                    }
                    if (state.albumsLoading) item("albums_loading") { LoadingSongList(3) }
                    state.albumsError?.let { message ->
                        item("albums_error") {
                            QqArtistSectionError(message, "重试专辑", vm::loadMoreAlbums, state.albumsLoading)
                        }
                    }
                    if (!state.albumsLoading && detail.albums.isEmpty() && state.albumsError == null) {
                        item("albums_empty") { QqArtistEmpty("暂无专辑") }
                    }
                    if (detail.hasMoreAlbums && state.albumsError == null) item("albums_more") {
                        MusicTextAction(
                            "加载更多专辑",
                            vm::loadMoreAlbums,
                            Modifier.fillMaxWidth().testTag("qq_artist_more_albums"),
                            enabled = !state.albumsLoading,
                        )
                    }
                }
                if (detail != null && tab == "mvs") {
                    item("mv_summary") {
                        QqArtistHint(
                            if (detail.totalMv > 0) "共 ${detail.totalMv}\u00A0个\u00A0MV"
                            else "共 ${detail.mvs.size}\u00A0个\u00A0MV",
                        )
                    }
                    items(detail.mvs, key = { "mv_${it.videoKey()}" }) { mv ->
                        io.github.currencortex.music.feature.artist.ArtistMvCard(
                            mv,
                            Modifier.fillMaxWidth(),
                            navigate,
                        )
                    }
                    if (state.mvsLoading) item("mvs_loading") { LoadingTextList(3) }
                    state.mvsError?.let { message ->
                        item("mvs_error") {
                            QqArtistSectionError(message, "重试 MV", vm::loadMoreMvs, state.mvsLoading)
                        }
                    }
                    if (!state.mvsLoading && detail.mvs.isEmpty() && state.mvsError == null) {
                        item("mvs_empty") { QqArtistEmpty("暂无 MV") }
                    }
                    if (detail.hasMoreMvs && state.mvsError == null) item("mvs_more") {
                        MusicTextAction(
                            "加载更多 MV",
                            vm::loadMoreMvs,
                            Modifier.fillMaxWidth().testTag("qq_artist_more_mvs"),
                            enabled = !state.mvsLoading,
                        )
                    }
                }
            }
        }
        }
    }
    if (briefOpen) MusicDialog("歌手简介", { briefOpen = false }) {
        Column(verticalArrangement = Arrangement.spacedBy(MusicTypographySpacing.InnerGapDefault)) {
            Text(detail?.name.orEmpty(), style = MusicTheme.typography.dialogTitle)
            detail?.alias?.takeIf(String::isNotBlank)?.let {
                Text(it, style = MusicTheme.typography.bodyCompact, color = COUITheme.colorScheme.labelSecondaryVariant)
            }
        }
        Text(
            detail?.brief?.takeIf(String::isNotBlank)?.let(::readableText) ?: "暂无简介",
            Modifier.widthIn(max = MusicTypographySpacing.ProseMaxWidth).heightIn(max = 320.dp).verticalScroll(rememberScrollState()),
            style = MusicTheme.typography.bodyReading,
        )
        MusicDialogButton("关闭", onClick = { briefOpen = false })
    }
}

@Composable
private fun QqArtistPlayHeader(title: String, count: Int, enabled: Boolean, onPlay: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 64.dp).testTag("qq_artist_play_all"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        MusicTransportButton("播放全部", onPlay, Modifier.size(48.dp), prominent = true, enabled = enabled)
        Column(Modifier.padding(start = 12.dp), verticalArrangement = Arrangement.spacedBy(MusicTypographySpacing.InnerGapTight)) {
            Text(title, style = MusicTheme.typography.sectionTitle)
            Text(MusicTextFormat.valueWithUnit(count, "首"), style = MusicTheme.typography.numericCounter,
                color = COUITheme.colorScheme.labelSecondaryVariant)
        }
    }
}

@Composable
private fun QqArtistSectionTitle(title: String, action: String? = null, onClick: () -> Unit = {}) {
    Row(
        Modifier.fillMaxWidth().padding(top = MusicTypographySpacing.SectionGapAbove - 10.dp, bottom = MusicTypographySpacing.SectionGapBelow),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(title, Modifier.weight(1f), style = MusicTheme.typography.sectionTitle)
        action?.let { MusicTextAction("$it ›", onClick) }
    }
}

@Composable
private fun QqArtistAlbumRow(album: QqCatalogEntry, onClick: () -> Unit) {
    val source = io.github.currencortex.music.ui.component.rememberAlbumSource(album.cover, readableText(album.name))
    Row(
        Modifier.fillMaxWidth().then(source.modifier).clip(squircleDp(16.dp))
            .clickable(enabled = album.id.isNotBlank(), role = Role.Button) { source.open(onClick) }
            .testTag("qq_artist_album_row_${album.id}")
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        MusicCover(album.cover, Modifier.size(88.dp), 240, cornerRadius = 12.dp)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(MusicTypographySpacing.InnerGapDefault)) {
            Text(
                readableText(album.name),
                style = MusicTheme.typography.trackTitle,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            album.subtitle.takeIf(String::isNotBlank)?.let {
                Text(
                    readableText(it),
                    style = MusicTheme.typography.trackSubtitle,
                    color = COUITheme.colorScheme.labelSecondaryVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun QqArtistBiography(detail: QqArtistDetail, onOpen: () -> Unit) {
    QqArtistSectionTitle("歌手简介") { if (detail.brief.isNotBlank()) onOpen() }
    Column(
        Modifier.fillMaxWidth().clip(squircleDp(20.dp))
            .background(COUITheme.colorScheme.cardBackground)
            .clickable(enabled = detail.brief.isNotBlank(), role = Role.Button, onClick = onOpen)
            .testTag("qq_artist_brief")
            .padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            MusicCover(detail.cover, Modifier.size(48.dp), 160, cornerRadius = 24.dp)
            Text(detail.name.ifBlank { "QQ 歌手" }, style = MusicTheme.typography.subsectionTitle)
        }
        Text(
            detail.brief.takeIf(String::isNotBlank)?.let(::readableText) ?: "暂无简介",
            style = MusicTheme.typography.bodyReading,
            maxLines = 4,
            overflow = TextOverflow.Ellipsis,
            color = COUITheme.colorScheme.labelSecondaryVariant,
            modifier = Modifier.widthIn(max = MusicTypographySpacing.ProseMaxWidth),
        )
    }
}

@Composable
private fun QqArtistEmpty(message: String) {
    Text(
        message,
        Modifier.padding(vertical = 12.dp),
        style = MusicTheme.typography.bodySecondary,
        color = COUITheme.colorScheme.labelSecondaryVariant,
    )
}

@Composable
private fun QqArtistHint(message: String) {
    Text(
        message,
        Modifier.fillMaxWidth().padding(vertical = 8.dp),
        style = MusicTheme.typography.numericCounter,
        color = COUITheme.colorScheme.labelSecondaryVariant,
    )
}

@Composable
private fun QqArtistSectionError(message: String, retry: String, onRetry: () -> Unit, loading: Boolean) {
    Column(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(message, style = MusicTheme.typography.bodyCompact, color = COUITheme.colorScheme.labelSecondaryVariant)
        MusicTextAction(retry, onRetry, enabled = !loading)
    }
}

private fun qqCount(value: Long): String = when {
    value >= 100_000_000 -> "%.1f亿".format(java.util.Locale.ROOT, value / 100_000_000.0)
    value >= 10_000 -> "%.1f万".format(java.util.Locale.ROOT, value / 10_000.0)
    else -> value.coerceAtLeast(0).toString()
}
