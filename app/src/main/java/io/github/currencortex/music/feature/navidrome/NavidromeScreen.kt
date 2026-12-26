package io.github.currencortex.music.feature.navidrome

import androidx.activity.compose.BackHandler
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.*
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.currencortex.music.core.media.PlayerMode
import io.github.currencortex.music.data.navidrome.NavidromeEntry
import io.github.currencortex.music.data.song.Song
import io.github.currencortex.music.feature.library.*
import io.github.currencortex.music.feature.style.*
import io.github.currencortex.music.ui.component.*
import kotlinx.coroutines.flow.distinctUntilChanged
import io.github.currencortex.music.ui.component.nativeui.*
import io.github.currencortex.music.ui.theme.MusicTextFormat
import io.github.currencortex.music.ui.theme.MusicTheme
import io.github.currencortex.music.ui.theme.MusicTypographySpacing
import io.github.suqi8.coui.kmp.basic.*
import io.github.suqi8.coui.kmp.effect.rememberSpringChainState
import io.github.suqi8.coui.kmp.effect.springChain
import io.github.suqi8.coui.kmp.effect.springChainItem
import io.github.suqi8.coui.kmp.theme.COUITheme

@Composable fun NavidromeScreen(vm: NavidromeViewModel, library: LibraryViewModel, navigate: (String) -> Unit,
    play: (List<Song>, Int) -> Unit, root: Boolean = false, onBack: (() -> Unit)? = null) {
    val account by vm.account.collectAsStateWithLifecycle()
    val state by vm.state.collectAsStateWithLifecycle()
    val busy by vm.busy.collectAsStateWithLifecycle()
    val query by vm.query.collectAsStateWithLifecycle()
    val message by vm.message.collectAsStateWithLifecycle()
    val error by vm.actionError.collectAsStateWithLifecycle()
    val queue by vm.container.playbackQueue.state.collectAsStateWithLifecycle()
    val playback by vm.container.playerController.state.collectAsStateWithLifecycle()
    val likes by vm.repository.likes.collectAsStateWithLifecycle()
    val batch by library.batchFavorites.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val focus = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    var configuration by rememberSaveable { mutableStateOf(false) }
    var filterOpen by rememberSaveable(state.page.key) { mutableStateOf(false) }
    var filter by rememberSaveable(state.page.key) { mutableStateOf("") }
    var dialog by remember { mutableStateOf("") }
    var target by remember { mutableStateOf(NavidromePage()) }
    var removal by remember { mutableStateOf<NavidromeRemoval?>(null) }
    var name by remember { mutableStateOf("") }
    val settings = configuration || !account.configured
    val songDetail = state.page.kind in setOf("album", "playlist", "likes")
    val shownSongs = remember(state.songs, filter) {
        if (filter.isBlank()) state.songs else state.songs.filter { song ->
            listOf(song.name, song.artists, song.album).any { it.contains(filter.trim(), ignoreCase = true) }
        }
    }
    val selection = rememberMultiSelectState(state.page.key, account.revision)
    val selectionBusy = selection.busy || batch.running
    val rowKeys = remember(shownSongs) { buildSongSelectionKeys(shownSongs) }
    LaunchedEffect(rowKeys) { selection.retain(rowKeys.toSet()) }
    LaunchedEffect(settings) {
        if (settings && selection.active) selection.exit()
    }
    LaunchedEffect(state.songs.isEmpty(), selectionBusy) {
        if (state.songs.isEmpty() && selection.active && !selectionBusy) selection.exit()
    }
    fun enterMultiSelect(initialKey: String? = null) {
        if (settings || shownSongs.isEmpty() || selectionBusy) return
        focus.clearFocus()
        keyboard?.hide()
        library.clearBatchFavoriteResult()
        selection.enter(initialKey)
    }
    val searchBar: @Composable (Modifier) -> Unit = { modifier ->
        MusicSearchBar(if (songDetail) filter else query, {
            focus.clearFocus(); keyboard?.hide()
            if (!songDetail) vm.search(query)
        }, modifier, onInput = { if (songDetail) filter = it else vm.query.value = it },
            placeholder = if (songDetail) "搜索此列表中的歌曲" else "搜索歌曲、专辑、艺术家",
            inputTag = if (songDetail) "navidrome_filter_input" else "navidrome_query", submitTag = "navidrome_search")
    }
    fun closeDialog() { if (!busy) { dialog = ""; vm.clearError() } }
    fun action(kind: String) { target = state.page; name = if (kind == "rename") target.title else ""; vm.clearError(); dialog = kind }
    fun back() { focus.clearFocus(); keyboard?.hide(); when {
        selection.active -> { if (!selectionBusy) selection.exit() }
        configuration -> { configuration = false; vm.clearError() }
        filterOpen -> { filterOpen = false; filter = "" }
        vm.nested -> vm.back()
        else -> onBack?.invoke()
    } }
    BackHandler(selection.active && !settings && dialog.isEmpty()) {
        if (!selectionBusy) selection.exit()
    }
    BackHandler(!selection.active && (configuration || filterOpen || vm.nested)) { back() }
    LaunchedEffect(message) { message?.let { vm.container.errorNotices.showMessage(it); vm.message.value = null } }
    // The load error is a snackbar; the action error below stays inline because it has a 关闭.
    io.github.currencortex.music.ui.component.MusicSnackbarLoadError(state.error,
        active = io.github.currencortex.music.ui.component.LocalMusicPageActive.current,
        loading = state.loading, onAction = { vm.refresh() })
    val windowLayout = io.github.currencortex.music.ui.component.LocalMusicWindowLayout.current
    val browser: @Composable (androidx.compose.ui.unit.Dp) -> Unit = { topInset ->
    BoxWithConstraints(Modifier.fillMaxSize().padding(top = topInset), contentAlignment = Alignment.TopCenter) {
        val columns = when {
            maxWidth >= 1120.dp -> 6
            maxWidth >= 920.dp -> 5
            maxWidth >= 760.dp -> 4
            maxWidth >= 600.dp -> 3
            else -> 2
        }
        val compact = maxWidth > maxHeight && maxHeight < 500.dp
        val showSearch = !settings && (!songDetail || filterOpen)
        Column(Modifier.widthIn(max = if (settings) 840.dp else windowLayout.contentMaxWidth).fillMaxSize()) {
            if (root) Crossfade(
                targetState = selection.active && !settings,
                animationSpec = tween(200),
                label = "navidrome_root_top_bar",
            ) { inSelection ->
                if (inSelection) {
                    MultiSelectTopBar(
                        selectedCount = selection.selectedCount,
                        allSelected = selection.allSelected(rowKeys),
                        busy = selectionBusy,
                        onClose = { if (!selectionBusy) selection.exit() },
                        onToggleSelectAll = { selection.toggleSelectAll(rowKeys) },
                    )
                } else {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp).heightIn(min = 56.dp), verticalAlignment = Alignment.CenterVertically) {
                        if (configuration || vm.nested) NavIcon(MusicIcons.Back, "返回曲库", ::back, "navidrome_back")
                        Column((if (compact && showSearch) Modifier.widthIn(max = 200.dp) else Modifier.weight(1f)).padding(horizontal = 8.dp)) {
                            Text(if (settings) "Navidrome 账号" else if (vm.nested) when (state.page.kind) {
                                "album" -> "专辑"; "artist" -> "艺术家"; "playlist" -> "歌单"; else -> state.page.title
                            } else "我的曲库",
                                style = if (compact) MusicTheme.typography.dialogTitle else MusicTheme.typography.pageTitle,
                                maxLines = 1, overflow = TextOverflow.Ellipsis)
                            if (!settings && !vm.nested && !compact) NavHint(MusicTextFormat.joinMetadata(account.username, "Navidrome"))
                        }
                        if (compact && showSearch) searchBar(Modifier.weight(1f).padding(horizontal = 12.dp))
                        if (!settings && songDetail) NavIcon(MusicIcons.Search, "搜索当前列表", { filterOpen = !filterOpen; if (!filterOpen) filter = "" }, "navidrome_filter")
                        if (!settings) {
                            NavIcon(MusicIcons.Settings, "曲库账号", { configuration = true; vm.clearError() }, "navidrome_account")
                            NavIcon(MusicIcons.More, "曲库操作", { dialog = "menu"; vm.clearError() }, "navidrome_menu")
                        }
                    }
                }
            }
            if (settings) {
                NavidromeAccountPage(vm, onConnected = { configuration = false }, onDisconnect = { action("disconnect") })
            } else {
                if (showSearch && (!compact || !root)) searchBar(Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
                if (!vm.nested) MusicCategoryTabs(listOf("albums" to "专辑", "artists" to "艺术家", "playlists" to "歌单", "likes" to "我喜欢"),
                    state.page.kind, { if (!selectionBusy) { focus.clearFocus(); keyboard?.hide(); vm.tab(it) } }, "navidrome_tab", Modifier.padding(horizontal = 16.dp))
                val positionKey = "${if (root) "home" else "route"}:${account.revision}:${state.page.key}"
                val grid = remember(positionKey) { vm.position(positionKey).let { LazyGridState(it.index, it.offset) } }
                val chain = rememberSpringChainState(grid)
                DisposableEffect(grid, positionKey) { onDispose { vm.savePosition(positionKey, grid.firstVisibleItemIndex, grid.firstVisibleItemScrollOffset) } }
                val latest by rememberUpdatedState(state)
                LaunchedEffect(grid, positionKey) {
                    snapshotFlow { val value = latest; val info = grid.layoutInfo
                        value.more && !value.loading && value.error == null && info.totalItemsCount > 0 &&
                            (info.visibleItemsInfo.lastOrNull()?.index ?: -1) >= info.totalItemsCount - 3
                    }.distinctUntilChanged().collect { if (it) vm.refresh(true) }
                }
                val motion = rememberPlaylistPullMotion(state.loading) { vm.refresh() }
                val entriesAsRows = state.page.kind in setOf("artists", "playlists")
                val songKeys = remember(shownSongs) { playlistSongKeys(shownSongs) }
                val canPlay = playback.mode == PlayerMode.LOCAL
                val navBarBottom = if (root) WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding() else 0.dp
                val multiSelectClearance = if (selection.active) MultiSelectBottomBarClearance + navBarBottom else 0.dp
                Box(Modifier.weight(1f).clipToBounds().nestedScroll(motion)) {
                    LazyVerticalGrid(GridCells.Fixed(columns), Modifier.fillMaxSize().playlistPullSurface(motion).testTag("navidrome_grid").springChain(chain), state = grid,
                        contentPadding = musicScrollPadding(PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 24.dp + multiSelectClearance)),
                        horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(if (entriesAsRows) 4.dp else 12.dp)) {
                        // The chain moves a whole grid row; full-span items own a row of their own.
                        var chainRow = 0
                        var chainColumn = 0
                        fun takeFullRow(): Int {
                            if (chainColumn > 0) { chainRow++; chainColumn = 0 }
                            return chainRow++
                        }
                        fun takeFullRows(count: Int): Int {
                            if (chainColumn > 0) { chainRow++; chainColumn = 0 }
                            val first = chainRow
                            chainRow += count
                            return first
                        }
                        /** Absolute first cell index; the run may start mid-row. */
                        fun takeCells(count: Int): Int {
                            val first = chainRow * columns + chainColumn
                            chainColumn += count
                            chainRow += chainColumn / columns
                            chainColumn %= columns
                            return first
                        }
                        if (vm.nested && state.page.kind != "search") {
                            val heroRow = takeFullRow()
                            item("hero", span = { GridItemSpan(maxLineSpan) }) { Box(Modifier.springChainItem(chain, heroRow)) { NavDetailHero(state) } }
                        }
                        if (state.page.kind == "playlists") {
                            val createRow = takeFullRow()
                            item("create", span = { GridItemSpan(maxLineSpan) }) {
                                Box(Modifier.springChainItem(chain, createRow)) {
                                    MusicSectionHeader("${state.entries.size}\u00A0个歌单", "新建歌单", { action("create") })
                                }
                            }
                        }
                        if (error != null && dialog.isEmpty()) {
                            val errorRow = takeFullRow()
                            item("error", span = { GridItemSpan(maxLineSpan) }) {
                                Box(Modifier.springChainItem(chain, errorRow)) {
                                    Column { Text(error.orEmpty(), color = COUITheme.colorScheme.error, style = MusicTheme.typography.bodyCompact)
                                        MusicTextAction("关闭", { vm.clearError() }) }
                                }
                            }
                        }
                        if (shownSongs.isNotEmpty()) {
                            val playRow = takeFullRow()
                            item("play", span = { GridItemSpan(maxLineSpan) }) {
                                Box(Modifier.springChainItem(chain, playRow)) {
                                    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                                        MusicTransportButton("播放全部", { play(shownSongs, 0) }, Modifier.testTag("navidrome_play_all"), prominent = true, enabled = canPlay && !selection.active)
                                        Column(Modifier.weight(1f).padding(start = 14.dp), verticalArrangement = Arrangement.spacedBy(MusicTypographySpacing.InnerGapTight)) {
                                            Text("播放全部", style = MusicTheme.typography.sectionTitle)
                                            NavHint(playlistDurationLabel(shownSongs), tabular = true)
                                        }
                                        MusicTextAction("随机播放", { play(shownSongs.shuffled(), 0) }, enabled = canPlay && !selection.active)
                                    }
                                }
                            }
                        }
                        val firstSongRow = takeFullRows(shownSongs.size)
                        itemsIndexed(shownSongs, key = { index, _ -> "song-${songKeys[index]}" }, span = { _, _ -> GridItemSpan(maxLineSpan) }) { index, song ->
                            val rowKey = rowKeys[index]
                            Box(Modifier.springChainItem(chain, firstSongRow + index).then(Modifier.animateItem(fadeInSpec = tween(220), placementSpec = tween(260), fadeOutSpec = tween(150)))) {
                                PlaylistTrack(
                                    song = song,
                                    selected = queue.current?.id == song.id,
                                    liked = likes[song.id] == true,
                                    play = { play(shownSongs, index) },
                                    next = { vm.enqueue(song, true) },
                                    enqueue = { vm.enqueue(song) },
                                    onMultiSelect = { enterMultiSelect(rowKey) },
                                    selectionMode = selection.active,
                                    selectionChecked = selection.isSelected(rowKey),
                                    selectionPrevChecked = rowKeys.getOrNull(index - 1)?.let(selection::isSelected) == true,
                                    selectionNextChecked = rowKeys.getOrNull(index + 1)?.let(selection::isSelected) == true,
                                    selectionInnerCorner = 4.dp,
                                    selectionEnabled = !selectionBusy,
                                    onSelect = { selection.toggle(rowKey) },
                                ) {
                                    LibrarySongActions(library, song, navigate)
                                    if (state.page.kind == "playlist" && state.owned) {
                                        val dismiss = LocalDismissSongMenu.current
                                        MusicDestinationRow("移出歌单", { dismiss()
                                            // Map the visible occurrence back to the complete, unfiltered playlist.
                                            val occurrence = shownSongs.take(index).count { it.id == song.id }
                                            val rawIndex = state.songs.indices.filter { state.songs[it].id == song.id }.getOrNull(occurrence)
                                            if (rawIndex != null) { removal = vm.removal(song, rawIndex); action("remove") }
                                        }, enabled = !busy, chevron = false)
                                    }
                                }
                            }
                        }
                        if (state.artists.isNotEmpty()) {
                            val artistsHeadingRow = takeFullRow()
                            item("artists-heading", span = { GridItemSpan(maxLineSpan) }) { Box(Modifier.springChainItem(chain, artistsHeadingRow)) { MusicSectionHeader("艺术家") } }
                        }
                        val firstArtistRow = takeFullRows(state.artists.size)
                        itemsIndexed(state.artists, key = { _, artist -> "search-artist-${artist.id}" }, span = { _, _ -> GridItemSpan(maxLineSpan) }) { index, artist ->
                            Box(Modifier.springChainItem(chain, firstArtistRow + index)) { NavEntryRow(artist, enabled = !selection.active) { vm.open("artist", artist) } }
                        }
                        if (state.albums.isNotEmpty()) {
                            val albumsHeadingRow = takeFullRow()
                            item("albums-heading", span = { GridItemSpan(maxLineSpan) }) { Box(Modifier.springChainItem(chain, albumsHeadingRow)) { MusicSectionHeader("专辑") } }
                        }
                        val firstEntryCell = if (entriesAsRows) takeFullRows(state.entries.size) * columns else takeCells(state.entries.size)
                        itemsIndexed(state.entries, key = { _, entry -> "entry-${entry.id}" }, span = { _, _ -> GridItemSpan(if (entriesAsRows) maxLineSpan else 1) }) { index, entry ->
                            val open = { vm.open(when (state.page.kind) { "artists" -> "artist"; "playlists" -> "playlist"; else -> "album" }, entry) }
                            val row = (firstEntryCell + if (entriesAsRows) index * columns else index) / columns
                            Box(Modifier.springChainItem(chain, row).then(Modifier.animateItem(fadeInSpec = tween(220), placementSpec = tween(260)))) {
                                if (entriesAsRows) NavEntryRow(entry, enabled = !selection.active, open = open) else NavAlbumCard(entry, enabled = !selection.active, open = open)
                            }
                        }
                        val firstSearchAlbumCell = takeCells(state.albums.size)
                        itemsIndexed(state.albums, key = { _, entry -> "search-album-${entry.id}" }) { index, entry ->
                            Box(Modifier.springChainItem(chain, (firstSearchAlbumCell + index) / columns)) { NavAlbumCard(entry, enabled = !selection.active) { vm.open("album", entry) } }
                        }
                        if (!state.loaded && state.loading) {
                            if (state.page.kind in setOf("albums", "artist")) {
                                val firstPlaceholderCell = takeCells(4)
                                items(4, key = { "placeholder-$it" }) { index ->
                                    Box(Modifier.springChainItem(chain, (firstPlaceholderCell + index) / columns)) {
                                        LoadingCoverTile(cornerRadius = 14.dp, titleGap = 7.dp)
                                    }
                                }
                            } else {
                                val loadingRow = takeFullRow()
                                item("loading", span = { GridItemSpan(maxLineSpan) }) { Box(Modifier.springChainItem(chain, loadingRow)) { LoadingSongList(5) } }
                            }
                        }
                        if (!state.loading && state.error == null && state.entries.isEmpty() && shownSongs.isEmpty() && state.artists.isEmpty() && state.albums.isEmpty()) {
                            val emptyRow = takeFullRow()
                            item("empty", span = { GridItemSpan(maxLineSpan) }) {
                                Box(Modifier.springChainItem(chain, emptyRow)) {
                                    Column(Modifier.fillMaxWidth().padding(vertical = 40.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                        Text(when { filter.isNotBlank() -> "没有匹配的歌曲"; state.page.kind == "search" -> "没有找到相关音乐"; state.page.kind == "likes" -> "还没有喜欢的歌曲"; state.page.kind == "playlists" -> "创建你的第一张歌单"; else -> "这里还没有音乐" },
                                            style = MusicTheme.typography.sectionTitle)
                                        NavHint(when (state.page.kind) { "likes" -> "歌曲菜单中的喜欢会同步到服务器"; "playlist" -> "从歌曲菜单添加喜欢的音乐"; else -> "试试其他分类，或下拉重新读取" })
                                        if (filter.isNotBlank()) MusicTextAction("清除搜索", { filter = "" })
                                        else if (state.page.kind == "playlists") MusicTextAction("新建歌单", { action("create") })
                                    }
                                }
                            }
                        }
                        if (state.more) {
                            val moreRow = takeFullRow()
                            item("more", span = { GridItemSpan(maxLineSpan) }) {
                                Box(Modifier.springChainItem(chain, moreRow)) {
                                    TextButton(if (state.loading) "正在加载更多…" else "加载更多", { vm.refresh(true) }, enabled = !state.loading,
                                        modifier = Modifier.fillMaxWidth(), material = io.github.suqi8.coui.kmp.basic.ButtonMaterial.None)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
    }
    val hostedBrowser: @Composable (androidx.compose.ui.unit.Dp) -> Unit = { topInset ->
        SongMultiSelectHost(
            selection = selection,
            songs = shownSongs,
            rowKeys = rowKeys,
            library = library,
            play = play,
            modifier = Modifier.fillMaxSize(),
            isLikesCollection = state.page.kind == "likes",
            canRemove = state.page.kind == "playlist" && state.owned,
            onRemoveSelected = { _ ->
                val targets = selection.selectedOccurrenceTargets(shownSongs, rowKeys) { it.navidrome?.id }
                vm.removeSelectedFromPlaylist(state.page.id, targets)
            },
            allowDownload = account.download,
            onAfterBatchLike = { if (state.page.kind == "likes") vm.refresh() },
        ) {
            browser(topInset)
        }
    }
    if (root) hostedBrowser(0.dp)
    else MusicSubpage(if (settings) "Navidrome 账号" else if (vm.nested) state.page.title else "我的曲库",
        "navidrome_screen", ::back, backTag = "navidrome_back", actions = {
            if (!settings) {
                if (songDetail) NavIcon(MusicIcons.Search, "搜索当前列表", {
                    filterOpen = !filterOpen; if (!filterOpen) filter = ""
                }, "navidrome_filter")
                NavIcon(MusicIcons.Settings, "曲库账号", { configuration = true; vm.clearError() }, "navidrome_account")
                NavIcon(MusicIcons.More, "曲库操作", { dialog = "menu"; vm.clearError() }, "navidrome_menu")
            }
        }, toolbar = if (selection.active && !settings) ({
            MultiSelectTopBar(
                selectedCount = selection.selectedCount,
                allSelected = selection.allSelected(rowKeys),
                busy = selectionBusy,
                onClose = { if (!selectionBusy) selection.exit() },
                onToggleSelectAll = { selection.toggleSelectAll(rowKeys) },
            )
        }) else null) { topInset ->
        if (settings) NavidromeAccountPage(vm, onConnected = { configuration = false },
            onDisconnect = { action("disconnect") }, topInset = topInset)
        else hostedBrowser(topInset)
    }
    SettingsUiScope {
    if (dialog == "menu") MusicChoiceDialog("曲库操作", { dialog = "" }) {
        if (shownSongs.isNotEmpty()) {
            MusicDestinationRow(
                "多选",
                {
                    dialog = ""
                    enterMultiSelect()
                },
                modifier = Modifier.testTag("navidrome_multi_select"),
                enabled = !selectionBusy,
                chevron = false,
            )
        }
        MusicDestinationRow("刷新曲库", { dialog = ""; vm.refresh() }, enabled = !state.loading, chevron = false)
        if (state.page.kind == "playlists") MusicDestinationRow("新建歌单", { action("create") }, enabled = !busy, chevron = false)
        if (state.page.kind == "playlist" && state.owned) {
            MusicDestinationRow("重命名歌单", { action("rename") }, enabled = !busy, chevron = false)
            MusicDestinationRow("删除歌单", { action("delete") }, enabled = !busy, chevron = false)
        }
    } else if (dialog.isNotEmpty()) MusicDialog(when (dialog) { "disconnect" -> "断开连接"; "delete" -> "删除歌单"; "remove" -> "移出歌单"; "rename" -> "重命名歌单"; else -> "新建歌单" }, ::closeDialog) {
        if (dialog in setOf("create", "rename")) TextField(name, { name = it }, label = "歌单名称", singleLine = true, enabled = !busy, modifier = Modifier.fillMaxWidth().then(Modifier.testTag("navidrome_playlist_name")))
        else Text(when (dialog) { "disconnect" -> "断开此服务器账号，保留其他音乐服务与播放队列。"; "remove" -> "将「${removal?.song?.name.orEmpty()}」移出「${removal?.playlist?.title.orEmpty()}」？"; else -> "删除「${target.title}」？服务器中的音乐文件会保留。" },
            style = MusicTheme.typography.bodySecondary, color = COUITheme.colorScheme.labelSecondaryVariant)
        error?.let { Text(it, color = COUITheme.colorScheme.error, style = MusicTheme.typography.bodyCompact) }
        MusicDialogActions(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            MusicDialogButton("取消", ::closeDialog, enabled = !busy, modifier = Modifier.weight(1f))
            MusicDialogButton(if (busy) "正在处理…" else "确定", {
                val done: (Boolean) -> Unit = { if (it) dialog = "" }
                when (dialog) { "disconnect" -> vm.disconnect { if (it) { configuration = false; dialog = "" } }; "create" -> vm.create(name, done); "rename" -> vm.rename(target, name, done); "delete" -> vm.delete(target, done); "remove" -> removal?.let { vm.remove(it, done) } }
            }, enabled = !busy && (dialog !in setOf("create", "rename") || name.isNotBlank()), modifier = Modifier.weight(1f).testTag("navidrome_confirm"))
        }
    }
    }
}

@Composable private fun NavIcon(icon: ImageVector, description: String, click: () -> Unit, tag: String) {
    GlassIconButton(click, description, Modifier.testTag(tag)) { Icon(icon, null, Modifier.size(22.dp)) }
}
@Composable internal fun NavHint(text: String, modifier: Modifier = Modifier, tabular: Boolean = false) {
    Text(text, modifier,
        style = if (tabular) MusicTheme.typography.numericCounter else MusicTheme.typography.trackSubtitle,
        color = COUITheme.colorScheme.labelSecondaryVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
}
@Composable private fun NavEntryRow(entry: NavidromeEntry, enabled: Boolean = true, open: () -> Unit) {
    Row(Modifier.elasticRootComponent().fillMaxWidth().clip(RoundedCornerShape(14.dp)).clickable(enabled = enabled, role = Role.Button, onClick = open).testTag("navidrome_entry_${entry.id}").padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        if (entry.cover.isNotBlank()) MusicCover(entry.cover, Modifier.size(52.dp), cornerRadius = 12.dp)
        else Box(Modifier.size(52.dp).background(COUITheme.colorScheme.cardBackground, RoundedCornerShape(12.dp)), contentAlignment = Alignment.Center) {
            Text(entry.name.take(1), style = MusicTheme.typography.pageTitle, color = COUITheme.colorScheme.primary)
        }
        Column(Modifier.weight(1f).padding(horizontal = 12.dp), verticalArrangement = Arrangement.spacedBy(MusicTypographySpacing.InnerGapTight)) {
            Text(entry.name, style = MusicTheme.typography.trackTitle, maxLines = 1, overflow = TextOverflow.Ellipsis)
            val summary = MusicTextFormat.joinMetadata(entry.subtitle,
                if (entry.count > 0) MusicTextFormat.valueWithUnit(entry.count, "首") else "",
                if (entry.owned) "我的歌单" else "")
            if (summary.isNotEmpty()) NavHint(summary, tabular = entry.count > 0)
        }
        Text("›", style = MusicTheme.typography.pageTitle, color = COUITheme.colorScheme.labelTertiary)
    }
}
@Composable private fun NavAlbumCard(entry: NavidromeEntry, enabled: Boolean = true, open: () -> Unit) {
    Column(Modifier.elasticRootComponent().fillMaxWidth().clip(RoundedCornerShape(14.dp)).clickable(enabled = enabled, role = Role.Button, onClick = open).testTag("navidrome_entry_${entry.id}"), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        MusicCover(entry.cover, Modifier.fillMaxWidth().aspectRatio(1f), pixels = 480, cornerRadius = 14.dp)
        Text(entry.name, minLines = 2, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MusicTheme.typography.cardTitle)
        NavHint(entry.subtitle, Modifier.padding(bottom = 8.dp))
    }
}
@Composable private fun NavDetailHero(state: NavidromeUi) {
    val cover = state.page.cover.ifBlank { state.songs.firstOrNull()?.cover ?: state.entries.firstOrNull()?.cover.orEmpty() }
    val tint = rememberStyleTint(cover)
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(styleSurface(tint.value)).padding(20.dp), verticalAlignment = Alignment.CenterVertically) {
        StyleArtwork(cover, Modifier.size(104.dp).clip(RoundedCornerShape(16.dp)), tint, contentDescription = "${state.page.title}封面")
        Column(Modifier.weight(1f).padding(start = 18.dp), verticalArrangement = Arrangement.spacedBy(MusicTypographySpacing.InnerGapDefault)) {
            Text(state.page.title, style = MusicTheme.typography.pageTitle, maxLines = 3, overflow = TextOverflow.Ellipsis)
            val summary = state.page.subtitle.ifBlank { state.songs.firstOrNull()?.artists.orEmpty() }
            if (summary.isNotBlank()) NavHint(summary)
            if (state.loaded) NavHint(if (state.page.kind == "artist") "${state.entries.size}\u00A0张专辑" else playlistDurationLabel(state.songs), tabular = true)
        }
    }
}
