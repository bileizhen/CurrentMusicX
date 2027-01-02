package io.github.currencortex.music.feature.qishui

import io.github.currencortex.music.feature.home.FollowingShelf
import io.github.currencortex.music.data.song.MusicSource
import io.github.currencortex.music.feature.home.RecommendationPager
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.currencortex.music.AppContainer
import io.github.currencortex.music.core.media.PlayerState
import io.github.currencortex.music.core.network.AppResult
import io.github.currencortex.music.core.network.appResult
import io.github.currencortex.music.data.library.Playlist
import io.github.currencortex.music.data.profile.ProfileUser
import io.github.currencortex.music.data.qishui.QishuiHomeSnapshot
import io.github.currencortex.music.data.qishui.QishuiScene
import io.github.currencortex.music.data.qishui.mergeQishuiRecent
import io.github.currencortex.music.data.song.Song
import io.github.currencortex.music.feature.home.DailyRecommendationHero
import io.github.currencortex.music.feature.home.HomeLibraryShortcuts
import io.github.currencortex.music.feature.home.HomeMultiColumnSongGrid
import io.github.currencortex.music.feature.home.HomePersonalRoamingEntry
import io.github.currencortex.music.feature.home.HomeRootTopBar
import io.github.currencortex.music.feature.home.HomeSectionHeader
import io.github.currencortex.music.feature.home.HomeWideHeroBento
import io.github.currencortex.music.feature.home.defaultHomeShortcuts
import io.github.currencortex.music.ui.component.LocalMusicWindowLayout
import io.github.currencortex.music.feature.library.LibrarySongActions
import io.github.currencortex.music.feature.library.LibraryViewModel
import io.github.currencortex.music.ui.component.HomeBrandTitle
import io.github.currencortex.music.ui.component.HomeProfileAvatar
import io.github.currencortex.music.ui.component.LoadingArtworkCards
import io.github.currencortex.music.ui.component.LoadingSongList
import io.github.currencortex.music.ui.component.LocalMusicBottomInset
import io.github.currencortex.music.ui.component.MusicIcons
import io.github.currencortex.music.ui.component.MusicPlatformSwitcher
import io.github.currencortex.music.ui.component.MusicPullToRefresh
import io.github.currencortex.music.ui.component.MusicSearchBar
import io.github.currencortex.music.ui.component.MusicTextAction
import io.github.currencortex.music.ui.component.PreloadMusicCovers
import io.github.currencortex.music.ui.component.SongRow
import io.github.currencortex.music.ui.component.SongRowUi
import io.github.currencortex.music.ui.component.SpringLazyColumn
import io.github.currencortex.music.ui.component.nativeui.ElasticLazyRow
import io.github.currencortex.music.ui.component.nativeui.MusicArtworkCard
import io.github.currencortex.music.ui.component.nativeui.homePosterWidth
import io.github.currencortex.music.ui.component.nativeui.SettingsRootTopBar
import io.github.currencortex.music.ui.component.nativeui.SettingsScrollLayout
import io.github.currencortex.music.ui.component.nativeui.SettingsUiScope
import io.github.currencortex.music.ui.component.rootMotionItems
import io.github.currencortex.music.ui.theme.MusicTextFormat
import io.github.currencortex.music.ui.theme.MusicTheme
import io.github.suqi8.coui.kmp.basic.Text
import io.github.suqi8.coui.kmp.theme.COUITheme
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map as flowMap
import kotlinx.coroutines.launch
import java.net.URLEncoder
import java.time.LocalDate

private data class QishuiHomeState(
    val loading: Boolean = true,
    val loaded: Boolean = false,
    val recommended: List<Song> = emptyList(),
    val scenes: List<QishuiScene> = emptyList(),
    val recent: List<Song> = emptyList(),
    val playlists: List<Playlist> = emptyList(),
    val errors: Map<String, String> = emptyMap(),
)

private fun QishuiHomeSnapshot.toState() = QishuiHomeState(
    loading = !complete,
    loaded = complete,
    recommended = recommended,
    scenes = scenes,
    recent = recent,
    playlists = playlists,
)

internal fun qishuiPlaylistRoute(id: String): String =
    "qishui/playlist/${URLEncoder.encode(id, Charsets.UTF_8.name())}"

internal fun qishuiArtistRoute(id: String): String =
    "qishui/artist/${URLEncoder.encode(id, Charsets.UTF_8.name())}"

@Composable
fun QishuiHomeScreen(
    container: AppContainer,
    libraryVm: LibraryViewModel,
    onSearch: () -> Unit,
    onProfile: (String?, Rect?) -> Unit,
    navigate: (String) -> Unit,
    play: (List<Song>, Int) -> Unit,
    profile: ProfileUser? = null,
    onSearchBounds: (Rect) -> Unit = {},
    hideSearch: Boolean = false,
    searchQuery: String = "",
    onSearchSubmit: () -> Unit = onSearch,
) {
    val account by container.accountRepository.state.collectAsStateWithLifecycle()
    val preferences by container.musicSettings.state.collectAsStateWithLifecycle()
    val qishuiAccount by container.qishui.state.collectAsStateWithLifecycle()
    val recentRevision by container.qishuiRecent.revision.collectAsStateWithLifecycle()
    val avatarVersions by container.profileRepository.avatarVersions.collectAsStateWithLifecycle()
    val scales by container.profileRepository.scales.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val user = profile?.takeIf { it.id == account.account?.id }
    val decoration = user?.decoration.orEmpty()
    val decorationUrl = remember(preferences.server, decoration) {
        container.profileRepository.decorationUrl(preferences.server, decoration)
    }
    val avatar = user?.avatar ?: account.account?.avatar
        ?: qishuiAccount.avatar.ifBlank { qishuiAccount.mobileAvatar }.takeIf { qishuiAccount.hasAccountSession }.orEmpty()
    val avatarUrl = remember(preferences.server, avatar, avatarVersions) {
        container.profileRepository.avatarUrl(preferences.server, avatar, avatarVersions)
    }
    val bottom = LocalMusicBottomInset.current
    val playbackSummary = remember(container.playerController) {
        container.playerController.state.flowMap {
            PlayerState(
                song = it.song,
                playing = it.playing,
                loading = it.loading,
                playRequested = it.playRequested,
                mode = it.mode,
                canControlPlayback = it.canControlPlayback,
                error = it.error,
            )
        }.distinctUntilChanged()
    }
    val playback by playbackSummary.collectAsStateWithLifecycle(initialValue = PlayerState())
    val initial = remember { container.qishui.cachedHome() }
    var state by remember(initial) { mutableStateOf(initial.toState()) }
    var refresh by remember { mutableIntStateOf(0) }
    var loadedRevision by remember { mutableStateOf(qishuiAccount.revision) }
    var localRecent by remember(qishuiAccount.effectiveUserId, recentRevision) {
        mutableStateOf(container.qishuiRecent.cachedSongs(qishuiAccount.effectiveUserId, limit = 100))
    }
    LaunchedEffect(qishuiAccount.effectiveUserId, recentRevision) {
        localRecent = container.qishuiRecent.loadSongs(qishuiAccount.effectiveUserId, limit = 100)
    }
    val recent = remember(state.recent, localRecent) { mergeQishuiRecent(localRecent, state.recent) }

    fun reload() {
        if (state.loading) return
        state = state.copy(loading = true, errors = emptyMap())
        libraryVm.artistFeed.refresh(MusicSource.QISHUI)
        refresh++
    }

    LaunchedEffect(qishuiAccount.revision, refresh) {
        val account = qishuiAccount
        val sameRevision = loadedRevision == account.revision
        loadedRevision = account.revision
        state = if (sameRevision) state.copy(loading = true, errors = emptyMap())
        else QishuiHomeState(loading = true)
        container.qishui.cacheHome(QishuiHomeSnapshot(), account.revision)
        coroutineScope {
            val recommendedTask = async { appResult { container.qishui.personalFm(queue = "home", limit = 30) } }
            val scenesTask = async { appResult { container.qishui.feedModes() } }
            val recentTask = if (account.hasAccountSession) async { appResult { container.qishui.recent(limit = 30) } } else null
            val playlistsTask = if (account.hasAccountSession) async { appResult { container.qishui.playlists(limit = 50) } } else null
            var next = state
            when (val result = recommendedTask.await()) {
                is AppResult.Success -> next = next.copy(recommended = result.value)
                is AppResult.Failure -> next = next.copy(errors = next.errors + ("为你推荐" to result.message))
            }
            state = next
            when (val result = scenesTask.await()) {
                is AppResult.Success -> next = next.copy(scenes = result.value)
                is AppResult.Failure -> next = next.copy(errors = next.errors + ("场景电台" to result.message))
            }
            state = next
            recentTask?.let { task ->
                when (val result = task.await()) {
                    is AppResult.Success -> next = next.copy(recent = result.value.songs)
                    is AppResult.Failure -> next = next.copy(errors = next.errors + ("最近播放" to result.message))
                }
            }
            state = next
            playlistsTask?.let { task ->
                when (val result = task.await()) {
                    is AppResult.Success -> next = next.copy(playlists = result.value.filterNot(Playlist::nativeLiked))
                    is AppResult.Failure -> next = next.copy(errors = next.errors + ("我的汽水歌单" to result.message))
                }
            }
            state = next.copy(loading = false, loaded = true)
            container.qishui.cacheHome(QishuiHomeSnapshot(
                recommended = next.recommended, scenes = next.scenes, recent = next.recent,
                playlists = next.playlists, complete = next.errors.isEmpty(),
            ), account.revision)
        }
    }

    PreloadMusicCovers(state.recommended.take(12).map(Song::cover), 320)
    PreloadMusicCovers(state.scenes.take(8).map(QishuiScene::cover), 320)
    PreloadMusicCovers(state.playlists.take(8).map(Playlist::cover), 320)
    PreloadMusicCovers(recent.take(8).map(Song::cover), 320)

    val windowLayout = LocalMusicWindowLayout.current
    SettingsUiScope {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val contentWidth = maxWidth.coerceAtMost(windowLayout.contentMaxWidth)
            val isWide = contentWidth >= 660.dp
            val isExpanded = contentWidth >= 780.dp
            val songGridColumns = if (contentWidth >= 1120.dp) 3 else if (isExpanded) 2 else 1
            val horizontalPad = if (isExpanded) 20.dp else 16.dp
            val cardWidth = windowLayout.artworkCardWidth(contentWidth)
            val searchBar: @Composable () -> Unit = {
                MusicSearchBar(
                    searchQuery, onSearchSubmit,
                    Modifier.testTag("open_qishui_home_search")
                        .onGloballyPositioned { onSearchBounds(it.boundsInRoot()) }
                        .graphicsLayer { alpha = if (hideSearch) 0f else 1f },
                    onActivate = onSearch,
                    placeholder = "搜索汽水音乐歌曲、歌单",
                    inputTag = "home_search_field",
                    leadingContent = {
                        MusicPlatformSwitcher(preferences.musicPlatform, { platform ->
                            scope.launch { container.musicSettings.setMusicPlatform(platform) }
                        }, enabled = !hideSearch)
                    },
                )
            }
            SettingsScrollLayout(
                Modifier.widthIn(max = windowLayout.contentMaxWidth).fillMaxSize().align(Alignment.TopCenter),
                glassOverContent = false,
                topBar = {
                    HomeRootTopBar("qishui_home_toolbar", inlineSearch = isWide, searchBar = searchBar) {
                        HomeProfileAvatar(avatarUrl, state.loaded, onProfile, decorationUrl = decorationUrl,
                            decorationScale = scales[decoration] ?: 1.0)
                    }
                },
            ) { topInset ->
                MusicPullToRefresh(loading = state.loading, onRefresh = ::reload,
                    modifier = Modifier.fillMaxSize(), contentPadding = PaddingValues(top = topInset)) {
                    SpringLazyColumn(
                        Modifier.fillMaxSize().testTag("qishui_music_home"),
                        contentPadding = PaddingValues(start = horizontalPad, top = topInset + 8.dp, end = horizontalPad, bottom = 24.dp + bottom),
                        verticalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        rootMotionItems(skipKeys = setOf(
                            "for-you", "qishui-scenes", "qishui-playlists", "qishui-recent",
                        )) {
                            if (!isWide) item(key = "search") { searchBar() }
                            val nothingLoaded = state.recommended.isEmpty() && state.scenes.isEmpty() &&
                                state.playlists.isEmpty() && recent.isEmpty()
                            if (state.errors.isNotEmpty() && !state.loading && nothingLoaded) item(key = "retry") {
                                MusicTextAction("部分内容加载失败，重新加载", ::reload, enabled = !state.loading)
                            }
                            val dailyHero: @Composable (Boolean) -> Unit = { compactCard ->
                                DailyRecommendationHero(
                                    songs = state.recommended,
                                    loading = state.loading && state.recommended.isEmpty(),
                                    error = state.errors["为你推荐"],
                                    discovery = !qishuiAccount.hasPlaybackSession,
                                    playback = playback,
                                    onPlay = { index -> state.recommended.getOrNull(index)?.let { play(state.recommended, index) } },
                                    onOpen = { navigate("qishui/explore") },
                                    onRetry = ::reload,
                                    onConnect = { navigate("qishui/account") },
                                    dateLabel = "${LocalDate.now().monthValue}月${LocalDate.now().dayOfMonth}日",
                                    discoveryProvider = "汽水音乐",
                                    connectTag = "qishui_home_connect",
                                    compactCard = compactCard,
                                )
                            }
                            if (isExpanded) {
                                item(key = "hero-bento") {
                                    HomeWideHeroBento(
                                        hero = { dailyHero(true) },
                                        roaming = { HomePersonalRoamingEntry({ navigate("qishui/roaming") }, guessYouLike = true) },
                                        shortcuts = defaultHomeShortcuts(
                                            navigate = navigate,
                                            inRoom = false,
                                            likesRoute = "qishui/likes",
                                            playlistsRoute = "qishui/playlists",
                                            fourthTitle = "最近播放",
                                            fourthSubtitle = "近期听过的歌",
                                            fourthIcon = MusicIcons.Recent,
                                            fourthTag = "open_qishui_recent",
                                            fourthRoute = "qishui/recent",
                                        ),
                                        footer = if (!qishuiAccount.hasAccountSession) {
                                            { MusicTextAction("登录汽水音乐，同步我喜欢、最近播放和歌单 ›",
                                                { navigate("qishui/account") }, Modifier.testTag("qishui_home_login")) }
                                        } else null,
                                    )
                                }
                            } else {
                                item(key = "recommended-hero") { dailyHero(false) }
                                item(key = "shortcuts") {
                                    HomeLibraryShortcuts(navigate, inRoom = false, likesRoute = "qishui/likes",
                                        playlistsRoute = "qishui/playlists", fourthTitle = "最近播放",
                                        fourthIcon = MusicIcons.Recent, fourthTag = "open_qishui_recent",
                                        fourthRoute = "qishui/recent")
                                }
                                item(key = "personal-roaming") {
                                    HomePersonalRoamingEntry({ navigate("qishui/roaming") }, guessYouLike = true)
                                }
                                if (!qishuiAccount.hasAccountSession) item(key = "login") {
                                    MusicTextAction("登录汽水音乐，同步我喜欢、最近播放和歌单 ›",
                                        { navigate("qishui/account") }, Modifier.testTag("qishui_home_login"))
                                }
                            }
                            item(key = "following-shelf") {
                                FollowingShelf(libraryVm, MusicSource.QISHUI, qishuiAccount.revision, recent,
                                    contentWidth, horizontalPad, navigate, play)
                            }
                            item(key = "scenes-header") {
                                HomeSectionHeader("推荐歌单", "场景电台") { navigate("qishui/scenes") }
                            }
                            if (state.loading && state.scenes.isEmpty() && state.recommended.isEmpty()) item(key = "scenes-loading") {
                                LoadingArtworkCards(cardWidth)
                            }
                            if (state.scenes.isNotEmpty() || state.recommended.isNotEmpty()) item(key = "qishui-scenes") {
                                ElasticLazyRow(edgeToEdgeInset = horizontalPad) {
                                    if (state.recommended.isNotEmpty()) item(key = "explore-poster") {
                                        MusicArtworkCard(state.recommended.first().cover, "探索推荐",
                                            state.recommended.take(4).joinToString("、") { it.artists },
                                            { navigate("qishui/explore") },
                                            Modifier.width(homePosterWidth(contentWidth)),
                                            playlistTransition = true, poster = true)
                                    }
                                    items(state.scenes, key = QishuiScene::id) { scene ->
                                        MusicArtworkCard(scene.cover, scene.name, scene.group.ifBlank { "汽水场景" },
                                            { navigate("qishui/scene/${scene.id}") },
                                            Modifier.width(homePosterWidth(contentWidth)).testTag("qishui_scene_${scene.id}"),
                                            playlistTransition = true, poster = true, sceneIcon = true)
                                    }
                                }
                            }
                            if (!state.loading && state.scenes.isEmpty() && state.errors["场景电台"] == null) {
                                item(key = "scenes-empty") { EmptyHomeText("暂时没有场景电台，稍后再来看看") }
                            }
                            val forYou = state.recommended.drop(10).ifEmpty { state.recommended.take(8) }
                            item(key = "for-you-header") {
                                HomeSectionHeader("猜你喜欢", "更多") { navigate("qishui/foryou") }
                            }
                            if (state.loading && forYou.isEmpty()) item(key = "for-you-loading") { io.github.currencortex.music.ui.component.LoadingSongList(3) }
                            if (forYou.isNotEmpty()) item(key = "for-you") {
                                RecommendationPager(forYou, contentWidth, horizontalPad, libraryVm, play, navigate, "qishui_")
                            }
                            if (!state.loading && forYou.isEmpty() && state.errors["为你推荐"] == null) {
                                item(key = "for-you-empty") { EmptyHomeText("暂时没有猜你喜欢，稍后再来看看") }
                            }
                            item(key = "playlists-header") {
                                HomeSectionHeader("我的汽水歌单", "全部") { navigate("qishui/playlists") }
                            }
                            if (state.loading && state.playlists.isEmpty() && qishuiAccount.hasAccountSession) {
                                item(key = "playlists-loading") { LoadingArtworkCards(cardWidth) }
                            }
                            if (state.playlists.isNotEmpty()) item(key = "qishui-playlists") {
                                ElasticLazyRow(edgeToEdgeInset = horizontalPad) {
                                    items(state.playlists, key = { "qishui-playlist-${it.remoteId}" }) { playlist ->
                                        MusicArtworkCard(playlist.cover, playlist.name,
                                            if (playlist.count > 0) MusicTextFormat.valueWithUnit(playlist.count, "首") else "汽水歌单",
                                            { navigate(qishuiPlaylistRoute(playlist.remoteId)) },
                                            Modifier.width(cardWidth).testTag("qishui_home_playlist_${playlist.id}"), playlistTransition = true)
                                    }
                                }
                            }
                            if (!state.loading && state.playlists.isEmpty() && state.errors["我的汽水歌单"] == null) {
                                item(key = "playlists-empty") {
                                    EmptyHomeText(if (qishuiAccount.hasAccountSession) "把喜欢的汽水音乐收进自己的歌单" else "登录后查看自己的汽水音乐歌单")
                                }
                            }
                            item(key = "recent-header") { HomeSectionHeader("最近播放", "全部") { navigate("qishui/recent") } }
                            if (state.loading && recent.isEmpty() && qishuiAccount.hasAccountSession) item(key = "recent-loading") {
                                LoadingSongList(2)
                            }
                            if (recent.isNotEmpty()) {
                                if (songGridColumns > 1) {
                                    item(key = "qishui-recent-grid") {
                                        HomeMultiColumnSongGrid(recent.take(songGridColumns * 3), songGridColumns) { index, song ->
                                            SongRow(SongRowUi(song), { play(recent, index) },
                                                { container.playerController.add(song, true) },
                                                { container.playerController.add(song) },
                                                extraActions = { LibrarySongActions(libraryVm, song, navigate) })
                                        }
                                    }
                                } else {
                                    itemsIndexed(recent.take(8), key = { _, song -> "qishui-recent-${song.id}" }) { index, song ->
                                        SongRow(SongRowUi(song), { play(recent, index) },
                                            { container.playerController.add(song, true) },
                                            { container.playerController.add(song) },
                                            extraActions = { LibrarySongActions(libraryVm, song, navigate) })
                                    }
                                }
                            }
                            if (!state.loading && recent.isEmpty() && state.errors["最近播放"] == null) {
                                item(key = "recent-empty") {
                                    EmptyHomeText(if (qishuiAccount.hasAccountSession) "汽水音乐的最近播放会出现在这里" else "登录后查看汽水音乐最近播放")
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun EmptyHomeText(message: String) {
    Text(message, style = MusicTheme.typography.bodyCompact, color = COUITheme.colorScheme.labelSecondaryVariant)
}
