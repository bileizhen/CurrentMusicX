package io.github.currencortex.music.feature.library

import android.content.Intent
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.onGloballyPositioned
import io.github.currencortex.music.data.library.favoriteAlbumFromRoute
import io.github.currencortex.music.data.library.Playlist
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.shape.CircleShape
import io.github.currencortex.music.ui.component.squircleDp
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.dropShadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.shadow.Shadow
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.currencortex.music.R
import io.github.currencortex.music.core.media.PlaybackMode
import io.github.currencortex.music.core.media.PlayerMode
import io.github.currencortex.music.core.network.AppResult
import io.github.currencortex.music.data.song.MusicSource
import io.github.currencortex.music.data.song.Song
import io.github.currencortex.music.feature.style.StyleArtwork
import io.github.currencortex.music.feature.style.rememberStyleTint
import io.github.currencortex.music.ui.component.*
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.collectLatest
import io.github.currencortex.music.ui.component.nativeui.*
import io.github.currencortex.music.ui.theme.MusicInk
import io.github.currencortex.music.ui.theme.MusicTextFormat
import io.github.currencortex.music.ui.theme.MusicTheme
import io.github.currencortex.music.ui.theme.MusicTypographySpacing
import io.github.suqi8.coui.kmp.basic.*
import io.github.suqi8.coui.kmp.effect.rememberSpringChainState
import io.github.suqi8.coui.kmp.effect.springChain
import io.github.suqi8.coui.kmp.effect.springChainItem
import io.github.suqi8.coui.kmp.theme.COUITheme
import io.github.suqi8.coui.kmp.utils.CouiHapticEffect
import io.github.suqi8.coui.kmp.utils.rememberCouiHaptic

/** Cover-first library entrance; the existing create dialog and server ownership stay in the host. */
@Composable internal fun PlaylistIndexBody(vm: LibraryViewModel,
    navigate: (String) -> Unit, play: (List<Song>, Int) -> Unit,
    onBack: (() -> Unit)? = null, onCreate: () -> Unit,
    qqPlaylists: List<Playlist>? = null, qqLoading: Boolean = false,
    qqError: String? = null, onQqRefresh: () -> Unit = {},
    externalHasMore: Boolean = false, externalLoadingMore: Boolean = false,
    onExternalLoadMore: () -> Unit = {},
    initialCategory: PlaylistCategory = PlaylistCategory.ALL,
    externalPlatform: String? = if (qqPlaylists != null) "qqmusic" else null) {
    val home by vm.home.collectAsStateWithLifecycle()
    val account by vm.container.accountRepository.state.collectAsStateWithLifecycle()
    val nativeAccount by vm.container.neteaseSessions.state.collectAsStateWithLifecycle()
    val qqAccount by vm.container.qqMusic.state.collectAsStateWithLifecycle()
    val kugouAccount by vm.container.kugou.state.collectAsStateWithLifecycle()
    val qishuiAccount by vm.container.qishui.state.collectAsStateWithLifecycle()
    val sourcePlaylists = qqPlaylists ?: home.playlists
    val loading = if (qqPlaylists == null) home.loading || account.loading else qqLoading
    val sourceErrors = if (qqPlaylists == null) home.errors
        else listOfNotNull(qqError).associateBy { "我的歌单" }
    val refresh = if (qqPlaylists == null) vm::refresh else onQqRefresh
    fun openPlaylist(playlist: Playlist) {
        when (playlist.source) {
            "qqmusic" -> {
                if (playlist.nativeLiked) navigate("qq/likes")
                else navigate(io.github.currencortex.music.feature.qqmusic.qqRoute("playlist", playlist.remoteId.ifBlank { playlist.id.toString() }))
            }
            "kugou" -> {
                if (playlist.nativeLiked) navigate("kugou/likes")
                else navigate("kugou/user-playlist/${playlist.remoteId.ifBlank { playlist.id.toString() }}")
            }
            "bilibili" -> navigate(playlist.remoteId)
            "qishui" -> {
                if (playlist.nativeLiked) navigate("qishui/likes")
                else navigate("qishui/playlist/${java.net.URLEncoder.encode(playlist.remoteId, "UTF-8")}")
            }
            else -> navigate("lib/${if (playlist.source == "netease") "ncmplaylist" else "playlist"}/${playlist.id}")
        }
    }
    var playlistPreview by remember { mutableStateOf<Pair<Playlist, Rect>?>(null) }
    val playlistPlayback = rememberPlaylistPreviewPlayback(vm, play)
    var category by rememberSaveable { mutableStateOf(initialCategory) }
    val grid = rememberLazyGridState()
    val chain = rememberSpringChainState(grid)
    val playlists = remember(sourcePlaylists, category, account.account?.id) {
        sourcePlaylists.filter { category.includes(it, account.account?.id ?: 0) }
    }
    MusicSubpage("我的歌单", "playlist_index_page", onBack, actions = {
        if (externalPlatform == "kugou") {
            if (kugouAccount.loggedIn) GlassIconButton(onCreate, "新建歌单", Modifier.testTag("create_playlist")) { Icon(MusicIcons.Add, null) }
        } else if (externalPlatform == "bilibili") {
            if (vm.container.biliSession.loggedIn) GlassIconButton(onCreate, "新建歌单", Modifier.testTag("create_playlist")) { Icon(MusicIcons.Add, null) }
        } else if (externalPlatform == "qishui") {
            Unit
        } else if (qqPlaylists != null) {
            if (qqAccount.loggedIn) GlassIconButton(onCreate, "新建歌单", Modifier.testTag("create_playlist")) { Icon(MusicIcons.Add, null) }
        } else if (account.account != null || (nativeAccount.loggedIn && !nativeAccount.stale))
            GlassIconButton(onCreate, "新建歌单", Modifier.testTag("create_playlist")) { Icon(MusicIcons.Add, null) }
    }) { topInset ->
    MusicPullToRefresh(loading, refresh, Modifier.fillMaxSize(), showIndicator = false) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            // Adaptive columns: the chain moves a whole grid row, so cells share their row number.
            val gridColumns = ((maxWidth - 32.dp + 16.dp) / (148.dp + 16.dp)).toInt().coerceAtLeast(1)
            var cells = 0
            fun fullSpanRow(): Int {
                val row = (cells + gridColumns - 1) / gridColumns
                cells = (row + 1) * gridColumns
                return row
            }
            LazyVerticalGrid(GridCells.Adaptive(148.dp), Modifier.fillMaxSize().testTag("playlist_index").springChain(chain), state = grid,
                contentPadding = musicScrollPadding(PaddingValues(16.dp, topInset + 8.dp, 16.dp, 32.dp)),
                horizontalArrangement = Arrangement.spacedBy(16.dp), verticalArrangement = Arrangement.spacedBy(24.dp)) {
                if (account.account != null) {
                    val aggRow = fullSpanRow()
                    item(key = "aggregate_favorites", span = { GridItemSpan(maxLineSpan) }) {
                        Box(Modifier.springChainItem(chain, aggRow)) {
                            MusicDestinationRow("流声聚合歌单", { navigate("lib/aggregate-favorites") },
                                modifier = Modifier.testTag("open_aggregate_favorites"))
                        }
                    }
                }
                if (externalPlatform != "bilibili") {
                    val albumsRow = fullSpanRow()
                    item(key = "favorite_albums", span = { GridItemSpan(maxLineSpan) }) {
                        Box(Modifier.springChainItem(chain, albumsRow)) {
                            MusicDestinationRow("收藏专辑", { navigate("lib/favorite-albums") },
                                modifier = Modifier.testTag("open_favorite_albums"))
                        }
                    }
                }
                val categoriesRow = fullSpanRow()
                item(key = "categories", span = { GridItemSpan(maxLineSpan) }) {
                    Box(Modifier.springChainItem(chain, categoriesRow)) {
                        SettingsSegmentedControl(PlaylistCategory.entries.map { it.label }, category.ordinal,
                            { category = PlaylistCategory.entries[it] }, tag = "playlist_category")
                    }
                }
                val countRow = fullSpanRow()
                item(key = "count", span = { GridItemSpan(maxLineSpan) }) {
                    Box(Modifier.springChainItem(chain, countRow)) {
                        SettingsHint(
                            MusicTextFormat.joinMetadata(
                                MusicTextFormat.valueWithUnit(playlists.size, "个歌单"),
                                category.label,
                            ),
                        )
                    }
                }
                sourceErrors["我的歌单"]?.let { error ->
                    val errorRow = fullSpanRow()
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        Box(Modifier.springChainItem(chain, errorRow)) {
                            Column {
                                Text(error, style = MusicTheme.typography.bodySecondary, color = COUITheme.colorScheme.labelSecondaryVariant)
                                TextButton("重试", onClick = refresh, material = ButtonMaterial.None)
                            }
                        }
                    }
                }
                if (loading && sourcePlaylists.isEmpty()) {
                    // Absolute cell index: the run may start mid-row.
                    val firstLoadingCell = cells
                    cells += 4
                    items(4) { index ->
                        Box(Modifier.springChainItem(chain, (firstLoadingCell + index) / gridColumns)) { LoadingCoverTile() }
                    }
                }
                if (!loading && sourcePlaylists.isEmpty() && sourceErrors["我的歌单"] == null) {
                    val emptyRow = fullSpanRow()
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        Box(Modifier.springChainItem(chain, emptyRow)) {
                            Column(Modifier.fillMaxWidth().padding(vertical = 32.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                                Icon(MusicIcons.List, null, Modifier.size(40.dp), tint = COUITheme.colorScheme.primary.copy(alpha = .6f))
                                Text(MusicTextFormat.stripTrailingTitlePeriod(when {
                                    externalPlatform == "kugou" && !kugouAccount.loggedIn -> "登录酷狗音乐后查看你的歌单"
                                    externalPlatform == "bilibili" && !vm.container.biliSession.loggedIn -> "登录哔哩哔哩后查看你的歌单"
                                    externalPlatform == "qishui" && !qishuiAccount.hasAccountSession -> "登录汽水音乐后查看你的歌单"
                                    qqPlaylists != null && externalPlatform in setOf(null, "qqmusic") && !qqAccount.loggedIn -> "登录 QQ 音乐后查看你的歌单"
                                    qqPlaylists == null && account.account == null && !nativeAccount.loggedIn -> "登录网易云音乐后查看你的歌单"
                                    else -> "为喜欢的音乐建一个歌单"
                                }), Modifier.padding(top = 16.dp), style = MusicTheme.typography.sectionTitle, color = COUITheme.colorScheme.labelPrimary, textAlign = TextAlign.Center)
                                Text(when {
                                    externalPlatform == "kugou" && !kugouAccount.loggedIn -> "同步酷狗音乐的自建与收藏歌单"
                                    externalPlatform == "bilibili" && !vm.container.biliSession.loggedIn -> "同步自建收藏夹和收藏歌单"
                                    externalPlatform == "qishui" && !qishuiAccount.hasAccountSession -> "登录汽水音乐后同步自建与收藏歌单"
                                    qqPlaylists != null && externalPlatform in setOf(null, "qqmusic") && !qqAccount.loggedIn -> "同步 QQ 音乐的自建与收藏歌单"
                                    qqPlaylists == null && account.account == null && !nativeAccount.loggedIn -> "支持扫码与手机号验证码直连登录"
                                    else -> "点右上角 + 开始收藏"
                                }, Modifier.padding(top = MusicTypographySpacing.InnerGapLoose),
                                    style = MusicTheme.typography.bodyCompact, color = COUITheme.colorScheme.labelSecondaryVariant, textAlign = TextAlign.Center)
                                when {
                                    externalPlatform == "bilibili" && !vm.container.biliSession.loggedIn ->
                                        TextButton("登录哔哩哔哩", onClick = { navigate("bili/account") }, material = ButtonMaterial.None)
                                    externalPlatform == "kugou" && !kugouAccount.loggedIn ->
                                        TextButton("登录酷狗音乐", onClick = { navigate("kugou/account") }, material = ButtonMaterial.None)
                                    externalPlatform == "qishui" && !qishuiAccount.hasAccountSession ->
                                        TextButton("登录汽水音乐", onClick = { navigate("qishui/account") }, material = ButtonMaterial.None)
                                    qqPlaylists != null && externalPlatform in setOf(null, "qqmusic") && !qqAccount.loggedIn ->
                                        TextButton("登录 QQ 音乐", onClick = { navigate("qq/account") }, material = ButtonMaterial.None)
                                    qqPlaylists == null && account.account == null && !nativeAccount.loggedIn ->
                                        TextButton("登录网易云音乐", onClick = { navigate("user/binding") }, material = ButtonMaterial.None)
                                }
                            }
                        }
                    }
                }
                if (!loading && sourcePlaylists.isNotEmpty() && playlists.isEmpty() && sourceErrors["我的歌单"] == null) {
                    val emptyHintRow = fullSpanRow()
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        Box(Modifier.springChainItem(chain, emptyHintRow)) { SettingsHint("暂无${category.label}歌单") }
                    }
                }
                val firstPlaylistCell = cells
                cells += playlists.size
                itemsIndexed(playlists, key = { _, playlist -> "${playlist.source}-${playlist.id}" }) { index, playlist ->
                    var coverBounds by remember { mutableStateOf(Rect.Zero) }
                    val motion = remember(playlist.name, playlist.cover) { PlaylistContainerMotion(playlist.cover, playlist.name) }
                    val source = rememberPageNavigationSource(playlist.name, playlistMotion = motion)
                    Box(Modifier.springChainItem(chain, (firstPlaylistCell + index) / gridColumns).then(source.modifier)) {
                        Column(Modifier.testTag("playlist_card_${playlist.id}").combinedClickable(role = Role.Button,
                            onClick = { source.open { openPlaylist(playlist) } },
                            onLongClickLabel = "预览歌单与操作",
                            onLongClick = { if (!coverBounds.isEmpty) playlistPreview = playlist to coverBounds })) {
                            MusicCover(playlist.cover.ifBlank { playlist.songs.firstOrNull()?.cover.orEmpty() },
                                Modifier.fillMaxWidth().aspectRatio(1f).onGloballyPositioned { coordinates ->
                                    coverBounds = Rect(coordinates.localToWindow(Offset.Zero),
                                        coordinates.localToWindow(Offset(coordinates.size.width.toFloat(), coordinates.size.height.toFloat())))
                                }, 480, cornerRadius = 18.dp)
                            Text(playlist.name, Modifier.padding(top = 10.dp), style = MusicTheme.typography.cardTitle,
                                color = COUITheme.colorScheme.labelPrimary, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            Text(
                                MusicTextFormat.joinMetadata(
                                    MusicTextFormat.valueWithUnit(playlist.count.takeIf { it > 0 } ?: playlist.songs.size, "首"),
                                    when (playlist.source) {
                                        "ncm", "netease" -> "网易云音乐"
                                        "qqmusic" -> "QQ 音乐"
                                        "kugou" -> "酷狗音乐"
                                        "qishui" -> "汽水音乐"
                                        "bilibili" -> "哔哩哔哩"
                                        else -> "CurrentMusic"
                                    },
                                ),
                                Modifier.padding(top = MusicTypographySpacing.InnerGapDefault),
                                style = MusicTheme.typography.numericCounter,
                                color = COUITheme.colorScheme.labelSecondaryVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
                if (externalHasMore) {
                    val moreRow = fullSpanRow()
                    item(key = "external_more", span = { GridItemSpan(maxLineSpan) }) {
                        Box(Modifier.springChainItem(chain, moreRow)) {
                            MusicTextAction(if (externalLoadingMore) "正在加载…" else "加载更多歌单", onExternalLoadMore,
                                Modifier.fillMaxWidth().testTag("external_playlist_load_more"),
                                enabled = !externalLoadingMore)
                        }
                    }
                }
            }
        }
    }
    }
    playlistPreview?.let { (playlist, bounds) ->
        PlaylistArtworkPreview(vm, playlist, bounds, canPlay = playlistPlayback.enabled,
            onPlay = { shuffle -> playlistPlayback.play(playlist, shuffle) },
            onOpen = { openPlaylist(playlist) },
            onDismiss = { playlistPreview = null })
    }
}

/** Routes whose playlist overlay is actually rendered; empty lists keep the flag but show no overlay. */
object PlaylistOverlayVisibility {
    val visible = mutableStateMapOf<String, Boolean>()
}

internal data class LocalMusicPlaylistActions(val allowed: Boolean, val rescan: () -> Unit,
    val requestPermission: () -> Unit, val openSettings: () -> Unit, val permissionMessage: String? = null,
    val chooseScope: () -> Unit = requestPermission)

@Composable internal fun PlaylistDetailBody(state: LibraryDetailState, vm: LibraryDetailViewModel,
    library: LibraryViewModel, onBack: () -> Unit, navigate: (String) -> Unit,
    play: (List<Song>, Int) -> Unit, onRename: () -> Unit, onDelete: () -> Unit,
    localMusic: LocalMusicPlaylistActions? = null,
    previewTracks: Set<Song> = emptySet(), cachedTracks: Set<Song>? = null, refreshCache: (() -> Unit)? = null,
    playCompleteCache: ((List<Song>) -> Unit)? = null,
    canRemoveOverride: Boolean? = null,
    removeLabel: String = "移出歌单",
    removeConfirmMessage: ((Int) -> String)? = null,
    onRemoveSelectedOverride: (suspend (List<IndexedValue<Song>>) -> AppResult<Unit>)? = null,
    allowLikeOverride: Boolean? = null,
    allowAddToPlaylistOverride: Boolean? = null,
    allowDownloadOverride: Boolean? = null) {
    fun refresh() {
        if (refreshCache != null) refreshCache()
        else if (localMusic == null) vm.reload(force = true)
        else if (localMusic.allowed) localMusic.rescan() else localMusic.requestPermission()
    }
    val account by vm.container.accountRepository.state.collectAsStateWithLifecycle()
    val statuses by library.statuses.collectAsStateWithLifecycle()
    val likesUseNetease by vm.container.primaryLibrary.likesUseNetease.collectAsStateWithLifecycle()
    val neteaseLikes by vm.container.neteaseSongActions.likedState.collectAsStateWithLifecycle()
    val qqLikes by vm.container.qqMusic.likedState.collectAsStateWithLifecycle()
    val qqAccount by vm.container.qqMusic.state.collectAsStateWithLifecycle()
    val kugouLikes by vm.container.kugou.likedState.collectAsStateWithLifecycle()
    val kugouAccount by vm.container.kugou.state.collectAsStateWithLifecycle()
    val qishuiLikes by vm.container.qishui.likedState.collectAsStateWithLifecycle()
    val qishuiAccount by vm.container.qishui.state.collectAsStateWithLifecycle()
    val biliStates by vm.container.bilibili.states.collectAsStateWithLifecycle()
    val biliRevision by vm.container.biliSession.revision.collectAsStateWithLifecycle()
    fun biliLiked(song: Song) = biliStates[song.id]?.takeIf { vm.container.biliSession.isSameAuthSession(it.revision) }?.liked == true
    val qishuiFavorites = vm.route == "qishui/likes"
    if (qishuiFavorites) {
        LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
            if (qishuiAccount.hasAccountSession && (state.loaded || state.error != null)) vm.reload(force = true)
        }
    }
    val navidromeLikes by vm.container.navidrome.likes.collectAsStateWithLifecycle()
    val embyLikes by vm.container.emby.likes.collectAsStateWithLifecycle()
    val likeBusy by library.primaryLikeBusy.collectAsStateWithLifecycle()
    val batch by library.batchFavorites.collectAsStateWithLifecycle()
    val musicSettings by vm.container.musicSettings.state.collectAsStateWithLifecycle()
    val binding by vm.container.bindingRepository.state.collectAsStateWithLifecycle()
    val selection = rememberMultiSelectState(vm.route, account.account?.id, binding?.profile?.uid, musicSettings.server)
    val selectionBusy = selection.busy || batch.running
    val selectionSupported = playlistSupportsMultiSelect(vm.route)
    val selectionAllowed = selectionSupported && state.songs.isNotEmpty()
    val playback = vm.container.playerController.state.collectAsStateWithLifecycle()
    val queue = vm.container.playbackQueue.state.collectAsStateWithLifecycle()
    val playbackMode by remember(playback) { derivedStateOf(structuralEqualityPolicy()) { playback.value.mode } }
    val currentSong by remember(queue) { derivedStateOf(structuralEqualityPolicy()) { queue.value.current } }
    val pausedWithProgress by remember(playback, queue) { derivedStateOf(structuralEqualityPolicy()) {
        !playback.value.showPause && (queue.value.positionMs > 0 || playback.value.positionMs > 0)
    } }
    val busy by library.busy.collectAsStateWithLifecycle()
    val importState by vm.container.playlistLikeImporter.state.collectAsStateWithLifecycle()
    var importOpen by rememberSaveable(vm.route) { mutableStateOf(false) }
    val appearance by vm.container.settings.state.collectAsStateWithLifecycle()
    val room = LocalRoomSongRequest.current
    val editable = vm.editable(state.playlist, account.account?.id ?: 0)
    val removable = vm.removable(state.playlist, account.account?.id ?: 0)
    val qishuiPlaylist = state.playlist?.source == "qishui"
    val canRemoveSongs = vm.canRemoveSelectedSongs(state.playlist, account.account?.id ?: 0)
    val canRename = editable && !qishuiPlaylist
    val subscribable = vm.subscribable(state.playlist)
    val subscribed = state.playlist?.nativeSubscribed == true
    val qqUnknownSubscription = state.playlist?.source == "qqmusic" && !state.playlist.nativeSubscriptionKnown
    fun subscribe() { library.action("已收藏歌单") { vm.subscribe() } }
    val sharedMotion = LocalPlaylistContainerMotion.current
    val cover = remember(state.cover, state.songs, sharedMotion) {
        state.cover.ifBlank { sharedMotion?.cover.orEmpty() }
            .ifBlank { state.songs.firstOrNull { it.cover.isNotBlank() }?.cover.orEmpty() }
    }
    val tint = rememberStyleTint(cover)
    val list = rememberLazyListState()
    var heroHeightPx by remember { mutableIntStateOf(0) }
    val pullMotion = rememberPlaylistPullMotion(state.loading || state.refreshing, ::refresh)
    val scope = rememberCoroutineScope()
    var searching by rememberSaveable(vm.route) { mutableStateOf(false) }
    var query by rememberSaveable(vm.route) { mutableStateOf("") }
    // Sort choice survives leaving the page (and process restarts), per playlist.
    val order = appearance.playlistOrders[vm.route] ?: 0
    var sortOpen by rememberSaveable(vm.route) { mutableStateOf(false) }
    var menuOpen by rememberSaveable(vm.route) { mutableStateOf(false) }
    var infoOpen by rememberSaveable(vm.route) { mutableStateOf(false) }
    // Reserve result scroll range without inserting an editor into the song list.
    val searchClearance = with(LocalDensity.current) { if (searching && query.isNotBlank()) heroHeightPx.toDp() else 0.dp }
    val songs = remember(state.songs, state.selectedProvider, query, order) {
        val byProvider = state.selectedProvider?.takeIf(String::isNotBlank)?.let { provider ->
            state.songs.filter { it.musicSource.aggregateProviderKey == provider }
        } ?: state.songs
        val filtered = if (query.isBlank()) byProvider else {
            val needle = MusicSearchQuery(query)
            byProvider.filter { needle.matches(*it.displayNames.toTypedArray(), it.artists, it.album) }
        }
        if (order == 1 || order == 2) {
            val collator = java.text.Collator.getInstance(java.util.Locale.SIMPLIFIED_CHINESE).apply {
                strength = java.text.Collator.PRIMARY
            }
            if (order == 1) filtered.sortedWith { left, right -> collator.compare(left.name, right.name) }
            else filtered.sortedWith { left, right -> collator.compare(left.artists, right.artists) }
        } else {
            filtered
        }
    }
    val canPlay = room == null && playbackMode == PlayerMode.LOCAL
    // Cache playlists must keep their status labels and cache-only playback controls.
    // Leave the persisted appearance untouched for other playlists.
    val allowAlternateLayout = cachedTracks == null
    // A shelf is another view of the current list, including its order and filter.
    // Keep the empty-result view reachable so its close action can return to that filter.
    if (allowAlternateLayout && appearance.playlistRecordShelf && state.songs.isNotEmpty()) {
        DisposableEffect(vm.route) {
            PlaylistOverlayVisibility.visible[vm.route] = true
            onDispose { PlaylistOverlayVisibility.visible.remove(vm.route) }
        }
        val shelfAccount by vm.container.qishui.state.collectAsStateWithLifecycle()
        val previewContext = androidx.compose.ui.platform.LocalContext.current
        val previewLifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current
        val preview = remember(vm.container, if (songs.any { it.musicSource == io.github.currencortex.music.data.song.MusicSource.QISHUI }) shelfAccount.effectiveUserId else null) { RecordShelfPreview(previewContext, vm.container) }
        val previewPageActive = io.github.currencortex.music.ui.component.LocalMusicPageActive.current
        val previewAllowed by rememberUpdatedState(canPlay && previewPageActive)
        DisposableEffect(preview, previewLifecycle) {
            val observer = androidx.lifecycle.LifecycleEventObserver { _, _ ->
                preview.setActive(previewAllowed && previewLifecycle.lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED))
            }
            previewLifecycle.lifecycle.addObserver(observer)
            onDispose { previewLifecycle.lifecycle.removeObserver(observer); preview.close() }
        }
        SideEffect {
            preview.setActive(previewAllowed && previewLifecycle.lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED))
            preview.setFullLength(appearance.recordShelfFullPreview)
            preview.setMode(appearance.recordShelfPreviewMode)
        }
        LaunchedEffect(songs, likesUseNetease) {
            library.refreshSearchLikes(songs.filter { !it.privateLibrary })
        }
        PlaylistRecordShelf(songs, canPlay, onPlay = { index -> preview.commit { play(songs, index) } },
            collectionKey = vm.route,
            onPreview = preview::select,
            previewMode = appearance.recordShelfPreviewMode,
            fullPreview = appearance.recordShelfFullPreview,
            onFullPreviewChange = { full -> scope.launch { vm.container.settings.edit { it.copy(recordShelfFullPreview = full) } } },
            onPreviewModeChange = { mode -> scope.launch { vm.container.settings.edit { it.copy(recordShelfPreviewMode = mode) } } },
            nextPreviewRequests = preview.nextRequests,
            isSaved = { song -> when {
                song.navidrome != null -> navidromeLikes[song.id] == true
                song.emby != null -> embyLikes[song.id] == true
                song.musicSource == io.github.currencortex.music.data.song.MusicSource.QQ_MUSIC -> song.id in qqLikes
                song.musicSource == io.github.currencortex.music.data.song.MusicSource.KUGOU -> song.id in kugouLikes
                song.musicSource == io.github.currencortex.music.data.song.MusicSource.BILIBILI -> biliLiked(song)
                song.musicSource == io.github.currencortex.music.data.song.MusicSource.QISHUI -> song.id in qishuiLikes
                song.musicSource == io.github.currencortex.music.data.song.MusicSource.NETEASE ->
                    io.github.currencortex.music.data.song.NeteaseSongActionsRepository.songId(song) in neteaseLikes
                else -> statuses[song.id]?.liked == true
            } },
            onSave = if (localMusic != null) null else { song -> library.togglePrimaryLike(song, undoable = true) },
            onSaveLongClick = if (localMusic != null) null else { song -> if (song.emby == null) library.choosePlaylist(song) },
            saveEnabled = !likeBusy,
            onClose = { scope.launch { vm.container.settings.edit { it.copy(playlistRecordShelf = false) } } })
        return
    }
    if (allowAlternateLayout && appearance.playlistDepthRibbon && songs.isNotEmpty()) {
        DisposableEffect(vm.route) {
            PlaylistOverlayVisibility.visible[vm.route] = true
            onDispose { PlaylistOverlayVisibility.visible.remove(vm.route) }
        }
        PlaylistDepthRibbon(songs, canPlay, onPlay = { index -> play(songs, index) },
            onPrepare = { index -> val job = vm.preloadForPlayback(songs[index]); { job.cancel() } },
            onClose = { scope.launch { vm.container.settings.edit { it.copy(playlistDepthRibbon = false) } } })
        return
    }
    val songKeys = remember(songs) { playlistSongKeys(songs) }
    val rowKeys = remember(songs) { buildSongSelectionKeys(songs) }
    LaunchedEffect(rowKeys) {
        selection.retain(rowKeys.toSet())
    }
    LaunchedEffect(state.songs.isEmpty(), selectionBusy) {
        if (state.songs.isEmpty() && selection.active && !selectionBusy) selection.exit()
    }
    val selectionTitle = if (selection.selectedCount > 0) "已选择 ${selection.selectedCount} 首" else "选择歌曲"
    val allSelected = selection.allSelected(rowKeys)
    val isLikesCollection = isLikesCollectionRoute(vm.route)
    val effectiveCanRemove = canRemoveOverride ?: canRemoveSongs
    val effectiveRemoveLabel = if (canRemoveOverride != null) removeLabel
        else if (state.playlist?.source == "bilibili") "移出收藏夹" else removeLabel
    val effectiveRemoveConfirmMessage: (Int) -> String = removeConfirmMessage ?: { count ->
        if (state.playlist?.source == "bilibili") "确定将已选的 $count 个视频从当前收藏夹移出吗？"
        else "确定将已选的 $count 首歌曲从当前歌单移出吗？"
    }
    val effectiveOnRemove: (suspend (List<IndexedValue<Song>>) -> AppResult<Unit>)? =
        onRemoveSelectedOverride ?: if (canRemoveSongs) {
            { entries -> vm.removeSelectedTracks(entries.map { it.value }) }
        } else null
    val effectiveAllowLike = allowLikeOverride ?: (localMusic == null)
    val effectiveAllowAddToPlaylist = allowAddToPlaylistOverride ?: (localMusic == null)
    val effectiveAllowDownload = allowDownloadOverride ?: (localMusic == null)
    val locateRequests = LocalCurrentSongLocateRequests.current
    val pageActive = LocalMusicPageActive.current
    LaunchedEffect(locateRequests, pageActive, songs, currentSong) {
        if (pageActive) locateRequests?.collectLatest {
            val index = playlistCurrentSongIndex(songs, currentSong)
            if (index < 0) {
                vm.container.errorNotices.show("当前歌曲不在此列表中")
                return@collectLatest
            }
            // Track rows form the tail of the list. Include every optional header.
            val headers = (list.layoutInfo.totalItemsCount - songs.size).coerceAtLeast(0)
            list.locatePlaylistSong(headers + index)
        }
    }
    val resumableSongs = if (state.isAggregatePlaylist) songs else state.songs
    val resume = if (canPlay && pausedWithProgress) remember(resumableSongs, currentSong) {
        currentSong?.takeIf { current ->
            resumableSongs.any { it.samePlaybackTrack(current) && (!it.directPlaybackOnly || current.directPlaybackOnly) }
        }
    } else null
    val albumPage = vm.route.startsWith("lib/album/") || vm.route.startsWith("kugou/album/")
    val collectionKind = if (albumPage) "专辑" else if (state.style != null) "曲风" else "歌单"
    val title = (if (vm.route.startsWith("qishui/scene/")) sharedMotion?.title.orEmpty() else "")
        .ifBlank { state.title }.ifBlank { sharedMotion?.title.orEmpty() }
        .ifBlank {
            when {
                qishuiFavorites -> "我喜欢"
                vm.route.endsWith("/daily") -> "每日推荐"
                vm.route.endsWith("/foryou") -> "猜你喜欢"
                else -> collectionKind
            }
        }
    val origin = when {
        state.style != null -> listOfNotNull("网易云音乐", state.style.english.takeIf { it.isNotBlank() && it != title },
            state.style.total.takeIf { it > 0 }?.let { MusicTextFormat.valueWithUnit(it, "首") }).joinToString(" · ")
        cachedTracks != null -> MusicTextFormat.joinMetadata(
            "全部音源",
            MusicTextFormat.valueWithUnit(state.songs.size, "首"),
            "${MusicTextFormat.valueWithUnit(cachedTracks.size, "首")}完整缓存",
        )
        albumPage -> state.description.lineSequence().firstOrNull { it.isNotBlank() } ?: "专辑"
        localMusic != null -> MusicTextFormat.joinMetadata("本地曲库", MusicTextFormat.valueWithUnit(state.songs.size, "首歌曲"))
        state.playlist?.source == "kugou" && state.playlist.nativeLiked -> "酷狗音乐 · 我喜欢"
        state.playlist?.source == "kugou" -> "酷狗音乐"
        vm.route == "qq/recent" -> "QQ 音乐 · 本周常听"
        state.playlist?.source == "qqmusic-liked" -> "QQ 音乐 · 我喜欢"
        state.playlist?.source == "qqmusic" -> "QQ 音乐"
        vm.route.startsWith("bili/") -> "哔哩哔哩"
        qishuiFavorites || (state.playlist?.source == "qishui" && state.playlist.nativeLiked) -> "汽水音乐 · 我喜欢"
        state.playlist?.source == "qishui" -> "汽水音乐"
        state.playlist?.source == "ncm" -> "网易云音乐 · 同步歌单只读"
        state.playlist?.source == "netease" -> "网易云音乐"
        state.isAggregatePlaylist -> if (state.playlist?.nativeLiked == true) "流声聚合歌单 · 全平台我喜欢" else "流声聚合歌单"
        editable -> account.account?.nickname.orEmpty().ifBlank { "我的歌单" }
        vm.route == "lib/likes" -> "CurrentMusic · 我喜欢"
        vm.route == "lib/daily" -> "每日为你推荐"
        vm.route == "lib/foryou" -> "根据你的音乐喜好推荐"
        vm.route == "lib/recent" -> "最近听过的音乐"
        vm.route == "lib/cloud" -> "网易云音乐"
        vm.route == "qq/daily" -> "QQ 音乐 · ${if (qqAccount.loggedIn) "每日推荐" else "新歌推荐"}"
        vm.route.startsWith("qq/chart/") -> "QQ 音乐 · 排行榜"
        vm.route == "kugou/daily" -> "酷狗音乐 · 每日推荐"
        vm.route == "kugou/new" -> "酷狗音乐 · 新歌速递"
        vm.route.startsWith("kugou/rank/") -> "酷狗音乐 · 热门榜单"
        vm.route == "qishui/explore" -> "汽水音乐 · 探索推荐"
        vm.route == "qishui/foryou" -> "汽水音乐 · 猜你喜欢"
        vm.route == "qq/recently-played" -> "QQ 音乐 · 最近播放"
        vm.route == "kugou/recent" -> "酷狗音乐 · 最近播放"
        vm.route == "qishui/recent" -> "汽水音乐 · 最近播放"
        vm.route.startsWith("qishui/scene/") -> "汽水音乐 · 场景电台"
        vm.route.startsWith("qishui/artist/") -> "汽水音乐 · 音乐人"
        vm.route.startsWith("qishui/search/") -> "汽水音乐 · 音乐人搜索"
        else -> "CurrentMusic 歌单"
    }
    val heroOrigin = when (state.playlist?.source) {
        "aggregate" -> "流声聚合歌单"
        "ncm" -> "网易云音乐"
        "qqmusic", "qqmusic-liked" -> "QQ 音乐"
        "kugou" -> "酷狗音乐"
        "qishui" -> "汽水音乐"
        else -> origin
    }
    val heroDescription = (if (albumPage) state.description.substringAfter('\n', "") else state.description).trim().takeUnless {
        it == "来自网易云音乐" || it == heroOrigin
    }.orEmpty()
    var playAllJob by remember(vm.route) { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    val playControlsEnabled = canPlay && !selection.active
    val canStartNow by rememberUpdatedState(playControlsEnabled && pageActive)
    val playQueue by rememberUpdatedState(play)
    fun start(shuffle: Boolean) {
        if (songs.isEmpty() || !playControlsEnabled || playAllJob?.isActive == true) return
        fun playTracks(tracks: List<Song>) {
            if (tracks.isEmpty() || !canStartNow) return
            vm.container.playerController.setMode(if (shuffle) PlaybackMode.SHUFFLE else PlaybackMode.LIST)
            playQueue(tracks, if (shuffle) tracks.indices.random() else 0)
        }
        val playlist = state.playlist
        if (query.isBlank() && state.more && playlist != null && playlist.source in setOf("qishui", "bilibili")) {
            val bili = playlist.source == "bilibili"
            val session = vm.container.qishui.session()
            val player = vm.container.playerController
            val command = player.commandRevision
            playAllJob = scope.launch {
                when (val result = io.github.currencortex.music.core.network.appResult {
                    if (bili) vm.container.bilibili.allPlaylistTracks(playlist.remoteId, biliRevision)
                    else vm.container.qishui.allPlaylistTracks(playlist.remoteId.ifBlank { playlist.id.toString() })
                }) {
                    is io.github.currencortex.music.core.network.AppResult.Success -> if (
                        (if (bili) biliRevision == vm.container.biliSession.revision.value else session == vm.container.qishui.session()) &&
                            command == player.commandRevision
                    ) playTracks(result.value)
                    is io.github.currencortex.music.core.network.AppResult.Failure ->
                        vm.container.errorNotices.show(result.message)
                }
            }
        } else playTracks(songs)
    }
    val context = LocalContext.current
    fun share() {
        val text = buildString {
            appendLine("《$title》 · ${state.songs.size} 首歌曲")
            state.songs.take(12).forEach { appendLine("${it.name}${it.artists.takeIf(String::isNotBlank)?.let { artist -> " — $artist" }.orEmpty()}") }
            append("来自 CurrentMusic")
        }
        runCatching { context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain")
            .putExtra(Intent.EXTRA_TEXT, text), "分享$collectionKind")) }.onFailure { library.container.errorNotices.show("暂时无法打开分享") }
    }
    val windowLayout = LocalMusicWindowLayout.current
    // The navigation host may already have consumed the horizontal insets for the side rail.
    val safeColumn = if (windowLayout.isWide) Modifier.windowInsetsPadding(
        WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal)) else Modifier
    BoxWithConstraints(Modifier.fillMaxSize().then(safeColumn)) {
    val contentWidth = maxWidth.coerceAtMost(windowLayout.contentMaxWidth)
    val isDualPane = contentWidth >= 820.dp
    // Opening only transforms the toolbar. Reveal results when filtering starts.
    LaunchedEffect(searching && query.isNotBlank(), isDualPane) {
        if (searching && query.isNotBlank()) list.animateScrollToItem(if (isDualPane) 0 else 1)
    }
    // The window is measured before imePadding. Switching PosterTheme would recreate the search field and reopen the IME.
    val poster = !isDualPane && localMusic == null && windowLayout.height >= 520.dp &&
        (cachedTracks != null || albumPage || vm.route.startsWith("lib/style/") || vm.route in setOf("bili/chart", "bili/new", "bili/later", "qishui/explore") || vm.route.startsWith("bili/folder/") ||
            vm.route.startsWith("bili/season/") || vm.route.startsWith("qishui/scene/") || vm.route.endsWith("/daily") || vm.route.endsWith("/foryou") || "/playlist/" in vm.route ||
            "/ncmplaylist/" in vm.route || "/user-playlist/" in vm.route || vm.route.endsWith("/likes") ||
            vm.route == "lib/aggregate-favorites" || vm.route.startsWith("lib/aggregate/"))
    val posterSpace = (maxHeight * .30f).coerceIn(132.dp, 300.dp)
    PlaylistPageLayout(cover, list, heroHeightPx,
        if (localMusic != null) "local_music_screen" else "library_detail", toolbar = { progress ->
            GlassSearchToolbar(title, if (isDualPane) 1f else ((progress - .35f) / .65f).coerceIn(0f, 1f),
                onBack,
                searching, { searching = it }, query, { query = it },
                action = if (!allowAlternateLayout) GlassToolbarAction(MusicIcons.Update, "刷新缓存歌单",
                    ::refresh, "playlist_cache_refresh") else GlassToolbarAction(MusicIcons.Image, "CD 唱片架", {
                    scope.launch { vm.container.settings.edit { it.copy(playlistRecordShelf = true, playlistDepthRibbon = false) } }
                }, "playlist_record_shelf_toggle"),
                trailing = GlassToolbarAction(MusicIcons.More, "歌单操作", { menuOpen = true }, "playlist_more"),
                modifier = Modifier.testTag("playlist_top_bar"), inputTag = "playlist_query", searchTag = "playlist_search_toggle",
                placeholder = "搜索$collectionKind",
                selectionMode = selection.active,
                selectionTitle = selectionTitle,
                allSelected = allSelected,
                selectionBusy = selectionBusy,
                onSelectionClose = { if (!selectionBusy) selection.exit() },
                onSelectionToggleAll = { selection.toggleSelectAll(rowKeys) })
        }, pinnedBackdrop = isDualPane, poster = poster, recordPlaceholder = cachedTracks != null, posterPull = pullMotion, posterTint = tint, initialHeroHeight = if (poster) posterSpace + 164.dp else 240.dp) { topInset ->
        // Track rows start below the artwork even while the hero itself is visible.
        // The hero and toolbar keep their own live sources.
        val surface = COUITheme.colorScheme.background
        val trackBackdrop = rememberSolidGlassBackdrop(LocalGlassBackdrop.current, surface)
        val bottomClearance = LocalMusicBottomInset.current
        val durationSummary = remember(songs) { playlistDurationLabel(songs) }
        val trackListContent: LazyListScope.(Boolean, Boolean, Boolean) -> Unit = { includeHero, inWideCard, showAlbumColumn ->
            if (includeHero) item(key = "hero") {
                Column(Modifier.fillMaxWidth().onSizeChanged { heroHeightPx = it.height }
                    .padding(start = 20.dp, end = 20.dp, top = 8.dp, bottom = if (poster) 18.dp else 24.dp).testTag("playlist_hero")) {
                    if (poster) {
                        Spacer(Modifier.height(posterSpace))
                        Column(Modifier.fillMaxWidth().clickable { infoOpen = true },
                            horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(title, style = MusicTheme.typography.heroDisplay,
                                color = MusicInk.MediaPrimary, maxLines = 2, overflow = TextOverflow.Ellipsis,
                                textAlign = TextAlign.Center)
                            Spacer(Modifier.height(MusicTypographySpacing.InnerGapDefault))
                            Text(heroOrigin,
                                style = MusicTheme.typography.bodyCompact, color = MusicInk.PosterSubtitle, maxLines = 1,
                                overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
                        }
                    } else Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(18.dp)) {
                        StyleArtwork(cover, Modifier.size(128.dp).then(playlistMotionElement(sharedMotion, 0, destination = true))
                            .clip(squircleDp(16.dp)).testTag("playlist_cover"), tint,
                            pixels = 420, pending = state.loading && cover.isBlank(), contentDescription = "歌单封面",
                            onArtworkReady = { sharedMotion?.artworkReady = it })
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(title, modifier = playlistMotionElement(sharedMotion, 1, destination = true),
                                style = MusicTheme.typography.pageTitle, color = MusicInk.MediaPrimary,
                                maxLines = 3, overflow = TextOverflow.Ellipsis)
                            Text(heroOrigin, style = MusicTheme.typography.trackSubtitle, color = MusicInk.MediaSecondary, maxLines = 2)
                            if (heroDescription.isNotBlank()) Text(heroDescription,
                                Modifier.clickable { infoOpen = true }, style = MusicTheme.typography.trackSubtitle, color = MusicInk.MediaSecondary,
                                maxLines = 2, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    if (poster) PosterControls(
                        enabled = playControlsEnabled && songs.isNotEmpty(), play = { start(false) }, shuffle = { start(true) },
                        ink = posterInk(tint.value),
                        actionIcon = when { !subscribable -> MusicIcons.Share; subscribed -> MusicIcons.StarFilled; else -> MusicIcons.Add },
                        actionLabel = when { !subscribable -> "分享"; qqUnknownSubscription -> "管理歌单收藏"; subscribed -> "已收藏"; else -> "收藏歌单" },
                        actionEnabled = if (subscribable) !busy && !state.loading && !state.refreshing else state.title.isNotBlank(),
                        action = { when { !subscribable -> share(); qqUnknownSubscription -> menuOpen = true; subscribed -> onDelete(); else -> subscribe() } },
                        actionTag = if (subscribable) "playlist_subscribe" else "playlist_share",
                    ) else Row(Modifier.fillMaxWidth().padding(top = 18.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        if (localMusic != null) PlaylistPill("扫描范围", MusicIcons.Search,
                            localMusic.chooseScope, Modifier.weight(1f).testTag("local_music_scope"))
                        else if (subscribable && qqUnknownSubscription) PlaylistPill("管理歌单收藏", MusicIcons.Star,
                            { menuOpen = true }, Modifier.weight(1f).testTag("playlist_subscribe"),
                            enabled = !busy && !state.loading && !state.refreshing)
                        else if (subscribable) PlaylistPill(if (subscribed) "已收藏" else "收藏歌单",
                            if (subscribed) MusicIcons.StarFilled else MusicIcons.Star,
                            { if (subscribed) onDelete() else subscribe() },
                            Modifier.weight(1f).testTag("playlist_subscribe"),
                            enabled = !busy && !state.loading && !state.refreshing)
                        else PlaylistPill("分享", MusicIcons.Share, ::share, Modifier.weight(1f).testTag("playlist_share"), enabled = state.title.isNotBlank())
                        PlaylistPill("随机播放", MusicIcons.Play, { start(true) }, Modifier.weight(1f).testTag("playlist_shuffle"), enabled = playControlsEnabled && songs.isNotEmpty(), emphasized = true)
                        if (localMusic != null) PlaylistPill(if (localMusic.allowed) "扫描音乐" else "选择范围", MusicIcons.Update,
                            ::refresh, Modifier.weight(1f).testTag(if (localMusic.allowed) "local_music_refresh" else "local_music_permission"),
                            enabled = !state.loading && !state.refreshing)
                        else if (subscribable) PlaylistPill("分享", MusicIcons.Share, ::share,
                            Modifier.weight(1f).testTag("playlist_share"), enabled = state.title.isNotBlank())
                        else PlaylistPill("${collectionKind}信息", MusicIcons.Info, { infoOpen = true }, Modifier.weight(1f).testTag("playlist_info"))
                    }
                }
            }
            val filterCountLabel = "找到 ${MusicTextFormat.valueWithUnit(songs.size, "首")} / 共 ${MusicTextFormat.valueWithUnit(state.songs.size, "首")}"
            if (poster) item(key = "playback") {
                Row(
                    Modifier
                        .zIndex(1f)
                        .fillMaxWidth()
                        .playlistPullSurface(pullMotion)
                        .background(surface)
                        .padding(start = 20.dp, end = 16.dp, top = 6.dp, bottom = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(if (query.isBlank()) durationSummary else filterCountLabel,
                        Modifier.weight(1f), style = MusicTheme.typography.numericCounter, color = MusicInk.MediaSecondary)
                    PlaylistIconAction(MusicIcons.Sort, "歌曲排序", { sortOpen = true }, Modifier.testTag("playlist_sort"),
                        ink = COUITheme.colorScheme.labelPrimary)
                }
            } else if (!inWideCard) item(key = "playback") {
                Column(
                    Modifier
                        .zIndex(1f)
                        .fillMaxWidth()
                        .playlistPullSurface(pullMotion)
                        .background(surface)
                        .testTag("playlist_playback_panel"),
                ) {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                        MusicTransportButton("播放全部", { start(false) }, Modifier.size(48.dp).testTag("play_library_all"),
                            prominent = true, enabled = songs.isNotEmpty() && playControlsEnabled)
                        Column(
                            Modifier.weight(1f).clickable(enabled = songs.isNotEmpty() && playControlsEnabled, role = Role.Button) { start(false) }
                                .padding(horizontal = 14.dp),
                            verticalArrangement = Arrangement.spacedBy(MusicTypographySpacing.InnerGapTight),
                        ) {
                            Text("播放全部", style = MusicTheme.typography.sectionTitle, color = COUITheme.colorScheme.labelPrimary)
                            Text(if (query.isBlank()) durationSummary else filterCountLabel,
                                style = MusicTheme.typography.numericCounter, color = COUITheme.colorScheme.labelSecondaryVariant)
                        }
                        PlaylistIconAction(MusicIcons.Sort, "歌曲排序", { sortOpen = true }, Modifier.testTag("playlist_sort"),
                            ink = COUITheme.colorScheme.labelPrimary, background = Color.Transparent)
                    }

                }
            }
            val itemBg = if (inWideCard) Modifier else Modifier.playlistPullSurface(pullMotion).background(surface)
            val itemSurfaceOnly = if (inWideCard) Modifier else Modifier.playlistPullSurface(pullMotion)
            state.style?.let { style ->
                item(key = "style_filters") {
                    io.github.currencortex.music.feature.style.StyleFilters(
                        style, navigate, vm::sortStyle, ::refresh, !selection.active && !selectionBusy,
                        Modifier.fillMaxWidth().then(itemBg).padding(horizontal = if (inWideCard) 8.dp else 16.dp),
                    )
                }
            }
            if (state.isAggregatePlaylist && state.providerCounts.isNotEmpty()) {
                item(key = "aggregate_provider_filters") {
                    AggregateProviderFilterBar(
                        counts = state.providerCounts,
                        selectedProvider = state.selectedProvider,
                        onSelect = vm::selectProviderFilter,
                        modifier = Modifier.fillMaxWidth().then(itemBg)
                            .padding(horizontal = if (inWideCard) 8.dp else 16.dp, vertical = 8.dp),
                    )
                }
            }
            if (cachedTracks != null && cachedTracks.isNotEmpty() && playCompleteCache != null) {
                val offline = songs.filter { it in cachedTracks }
                if (offline.isNotEmpty()) item(key = "cache_offline") {
                    Box(Modifier.fillMaxWidth().then(itemBg).padding(
                        horizontal = if (inWideCard) 8.dp else 20.dp, vertical = 8.dp)) {
                        CachedPlaybackButton(offline.size, playControlsEnabled, COUITheme.colorScheme.labelPrimary) {
                            playCompleteCache(offline)
                        }
                    }
                }
            }
            if (resume != null) item(key = "resume") {
                Row(Modifier.fillMaxWidth().then(itemBg).clickable(role = Role.Button) { vm.container.playerController.toggle() }
                    .padding(horizontal = if (inWideCard) 12.dp else 20.dp, vertical = 12.dp).testTag("playlist_resume"), verticalAlignment = Alignment.CenterVertically) {
                    Icon(MusicIcons.Play, null, Modifier.size(16.dp), tint = COUITheme.colorScheme.primary)
                    Text("继续播放：${resume.name}", Modifier.padding(start = 10.dp), style = MusicTheme.typography.bodyCompact, color = COUITheme.colorScheme.labelPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            if (state.loading && state.songs.isEmpty()) item(key = "pending-tracks") {
                var show by remember(vm.route) { mutableStateOf(false) }
                LaunchedEffect(vm.route) { kotlinx.coroutines.delay(330); show = true }
                if (show) Box(Modifier.fillMaxWidth().then(itemSurfaceOnly).padding(20.dp)) { LoadingSongList(4) }
            }
            if (localMusic != null && !localMusic.allowed) item {
                Column(Modifier.fillMaxWidth().then(itemBg).padding(24.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(
                        localMusic.permissionMessage ?: "选择音乐文件夹，只导入该目录及子目录中的歌曲；也可选择扫描全机音乐。",
                        Modifier.widthIn(max = MusicTypographySpacing.ProseMaxWidth),
                        style = MusicTheme.typography.bodySecondary,
                        color = COUITheme.colorScheme.labelSecondaryVariant,
                    )
                    TextButton("选择扫描范围", onClick = localMusic.requestPermission, modifier = Modifier.testTag("local_music_grant"),
                        material = ButtonMaterial.None)
                    if (localMusic.permissionMessage != null) TextButton("打开系统设置", onClick = localMusic.openSettings,
                        modifier = Modifier.testTag("local_music_open_app_settings"), material = ButtonMaterial.None)
                }
            }
            state.error?.let { error -> item { Column(Modifier.fillMaxWidth().then(itemSurfaceOnly).padding(20.dp)) {
                Text(error, style = MusicTheme.typography.bodySecondary, color = COUITheme.colorScheme.labelSecondaryVariant)
                if (vm.route in setOf("lib/cloud", "lib/likes") &&
                    error == io.github.currencortex.music.core.network.ErrorKind.NeteaseBindingRequired.message)
                    TextButton("登录网易云", onClick = { navigate("user/binding") }, material = ButtonMaterial.None)
                else if (vm.route.startsWith("kugou/") && !kugouAccount.loggedIn &&
                    (vm.route == "kugou/likes" || vm.route.startsWith("kugou/user-playlist/")))
                    TextButton("登录酷狗音乐", onClick = { navigate("kugou/account") }, material = ButtonMaterial.None)
                else if (vm.route.startsWith("bili/") && !vm.container.biliSession.loggedIn &&
                    (vm.route == "bili/later" || vm.route.startsWith("bili/folder/") || vm.route.startsWith("bili/season/")))
                    TextButton("登录哔哩哔哩", onClick = { navigate("bili/account") }, material = ButtonMaterial.None)
                else if (qishuiFavorites && !qishuiAccount.hasAccountSession)
                    TextButton("登录汽水音乐", onClick = { navigate("qishui/account") }, material = ButtonMaterial.None)
                else TextButton("重试", onClick = ::refresh, material = ButtonMaterial.None)
            } } }
            if (room != null && localMusic == null) item {
                Text("点击歌曲，为当前房间点歌", Modifier.then(itemSurfaceOnly).padding(horizontal = 20.dp, vertical = 8.dp),
                    style = MusicTheme.typography.bodyCompact, color = COUITheme.colorScheme.labelSecondaryVariant)
            }
            if (!state.loading && songs.isEmpty() && state.error == null && localMusic?.allowed != false) item {
                Text(if (query.isNotBlank()) "没有找到匹配的歌曲" else if (localMusic != null) "未找到音乐文件，下拉重新扫描"
                    else if (cachedTracks != null) "播放在线歌曲后，已写入缓存的歌曲会在这里显示"
                    else if (state.style != null) "这个曲风暂时没有歌曲"
                    else if (vm.route == "lib/cloud") "云盘里还没有歌曲，请先在网易云音乐上传音乐。"
                    else if (vm.route == "qq/daily") "今天暂时没有推荐，稍后再来看看"
                    else if (vm.route == "qq/recent") "本周暂无常听记录，播放 QQ 音乐后再来看看"
                    else if (vm.route == "qq/recently-played") "暂无最近播放，播放 QQ 音乐后再来看看"
                    else if (vm.route == "kugou/recent") "暂无最近播放，播放酷狗音乐后再来看看"
                    else if (vm.route == "bili/recent") "暂无最近播放，播放哔哩哔哩音乐后再来看看"
                    else if (vm.route == "qishui/recent") "暂无最近播放，播放汽水音乐后再来看看"
                    else if (qishuiFavorites) "还没有收藏歌曲，点亮歌曲的爱心后会显示在这里"
                    else if (state.isAggregatePlaylist && state.selectedProvider != null) "该平台下暂无收藏歌曲"
                    else if (state.isAggregatePlaylist) "还没有全平台收藏歌曲，在任意平台点亮红心后会自动出现在这里"
                    else "这里还没有歌曲，可在搜索结果中加入歌单",
                    Modifier.fillMaxWidth().then(itemSurfaceOnly).padding(24.dp),
                    style = MusicTheme.typography.bodySecondary, color = COUITheme.colorScheme.labelSecondaryVariant)
            }
            itemsIndexed(songs, key = { index, _ -> songKeys[index] }, contentType = { _, _ -> "track" }) { index, song ->
                val rowKey = rowKeys[index]
                Box(Modifier.fillMaxWidth().animateItem(fadeInSpec = tween(280), placementSpec = tween(300), fadeOutSpec = tween(160))
                    .then(itemBg)
                    .padding(horizontal = if (inWideCard) 6.dp else 16.dp)) {
                    CompositionLocalProvider(LocalGlassBackdrop provides trackBackdrop) {
                        PlaylistTrack(song, selected = song.samePlaybackTrack(currentSong),
                            liked = localMusic == null && when (song.musicSource) {
                                io.github.currencortex.music.data.song.MusicSource.QQ_MUSIC -> song.id in qqLikes
                                io.github.currencortex.music.data.song.MusicSource.KUGOU -> song.id in kugouLikes
                                io.github.currencortex.music.data.song.MusicSource.BILIBILI -> biliLiked(song)
                                io.github.currencortex.music.data.song.MusicSource.QISHUI -> song.id in qishuiLikes
                                io.github.currencortex.music.data.song.MusicSource.NETEASE ->
                                    io.github.currencortex.music.data.song.NeteaseSongActionsRepository.songId(song) in neteaseLikes
                                io.github.currencortex.music.data.song.MusicSource.NAVIDROME -> navidromeLikes[song.id] == true
                                io.github.currencortex.music.data.song.MusicSource.EMBY -> embyLikes[song.id] == true
                                else -> statuses[song.id]?.liked == true
                            }, play = { play(songs, index) },
                            next = { vm.container.playerController.add(song, true) }, enqueue = { vm.container.playerController.add(song) },
                            onMultiSelect = if (selectionAllowed) ({
                                library.clearBatchFavoriteResult()
                                selection.enter(rowKey)
                            }) else null,
                            selectionMode = selection.active,
                            selectionChecked = selection.isSelected(rowKey),
                            selectionPrevChecked = rowKeys.getOrNull(index - 1)?.let(selection::isSelected) == true,
                            selectionNextChecked = rowKeys.getOrNull(index + 1)?.let(selection::isSelected) == true,
                            selectionEnabled = !selectionBusy, onSelect = { selection.toggle(rowKey) },
                            cacheStatus = when {
                                cachedTracks == null -> null
                                song in cachedTracks -> "已缓存"
                                song in previewTracks -> "试听片段"
                                else -> "部分缓存"
                            },
                            trackNumber = if (inWideCard) index + 1 else null,
                            inWideCard = inWideCard,
                            showAlbumColumn = showAlbumColumn,
                            badges = if (state.isAggregatePlaylist) {
                                buildList {
                                    add(song.musicSource.aggregateLabel)
                                    if (song.directPlaybackOnly) add("平台直连")
                                }
                            } else emptyList()) {
                            LibrarySongActions(library, song, navigate)
                            val dismiss = LocalDismissSongMenu.current
                            if (song.musicSource == io.github.currencortex.music.data.song.MusicSource.QISHUI &&
                                (vm.route in setOf("qishui/explore", "qishui/foryou") ||
                                    vm.route.startsWith("qishui/scene/"))) {
                                MusicDestinationRow("不感兴趣", {
                                    dismiss()
                                    library.action("已减少此类推荐") {
                                        vm.container.qishui.dislike(song)
                                        vm.hideRecommendation(song)
                                    }
                                }, modifier = Modifier.testTag("qishui_dislike_${song.id}"), chevron = false)
                            }
                            if (canRemoveSongs) MusicDestinationRow(
                                if (state.playlist?.source == "bilibili") "移出收藏夹" else "移出歌单",
                                {
                                    dismiss()
                                    library.action(if (state.playlist?.source == "bilibili") "已移出收藏夹" else "已移出歌单") { vm.remove(song) }
                                },
                                enabled = !busy,
                                chevron = false,
                            )
                        }
                    }
                }
            }
            if (state.more) item(key = "more") {
                MusicTextAction(if (state.loading) "加载中…" else "加载更多",
                    { vm.reload(more = true) }, Modifier.fillMaxWidth().testTag("playlist_load_more"), enabled = !state.loading)
            }
        }
        val multiSelectClearance = if (selection.active) MultiSelectBottomBarClearance else 0.dp
        SongMultiSelectHost(
            selection = selection,
            songs = songs,
            rowKeys = rowKeys,
            library = library,
            play = play,
            modifier = Modifier.fillMaxSize(),
            isLikesCollection = isLikesCollection,
            canRemove = effectiveCanRemove,
            removeLabel = effectiveRemoveLabel,
            removeConfirmTitle = effectiveRemoveLabel,
            removeConfirmMessage = effectiveRemoveConfirmMessage,
            onRemoveSelected = effectiveOnRemove,
            allowLike = effectiveAllowLike,
            allowAddToPlaylist = effectiveAllowAddToPlaylist,
            allowDownload = effectiveAllowDownload,
            onAfterBatchLike = if (isLikesCollection) ({ vm.reload(force = true) }) else null,
            scrimColor = surface,
        ) {
        Box(Modifier.fillMaxSize().testTag("playlist_refresh")) {
            if (isDualPane) {
                val dark = io.github.currencortex.music.ui.theme.isInDarkTheme()
                val colors = COUITheme.colorScheme
                val cardShape = remember { squircleDp(24.dp) }
                val cardBg = colors.cardBackground.copy(alpha = if (dark) .86f else .94f)
                val cardBorder = colors.labelPrimary.copy(alpha = if (dark) .08f else .06f)
                val leftWidth = (contentWidth * 0.29f).coerceIn(292.dp, 344.dp)
                val rightWidth = contentWidth - leftWidth - 60.dp
                val showAlbumColumn = rightWidth >= 520.dp
                val paneBottom = 16.dp + maxOf(bottomClearance, searchClearance)
                Row(
                    Modifier.fillMaxSize()
                        .padding(start = 20.dp, end = 20.dp, top = topInset + 8.dp, bottom = paneBottom),
                    horizontalArrangement = Arrangement.spacedBy(18.dp),
                ) {
                    Column(
                        Modifier.width(leftWidth).fillMaxHeight()
                            .verticalScroll(androidx.compose.foundation.rememberScrollState()),
                    ) {
                        Column(
                            Modifier.fillMaxWidth()
                                .clip(cardShape)
                                .background(cardBg)
                                .border(1.dp, cardBorder, cardShape)
                                .padding(20.dp)
                                .testTag("playlist_hero"),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(16.dp),
                        ) {
                            val coverShape = remember { squircleDp(20.dp) }
                            StyleArtwork(
                                cover,
                                Modifier.size(196.dp)
                                    .dropShadow(coverShape, Shadow(radius = 18.dp, color = Color.Black, alpha = if (dark) .32f else .14f))
                                    .then(playlistMotionElement(sharedMotion, 0, destination = true))
                                    .clip(coverShape)
                                    .testTag("playlist_cover"),
                                tint,
                                pixels = 480,
                                pending = state.loading && cover.isBlank(),
                                contentDescription = "歌单封面",
                                onArtworkReady = { sharedMotion?.artworkReady = it },
                            )
                            Column(
                                Modifier.fillMaxWidth(),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(MusicTypographySpacing.InnerGapDefault),
                            ) {
                                Text(
                                    title,
                                    modifier = playlistMotionElement(sharedMotion, 1, destination = true),
                                    style = COUITheme.textStyles.headlineM,
                                    color = colors.labelPrimary,
                                    textAlign = TextAlign.Center,
                                    maxLines = 3,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    if (songs.isNotEmpty()) MusicTextFormat.joinMetadata(heroOrigin, durationSummary) else heroOrigin,
                                    style = MusicTheme.typography.numericCounter,
                                    color = colors.labelSecondaryVariant,
                                    textAlign = TextAlign.Center,
                                    maxLines = 2,
                                )
                                if (heroDescription.isNotBlank()) {
                                    Text(
                                        heroDescription,
                                        Modifier.clickable { infoOpen = true },
                                        style = COUITheme.textStyles.description,
                                        color = colors.labelSecondaryVariant,
                                        textAlign = TextAlign.Center,
                                        maxLines = 3,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                    if (localMusic != null) {
                                        SettingsActionButton("随机播放", { start(true) }, Modifier.weight(1f).testTag("playlist_shuffle"),
                                            primary = true, enabled = playControlsEnabled && songs.isNotEmpty())
                                        SettingsActionButton(if (localMusic.allowed) "扫描音乐" else "选择范围", ::refresh,
                                            Modifier.weight(1f).testTag(if (localMusic.allowed) "local_music_refresh" else "local_music_permission"),
                                            enabled = !state.loading && !state.refreshing)
                                    } else if (subscribable) {
                                        SettingsActionButton("随机播放", { start(true) }, Modifier.weight(1f).testTag("playlist_shuffle"),
                                            primary = true, enabled = playControlsEnabled && songs.isNotEmpty())
                                        SettingsActionButton(if (subscribed) "已收藏" else "收藏",
                                            { if (qqUnknownSubscription) menuOpen = true else if (subscribed) onDelete() else subscribe() },
                                            Modifier.weight(1f).testTag("playlist_subscribe"),
                                            enabled = !busy && !state.loading && !state.refreshing)
                                    } else {
                                        SettingsActionButton("播放全部", { start(false) }, Modifier.weight(1f),
                                            primary = true, enabled = playControlsEnabled && songs.isNotEmpty())
                                        SettingsActionButton("随机播放", { start(true) }, Modifier.weight(1f).testTag("playlist_shuffle"),
                                            enabled = playControlsEnabled && songs.isNotEmpty())
                                    }
                                }
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                    if (localMusic != null) {
                                        WidePlaylistSecondaryPill("扫描范围", MusicIcons.Search, localMusic.chooseScope,
                                            Modifier.weight(1f).testTag("local_music_scope"))
                                    } else {
                                        WidePlaylistSecondaryPill("分享", MusicIcons.Share, ::share,
                                            Modifier.weight(1f).testTag("playlist_share"), enabled = state.title.isNotBlank())
                                        WidePlaylistSecondaryPill("${collectionKind}信息", MusicIcons.Info, { infoOpen = true },
                                            Modifier.weight(1f).testTag("playlist_info"))
                                    }
                                }
                            }
                        }
                    }
                    Column(
                        Modifier.weight(1f).fillMaxHeight()
                            .clip(cardShape)
                            .background(cardBg)
                            .border(1.dp, cardBorder, cardShape),
                    ) {
                        Row(
                            Modifier.fillMaxWidth()
                                .padding(horizontal = 18.dp, vertical = 14.dp)
                                .testTag("playlist_playback_panel"),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            MusicTransportButton("播放全部", { start(false) }, Modifier.size(44.dp).testTag("play_library_all"),
                                prominent = true, enabled = songs.isNotEmpty() && playControlsEnabled)
                            Column(
                                Modifier.weight(1f)
                                    .clickable(enabled = songs.isNotEmpty() && playControlsEnabled, role = Role.Button) { start(false) }
                                    .padding(horizontal = 14.dp),
                                verticalArrangement = Arrangement.spacedBy(MusicTypographySpacing.InnerGapTight),
                            ) {
                                Text("播放全部", style = MusicTheme.typography.sectionTitle, color = colors.labelPrimary)
                                Text(
                                    if (query.isBlank()) durationSummary else "找到 ${MusicTextFormat.valueWithUnit(songs.size, "首")} / 共 ${MusicTextFormat.valueWithUnit(state.songs.size, "首")}",
                                    style = MusicTheme.typography.numericCounter,
                                    color = colors.labelSecondaryVariant,
                                )
                            }
                            Row(
                                Modifier.clip(CircleShape)
                                    .background(colors.labelPrimary.copy(alpha = if (dark) .08f else .06f))
                                    .clickable(role = Role.Button) { sortOpen = true }
                                    .testTag("playlist_sort")
                                    .padding(horizontal = 12.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Icon(MusicIcons.Sort, "歌曲排序", Modifier.size(16.dp), tint = colors.labelPrimary.copy(alpha = .82f))
                                Text("排序", style = MusicTheme.typography.chipLabel, color = colors.labelPrimary.copy(alpha = .82f))
                            }
                        }
                        Box(Modifier.fillMaxWidth().height(1.dp).background(colors.labelPrimary.copy(alpha = .06f)))
                        if (showAlbumColumn && songs.isNotEmpty() && !selection.active) {
                            Row(
                                Modifier.fillMaxWidth().padding(start = 16.dp, end = 22.dp, top = 8.dp, bottom = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text("#", Modifier.width(30.dp), style = MusicTheme.typography.overline,
                                    color = colors.labelTertiary,
                                    textAlign = TextAlign.Center)
                                Spacer(Modifier.width(56.dp))
                                Text("歌曲", Modifier.weight(1f), style = MusicTheme.typography.overline, color = colors.labelTertiary)
                                Text("专辑", Modifier.weight(0.45f).padding(horizontal = 10.dp), style = MusicTheme.typography.overline, color = colors.labelTertiary)
                                Text("时长", Modifier.width(44.dp), style = MusicTheme.typography.overline,
                                    color = colors.labelTertiary,
                                    textAlign = TextAlign.End)
                                Spacer(Modifier.width(40.dp))
                            }
                        }
                        SpringLazyColumn(
                            Modifier.weight(1f).fillMaxWidth().clipToBounds().testTag("playlist_tracks"),
                            state = list,
                            overscrollEffect = null,
                            contentPadding = PaddingValues(start = 6.dp, top = 6.dp, end = 6.dp, bottom = 6.dp + multiSelectClearance),
                        ) {
                            trackListContent(false, true, showAlbumColumn)
                        }
                    }
                }
            } else {
                val tracksModifier = Modifier.fillMaxSize().clipToBounds().nestedScroll(pullMotion).testTag("playlist_tracks")
                val padding = musicScrollPadding(PaddingValues(top = topInset + 8.dp, bottom = 32.dp + searchClearance + multiSelectClearance))
                // The poster owns the stretch. A second spring would move white labels off the gradient.
                if (poster) LazyColumn(tracksModifier, state = list, overscrollEffect = null, contentPadding = padding) {
                    trackListContent(true, false, false)
                } else SpringLazyColumn(tracksModifier, state = list, overscrollEffect = null, contentPadding = padding) {
                    trackListContent(true, false, false)
                }
            }
        }
        }
    }
    }
    SettingsUiScope {
    if (sortOpen) MusicChoiceDialog("歌曲排序", onDismiss = { sortOpen = false }) {
        listOf("默认顺序", "歌名 A–Z", "歌手 A–Z").forEachIndexed { index, label ->
            MusicDialogChoiceRow(label, order == index, {
                sortOpen = false
                scope.launch { vm.container.settings.edit { it.copy(playlistOrders = it.playlistOrders + (vm.route to index)) } }
            }, modifier = Modifier.testTag("playlist_order_$index"))
        }
    }
    if (menuOpen) MusicChoiceDialog("${collectionKind}操作", onDismiss = { menuOpen = false }) {
        if (selectionSupported) {
            MusicDestinationRow(
                "多选",
                {
                    menuOpen = false
                    library.clearBatchFavoriteResult()
                    selection.enter()
                },
                modifier = Modifier.testTag("playlist_menu_multi_select"),
                enabled = state.songs.isNotEmpty() && !selectionBusy,
                chevron = false,
            )
        }
        if (albumPage && state.loaded && state.title.isNotBlank()) {
            val album = favoriteAlbumFromRoute(
                vm.route, state.title, state.description.lineSequence().firstOrNull().orEmpty(), cover,
            )
            FavoriteAlbumAction(vm.container, album, onSuccess = { menuOpen = false })
        }
        if (subscribable) MusicDestinationRow("分享歌单", { menuOpen = false; share() },
            modifier = Modifier.testTag("playlist_share"), enabled = state.title.isNotBlank(), chevron = false)
        if (allowAlternateLayout) {
            MusicDestinationRow("CD 唱片架", {
                menuOpen = false
                scope.launch { vm.container.settings.edit { it.copy(playlistRecordShelf = true, playlistDepthRibbon = false) } }
            }, modifier = Modifier.testTag("playlist_record_shelf_menu"), chevron = false)
            MusicDestinationRow("立体缎带", {
                menuOpen = false
                scope.launch { vm.container.settings.edit { it.copy(playlistDepthRibbon = true, playlistRecordShelf = false) } }
            }, modifier = Modifier.testTag("playlist_depth_ribbon_toggle"), chevron = false)
        }
        MusicDestinationRow("${collectionKind}信息", { menuOpen = false; infoOpen = true }, modifier = Modifier.testTag("playlist_menu_info"), chevron = false)
        MusicDestinationRow(if (localMusic != null) "重新扫描本地音乐" else "刷新歌单", { menuOpen = false; refresh() }, chevron = false)
        if (state.playlist?.editable(account.account?.id ?: 0) == true && state.playlist?.source !in setOf("qqmusic", "kugou", "qishui", "bilibili", "aggregate")) {
            MusicDestinationRow(if (importState.running) "查看网易云导入进度" else "一键导入网易云我喜欢", {
                menuOpen = false
                if (!importState.running) vm.container.playlistLikeImporter.start(vm.id, state.title)
                importOpen = true
            }, enabled = !state.loading && state.songs.isNotEmpty(),
                modifier = Modifier.testTag("playlist_import_netease_likes"), chevron = false)
        }
        if (subscribable && !subscribed) {
            MusicDestinationRow("收藏歌单", { menuOpen = false; subscribe() },
                enabled = !busy && !state.loading && !state.refreshing,
                modifier = Modifier.testTag("playlist_menu_subscribe"), chevron = false)
        }
        if (qqUnknownSubscription) MusicDestinationRow("取消收藏歌单", {
            menuOpen = false
            library.action("已取消收藏歌单") { vm.unsubscribeQqPlaylist() }
        }, enabled = !busy && !state.loading && !state.refreshing,
            modifier = Modifier.testTag("playlist_menu_unsubscribe_qq"), chevron = false)
        if (subscribed && state.playlist?.source == "qqmusic") MusicDestinationRow("取消收藏歌单", {
            menuOpen = false; onDelete()
        }, enabled = !busy && !state.loading && !state.refreshing,
            modifier = Modifier.testTag("playlist_menu_unsubscribe_qq_known"), chevron = false)
        if (canRename) {
            MusicDestinationRow("重命名", { menuOpen = false; onRename() }, enabled = !busy, modifier = Modifier.testTag("rename_playlist"), chevron = false)
        }
        if (removable) {
            MusicDestinationRow(if (state.playlist?.source in setOf("netease", "qqmusic", "kugou") && state.playlist?.nativeOwned == false) "取消收藏" else "删除歌单",
                { menuOpen = false; onDelete() }, enabled = !busy, modifier = Modifier.testTag("delete_playlist"), chevron = false)
        }
    }
    if (infoOpen) MusicDialog("${collectionKind}信息", onDismiss = { infoOpen = false }) {
        val colors = COUITheme.colorScheme
        Text(title, style = MusicTheme.typography.dialogTitle, color = colors.labelPrimary)
        Text(origin, style = MusicTheme.typography.bodyCompact, color = colors.labelSecondaryVariant)
        Text(playlistDurationLabel(state.songs), style = MusicTheme.typography.numericCounter, color = colors.labelSecondaryVariant)
        Text(
            state.description.ifBlank { "暂无歌单介绍" },
            Modifier.widthIn(max = MusicTypographySpacing.ProseMaxWidth)
                .heightIn(max = 240.dp)
                .verticalScroll(androidx.compose.foundation.rememberScrollState()),
            style = MusicTheme.typography.bodyReading,
            color = colors.labelSecondaryVariant,
        )
        MusicDialogButton("关闭", onClick = { infoOpen = false })
    }
    if (importOpen) PlaylistLikeImportDialog(importState, onClose = { importOpen = false },
        onStop = vm.container.playlistLikeImporter::stop,
        onRetry = { vm.container.playlistLikeImporter.start(importState.playlistId, importState.name) })
    }
}

internal fun playlistDurationLabel(songs: List<Song>): String {
    val count = MusicTextFormat.valueWithUnit(songs.size, "首")
    if (songs.isEmpty() || songs.any { it.durationMs <= 0 }) return count
    val minutes = songs.sumOf { it.durationMs } / 60_000
    val duration = when {
        minutes >= 60 -> "${MusicTextFormat.valueWithUnit(minutes / 60, "小时")} ${MusicTextFormat.valueWithUnit(minutes % 60, "分钟")}"
        minutes > 0 -> MusicTextFormat.valueWithUnit(minutes, "分钟")
        else -> "不足 ${MusicTextFormat.valueWithUnit(1, "分钟")}"
    }
    return MusicTextFormat.joinMetadata(count, duration)
}

private fun formatTrackDuration(durationMs: Long): String {
    if (durationMs <= 0L) return ""
    val totalSeconds = durationMs / 1000L
    val minutes = totalSeconds / 60L
    val seconds = totalSeconds % 60L
    return "%d:%02d".format(minutes, seconds)
}

@Composable private fun WidePlaylistSecondaryPill(
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val colors = COUITheme.colorScheme
    val dark = io.github.currencortex.music.ui.theme.isInDarkTheme()
    val shape = remember { CircleShape }
    Row(
        modifier
            .height(40.dp)
            .clip(shape)
            .background(colors.labelPrimary.copy(alpha = if (dark) .08f else .06f))
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, Modifier.size(15.dp), tint = colors.labelPrimary.copy(alpha = if (enabled) .82f else .32f))
        Text(
            label,
            style = MusicTheme.typography.actionLink,
            color = colors.labelPrimary.copy(alpha = if (enabled) .86f else .34f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable internal fun PlaylistTrack(song: Song, selected: Boolean, liked: Boolean, play: () -> Unit,
    next: () -> Unit, enqueue: () -> Unit, onMultiSelect: (() -> Unit)? = null,
    selectionMode: Boolean = false, selectionChecked: Boolean = false,
    selectionPrevChecked: Boolean = false, selectionNextChecked: Boolean = false,
    selectionInnerCorner: Dp = 0.dp,
    selectionEnabled: Boolean = true,
    onSelect: () -> Unit = {},
    trackNumber: Int? = null,
    inWideCard: Boolean = false,
    showAlbumColumn: Boolean = false,
    cacheStatus: String? = null,
    badges: List<String> = emptyList(),
    extra: @Composable () -> Unit) {
    val host = LocalSongMenu.current
    val haptic = rememberCouiHaptic()
    var menu by remember(song.id) { mutableStateOf<SongMenu?>(null) }
    val room = LocalRoomSongRequest.current.takeUnless {
        song.privateLibrary || song.musicSource in setOf(io.github.currencortex.music.data.song.MusicSource.LOCAL,
            io.github.currencortex.music.data.song.MusicSource.QQ_MUSIC,
            io.github.currencortex.music.data.song.MusicSource.KUGOU,
            io.github.currencortex.music.data.song.MusicSource.QISHUI,
            io.github.currencortex.music.data.song.MusicSource.BILIBILI)
    }
    val pending = room?.pending?.invoke(song.id) == true
    val primary = {
        if (selectionMode) {
            haptic(CouiHapticEffect.Switch)
            onSelect()
        } else if (room != null) room.request(song) else play()
    }
    var coverBounds by remember(song.id, song.musicSource) { mutableStateOf(Rect.Zero) }
    fun openMenu(preview: Boolean) {
        val value = SongMenu(song, primary, next, enqueue, room != null, extra,
            previewAnchor = coverBounds.takeIf { preview && !it.isEmpty }, onMultiSelect = onMultiSelect)
        if (host != null) host(value) else menu = value
    }
    val colors = COUITheme.colorScheme
    val dark = io.github.currencortex.music.ui.theme.isInDarkTheme()
    val rowShape = rememberMultiSelectRowShape(
        checked = selectionMode && selectionChecked,
        prevChecked = selectionMode && selectionPrevChecked,
        nextChecked = selectionMode && selectionNextChecked,
        outerCorner = if (selectionMode) 16.dp else 14.dp,
        innerCorner = selectionInnerCorner,
    )
    val onPoster = LocalPosterSurface.current != null
    val multiSelectHighlight = multiSelectRowHighlightColor(selectionMode && selectionChecked)
    val rowHighlight = when {
        selectionMode -> multiSelectHighlight
        (inWideCard || onPoster) && selected -> colors.primary.copy(alpha = if (dark) .14f else .09f)
        else -> Color.Transparent
    }
    val horizontalPadding by animateDpAsState(
        targetValue = if (selectionMode) 12.dp else if (inWideCard) 8.dp else 4.dp,
        animationSpec = tween(180),
        label = "playlist_track_horizontal_padding",
    )
    val showConnectedDivider = selectionMode && selectionChecked && selectionNextChecked && selectionInnerCorner == 0.dp
    Row(Modifier.fillMaxWidth()
        .clip(rowShape)
        .background(rowHighlight)
        .multiSelectConnectedDivider(
            visible = showConnectedDivider,
            color = colors.labelPrimary.copy(alpha = 0.07f),
        )
        .testTag("playlist_song_${song.id}")
        .combinedClickable(
            enabled = if (selectionMode) selectionEnabled else !pending,
            role = if (selectionMode) Role.Checkbox else Role.Button, onClick = primary,
            onLongClickLabel = "预览歌曲与操作", onLongClick = if (selectionMode) null else ({ openMenu(preview = true) }))
        .semantics {
            if (selectionMode) {
                toggleableState = ToggleableState(selectionChecked)
                if (!selectionEnabled) disabled()
            }
        }
        .padding(horizontal = horizontalPadding, vertical = if (inWideCard) 8.dp else 9.dp),
        verticalAlignment = Alignment.CenterVertically) {
        MultiSelectCheckbox(
            visible = selectionMode,
            checked = selectionChecked,
            enabled = selectionEnabled,
        )
        if (!selectionMode && trackNumber != null) {
            Text(
                trackNumber.toString(),
                Modifier.width(30.dp),
                style = MusicTheme.typography.numericCounter,
                color = if (selected) colors.primary else colors.labelTertiary,
                textAlign = TextAlign.Center,
                maxLines = 1,
            )
            Spacer(Modifier.width(6.dp))
        }
        MusicCover(song.cover, Modifier.size(if (inWideCard) 44.dp else 48.dp).onGloballyPositioned { coordinates ->
            coverBounds = Rect(coordinates.localToWindow(Offset.Zero),
                coordinates.localToWindow(Offset(coordinates.size.width.toFloat(), coordinates.size.height.toFloat())))
        }, cornerRadius = 10.dp)
        Column(Modifier.weight(1f).padding(start = 12.dp, end = if (selectionMode && !inWideCard) 4.dp else 12.dp), verticalArrangement = Arrangement.spacedBy(MusicTypographySpacing.InnerGapTight)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(song.name, Modifier.weight(1f, fill = false),
                    style = MusicTheme.typography.trackTitle,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                    color = if (selected) colors.primary else colors.labelPrimary)
                if (song.hasMv) {
                    Box(
                        Modifier.clip(squircleDp(4.dp))
                            .background(colors.primary.copy(alpha = .14f))
                            .padding(horizontal = 4.dp, vertical = 1.dp),
                    ) {
                        Text("MV", style = MusicTheme.typography.badgeMicro, color = colors.primary)
                    }
                }
                badges.forEach { badge ->
                    val isDirect = badge == "平台直连"
                    Box(
                        Modifier.clip(squircleDp(4.dp))
                            .background(
                                if (isDirect) colors.primary.copy(alpha = .16f)
                                else colors.labelPrimary.copy(alpha = .08f)
                            )
                            .padding(horizontal = 4.dp, vertical = 1.dp),
                    ) {
                        Text(
                            badge,
                            style = MusicTheme.typography.badgeMicro,
                            color = if (isDirect) colors.primary else colors.labelSecondaryVariant,
                            maxLines = 1,
                        )
                    }
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                if (liked) Image(painterResource(R.drawable.player_symbol_favorite_fill1), "已喜欢", Modifier.size(12.dp),
                    colorFilter = ColorFilter.tint(colors.primary))
                val subtitle = if (pending) "正在提交点歌…"
                else if (cacheStatus != null) cacheSubtitle(song, cacheStatus)
                else if (showAlbumColumn) song.artists.ifBlank { song.album }
                else MusicTextFormat.joinMetadata(song.artists, song.album)
                Text(subtitle, style = MusicTheme.typography.trackSubtitle, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    color = if (onPoster) MusicInk.MediaSecondary else colors.labelSecondaryVariant)
            }
        }
        if (showAlbumColumn) {
            Text(
                song.album,
                Modifier.weight(0.45f).padding(horizontal = 10.dp),
                style = MusicTheme.typography.trackSubtitle,
                color = colors.labelSecondaryVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (inWideCard) {
            val durationText = remember(song.durationMs) { formatTrackDuration(song.durationMs) }
            if (durationText.isNotEmpty()) {
                Text(
                    durationText,
                    Modifier.width(44.dp),
                    style = MusicTheme.typography.numericCounter,
                    color = colors.labelTertiary,
                    textAlign = TextAlign.End,
                    maxLines = 1,
                )
            }
        }
        if (!selectionMode) {
            if (onPoster) {
                Box(Modifier.size(48.dp).clip(CircleShape).clickable(enabled = !pending, role = Role.Button) { openMenu(false) }
                    .testTag("song_menu_${song.id}"), contentAlignment = Alignment.Center) {
                    Icon(MusicIcons.More, "歌曲操作", Modifier.size(20.dp).rotate(90f), tint = Color.White.copy(alpha = .85f))
                }
            } else if (inWideCard) {
                Box(
                    Modifier.padding(start = 4.dp)
                        .size(36.dp)
                        .clip(CircleShape)
                        .clickable(enabled = !pending, role = Role.Button) { openMenu(preview = false) }
                        .testTag("song_menu_${song.id}")
                        .semantics { contentDescription = "歌曲操作" },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(MusicIcons.More, null, Modifier.size(19.dp), tint = colors.labelPrimary.copy(alpha = .46f))
                }
            } else {
                PlaylistIconAction(MusicIcons.More, "歌曲操作", {
                    openMenu(preview = false)
                }, Modifier.testTag("song_menu_${song.id}"), ink = colors.labelPrimary.copy(alpha = .4f),
                    background = Color.Transparent, enabled = !pending)
            }
        }
    }
    menu?.let { SongActionsSheet(it) { menu = null } }
}

@Composable private fun PlaylistPill(label: String, icon: androidx.compose.ui.graphics.vector.ImageVector,
    onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, emphasized: Boolean = false) {
    GlassActionButton(label, onClick, modifier, primary = emphasized, enabled = enabled)
}

@Composable private fun PlaylistIconAction(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String,
    onClick: () -> Unit, modifier: Modifier = Modifier, ink: Color = Color.White,
    background: Color = Color.White.copy(alpha = .08f), enabled: Boolean = true) {
    GlassIconButton(onClick, label, modifier, enabled = enabled) {
        Icon(icon, null, Modifier.size(22.dp), tint = ink)
    }
}

@Composable private fun AggregateProviderFilterBar(
    counts: Map<String, Int>,
    selectedProvider: String?,
    onSelect: (String?) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = COUITheme.colorScheme
    val dark = io.github.currencortex.music.ui.theme.isInDarkTheme()
    val total = counts.values.sum()
    val ordered = buildList {
        io.github.currencortex.music.data.library.AGGREGATE_PROVIDER_ORDER.forEach { key ->
            if ((counts[key] ?: 0) > 0) add(key)
        }
        counts.keys.forEach { key ->
            if (key !in this && (counts[key] ?: 0) > 0) add(key)
        }
    }
    LazyRow(
        modifier = modifier.testTag("aggregate_provider_filter_bar"),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        item(key = "all") {
            val active = selectedProvider == null
            Box(
                Modifier
                    .clip(CircleShape)
                    .background(
                        if (active) colors.primary
                        else colors.labelPrimary.copy(alpha = if (dark) .10f else .06f)
                    )
                    .clickable(role = Role.Tab) { onSelect(null) }
                    .testTag("aggregate_filter_all")
                    .padding(horizontal = 12.dp, vertical = 7.dp),
            ) {
                Text(
                    "全部 ${total}首",
                    style = MusicTheme.typography.actionLink,
                    color = if (active) Color.White else colors.labelPrimary,
                    maxLines = 1,
                )
            }
        }
        items(ordered, key = { it }) { provider ->
            val count = counts[provider] ?: 0
            val active = selectedProvider == provider
            val label = io.github.currencortex.music.data.library.aggregateProviderLabel(provider)
            Box(
                Modifier
                    .clip(CircleShape)
                    .background(
                        if (active) colors.primary
                        else colors.labelPrimary.copy(alpha = if (dark) .10f else .06f)
                    )
                    .clickable(role = Role.Tab) { onSelect(provider) }
                    .testTag("aggregate_filter_$provider")
                    .padding(horizontal = 12.dp, vertical = 7.dp),
            ) {
                Text(
                    "$label ${count}首",
                    style = MusicTheme.typography.actionLink,
                    color = if (active) Color.White else colors.labelPrimary,
                    maxLines = 1,
                )
            }
        }
    }
}
