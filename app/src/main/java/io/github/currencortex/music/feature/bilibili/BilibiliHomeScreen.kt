// SPDX-License-Identifier: GPL-3.0-only
package io.github.currencortex.music.feature.bilibili

import io.github.currencortex.music.feature.home.FollowingShelf
import io.github.currencortex.music.data.song.MusicSource
import io.github.currencortex.music.feature.home.RecommendationPager
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import io.github.currencortex.music.data.bilibili.BiliFolder
import io.github.suqi8.coui.kmp.basic.Text
import kotlinx.coroutines.async
import androidx.compose.runtime.*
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
import io.github.currencortex.music.data.bilibili.BiliHome
import io.github.currencortex.music.data.song.Song
import io.github.currencortex.music.feature.home.DailyRecommendationHero
import io.github.currencortex.music.feature.home.HomeMultiColumnSongGrid
import io.github.currencortex.music.feature.home.HomeRootTopBar
import io.github.currencortex.music.feature.home.HomeSectionHeader
import io.github.currencortex.music.feature.home.HomeShortcut
import io.github.currencortex.music.feature.home.HomeShortcutItem
import io.github.currencortex.music.feature.home.HomePersonalRoamingEntry
import io.github.currencortex.music.feature.home.HomeWideHeroBento
import io.github.currencortex.music.feature.library.LibraryViewModel
import io.github.currencortex.music.ui.component.*
import io.github.currencortex.music.ui.component.nativeui.*
import io.github.currencortex.music.ui.theme.MusicTextFormat
import io.github.currencortex.music.ui.theme.MusicTheme
import io.github.suqi8.coui.kmp.theme.COUITheme
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

internal fun playBiliRecommendation(
    picks: List<Song>, index: Int, current: Song?, toggle: () -> Unit, play: (List<Song>, Int) -> Unit,
) {
    val selected = picks.getOrNull(index) ?: return
    if (current?.id == selected.id && current.musicSource == selected.musicSource) toggle()
    else play(picks, index)
}

@Composable
internal fun BilibiliHomeScreen(
    container: AppContainer,
    libraryVm: LibraryViewModel,
    play: (List<Song>, Int) -> Unit,
    searchQuery: String,
    hideSearch: Boolean,
    onSearch: () -> Unit,
    onSearchBounds: (Rect) -> Unit,
    onSearchSubmit: () -> Unit,
    onProfile: () -> Unit,
    navigate: (String) -> Unit,
) {
    val preferences by container.musicSettings.state.collectAsStateWithLifecycle()
    val revision by container.biliSession.revision.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val bottom = LocalMusicBottomInset.current
    var content by remember(revision) { mutableStateOf<BiliHome?>(null) }
    var error by remember(revision) { mutableStateOf<String?>(null) }
    var loading by remember(revision) { mutableStateOf(true) }
    var page by remember(revision) { mutableIntStateOf(1) }
    val playback by remember(container) {
        container.playerController.state.map {
            PlayerState(song = it.song, playing = it.playing, loading = it.loading,
                playRequested = it.playRequested, error = it.error, mode = it.mode, canControlPlayback = it.canControlPlayback)
        }.distinctUntilChanged()
    }.collectAsStateWithLifecycle(initialValue = PlayerState())
    LaunchedEffect(revision, page) {
        loading = true
        error = null
        when (val result = appResult { container.bilibili.home(revision, page) }) {
            is AppResult.Success -> content = result.value
            is AppResult.Failure -> error = result.message
        }
        loading = false
    }
    fun reload() {
        if (loading) return
        libraryVm.artistFeed.refresh(MusicSource.BILIBILI)
        page++
    }
    val recentRevision by container.biliRecent.revision.collectAsStateWithLifecycle()
    val folderRevision by container.bilibili.changes.collectAsStateWithLifecycle()
    val owner = container.biliSession.profile?.mid?.toString().orEmpty()
    var localRecent by remember(revision) { mutableStateOf(container.biliRecent.cachedSongs(owner, 100)) }
    var history by remember(revision) { mutableStateOf(emptyList<Song>()) }
    var folders by remember(revision) { mutableStateOf(emptyList<BiliFolder>()) }
    var folderError by remember(revision) { mutableStateOf(false) }
    var foldersLoading by remember(revision) { mutableStateOf(false) }
    LaunchedEffect(recentRevision, revision) { localRecent = container.biliRecent.loadSongs(owner, 100) }
    LaunchedEffect(revision, page) {
        if (container.biliSession.loggedIn) {
            val result = appResult { container.bilibili.library("bili/history", 1, revision) }
            if (result is AppResult.Success) history = result.value.songs
        }
    }
    LaunchedEffect(revision, folderRevision, page) {
        if (container.biliSession.loggedIn) {
            foldersLoading = true
            val saved = async { appResult { container.bilibili.playlists(1, revision, created = false) } }
            val own = appResult { container.bilibili.playlists(1, revision, created = true) }
            val collected = saved.await()
            folderError = own is AppResult.Failure || collected is AppResult.Failure
            folders = ((collected as? AppResult.Success)?.value?.rows.orEmpty() +
                (own as? AppResult.Success)?.value?.rows.orEmpty()).distinctBy { it.route }
            foldersLoading = false
        }
    }
    val recent = (localRecent + history).distinctBy(Song::id)
    val picks = content?.picks.orEmpty()
    val chart = content?.chart.orEmpty()
    val fresh = content?.latest.orEmpty()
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
                MusicSearchBar(searchQuery, onSearchSubmit,
                    Modifier.fillMaxWidth().testTag("open_bilibili_home_search")
                        .onGloballyPositioned { onSearchBounds(it.boundsInRoot()) }
                        .graphicsLayer { alpha = if (hideSearch) 0f else 1f },
                    placeholder = "搜索视频、UP 主或 BV 号", inputTag = "home_search_field",
                    onActivate = onSearch, leadingContent = {
                        MusicPlatformSwitcher(preferences.musicPlatform, { platform ->
                            scope.launch { container.musicSettings.setMusicPlatform(platform) }
                        }, enabled = !hideSearch)
                    })
            }
            SettingsScrollLayout(Modifier.widthIn(max = windowLayout.contentMaxWidth).fillMaxSize().align(androidx.compose.ui.Alignment.TopCenter), glassOverContent = false, topBar = {
                HomeRootTopBar("bilibili_home_toolbar", inlineSearch = isWide, searchBar = searchBar) {
                    HomeProfileAvatar(container.biliSession.profile?.face, ready = true, onOpen = { _, _ -> onProfile() })
                }
            }) { topInset ->
                MusicPullToRefresh(loading, ::reload, modifier = Modifier.fillMaxSize(), contentPadding = PaddingValues(top = topInset)) {
                    SpringLazyColumn(Modifier.fillMaxSize().testTag("bilibili_home"),
                        contentPadding = PaddingValues(horizontalPad, topInset + 8.dp, horizontalPad, bottom + 24.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp)) {
                        rootMotionItems {
                            if (!isWide) item("search") { searchBar() }
                            val dailyHero: @Composable (Boolean) -> Unit = { compactCard ->
                                DailyRecommendationHero(picks, loading && picks.isEmpty(), error, !container.biliSession.loggedIn,
                                    playback, onPlay = { index ->
                                        val player = container.playerController
                                        playBiliRecommendation(picks, index, player.state.value.song, { player.toggle() }, play)
                                    }, onOpen = { navigate("bili/daily") },
                                    onRetry = ::reload, onConnect = { navigate("bili/account") }, discoveryProvider = "哔哩哔哩",
                                    dateLabel = "哔哩哔哩音乐", connectTag = "bilibili_home_account", compactCard = compactCard)
                            }
                            if (isExpanded) {
                                item("hero-bento") {
                                    HomeWideHeroBento(
                                        hero = { dailyHero(true) },
                                        roaming = { HomePersonalRoamingEntry({ navigate("bili/roaming") }, guessYouLike = true) },
                                        shortcuts = listOf(
                                            HomeShortcutItem("收藏夹", "B 站收藏夹", MusicIcons.Heart, "bili_favorites") { navigate("bili/folders") },
                                            HomeShortcutItem("歌单", "收藏的合集", MusicIcons.List, "open_playlists") { navigate("bili/playlists") },
                                            HomeShortcutItem("稍后再看", "待听视频", MusicIcons.Headphones, "bili_later") { navigate("bili/later") },
                                            HomeShortcutItem("最近播放", "播放记录", MusicIcons.Recent, "bili_recent") { navigate("bili/recent") },
                                        ),
                                    )
                                }
                            } else {
                                item("recommendations") { dailyHero(false) }
                                item("shortcuts") {
                                    Row(
                                        Modifier.fillMaxWidth().padding(vertical = 2.dp).testTag("home_shortcuts"),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        HomeShortcut("收藏夹", MusicIcons.Heart, "bili_favorites", { navigate("bili/folders") }, Modifier.weight(1f))
                                        HomeShortcut("歌单", MusicIcons.List, "open_playlists", { navigate("bili/playlists") }, Modifier.weight(1f))
                                        HomeShortcut("稍后再看", MusicIcons.Headphones, "bili_later", { navigate("bili/later") }, Modifier.weight(1f))
                                        HomeShortcut("最近播放", MusicIcons.Recent, "bili_recent", { navigate("bili/recent") }, Modifier.weight(1f))
                                    }
                                }
                                item("personal-roaming") {
                                    HomePersonalRoamingEntry({ navigate("bili/roaming") }, guessYouLike = true)
                                }
                            }
                            if (error != null && picks.isNotEmpty()) item("retry") { MusicTextAction("刷新失败，重试", ::reload) }
                            item(key = "following-shelf") {
                                FollowingShelf(libraryVm, MusicSource.BILIBILI, revision, recent,
                                    contentWidth, horizontalPad, navigate, play)
                            }
                            val collections = listOf(
                                Triple("bili/daily", "每日推荐", picks),
                                Triple("bili/chart", "音乐热榜", chart),
                                Triple("bili/new", "音乐区上新", fresh),
                            ).filter { it.third.isNotEmpty() }
                            if (collections.isNotEmpty()) {
                                item("collections-title") { HomeSectionHeader("推荐歌单") }
                                item("collections") {
                                    ElasticLazyRow(edgeToEdgeInset = horizontalPad) {
                                        itemsIndexed(collections, key = { _, group -> group.first }) { index, (route, title, songs) ->
                                            MusicArtworkCard(songs[index % songs.size].cover, title,
                                                songs.drop(index % songs.size).take(4).joinToString("、") { it.artists }.ifBlank { "哔哩哔哩音乐" },
                                                { navigate(route) }, Modifier.width(homePosterWidth(contentWidth)),
                                                playlistTransition = true, poster = true)
                                        }
                                    }
                                }
                            }
                            if (picks.isNotEmpty()) {
                                item("for-you-header") { HomeSectionHeader("猜你喜欢", "更多") { navigate("bili/daily") } }
                                item("for-you") { RecommendationPager(picks, contentWidth, horizontalPad, libraryVm, play, navigate, "bili_") }
                            }
                            if (container.biliSession.loggedIn) {
                                item("folders-title") { HomeSectionHeader("我的哔哩哔哩歌单", "全部") { navigate("bili/playlists") } }
                                item("folders") {
                                    when {
                                        folders.isNotEmpty() -> ElasticLazyRow(edgeToEdgeInset = horizontalPad) {
                                            items(folders, key = { it.route }) { folder ->
                                                MusicArtworkCard(folder.cover, folder.name, MusicTextFormat.valueWithUnit(folder.count, "首"),
                                                    { navigate(folder.route) }, Modifier.width(cardWidth), playlistTransition = true)
                                            }
                                        }
                                        foldersLoading -> LoadingArtworkCards(cardWidth)
                                        folderError -> MusicTextAction("歌单加载失败，重试", ::reload)
                                        else -> Text("暂无收藏歌单", style = MusicTheme.typography.bodyCompact,
                                            color = COUITheme.colorScheme.labelSecondaryVariant)
                                    }
                                }
                            }
                            if (recent.isNotEmpty()) {
                                item("recent-title") { HomeSectionHeader("最近播放", "全部") { navigate("bili/recent") } }
                                if (songGridColumns > 1) {
                                    item("recent-grid") {
                                        HomeMultiColumnSongGrid(recent.take(songGridColumns * 3), songGridColumns) { index, _ ->
                                            BiliSongRow(libraryVm, recent, index, play, navigate)
                                        }
                                    }
                                } else {
                                    itemsIndexed(recent.take(8), key = { _, song -> "recent-${song.id}" }) { index, _ ->
                                        BiliSongRow(libraryVm, recent, index, play, navigate)
                                    }
                                }
                            }
                            if (chart.isNotEmpty()) {
                                item("chart-title") { HomeSectionHeader("音乐热榜", "全部") { navigate("bili/chart") } }
                                item("chart") {
                                    RecommendationPager(chart, contentWidth, horizontalPad, libraryVm, play, navigate, "bili_chart_")
                                }
                            }
                            if (fresh.isNotEmpty()) {
                                item("new-title") { HomeSectionHeader("音乐区上新", "全部") { navigate("bili/new") } }
                                if (songGridColumns > 1) {
                                    item("new-grid") {
                                        HomeMultiColumnSongGrid(fresh.take(songGridColumns * 3), songGridColumns) { index, _ ->
                                            BiliSongRow(libraryVm, fresh, index, play, navigate)
                                        }
                                    }
                                } else {
                                    itemsIndexed(fresh.take(8), key = { _, song -> "new-${song.id}" }) { index, _ ->
                                        BiliSongRow(libraryVm, fresh, index, play, navigate)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
