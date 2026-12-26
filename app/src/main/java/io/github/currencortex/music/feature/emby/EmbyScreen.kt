package io.github.currencortex.music.feature.emby

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.currencortex.music.core.media.PlayerMode
import io.github.currencortex.music.core.network.AppResult
import io.github.currencortex.music.core.network.appResult
import io.github.currencortex.music.data.song.Song
import io.github.currencortex.music.feature.download.QueueDownloadDialog
import io.github.currencortex.music.feature.library.PlaylistTrack
import io.github.currencortex.music.ui.component.*
import io.github.currencortex.music.ui.component.nativeui.*
import io.github.currencortex.music.ui.theme.MusicTheme
import io.github.currencortex.music.ui.theme.MusicTypographySpacing
import io.github.suqi8.coui.kmp.basic.*
import io.github.suqi8.coui.kmp.theme.COUITheme
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

data class EmbyNavigation(val selected: Int, val onSelect: (Int) -> Unit) {
    companion object {
        val kinds = listOf("songs", "artists", "playlists", "likes")
        val labels = listOf("歌曲", "艺术家", "歌单", "我喜欢")
        val icons = listOf(MusicIcons.Headphones, MusicIcons.Account, MusicIcons.List, MusicIcons.Heart)
        val selectedIcons = listOf(MusicIcons.Headphones, MusicIcons.AccountFilled, MusicIcons.List, MusicIcons.HeartFilled)
    }
}

@Composable fun EmbyScreen(vm: EmbyViewModel, play: (List<Song>, Int) -> Unit, onBack: () -> Unit,
    onNavigationChange: ((EmbyNavigation?) -> Unit)? = null) {
    val account by vm.account.collectAsStateWithLifecycle()
    val state by vm.state.collectAsStateWithLifecycle()
    val busy by vm.busy.collectAsStateWithLifecycle()
    val error by vm.error.collectAsStateWithLifecycle()
    val likes by vm.repository.likes.collectAsStateWithLifecycle()
    val queue by vm.container.playbackQueue.state.collectAsStateWithLifecycle()
    val playerState by vm.container.playerController.state.collectAsStateWithLifecycle()
    val roomRequest = LocalRoomSongRequest.current
    val inRoom = playerState.mode == PlayerMode.ROOM || roomRequest != null
    val scope = rememberCoroutineScope()
    var settings by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    var searching by rememberSaveable { mutableStateOf(false) }
    var menuOpen by remember { mutableStateOf(false) }
    var showDownloadDialog by remember { mutableStateOf(false) }
    var downloadTargets by remember { mutableStateOf<List<Song>>(emptyList()) }
    val configuration = settings || !account.configured
    val selection = rememberMultiSelectState(state.route.kind, state.route.id, state.route.query, account.revision)
    val visibleSongs = state.page.songs
    val rowKeys = remember(visibleSongs) { buildSongSelectionKeys(visibleSongs) }
    LaunchedEffect(rowKeys) { selection.retain(rowKeys.toSet()) }
    LaunchedEffect(visibleSongs.isEmpty(), selection.busy) {
        if (visibleSongs.isEmpty() && selection.active && !selection.busy) selection.exit()
    }
    LaunchedEffect(configuration) {
        if (configuration) {
            menuOpen = false
            showDownloadDialog = false
            if (selection.active) selection.exit()
        }
    }
    MultiSelectChromeEffect(
        active = selection.active && !configuration,
        onBack = {
            if (showDownloadDialog) showDownloadDialog = false
            else if (!selection.busy) selection.exit()
        },
    )
    val selectedSongs = remember(visibleSongs, rowKeys, selection.selectedKeys) {
        selection.selectedSongs(visibleSongs, rowKeys)
    }
    val hasSelection = selectedSongs.isNotEmpty()
    val allSelectedLiked = hasSelection && selectedSongs.all { likes[it.id] == true }
    val anySelectedLiked = hasSelection && selectedSongs.any { likes[it.id] == true }
    val primaryUnlike = state.route.kind == "likes" || allSelectedLiked
    val showSecondaryUnlike = !primaryUnlike && anySelectedLiked
    fun runBatchLike(liked: Boolean) {
        if (selection.busy || selectedSongs.isEmpty()) return
        val targets = selectedSongs.toList()
        val total = distinctSelectedTracks(targets).size.coerceAtLeast(1)
        val verb = if (liked) "喜欢" else "取消喜欢"
        scope.launch {
            selection.setBusy(true, "正在${verb} 0/$total 首…")
            try {
                when (val result = vm.setLikedBatch(targets, liked) { done, count ->
                    selection.setBusy(true, "正在${verb} $done/$count 首…")
                }) {
                    is AppResult.Success -> {
                        val count = result.value
                        vm.container.errorNotices.showMessage(
                            if (liked) "已喜欢 $count 首歌曲" else "已取消喜欢 $count 首歌曲",
                        )
                        selection.exit()
                    }
                    is AppResult.Failure -> {
                        vm.container.errorNotices.show(result.message)
                    }
                }
            } finally {
                if (selection.busy) selection.setBusy(false)
            }
        }
    }
    fun enqueueSelected(next: Boolean) {
        if (selection.busy || selectedSongs.isEmpty()) return
        if (vm.container.playerController.state.value.mode != PlayerMode.LOCAL || roomRequest != null) {
            vm.container.errorNotices.show("请先退出一起听，再播放 Emby 曲库")
            return
        }
        val targets = selectedSongs.toList()
        if (vm.container.playerController.addAll(targets, next = next)) {
            vm.container.errorNotices.showMessage(
                if (next) "已添加 ${targets.size} 首到下一首播放" else "已加入播放队列 ${targets.size} 首",
            )
            selection.exit()
        }
    }
    val playNextPrimaryAction = MultiSelectAction(
        id = "play_next",
        label = "下一首",
        icon = MusicIcons.NextTrack,
        enabled = hasSelection && !inRoom,
        onClick = { enqueueSelected(next = true) },
    )
    val playNextOverflowAction = playNextPrimaryAction.copy(label = "下一首播放")
    val promotePlayNext = !account.download && !showSecondaryUnlike
    val primaryActions = buildList {
        add(
            MultiSelectAction(
                id = "play",
                label = "播放",
                icon = MusicIcons.Play,
                enabled = hasSelection && !inRoom,
                onClick = {
                    if (selection.busy || selectedSongs.isEmpty()) return@MultiSelectAction
                    if (vm.container.playerController.state.value.mode != PlayerMode.LOCAL || roomRequest != null) {
                        vm.container.errorNotices.show("请先退出一起听")
                        return@MultiSelectAction
                    }
                    val targets = selectedSongs.toList()
                    play(targets, 0)
                    selection.exit()
                },
            ),
        )
        add(
            MultiSelectAction(
                id = "queue",
                label = "加入队列",
                icon = MusicIcons.List,
                enabled = hasSelection && !inRoom,
                onClick = { enqueueSelected(next = false) },
            ),
        )
        add(
            MultiSelectAction(
                id = if (primaryUnlike) "unlike" else "like",
                label = if (primaryUnlike) "取消喜欢" else "喜欢",
                icon = if (primaryUnlike) MusicIcons.HeartFilled else MusicIcons.Heart,
                enabled = hasSelection,
                onClick = { runBatchLike(liked = !primaryUnlike) },
            ),
        )
        if (account.download) {
            add(
                MultiSelectAction(
                    id = "download",
                    label = "下载",
                    icon = MusicIcons.Download,
                    enabled = hasSelection && selectedSongs.any { it.canDownload },
                    onClick = {
                        val targets = distinctSelectedTracks(selectedSongs).filter { it.canDownload }
                        if (targets.isNotEmpty()) {
                            downloadTargets = targets
                            showDownloadDialog = true
                        }
                    },
                ),
            )
        } else if (promotePlayNext) {
            add(playNextPrimaryAction)
        }
    }
    val overflowActions = buildList {
        if (!promotePlayNext) {
            add(playNextOverflowAction)
        }
        if (showSecondaryUnlike) {
            add(
                MultiSelectAction(
                    id = "unlike_secondary",
                    label = "取消喜欢",
                    icon = MusicIcons.HeartFilled,
                    enabled = hasSelection,
                    onClick = { runBatchLike(liked = false) },
                ),
            )
        }
    }
    val selectTab: (Int) -> Unit = remember(vm) { { index ->
        searching = false; query = ""; vm.tab(EmbyNavigation.kinds[index])
    } }
    val navigation = remember(vm.selectedTab, selectTab) { EmbyNavigation(vm.selectedTab, selectTab) }
    val navigationChanged by rememberUpdatedState(onNavigationChange)
    LaunchedEffect(navigation, configuration, selection.active) {
        navigationChanged?.invoke(navigation.takeUnless { configuration || selection.active })
    }
    MusicSnackbarLoadError(state.error, active = LocalMusicPageActive.current, loading = state.loading,
        onAction = { vm.refresh(state.loaded && state.page.more) })
    DisposableEffect(Unit) { onDispose { navigationChanged?.invoke(null) } }
    fun back() {
        when {
            selection.active -> if (!selection.busy) selection.exit()
            settings && account.configured -> settings = false
            !vm.back() -> onBack()
        }
    }
    BackHandler(selection.active && !configuration && !showDownloadDialog && !menuOpen) {
        if (!selection.busy) selection.exit()
    }
    BackHandler(!selection.active && (settings || vm.nested)) { back() }
    Box(Modifier.fillMaxSize()) {
    MusicSubpage(if (configuration) "Emby 账号" else state.route.title, "emby_screen", ::back,
        toolbar = if (configuration) null else ({
            GlassSearchToolbar(
                title = state.route.title,
                titleOpacity = 1f,
                onBack = ::back,
                active = searching,
                onActiveChange = { active ->
                    searching = active
                    if (!active && !selection.active && state.route.kind == "search") vm.back()
                },
                value = query,
                onValueChange = { if (!selection.active) query = it },
                action = GlassToolbarAction(MusicIcons.Update, "刷新曲库", { vm.refresh() }, "emby_refresh"),
                trailing = GlassToolbarAction(MusicIcons.More, "曲库操作", { menuOpen = true }, "emby_more"),
                modifier = Modifier.testTag("emby_screen_toolbar"),
                inputTag = "emby_query",
                searchTag = "emby_search",
                placeholder = "搜索 Emby 歌曲",
                onSubmit = { vm.search(query) },
                selectionMode = selection.active,
                selectionTitle = if (selection.selectedCount > 0) "已选择 ${selection.selectedCount} 首" else "选择歌曲",
                allSelected = selection.allSelected(rowKeys),
                selectionBusy = selection.busy,
                onSelectionClose = { if (!selection.busy) selection.exit() },
                onSelectionToggleAll = { selection.toggleSelectAll(rowKeys) },
            )
        }), actions = {
        if (account.configured) GlassIconButton({ settings = !configuration }, if (configuration) "返回曲库" else "账号设置",
            Modifier.testTag("emby_account")) {
            Icon(if (configuration) MusicIcons.List else MusicIcons.Account, null, Modifier.size(22.dp))
        }
    }) { topInset ->
        if (configuration) EmbyAccountPage(vm, topInset) { settings = false }
        else MultiSelectContainer(
            active = selection.active,
            actions = primaryActions,
            overflowActions = overflowActions,
            busy = selection.busy,
            busyMessage = selection.busyMessage,
        ) {
            Box(Modifier.fillMaxSize()) {
                val list = remember(state.route, account.revision) { LazyListState(state.index, state.offset) }
                val route = state.route
                DisposableEffect(list) { onDispose { vm.position(route, list.firstVisibleItemIndex, list.firstVisibleItemScrollOffset) } }
                val latest by rememberUpdatedState(state)
                LaunchedEffect(list) {
                    snapshotFlow {
                        val value = latest
                        value.page.more && !value.loading && value.error == null && list.layoutInfo.totalItemsCount > 0 &&
                            (list.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1) >= list.layoutInfo.totalItemsCount - 4
                    }.distinctUntilChanged().collect { if (it) vm.refresh(true) }
                }
                SpringLazyColumn(
                    Modifier.fillMaxSize().testTag("emby_list"),
                    state = list,
                    contentPadding = musicScrollPadding(
                        PaddingValues(
                            start = 16.dp,
                            end = 16.dp,
                            top = topInset + 12.dp,
                            bottom = 104.dp + if (selection.active) MultiSelectBottomBarClearance else 0.dp,
                        ),
                    ),
                ) {
                    error?.let { message -> item("action_error") {
                        Text(message, Modifier.padding(vertical = 8.dp), style = MusicTheme.typography.bodyCompact, color = COUITheme.colorScheme.error)
                    } }
                    items(state.page.entries, key = { "${it.type}:${it.id}" }) { entry ->
                        val cover by produceState(entry.cover, entry, account.revision) {
                            val result = appResult { vm.repository.entryCover(entry, account.revision) }
                            if (result is AppResult.Success) value = result.value
                        }
                        Row(
                            Modifier.fillMaxWidth().clickable(enabled = !selection.active) { vm.open(entry) }.padding(vertical = 9.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            MusicCover(cover, Modifier.size(60.dp), cornerRadius = 12.dp)
                            Column(Modifier.weight(1f).padding(start = 14.dp), verticalArrangement = Arrangement.spacedBy(MusicTypographySpacing.InnerGapTight)) {
                                Text(entry.name, style = MusicTheme.typography.trackTitle, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                if (entry.subtitle.isNotBlank()) Text(entry.subtitle, style = MusicTheme.typography.trackSubtitle,
                                    color = COUITheme.colorScheme.labelSecondaryVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                    itemsIndexed(visibleSongs, key = { index, song -> "$index:${song.id}" }) { index, song ->
                        val rowKey = rowKeys[index]
                        PlaylistTrack(
                            song = song,
                            selected = queue.current?.id == song.id,
                            liked = likes[song.id] == true,
                            play = {
                                if (vm.container.playerController.state.value.mode == PlayerMode.LOCAL) {
                                    play(visibleSongs, index)
                                } else {
                                    vm.error.value = "请先退出一起听"
                                }
                            },
                            next = { vm.enqueue(song, true) },
                            enqueue = { vm.enqueue(song, false) },
                            onMultiSelect = { selection.enter(rowKey) },
                            selectionMode = selection.active,
                            selectionChecked = selection.isSelected(rowKey),
                            selectionPrevChecked = rowKeys.getOrNull(index - 1)?.let(selection::isSelected) == true,
                            selectionNextChecked = rowKeys.getOrNull(index + 1)?.let(selection::isSelected) == true,
                            selectionEnabled = !selection.busy,
                            onSelect = { selection.toggle(rowKey) },
                        ) {
                            val dismiss = LocalDismissSongMenu.current
                            MusicDestinationRow(
                                if (likes[song.id] == true) "取消喜欢" else "喜欢",
                                { dismiss(); vm.toggleLike(song) },
                                enabled = !busy,
                            )
                        }
                    }
                    if (state.loading) item("loading") { LoadingSongList(4) }
                    if (state.loaded && !state.loading && state.page.entries.isEmpty() && visibleSongs.isEmpty())
                        item("empty") { Text("这里还没有音乐", Modifier.padding(vertical = 32.dp), style = MusicTheme.typography.bodySecondary, color = COUITheme.colorScheme.labelSecondaryVariant) }
                    if (state.page.more && !state.loading) item("more") {
                        MusicTextAction("加载更多", { vm.refresh(true) }, enabled = !selection.busy)
                    }
                }
            }
        }
    }
    if (!configuration && !selection.active && onNavigationChange == null) PlainFloatingBar(navigation.selected,
        EmbyNavigation.labels, EmbyNavigation.icons, navigation.onSelect,
        Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(horizontal = 20.dp, vertical = 12.dp)
            .testTag("emby_bottom_bar"))
    }
    if (menuOpen && !configuration) SettingsUiScope {
        MusicChoiceDialog("曲库操作", { menuOpen = false }) {
            if (visibleSongs.isNotEmpty()) {
                MusicDestinationRow(
                    "多选",
                    {
                        menuOpen = false
                        selection.enter()
                    },
                    modifier = Modifier.testTag("emby_multi_select"),
                    chevron = false,
                )
            }
            MusicDestinationRow(
                "刷新曲库",
                {
                    menuOpen = false
                    vm.refresh()
                },
                modifier = Modifier.testTag("emby_menu_refresh"),
                enabled = !state.loading,
                chevron = false,
            )
            MusicDestinationRow(
                "账号设置",
                {
                    menuOpen = false
                    settings = true
                },
                modifier = Modifier.testTag("emby_menu_account"),
                chevron = false,
            )
        }
    }
    QueueDownloadDialog(
        container = vm.container,
        songs = downloadTargets,
        show = showDownloadDialog,
        onDismiss = { showDownloadDialog = false },
    )
}

@Composable private fun EmbyAccountPage(vm: EmbyViewModel, inset: androidx.compose.ui.unit.Dp, connected: () -> Unit) {
    val account by vm.account.collectAsStateWithLifecycle()
    val busy by vm.busy.collectAsStateWithLifecycle()
    val error by vm.error.collectAsStateWithLifecycle()
    var server by rememberSaveable(account.server) { mutableStateOf(account.server) }
    var username by rememberSaveable(account.username) { mutableStateOf(account.username) }
    var password by remember { mutableStateOf("") }
    val focus = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    val canConnect = !busy && server.isNotBlank() && username.isNotBlank()
    fun connect() {
        if (!canConnect) return
        focus.clearFocus(); keyboard?.hide()
        vm.connect(server, username, password) { password = ""; connected() }
    }
    SettingsUiScope {
        SpringLazyColumn(Modifier.fillMaxSize().imePadding(), contentPadding = musicScrollPadding(PaddingValues(16.dp, inset + 8.dp, 16.dp, 32.dp)),
            verticalArrangement = Arrangement.spacedBy(16.dp)) {
            item { SettingsHint("连接 Emby 音乐库，按需分页读取，原音质播放。登录令牌加密保存在本机，不保存密码。") }
            if (account.configured) item { SettingsSection("当前账号") {
                SettingsPreference(account.username, account.server)
                SettingsHint(if (account.download) "服务器允许下载原文件" else "此账号未开放下载权限，可在线播放")
            } }
            item { SettingsSection("服务器连接") {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    TextField(server, { server = it; vm.error.value = null }, label = "服务器地址", singleLine = true, enabled = !busy,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri), modifier = Modifier.testTag("emby_server"))
                    TextField(username, { username = it; vm.error.value = null }, label = "用户名", singleLine = true, enabled = !busy, modifier = Modifier.testTag("emby_username"))
                    TextField(password, { password = it; vm.error.value = null }, label = "密码", singleLine = true, enabled = !busy,
                        visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
                        keyboardActions = KeyboardActions(onDone = { connect() }),
                        modifier = Modifier.testTag("emby_password"))
                    error?.let { Text(it, style = MusicTheme.typography.bodyCompact, color = COUITheme.colorScheme.error) }
                }
            } }
            item { SettingsActionButton(if (busy) "正在连接…" else if (account.configured) "更换连接" else "连接服务器", ::connect,
                primary = true, enabled = canConnect, modifier = Modifier.fillMaxWidth().testTag("emby_connect")) }
            if (account.configured) item { MusicTextAction("断开连接", { password = ""; vm.disconnect() }, enabled = !busy) }
        }
    }
}
