package io.github.currencortex.music.feature.home

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.currencortex.music.feature.library.*
import io.github.currencortex.music.data.song.Song
import io.github.currencortex.music.data.library.Playlist
import io.github.currencortex.music.data.profile.ProfileUser
import io.github.currencortex.music.ui.component.*
import io.github.currencortex.music.ui.component.nativeui.*
import io.github.suqi8.coui.kmp.basic.*
import io.github.suqi8.coui.kmp.theme.COUITheme
import io.github.currencortex.music.core.media.PlayerState
import io.github.currencortex.music.core.network.ErrorKind
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.map as mapPlayback
import java.time.LocalDate
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect

@Composable fun MusicHomeScreen(vm: LibraryViewModel, onSearch: () -> Unit, onProfile: (String?, Rect?) -> Unit,
    navigate: (String) -> Unit, play: (List<Song>, Int) -> Unit, profile: ProfileUser? = null, onSearchBounds: (Rect) -> Unit = {}, hideSearch: Boolean = false, searchQuery: String = "", onSearchSubmit: () -> Unit = onSearch) {
    val account by vm.container.accountRepository.state.collectAsStateWithLifecycle()
    val home by vm.home.collectAsStateWithLifecycle()
    val preferences by vm.container.musicSettings.state.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val avatarVersions by vm.container.profileRepository.avatarVersions.collectAsStateWithLifecycle()
    val scales by vm.container.profileRepository.scales.collectAsStateWithLifecycle()
    val nativeAccount by vm.container.neteaseSessions.state.collectAsStateWithLifecycle()
    val binding by vm.container.bindingRepository.state.collectAsStateWithLifecycle()
    val direct = vm.container.nativeNetease != null
    // Without a local NetEase login the recommendations come from the engine, which personalizes
    // them through the cloud binding; only ask for a login when neither source is available.
    val cloudBound = binding?.let { it.bound && !it.stale } == true
    val qqPlatform = preferences.musicPlatform == io.github.currencortex.music.data.settings.MusicPlatform.QQ_MUSIC
    val user = profile?.takeIf { it.id == account.account?.id }
    val avatar = user?.avatar ?: account.account?.avatar ?: nativeAccount.profile?.avatar.orEmpty()
    val decoration = user?.decoration.orEmpty()
    val decorationUrl = remember(preferences.server, decoration) { vm.container.profileRepository.decorationUrl(preferences.server, decoration) }
    val avatarUrl = remember(preferences.server, avatar, avatarVersions) {
        vm.container.profileRepository.avatarUrl(preferences.server, avatar, avatarVersions)
    }
    val request = LocalRoomSongRequest.current
    val downloadSong = LocalSongDownload.current
    var artworkPreview by remember { mutableStateOf<Pair<Song, Rect>?>(null) }
    var playlistPreview by remember { mutableStateOf<Pair<Playlist, Rect>?>(null) }
    var sharingSong by remember { mutableStateOf<Song?>(null) }
    val bottomInset = LocalMusicBottomInset.current
    val playbackSummary = remember(vm) { vm.container.playerController.state.mapPlayback {
        PlayerState(song = it.song, playing = it.playing, loading = it.loading, playRequested = it.playRequested,
            mode = it.mode, canControlPlayback = it.canControlPlayback, error = it.error)
    }.distinctUntilChanged() }
    val playback by playbackSummary.collectAsStateWithLifecycle(initialValue = PlayerState())
    val playlistPlayback = rememberPlaylistPreviewPlayback(vm, play)
    var today by remember { mutableStateOf(LocalDate.now()) }
    LaunchedEffect(vm) { vm.refreshForNewDay() }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        today = LocalDate.now()
        vm.refreshForNewDay()
    }
    val dailyLoading = (!direct && account.loading) || (home.loading && "每日推荐" in home.pendingSections)
    val recommendedPlaylistsLoading = (!direct && account.loading) || "每日推荐歌单" in home.pendingSections
    val homeLoadFailed = home.errors.any { (section, error) ->
        section != "每日推荐歌单" || error != ErrorKind.NeteaseBindingRequired.message
    }
    val listState = rememberLazyListState()
    PreloadMusicCovers(home.forYou.take(8).map { it.cover }, 320)
    PreloadMusicCovers(home.playlists.take(4).map { it.cover }, 320)
    PreloadMusicCovers(home.recommendedPlaylists.take(4).map { it.cover }, 320)
    val windowLayout = LocalMusicWindowLayout.current
    SettingsUiScope {
    BoxWithConstraints(Modifier.fillMaxSize()) {
    val contentWidth = maxWidth.coerceAtMost(windowLayout.contentMaxWidth)
    val isWide = contentWidth >= 660.dp
    val isExpanded = contentWidth >= 780.dp
    val songGridColumns = if (contentWidth >= 1120.dp) 3 else if (isExpanded) 2 else 1
    val horizontalPad = if (isExpanded) 20.dp else 16.dp
    val artworkCardWidth = windowLayout.artworkCardWidth(contentWidth)
    val shelfLimit = if (isExpanded) 16 else 8
    val searchBar: @Composable () -> Unit = {
        MusicSearchBar(searchQuery, onSearchSubmit,
            Modifier.testTag("open_home_search").onGloballyPositioned { onSearchBounds(it.boundsInRoot()) }
                .graphicsLayer { alpha = if (hideSearch) 0f else 1f }, onActivate = onSearch, inputTag = "home_search_field",
            leadingContent = {
                MusicPlatformSwitcher(preferences.musicPlatform, { platform ->
                    scope.launch { vm.container.musicSettings.setMusicPlatform(platform) }
                }, enabled = !hideSearch)
            })
    }
    SettingsScrollLayout(Modifier.widthIn(max = windowLayout.contentMaxWidth).fillMaxSize().align(Alignment.TopCenter),
        glassOverContent = false, topBar = {
        HomeRootTopBar("home_root_toolbar", inlineSearch = isWide, searchBar = searchBar) {
            HomeProfileAvatar(avatarUrl, (!account.loading || direct) && home.loaded, onProfile,
                decorationUrl = decorationUrl, decorationScale = scales[decoration] ?: 1.0)
        }
    }) { topInset ->
        MusicPullToRefresh(
            loading = home.loading,
            onRefresh = vm::refresh,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(top = topInset),
        ) {
        SpringLazyColumn(Modifier.fillMaxSize().testTag("music_home"), state = listState,
            contentPadding = PaddingValues(start = horizontalPad, top = topInset + 8.dp, end = horizontalPad, bottom = 24.dp + bottomInset),
            verticalArrangement = Arrangement.spacedBy(14.dp)) {
        rootMotionItems(skipKeys = setOf("for-you", "recommended-playlists", "playlists")) {
            if (!isWide) item(key = "search") { searchBar() }
            // Entering the home refetches in the background; a partial failure must not put a
            // retry banner over content that is already on screen.
            val nothingLoaded = home.daily.isEmpty() && home.forYou.isEmpty() &&
                home.recent.isEmpty() && home.playlists.isEmpty() && home.recommendedPlaylists.isEmpty()
            if (!home.loading && homeLoadFailed && nothingLoaded) item(key = "retry") {
                MusicTextAction("部分内容加载失败，重新加载", vm::refresh, Modifier.testTag("home_retry"))
            }
            val dailyHero: @Composable (Boolean) -> Unit = { compactCard ->
                DailyRecommendationHero(home.daily, dailyLoading, home.errors["每日推荐"],
                    discovery = direct && (!nativeAccount.loggedIn || nativeAccount.stale) && !cloudBound,
                    playback = playback,
                    onPlay = { index ->
                        val song = home.daily.getOrNull(index)
                        if (song != null) {
                            if (request != null) request.request(song)
                            else if (vm.container.playerController.state.value.song?.id == song.id) vm.container.playerController.toggle()
                            else play(home.daily, index)
                        }
                    }, onOpen = { navigate("lib/daily") }, onRetry = vm::refresh,
                    onConnect = { navigate("user/binding") }, dateLabel = "${today.monthValue}月${today.dayOfMonth}日",
                    room = request, compactCard = compactCard)
            }
            if (isExpanded) {
                item(key = "hero-bento") {
                    HomeWideHeroBento(
                        hero = { dailyHero(true) },
                        roaming = { HomePersonalRoamingEntry({ navigate(if (qqPlatform) "qq/roaming" else "lib/roaming") }, guessYouLike = qqPlatform) },
                        shortcuts = defaultHomeShortcuts(navigate, request != null),
                        footer = if (!direct && !account.loading && account.account == null) {
                            { MusicTextAction("登录后查看推荐与音乐库 ›", { navigate("user/login") }) }
                        } else null,
                    )
                }
            } else {
                item(key = "daily") { dailyHero(false) }
                item(key = "personal-roaming") {
                    HomePersonalRoamingEntry({ navigate(if (qqPlatform) "qq/roaming" else "lib/roaming") }, guessYouLike = qqPlatform)
                }
                item(key = "shortcuts") { HomeLibraryShortcuts(navigate, request != null) }
                if (!direct && !account.loading && account.account == null) item(key = "login") {
                    MusicTextAction("登录后查看推荐与音乐库 ›", { navigate("user/login") })
                }
            }
            item(key = "for-you-header") { HomeSectionHeader("猜你喜欢", "更多") { navigate("lib/foryou") } }
            if (dailyLoading && home.forYou.isEmpty()) item(key = "for-you-loading") { LoadingArtworkCards(artworkCardWidth) }
            if (home.forYou.isNotEmpty()) item(key = "for-you") { ElasticLazyRow(edgeToEdgeInset = horizontalPad) {
                itemsIndexed(home.forYou.take(shelfLimit), key = { _, song -> song.id }) { index, song ->
                        MusicArtworkCard(song.cover, song.name, song.artists, {
                            if (request != null) request.request(song) else play(home.forYou, index)
                        }, Modifier.width(artworkCardWidth).testTag("home_recommendation_${song.id}"),
                            enabled = request?.pending?.invoke(song.id) != true,
                            onLongClick = { bounds -> artworkPreview = song to bounds })
                }
            } }
            if (!dailyLoading && home.forYou.isEmpty()) item(key = "for-you-empty") {
                Text(if (home.errors["每日推荐"] != null) "推荐暂时不可用，稍后重试" else "暂无推荐，先从每日精选开始听",
                    fontSize = 13.sp, color = COUITheme.colorScheme.labelPrimary.copy(alpha = .5f))
            }
            item(key = "recommended-playlists-header") { SettingsListHeader("每日推荐歌单") }
            if (recommendedPlaylistsLoading && home.recommendedPlaylists.isEmpty())
                item(key = "recommended-playlists-loading") { LoadingArtworkCards(artworkCardWidth) }
            if (home.recommendedPlaylists.isNotEmpty()) item(key = "recommended-playlists") { ElasticLazyRow(edgeToEdgeInset = horizontalPad) {
                items(home.recommendedPlaylists, key = { it.id }) { playlist ->
                    MusicArtworkCard(playlist.cover, playlist.name,
                        playlist.description.ifBlank { if (playlist.count > 0) "${playlist.count} 首" else "为你推荐" },
                        { navigate("lib/ncmplaylist/${playlist.id}") },
                        Modifier.width(artworkCardWidth).testTag("home_recommended_playlist_${playlist.id}"),
                        onLongClick = { bounds -> playlistPreview = playlist to bounds },
                        longClickLabel = "预览歌单与操作", playlistTransition = true)
                }
            } }
            if (!recommendedPlaylistsLoading && (home.recommendedPlaylists.isEmpty() || home.errors["每日推荐歌单"] != null)) item(key = "recommended-playlists-status") {
                val error = home.errors["每日推荐歌单"]
                when {
                    !direct && account.account == null -> MusicTextAction("登录后查看每日推荐歌单 ›", { navigate("user/login") })
                    error == ErrorKind.NeteaseBindingRequired.message ->
                        MusicTextAction("连接网易云音乐，获取每日推荐歌单 ›", { navigate("user/binding") })
                    error != null -> MusicTextAction("歌单推荐暂时不可用，重新加载", vm::refresh, enabled = !home.loading)
                    home.recommendedPlaylists.isEmpty() -> Text("今天暂无推荐歌单，稍后再来看看",
                        fontSize = 13.sp, color = COUITheme.colorScheme.labelPrimary.copy(alpha = .5f))
                }
            }
            item(key = "recent-header") { HomeSectionHeader("最近播放", "全部") { navigate("lib/recent") } }
            home.errors["最近播放"]?.let { item { Text(it, fontSize = 13.sp) } }
            if (songGridColumns > 1 && home.recent.isNotEmpty()) {
                item(key = "recent-grid") {
                    HomeMultiColumnSongGrid(home.recent.take(songGridColumns * 3), songGridColumns) { index, song ->
                        SongRow(SongRowUi(song), { play(home.recent, index) }, { vm.container.playerController.add(song, true) }, { vm.container.playerController.add(song) }) {
                            LibrarySongActions(vm, song, navigate)
                        }
                    }
                }
            } else {
                itemsIndexed(home.recent.take(3), key = { _, song -> "recent-${song.id}" }) { index, song ->
                    SongRow(SongRowUi(song), { play(home.recent, index) }, { vm.container.playerController.add(song, true) }, { vm.container.playerController.add(song) }) {
                        LibrarySongActions(vm, song, navigate)
                    }
                }
            }
            if ("最近播放" in home.pendingSections && home.recent.isEmpty()) item { LoadingSongList(count = 2) }
            if ((!account.loading || direct) && "最近播放" !in home.pendingSections && home.recent.isEmpty() && home.errors["最近播放"] == null)
                item { Text("听过的音乐，会留在这里", fontSize = 13.sp, color = COUITheme.colorScheme.labelPrimary.copy(alpha = .5f)) }
            item(key = "playlists-header") { HomeSectionHeader("我的歌单", "管理") { navigate("lib/playlists") } }
            home.errors["我的歌单"]?.let { item { Text(it, fontSize = 13.sp) } }
            if ("我的歌单" in home.pendingSections && home.playlists.isEmpty()) item { LoadingArtworkCards(artworkCardWidth) }
            if (home.playlists.isNotEmpty()) item(key = "playlists") { ElasticLazyRow(edgeToEdgeInset = horizontalPad) {
                items(home.playlists.take(shelfLimit), key = { "${it.source}-${it.id}" }) { playlist ->
                        MusicArtworkCard(playlist.cover.ifBlank { playlist.songs.firstOrNull()?.cover.orEmpty() }, playlist.name, "${playlist.count} 首", {
                            navigate("lib/${if (playlist.source == "netease") "ncmplaylist" else "playlist"}/${playlist.id}")
                        }, Modifier.width(artworkCardWidth).testTag("home_playlist_${playlist.source}_${playlist.id}"),
                            onLongClick = { bounds -> playlistPreview = playlist to bounds },
                            longClickLabel = "预览歌单与操作", playlistTransition = true)
                }
            } }
            if ((!account.loading || direct) && "我的歌单" !in home.pendingSections && home.playlists.isEmpty() && home.errors["我的歌单"] == null)
                item { Text("把喜欢的音乐，收进自己的歌单", fontSize = 13.sp, color = COUITheme.colorScheme.labelPrimary.copy(alpha = .5f)) }
            account.error?.let { item { Text(it, fontSize = 13.sp) } }
        }
        }
    }
    }
    }
    }
    artworkPreview?.let { (song, bounds) ->
        SongArtworkPreview(vm, song, bounds,
            play = {
                if (request != null) request.request(song)
                else {
                    val index = home.forYou.indexOfFirst { it.id == song.id }
                    if (index >= 0) play(home.forYou, index) else play(listOf(song), 0)
                }
            }, queue = { vm.container.playerController.add(song) }, roomRequest = request != null,
            playEnabled = request?.pending?.invoke(song.id) != true,
            playVersion = { version -> if (request != null) request.request(version) else play(listOf(version), 0) },
            navigate = navigate, share = { sharingSong = it }, download = downloadSong,
            onDismiss = { artworkPreview = null })
    }
    playlistPreview?.let { (playlist, bounds) ->
        PlaylistArtworkPreview(vm, playlist, bounds, canPlay = playlistPlayback.enabled,
            onPlay = { shuffle -> playlistPlayback.play(playlist, shuffle) },
            onOpen = { navigate("lib/${if (playlist.source == "netease") "ncmplaylist" else "playlist"}/${playlist.id}") },
            onDismiss = { playlistPreview = null })
    }
    sharingSong?.let { song -> io.github.currencortex.music.feature.share.SongShareDialog(song) { sharingSong = null } }
}

@Composable internal fun HomeSectionHeader(title: String, action: String, onClick: () -> Unit) {
    SettingsListHeader(title) {
        GlassActionButton(action, onClick, fillWidth = false, minHeight = 36.dp)
    }
}

@Composable internal fun HomePersonalRoamingEntry(onOpen: () -> Unit, guessYouLike: Boolean = false) {
    SettingsGroup {
        SettingsPreference(if (guessYouLike) "猜你喜欢" else "私人漫游",
            if (guessYouLike) "推荐歌曲" else "按你的喜好，连续听点好音乐",
            Modifier.testTag("open_personal_roaming"), onClick = onOpen,
            leading = { Icon(MusicIcons.Headphones, null, Modifier.size(24.dp), tint = COUITheme.colorScheme.primary) },
            trailing = { MusicTransportButton(if (guessYouLike) "播放推荐歌曲" else "打开私人漫游", onOpen) })
    }
}
