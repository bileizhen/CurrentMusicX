package io.github.currencortex.music.feature.artist

import androidx.activity.compose.BackHandler
import io.github.currencortex.music.data.library.FollowedArtist
import io.github.currencortex.music.data.song.MusicSource
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import io.github.currencortex.music.core.media.PlaybackMode
import io.github.currencortex.music.core.media.PlayerMode
import io.github.currencortex.music.data.song.Song
import io.github.currencortex.music.feature.library.LibrarySongActions
import io.github.currencortex.music.feature.library.LibraryViewModel
import io.github.currencortex.music.feature.library.SongMultiSelectHost
import io.github.currencortex.music.ui.component.*
import io.github.currencortex.music.ui.component.nativeui.*
import io.github.currencortex.music.ui.theme.MusicTextFormat
import io.github.currencortex.music.ui.theme.MusicTheme
import io.github.currencortex.music.ui.theme.MusicTypographySpacing
import io.github.currencortex.music.ui.util.collectAsPageState
import io.github.suqi8.coui.kmp.basic.Text
import io.github.suqi8.coui.kmp.theme.COUITheme

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable fun ArtistScreen(vm: ArtistViewModel, library: LibraryViewModel, onBack: () -> Unit,
    navigate: (String) -> Unit, play: (List<Song>, Int) -> Unit) {
    val state by vm.state.collectAsPageState()
    val playback by vm.container.playerController.state.collectAsPageState()
    val room = LocalRoomSongRequest.current
    var tab by rememberSaveable(vm.id, vm.kugou, vm.qishuiId, vm.biliId) { mutableStateOf("home") }
    var encyclopedia by rememberSaveable(vm.id, vm.kugou, vm.qishuiId, vm.biliId) { mutableStateOf(false) }
    var filter by rememberSaveable(vm.id, vm.kugou, vm.qishuiId, vm.biliId) { mutableStateOf("all") }
    val homeScroll = rememberLazyListState()
    val songsScroll = rememberLazyListState()
    val albumsScroll = rememberLazyListState()
    val mvsScroll = rememberLazyListState()
    val scroll = when (tab) { "songs" -> songsScroll; "albums" -> albumsScroll; "mvs" -> mvsScroll; else -> homeScroll }
    val albums = remember(state.albums, filter) { artistAlbumsForDisplay(state.albums, filter) }
    val hotSongs = state.overview?.songs?.takeIf { it.isNotEmpty() } ?: state.songs.take(50)
    val previewAlbums = state.overview?.albums?.takeIf { it.isNotEmpty() } ?: state.albums.take(6)
    val playingSongs = if (tab == "home") hotSongs else state.songs
    val batch by library.batchFavorites.collectAsPageState()
    val selection = rememberMultiSelectState(vm.id, vm.kugou, vm.qishuiId, vm.biliId, tab)
    val selectionBusy = selection.busy || batch.running
    val visibleSongs = remember(tab, hotSongs, state.songs) {
        when (tab) {
            "home" -> hotSongs.take(5)
            "songs" -> state.songs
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
    LaunchedEffect(tab, encyclopedia) {
        if ((tab != "home" && tab != "songs") || encyclopedia) selection.exit()
    }
    LaunchedEffect(state.songs, hotSongs, vm.kugou, vm.songsOnly) {
        val all = (state.songs + hotSongs).distinctBy { song ->
            when {
                vm.qishui -> song.externalIds.qishuiId?.ifBlank { song.id.toString() } ?: song.id.toString()
                vm.kugou -> song.kugou?.hash?.ifBlank { song.id.toString() } ?: song.id.toString()
                else -> song.id.toString()
            }
        }
        if (vm.kugou || vm.songsOnly) library.refreshSearchLikes(all) else library.refreshStatuses(all)
    }
    LaunchedEffect(filter, state.albumOrder) { albumsScroll.scrollToItem(0) }
    BackHandler(encyclopedia) { encyclopedia = false }
    if (!vm.songsOnly) {
        PreloadMusicCovers(if (tab == "albums") albums.take(10).map { it.cover } else state.songs.take(12).map { it.cover })
    }
    if (encyclopedia) {
        ArtistEncyclopedia(state, { encyclopedia = false }, { vm.loadBiography() }, vm::loadProfile)
        return
    }
    val defaultTitle = if (vm.biliId != null) "UP 主" else if (vm.qishui) "汽水音乐人" else "艺人主页"
    val artist = state.displayArtist
    val title = artist?.name.orEmpty().ifBlank { defaultTitle }
    var info by remember { mutableStateOf(false) }
    val summary = MusicTextFormat.joinMetadata(
        state.fans?.fans?.takeIf { it > 0 }?.let { MusicTextFormat.valueWithUnit(artistCount(it), "粉丝") },
        maxOf(artist?.songTotal ?: 0, state.songs.size).takeIf { it > 0 }?.let {
            MusicTextFormat.valueWithUnit(it, if (vm.biliId == null) "首歌曲" else "个投稿")
        },
        artist?.albumTotal?.takeIf { it > 0 }?.let { MusicTextFormat.valueWithUnit(it, "张专辑") },
        artist?.mvTotal?.takeIf { it > 0 }?.let { MusicTextFormat.valueWithUnit(it, "支 MV") },
    )
    if (info) MusicDialog(title, { info = false }) {
        Text(
            artist?.description.orEmpty().ifBlank { artist?.briefDesc.orEmpty() }.ifBlank { summary.ifBlank { "暂无简介" } },
            Modifier.widthIn(max = MusicTypographySpacing.ProseMaxWidth),
            style = MusicTheme.typography.bodyReading,
            color = COUITheme.colorScheme.labelSecondaryVariant,
        )
        MusicDialogButton("关闭", onClick = { info = false })
    }
    val release = previewAlbums.firstOrNull { it.id > 0 }?.takeUnless { vm.songsOnly }?.let {
        ArtistRelease(it.name, it.cover, if (vm.kugou) "kugou/album/${it.id}" else "lib/album/${it.id}")
    }
    ArtistStage(
        home = tab == "home",
        title = title,
        image = artist?.cover.orEmpty(),
        follow = { enabled ->
            if (artist != null && artist.name.isNotBlank()) {
                val source = when {
                    vm.biliId != null -> MusicSource.BILIBILI
                    vm.qishui -> MusicSource.QISHUI
                    vm.kugou -> MusicSource.KUGOU
                    else -> MusicSource.NETEASE
                }
                val id = vm.qishuiId ?: (if (vm.biliId != null) artist.id else vm.id).takeIf { it > 0 }?.toString()
                if (id != null) ArtistFollowButton(vm.container, FollowedArtist(source, id, artist.name, artist.cover), enabled)
            }
        },
        summary = summary,
        scroll = scroll,
        back = { if (selection.active) { if (!selectionBusy) selection.exit() } else onBack() },
        reload = vm::reload,
        about = { if (vm.songsOnly) info = true else encyclopedia = true },
        enabled = room == null && playback.mode == PlayerMode.LOCAL && playingSongs.isNotEmpty(),
        start = { shuffle ->
            if (playingSongs.isNotEmpty()) {
                vm.container.playerController.setMode(if (shuffle) PlaybackMode.SHUFFLE else PlaybackMode.LIST)
                play(playingSongs, if (shuffle) playingSongs.indices.random() else 0)
            }
        },
        release = release,
        navigate = navigate,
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
        BoxWithConstraints(Modifier.fillMaxSize().padding(top = topInset)) {
            val wideColumns = if (maxWidth >= 980.dp) 3 else if (maxWidth >= 680.dp) 2 else 1
            val albumRows = remember(albums, wideColumns) { albums.chunked(wideColumns) }
            val mvRows = remember(state.mvs, wideColumns) { state.mvs.chunked(wideColumns) }
            MusicPullToRefresh(state.loading, vm::reload, Modifier.fillMaxSize()) {
                SpringLazyColumn(Modifier.fillMaxSize().testTag("artist_home"), state = scroll,
                    contentPadding = musicScrollPadding(PaddingValues(16.dp, 8.dp, 16.dp, 32.dp + multiSelectClearance)),
                    verticalArrangement = Arrangement.spacedBy(if (vm.songsOnly) 6.dp else 16.dp)) {
                if (tab == "home") item("hero") { hero() }
                stickyHeader("tabs") {
                    MusicCategoryTabs(
                        if (vm.songsOnly) listOf("home" to "主页", "songs" to "歌曲")
                        else listOf("home" to "音乐", "songs" to "歌曲", "albums" to "专辑", "mvs" to "MV"),
                        tab,
                        { nextTab ->
                            if (!selectionBusy) {
                                if (selection.active) selection.exit()
                                tab = nextTab
                            }
                        },
                        "artist_tab",
                        Modifier.background(COUITheme.colorScheme.background),
                    )
                }
                state.error?.let { error -> item("main_error") {
                    ArtistSectionError(error, if (vm.songsOnly) "重试歌曲" else "重试艺人主页", vm::reload, state.loading)
                } }
                if (vm.songsOnly && tab == "home" && state.error == null) state.profileError?.let { error ->
                    item("profile_error") { ArtistSectionError(error, "重新加载", vm::reload, state.profileLoading) }
                }
                if (state.loading && (if (vm.songsOnly) playingSongs.isEmpty() else state.artist == null)) {
                    item("loading") { LoadingSongList(4) }
                }
                if (tab == "home" || tab == "songs") {
                    if (tab != "home" && playingSongs.isNotEmpty()) item("play") {
                        ArtistPlayHeader(if (vm.biliId != null) "播放已加载歌曲" else if (tab == "home") "播放热门歌曲" else "播放已加载歌曲", playingSongs.size,
                            room == null && playback.mode == PlayerMode.LOCAL && !selection.active) {
                            vm.container.playerController.setMode(PlaybackMode.LIST); play(playingSongs, 0)
                        }
                    }
                    if (room != null) item("room") { Text("点击歌曲，为当前房间点歌", style = MusicTheme.typography.bodyCompact, color = COUITheme.colorScheme.labelSecondaryVariant) }
                    itemsIndexed(visibleSongs, key = { index, song ->
                        if (vm.qishui) "song_${song.externalIds.qishuiId?.ifBlank { song.id.toString() } ?: song.id}_$index"
                        else if (vm.kugou) "song_${song.kugou?.hash?.ifBlank { song.id.toString() } ?: song.id}_$index"
                        else "song_${song.id}"
                    }) { index, song ->
                        val rowKey = rowKeys[index]
                        Box(Modifier.testTag("artist_song_${song.id}")) {
                            SongRow(
                                row = SongRowUi(song),
                                onPlay = { play(playingSongs, index) },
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
                            ) { LibrarySongActions(library, song, navigate) }
                        }
                    }
                    if (!state.loading && playingSongs.isEmpty() && state.error == null) item("songs_empty") { ArtistEmpty("暂无歌曲") }
                    if (tab == "songs") {
                        if (state.songsLoading) item("songs_loading") { LoadingSongList(2) }
                        state.songsError?.let { error -> item("songs_error") { ArtistSectionError(error, "重试歌曲", vm::moreSongs, state.songsLoading) } }
                        if (state.moreSongs && state.songsError == null) item("songs_more") {
                            MusicTextAction("加载更多歌曲", vm::moreSongs, Modifier.fillMaxWidth().testTag("artist_more_songs"), enabled = !state.songsLoading && !selectionBusy)
                        }
                    } else {
                        if (state.songs.isNotEmpty()) item("all_songs") {
                            val label = if (vm.songsOnly) "查看全部歌曲 ›"
                                else "全部 ${MusicTextFormat.valueWithUnit(maxOf(state.displayArtist?.songTotal ?: 0, state.songs.size), "首歌曲")} ›"
                            MusicTextAction(label, { if (!selectionBusy) { if (selection.active) selection.exit(); tab = "songs" } }, Modifier.fillMaxWidth().testTag("artist_all_songs"), enabled = !selectionBusy)
                        }
                        if (!vm.songsOnly) item("albums_preview") {
                            ArtistSectionTitle("专辑", "查看全部") { if (!selectionBusy) { if (selection.active) selection.exit(); tab = "albums" } }
                            if (state.albumsLoading && previewAlbums.isEmpty()) LoadingTextList(2)
                            else if (previewAlbums.isNotEmpty()) LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                items(previewAlbums.take(6), key = { it.id }) { ArtistAlbumCard(it, Modifier.width(152.dp), navigate, kugou = vm.kugou) }
                            } else if (state.albumsError == null) ArtistEmpty("暂无专辑")
                            state.albumsError?.let { ArtistSectionError(it, "重试专辑", vm::moreAlbums, state.albumsLoading) }
                        }
                        if (!vm.songsOnly) item("mvs_preview") {
                            ArtistSectionTitle("MV", "查看全部") { if (!selectionBusy) { if (selection.active) selection.exit(); tab = "mvs" } }
                            if (state.mvsLoading && state.mvs.isEmpty()) LoadingTextList(2)
                            else if (state.mvs.isNotEmpty()) LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                items(state.mvs.take(6), key = { it.videoKey() }) { ArtistMvCard(it, Modifier.width(256.dp), navigate, kugou = vm.kugou) }
                            } else if (state.mvsError == null) ArtistEmpty("暂无 MV")
                            state.mvsError?.let { ArtistSectionError(it, "重试 MV", vm::moreMvs, state.mvsLoading) }
                        }
                        if (!vm.songsOnly) item("encyclopedia") { ArtistBiographyPreview(state) { if (!selectionBusy) encyclopedia = true } }
                        if (vm.songsOnly && !state.displayArtist?.description.isNullOrBlank()) item("artist_intro") {
                            ArtistSectionTitle("简介")
                            Text(
                                state.displayArtist?.description.orEmpty(),
                                Modifier.widthIn(max = MusicTypographySpacing.ProseMaxWidth),
                                style = MusicTheme.typography.bodyReading,
                                color = COUITheme.colorScheme.labelSecondaryVariant,
                            )
                        }
                        if (!vm.songsOnly) item("similar") {
                            ArtistSectionTitle("相似艺人")
                            if (state.similarLoading && state.similar.isEmpty()) LoadingTextList(2)
                            else if (state.similar.isNotEmpty()) LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                items(state.similar, key = { it.id }) { artist ->
                                    MusicArtworkCard(artist.cover, artist.name, artist.subtitle,
                                        { navigate(if (vm.kugou) "kugou/artist/${artist.id}" else "lib/artist/${artist.id}") },
                                        Modifier.width(144.dp).testTag("artist_similar_${artist.id}"))
                                }
                            } else if (state.similarError == null) ArtistEmpty("暂无相似艺人")
                            state.similarError?.let { ArtistSectionError(it, "重试相似艺人", vm::loadSimilar, state.similarLoading) }
                        }
                    }
                }
                if (tab == "albums") {
                    item("album_filters") { ArtistAlbumFilters(filter, { filter = it }, state.albumOrder, vm::setAlbumOrder,
                        albums.size, state.albums.size, state.displayArtist?.albumTotal ?: 0, state.moreAlbums) }
                    if (wideColumns > 1) {
                        items(albumRows, key = { row -> "album_row_${row.first().id}" }) { row ->
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                row.forEach { album ->
                                    Box(Modifier.weight(1f)) { ArtistAlbumRow(album, navigate, kugou = vm.kugou) }
                                }
                                repeat(wideColumns - row.size) { Spacer(Modifier.weight(1f)) }
                            }
                        }
                    } else {
                        items(albums, key = { "album_${it.id}" }) { ArtistAlbumRow(it, navigate, kugou = vm.kugou) }
                    }
                    if (state.albumsLoading) item("albums_loading") { LoadingSongList(3) }
                    state.albumsError?.let { error -> item("albums_error") { ArtistSectionError(error, "重试专辑", vm::moreAlbums, state.albumsLoading) } }
                    if (!state.albumsLoading && albums.isEmpty() && state.albumsError == null) item("albums_empty") {
                        ArtistEmpty(if (state.moreAlbums) "已加载的作品中暂无此类型，可继续加载" else "暂无此类型的作品")
                    }
                    if (state.moreAlbums && state.albumsError == null) item("albums_more") {
                        MusicTextAction("加载更多专辑", vm::moreAlbums, Modifier.fillMaxWidth().testTag("artist_more_albums"), enabled = !state.albumsLoading)
                    }
                }
                if (tab == "mvs") {
                    if (wideColumns > 1) {
                        items(mvRows, key = { row -> "mv_row_${row.first().videoKey()}" }) { row ->
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                                row.forEach { mv -> ArtistMvCard(mv, Modifier.weight(1f), navigate, kugou = vm.kugou) }
                                repeat(wideColumns - row.size) { Spacer(Modifier.weight(1f)) }
                            }
                        }
                    } else {
                        items(state.mvs, key = { "mv_${it.videoKey()}" }) { ArtistMvCard(it, Modifier.fillMaxWidth(), navigate, kugou = vm.kugou) }
                    }
                    if (state.mvsLoading) item("mvs_loading") { LoadingTextList(3) }
                    state.mvsError?.let { error -> item("mvs_error") { ArtistSectionError(error, "重试 MV", vm::moreMvs, state.mvsLoading) } }
                    if (!state.mvsLoading && state.mvs.isEmpty() && state.mvsError == null) item("mvs_empty") { ArtistEmpty("暂无 MV") }
                    if (state.moreMvs && state.mvsError == null) item("mvs_more") {
                        MusicTextAction("加载更多 MV", vm::moreMvs, Modifier.fillMaxWidth().testTag("artist_more_mvs"), enabled = !state.mvsLoading)
                    }
                }
            }
        }
        }
        }
    }
}
