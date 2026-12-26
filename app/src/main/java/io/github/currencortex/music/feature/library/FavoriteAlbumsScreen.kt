package io.github.currencortex.music.feature.library

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import io.github.currencortex.music.AppContainer
import io.github.currencortex.music.core.media.PlayerMode
import io.github.currencortex.music.data.library.FavoriteAlbum
import io.github.currencortex.music.data.library.matchingEntries
import io.github.currencortex.music.data.song.MusicSource
import io.github.currencortex.music.data.song.Song
import io.github.currencortex.music.feature.download.QueueDownloadDialog
import io.github.currencortex.music.ui.component.LocalRoomSongRequest
import io.github.currencortex.music.ui.component.MultiSelectAction
import io.github.currencortex.music.ui.component.MultiSelectBottomBarClearance
import io.github.currencortex.music.ui.component.MultiSelectChromeEffect
import io.github.currencortex.music.ui.component.MultiSelectContainer
import io.github.currencortex.music.ui.component.MultiSelectState
import io.github.currencortex.music.ui.component.MultiSelectTopBar
import io.github.currencortex.music.ui.component.MusicCover
import io.github.currencortex.music.ui.component.MusicDestinationRow
import io.github.currencortex.music.ui.component.MusicDialog
import io.github.currencortex.music.ui.component.MusicDialogActions
import io.github.currencortex.music.ui.component.MusicDialogButton
import io.github.currencortex.music.ui.component.MusicIcons
import io.github.currencortex.music.ui.component.SongRow
import io.github.currencortex.music.ui.component.SongRowUi
import io.github.currencortex.music.ui.component.buildSongSelectionKeys
import io.github.currencortex.music.ui.component.distinctSelectedTracks
import io.github.currencortex.music.ui.component.musicScrollPadding
import io.github.currencortex.music.ui.component.rememberMultiSelectState
import io.github.currencortex.music.ui.component.nativeui.GlassIconButton
import io.github.currencortex.music.ui.component.nativeui.MusicSubpage
import io.github.currencortex.music.ui.component.nativeui.SettingsTopBar
import io.github.currencortex.music.ui.theme.MusicTextFormat
import io.github.currencortex.music.ui.theme.MusicTheme
import io.github.currencortex.music.ui.theme.MusicTypographySpacing
import io.github.currencortex.music.ui.util.viewModelFactory
import io.github.suqi8.coui.kmp.basic.Icon
import io.github.suqi8.coui.kmp.basic.Text
import io.github.suqi8.coui.kmp.icon.COUIIcons
import io.github.suqi8.coui.kmp.icon.extended.SelectAll
import io.github.suqi8.coui.kmp.theme.COUITheme
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
internal fun FavoriteAlbumAction(
    container: AppContainer,
    album: FavoriteAlbum?,
    onSuccess: () -> Unit = {},
) {
    if (album == null) return
    val albums by container.favoriteAlbums.items.collectAsStateWithLifecycle(emptyList())
    val matches = albums.matchingEntries(album)
    val saved = matches.firstOrNull { it.key == album.key } ?: matches.firstOrNull()
    val addTrack = saved != null && album.tracks.any { song ->
        matches.none { entry -> entry.tracks.any { it.qishui?.id == song.qishui?.id } }
    }
    FavoriteAlbumControl(
        container, album, remove = saved?.takeUnless { addTrack },
        addLabel = if (addTrack) "把这首歌加入本机专辑" else "收藏专辑到本机",
        onSuccess = onSuccess,
    )
}

@Composable
private fun FavoriteAlbumControl(
    container: AppContainer,
    album: FavoriteAlbum,
    remove: FavoriteAlbum?,
    addLabel: String = "收藏专辑到本机",
    compact: Boolean = false,
    onSuccess: () -> Unit = {},
) {
    val scope = rememberCoroutineScope()
    var busy by remember(album.key) { mutableStateOf(false) }
    var pendingRemoval by remember(album.key) { mutableStateOf<FavoriteAlbum?>(null) }
    fun update(removal: FavoriteAlbum?) {
        busy = true
        scope.launch {
            try {
                if (removal == null) container.favoriteAlbums.save(album) else container.favoriteAlbums.remove(removal)
                pendingRemoval = null
                onSuccess()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                container.errorNotices.show("更新专辑收藏失败，请重试")
            } finally {
                busy = false
            }
        }
    }
    val onClick = { if (remove == null) update(null) else pendingRemoval = remove }
    if (compact) {
        GlassIconButton(onClick, "移出本机收藏：${album.title}",
            Modifier.testTag("favorite_album_remove"), enabled = !busy) {
            Icon(MusicIcons.Trash, null, Modifier.size(20.dp))
        }
    } else {
        MusicDestinationRow(if (remove == null) addLabel else "移出本机收藏", onClick,
            enabled = !busy, chevron = false, modifier = Modifier.testTag("favorite_album_action"))
    }
    pendingRemoval?.let { target ->
        MusicDialog("移出本机收藏", onDismiss = { if (!busy) pendingRemoval = null },
            footer = {
                MusicDialogActions {
                    MusicDialogButton("取消", { pendingRemoval = null }, Modifier.weight(1f), enabled = !busy)
                    MusicDialogButton("移出", { update(target) }, Modifier.weight(1f), enabled = !busy,
                        destructive = true)
                }
            }) {
            Text("将《${target.title}》移出本机收藏？", style = MusicTheme.typography.bodySecondary, color = COUITheme.colorScheme.labelSecondaryVariant)
        }
    }
}

@Composable
internal fun FavoriteAlbumsScreen(
    container: AppContainer,
    savedId: String,
    onBack: () -> Unit,
    navigate: (String) -> Unit,
    play: (List<Song>, Int) -> Unit,
) {
    val albums by container.favoriteAlbums.items.collectAsStateWithLifecycle(emptyList())
    val qqAccount by container.qqMusic.state.collectAsStateWithLifecycle()
    val savedAlbum = albums.firstOrNull { it.source == MusicSource.QISHUI && it.id == savedId }
    val tracks = remember(savedId, savedAlbum) {
        if (savedId.isNotEmpty()) savedAlbum?.tracks.orEmpty() else emptyList()
    }
    val owner = LocalViewModelStoreOwner.current
    val library: LibraryViewModel? = if (savedId.isNotEmpty() && owner != null) {
        viewModel<LibraryViewModel>(
            viewModelStoreOwner = owner,
            factory = viewModelFactory { LibraryViewModel(container) },
        )
    } else null
    val batchRunning = if (library != null) {
        library.batchFavorites.collectAsStateWithLifecycle().value.running
    } else false
    val selection = rememberMultiSelectState(savedId)
    val selectionBusy = selection.busy || batchRunning
    val rowKeys = remember(tracks) { buildSongSelectionKeys(tracks) }
    val canMultiSelect = savedId.isNotEmpty() && tracks.isNotEmpty()
    LaunchedEffect(tracks, library) {
        if (tracks.isNotEmpty()) library?.refreshSearchLikes(tracks)
    }
    LaunchedEffect(rowKeys) {
        selection.retain(rowKeys.toSet())
    }
    LaunchedEffect(canMultiSelect, selectionBusy) {
        if (!canMultiSelect && selection.active && !selectionBusy) selection.exit()
    }
    val title = savedAlbum?.title ?: "收藏专辑"
    val closeSelection = { if (!selectionBusy) selection.exit() }
    MusicSubpage(
        title = title,
        tag = "favorite_albums_page",
        onBack = if (selection.active) closeSelection else onBack,
        toolbar = if (savedId.isNotEmpty()) ({
            Crossfade(
                targetState = selection.active,
                animationSpec = tween(200),
                label = "favorite_album_top_bar",
            ) { inSelection ->
                if (inSelection) {
                    MultiSelectTopBar(
                        selectedCount = selection.selectedCount,
                        allSelected = selection.allSelected(rowKeys),
                        busy = selectionBusy,
                        onClose = closeSelection,
                        onToggleSelectAll = { selection.toggleSelectAll(rowKeys) },
                    )
                } else {
                    SettingsTopBar(
                        title = title,
                        onBack = onBack,
                        tag = "favorite_albums_page_toolbar",
                        actions = {
                            if (canMultiSelect) {
                                GlassIconButton(
                                    onClick = {
                                        library?.clearBatchFavoriteResult()
                                        selection.enter()
                                    },
                                    description = "多选",
                                    modifier = Modifier.testTag("favorite_album_multi_select"),
                                    enabled = !selectionBusy,
                                ) {
                                    Icon(
                                        COUIIcons.SelectAll,
                                        null,
                                        Modifier.size(21.dp),
                                        tint = COUITheme.colorScheme.labelPrimary,
                                    )
                                }
                            }
                        },
                    )
                }
            }
        }) else null,
    ) { top ->
        val multiSelectClearance = if (selection.active) MultiSelectBottomBarClearance else 0.dp
        val listContent: @Composable () -> Unit = {
            LazyColumn(
                Modifier.fillMaxSize(),
                contentPadding = musicScrollPadding(PaddingValues(16.dp, top + 8.dp, 16.dp, 24.dp + multiSelectClearance)),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (savedId.isNotEmpty()) {
                    item {
                        Text(
                            if (savedAlbum == null) "此专辑已移出收藏" else "汽水音乐 · 本机收藏的曲目",
                            style = MusicTheme.typography.bodyCompact,
                            color = COUITheme.colorScheme.labelSecondaryVariant,
                        )
                    }
                    if (tracks.isNotEmpty()) item {
                        MusicDestinationRow("播放全部", { play(tracks, 0) }, enabled = !selection.active)
                    }
                    itemsIndexed(tracks, key = { index, _ -> rowKeys[index] }) { index, song ->
                        val rowKey = rowKeys[index]
                        SongRow(
                            row = SongRowUi(song),
                            onPlay = { play(tracks, index) },
                            onNext = { container.playerController.add(song, true) },
                            onQueue = { container.playerController.add(song) },
                            selectionMode = selection.active,
                            selectionChecked = selection.isSelected(rowKey),
                            selectionPrevChecked = rowKeys.getOrNull(index - 1)?.let(selection::isSelected) == true,
                            selectionNextChecked = rowKeys.getOrNull(index + 1)?.let(selection::isSelected) == true,
                            selectionInnerCorner = 4.dp,
                            selectionEnabled = !selectionBusy,
                            onSelect = { selection.toggle(rowKey) },
                            onMultiSelect = {
                                library?.clearBatchFavoriteResult()
                                selection.enter(rowKey)
                            },
                            extraActions = library?.let { vm ->
                                { LibrarySongActions(vm, song, navigate) }
                            },
                        )
                    }
                    if (savedAlbum != null) item { FavoriteAlbumControl(container, savedAlbum, remove = savedAlbum) }
                } else {
                    if (qqAccount.loggedIn) item {
                        MusicDestinationRow("QQ 音乐账号收藏", { navigate("qq/favorite-albums") })
                    }
                    item {
                        Text(
                            if (albums.isEmpty()) "还没有本机收藏。可在专辑操作或播放页的歌曲详情中添加。" else "本机收藏",
                            Modifier.padding(top = MusicTypographySpacing.InnerGapLoose, bottom = MusicTypographySpacing.InnerGapDefault),
                            style = if (albums.isEmpty()) MusicTheme.typography.bodySecondary else MusicTheme.typography.sectionTitle,
                            color = if (albums.isEmpty()) COUITheme.colorScheme.labelSecondaryVariant else COUITheme.colorScheme.labelPrimary,
                        )
                    }
                    items(albums, key = { it.key }) { album ->
                        val platform = when (album.source) {
                            MusicSource.NETEASE -> "网易云音乐"
                            MusicSource.QQ_MUSIC -> "QQ 音乐"
                            MusicSource.KUGOU -> "酷狗音乐"
                            else -> "汽水音乐"
                        }
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            MusicCover(album.cover, Modifier.size(52.dp), cornerRadius = 10.dp)
                            MusicDestinationRow(album.title, { navigate(album.route) }, Modifier.weight(1f),
                                summary = MusicTextFormat.joinMetadata(platform, album.artist))
                            FavoriteAlbumControl(container, album, remove = album, compact = true)
                        }
                    }
                }
            }
        }
        when {
            library != null -> SongMultiSelectHost(
                selection = selection,
                songs = tracks,
                rowKeys = rowKeys,
                library = library,
                play = play,
                modifier = Modifier.fillMaxSize(),
                scrimColor = COUITheme.colorScheme.background,
                content = listContent,
            )
            savedId.isNotEmpty() -> FavoriteAlbumFallbackMultiSelectHost(
                selection = selection,
                songs = tracks,
                rowKeys = rowKeys,
                container = container,
                play = play,
                modifier = Modifier.fillMaxSize(),
                content = listContent,
            )
            else -> listContent()
        }
    }
}

@Composable
private fun FavoriteAlbumFallbackMultiSelectHost(
    selection: MultiSelectState,
    songs: List<Song>,
    rowKeys: List<String>,
    container: AppContainer,
    play: (List<Song>, Int) -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val playerState by container.playerController.state.collectAsStateWithLifecycle()
    val roomRequest = LocalRoomSongRequest.current
    var downloadSongs by remember { mutableStateOf<List<Song>?>(null) }

    MultiSelectChromeEffect(
        active = selection.active,
        onBack = {
            if (!selection.busy) {
                if (downloadSongs != null) downloadSongs = null else selection.exit()
            }
        },
    )

    val selectedSongs = remember(songs, rowKeys, selection.selectedKeys) {
        selection.selectedSongs(songs, rowKeys)
    }
    val distinctSongs = remember(selectedSongs) { distinctSelectedTracks(selectedSongs) }
    val hasSelection = selectedSongs.isNotEmpty()
    val inRoom = playerState.mode == PlayerMode.ROOM || roomRequest != null
    val roomAttached = playerState.mode == PlayerMode.ROOM && container.playerController.external != null
    val roomSupportsNext = roomAttached && container.playerController.supportsEnqueueNext
    val queueCaps = remember(selectedSongs, inRoom, roomAttached, roomSupportsNext) {
        resolveMultiSelectQueueCapabilities(
            selectedSongs = selectedSongs,
            inRoom = inRoom,
            roomAttached = roomAttached,
            roomSupportsNext = roomSupportsNext,
        )
    }
    val downloadableSelected = remember(distinctSongs) { distinctSongs.filter { it.canDownload } }
    val listHasDownloadable = remember(songs) { songs.any { it.canDownload } }

    val actions = buildList {
        add(
            MultiSelectAction(
                id = "play",
                label = "播放",
                icon = MusicIcons.Play,
                enabled = queueCaps.playEnabled,
                onClick = {
                    if (!inRoom && selectedSongs.isNotEmpty()) {
                        play(selectedSongs, 0)
                        selection.exit()
                    }
                },
            ),
        )
        add(
            MultiSelectAction(
                id = "play_next",
                label = "下一首",
                icon = MusicIcons.NextTrack,
                enabled = queueCaps.playNextEnabled,
                onClick = {
                    if (queueCaps.playNextEnabled && container.playerController.addAll(selectedSongs, next = true)) {
                        container.errorNotices.showMessage("已添加 ${selectedSongs.size} 首到下一首播放")
                        selection.exit()
                    }
                },
            ),
        )
        add(
            MultiSelectAction(
                id = "enqueue",
                label = "加入队列",
                icon = MusicIcons.List,
                enabled = queueCaps.enqueueEnabled,
                onClick = {
                    if (queueCaps.enqueueEnabled && container.playerController.addAll(selectedSongs, next = false)) {
                        container.errorNotices.showMessage(
                            if (inRoom) "已提交 ${selectedSongs.size} 首到房间队列"
                            else "已添加 ${selectedSongs.size} 首到播放队列",
                        )
                        selection.exit()
                    }
                },
            ),
        )
        if (listHasDownloadable) {
            add(
                MultiSelectAction(
                    id = "download",
                    label = "下载",
                    icon = MusicIcons.Download,
                    enabled = hasSelection && downloadableSelected.isNotEmpty(),
                    onClick = { downloadSongs = downloadableSelected },
                ),
            )
        }
    }

    MultiSelectContainer(
        active = selection.active,
        actions = actions,
        modifier = modifier,
        busy = selection.busy,
        busyMessage = selection.busyMessage,
        scrimColor = COUITheme.colorScheme.background,
        content = content,
    )

    QueueDownloadDialog(
        container = container,
        songs = downloadSongs.orEmpty(),
        show = downloadSongs != null,
        onDismiss = { downloadSongs = null },
    )
}
