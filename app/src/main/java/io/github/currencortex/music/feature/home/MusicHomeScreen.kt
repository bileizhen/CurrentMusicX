package io.github.currencortex.music.feature.home

import io.github.currencortex.music.data.song.MusicSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.pager.PageSize
import androidx.compose.foundation.lazy.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.currencortex.music.feature.library.*
import io.github.currencortex.music.data.song.Song
import io.github.currencortex.music.data.library.Playlist
import io.github.currencortex.music.data.profile.ProfileUser
import io.github.currencortex.music.ui.component.*
import io.github.currencortex.music.ui.component.nativeui.*
import io.github.currencortex.music.ui.theme.MusicTextFormat
import io.github.currencortex.music.ui.theme.MusicTheme
import io.github.currencortex.music.ui.theme.MusicTypographySpacing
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
    var playlistPreview by remember { mutableStateOf<Pair<Playlist, Rect>?>(null) }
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
            verticalArrangement = Arrangement.spacedBy(10.dp)) {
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
                item(key = "shortcuts") { HomeLibraryShortcuts(navigate, request != null) }
                item(key = "personal-roaming") {
                    HomePersonalRoamingEntry({ navigate(if (qqPlatform) "qq/roaming" else "lib/roaming") }, guessYouLike = qqPlatform)
                }
                if (!direct && !account.loading && account.account == null) item(key = "login") {
                    MusicTextAction("登录后查看推荐与音乐库 ›", { navigate("user/login") })
                }
            }
            item(key = "following-shelf") {
                FollowingShelf(vm, MusicSource.NETEASE, Triple(preferences.server, account.account?.id, nativeAccount.profile?.uid), home.recent,
                    contentWidth, horizontalPad, navigate, play)
            }
            item(key = "recommended-playlists-header") { HomeSectionHeader("每日推荐歌单") }
            if (recommendedPlaylistsLoading && home.recommendedPlaylists.isEmpty() && home.daily.isEmpty())
                item(key = "recommended-playlists-loading") { LoadingArtworkCards(artworkCardWidth) }
            val posterWidth = homePosterWidth(contentWidth)
            if (home.recommendedPlaylists.isNotEmpty() || home.daily.isNotEmpty()) item(key = "recommended-playlists") { ElasticLazyRow(edgeToEdgeInset = horizontalPad) {
                if (home.daily.isNotEmpty()) item(key = "daily-poster") {
                    MusicArtworkCard(home.daily.first().cover, "每日推荐",
                        home.daily.take(4).joinToString("、") { it.artists }, { navigate("lib/daily") },
                        Modifier.width(posterWidth).testTag("daily_poster"), playlistTransition = true, poster = true)
                }
                if (home.recommendedPlaylists.isEmpty() && home.forYou.isNotEmpty()) item(key = "mix-poster") {
                    val mixCover = home.forYou.firstOrNull { it.cover.isNotBlank() && it.cover != home.daily.firstOrNull()?.cover }
                        ?.cover ?: home.forYou.first().cover
                    MusicArtworkCard(mixCover, "猜你喜欢",
                        home.forYou.asSequence().map { it.artists }.distinct().drop(1).take(4).joinToString("、").ifBlank { "为你精选" }, { navigate("lib/foryou") },
                        Modifier.width(posterWidth).testTag("mix_poster"), playlistTransition = true, poster = true)
                }
                items(home.recommendedPlaylists, key = { it.id }) { playlist ->
                    MusicArtworkCard(playlist.cover, playlist.name,
                        playlist.description.ifBlank { if (playlist.count > 0) MusicTextFormat.valueWithUnit(playlist.count, "首") else "为你推荐" },
                        { navigate("lib/ncmplaylist/${playlist.id}") },
                        Modifier.width(posterWidth).testTag("home_recommended_playlist_${playlist.id}"),
                        onLongClick = { bounds -> playlistPreview = playlist to bounds },
                        longClickLabel = "预览歌单与操作", playlistTransition = true, poster = true)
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
                        style = MusicTheme.typography.bodyCompact, color = COUITheme.colorScheme.labelSecondaryVariant)
                }
            }
            item(key = "for-you-header") { HomeSectionHeader("猜你喜欢", "更多") { navigate("lib/foryou") } }
            if (dailyLoading && home.forYou.isEmpty()) item(key = "for-you-loading") { LoadingSongList(3) }
            if (home.forYou.isNotEmpty()) item(key = "for-you") {
                RecommendationPager(home.forYou, contentWidth, horizontalPad, vm, play, navigate)
            }
            if (!dailyLoading && home.forYou.isEmpty()) item(key = "for-you-empty") {
                Text(if (home.errors["每日推荐"] != null) "推荐暂时不可用，稍后重试" else "暂无推荐，先从每日精选开始听",
                    style = MusicTheme.typography.bodyCompact, color = COUITheme.colorScheme.labelSecondaryVariant)
            }
            item(key = "recent-header") { HomeSectionHeader("最近播放", "全部") { navigate("lib/recent") } }
            home.errors["最近播放"]?.let { item { Text(it, style = MusicTheme.typography.bodyCompact, color = COUITheme.colorScheme.labelSecondaryVariant) } }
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
                item { Text("听过的音乐，会留在这里", style = MusicTheme.typography.bodyCompact, color = COUITheme.colorScheme.labelSecondaryVariant) }
            item(key = "playlists-header") { HomeSectionHeader("我的歌单", "管理") { navigate("lib/playlists") } }
            home.errors["我的歌单"]?.let { item { Text(it, style = MusicTheme.typography.bodyCompact, color = COUITheme.colorScheme.labelSecondaryVariant) } }
            if ("我的歌单" in home.pendingSections && home.playlists.isEmpty()) item { LoadingArtworkCards(artworkCardWidth) }
            if (home.playlists.isNotEmpty()) item(key = "playlists") { ElasticLazyRow(edgeToEdgeInset = horizontalPad) {
                items(home.playlists.take(shelfLimit), key = { "${it.source}-${it.id}" }) { playlist ->
                        MusicArtworkCard(playlist.cover.ifBlank { playlist.songs.firstOrNull()?.cover.orEmpty() }, playlist.name,
                            MusicTextFormat.valueWithUnit(playlist.count, "首"), {
                            navigate("lib/${if (playlist.source == "netease") "ncmplaylist" else "playlist"}/${playlist.id}")
                        }, Modifier.width(artworkCardWidth).testTag("home_playlist_${playlist.source}_${playlist.id}"),
                            onLongClick = { bounds -> playlistPreview = playlist to bounds },
                            longClickLabel = "预览歌单与操作", playlistTransition = true)
                }
            } }
            if ((!account.loading || direct) && "我的歌单" !in home.pendingSections && home.playlists.isEmpty() && home.errors["我的歌单"] == null)
                item { Text("把喜欢的音乐，收进自己的歌单", style = MusicTheme.typography.bodyCompact, color = COUITheme.colorScheme.labelSecondaryVariant) }
            account.error?.let { item { Text(it, style = MusicTheme.typography.bodyCompact, color = COUITheme.colorScheme.labelSecondaryVariant) } }
        }
        }
    }
    }
    }
    }
    playlistPreview?.let { (playlist, bounds) ->
        PlaylistArtworkPreview(vm, playlist, bounds, canPlay = playlistPlayback.enabled,
            onPlay = { shuffle -> playlistPlayback.play(playlist, shuffle) },
            onOpen = { navigate("lib/${if (playlist.source == "netease") "ncmplaylist" else "playlist"}/${playlist.id}") },
            onDismiss = { playlistPreview = null })
    }
}

@Composable internal fun HomeSectionHeader(title: String, action: String? = null, onClick: () -> Unit = {}) {
    Row(
        Modifier.fillMaxWidth()
            .padding(top = MusicTypographySpacing.SectionGapAbove - 10.dp)
            .heightIn(min = 40.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(title, Modifier.weight(1f), style = MusicTheme.typography.sectionTitle, color = COUITheme.colorScheme.labelPrimary)
        if (action != null) GlassActionButton(action, onClick, fillWidth = false, minHeight = 30.dp)
    }
}

@Composable internal fun HomePersonalRoamingEntry(onOpen: () -> Unit, guessYouLike: Boolean = false) {
    val colors = COUITheme.colorScheme
    val dark = COUITheme.isDark
    val rootBgActive = LocalRootBackgroundActive.current
    val interaction = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    val stripFill = if (rootBgActive) {
        colors.cardBackground.copy(alpha = if (dark) 0.56f else 0.76f)
    } else {
        colors.labelPrimary.copy(alpha = if (dark) 0.085f else 0.055f)
    }
    val badgeFill = if (rootBgActive || dark) {
        colors.labelPrimary.copy(alpha = if (dark) 0.10f else 0.06f)
    } else {
        colors.cardBackground
    }
    val ink = colors.labelPrimary.copy(alpha = 0.88f)
    Row(
        Modifier
            .fillMaxWidth()
            .couiPressScale(interaction)
            .clip(io.github.suqi8.coui.kmp.squircle.SquircleShape(18.dp, io.github.suqi8.coui.kmp.squircle.SquircleDefaults.Weight))
            .background(stripFill)
            .testTag("open_personal_roaming")
            .clickable(
                role = androidx.compose.ui.semantics.Role.Button,
                interactionSource = interaction,
                indication = androidx.compose.foundation.LocalIndication.current,
                onClick = onOpen,
            )
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            Modifier
                .size(36.dp)
                .clip(io.github.suqi8.coui.kmp.squircle.SquircleShape(11.dp, io.github.suqi8.coui.kmp.squircle.SquircleDefaults.Weight))
                .background(badgeFill),
            contentAlignment = Alignment.Center,
        ) {
            Icon(MusicIcons.Headphones, null, Modifier.size(20.dp), tint = ink)
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(MusicTypographySpacing.InnerGapTight)) {
            Text(
                if (guessYouLike) "猜你喜欢" else "私人漫游",
                style = MusicTheme.typography.trackTitle,
                color = colors.labelPrimary,
                maxLines = 1,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
            )
            Text(
                if (guessYouLike) "推荐歌曲" else "按你的喜好，连续听点好音乐",
                style = MusicTheme.typography.trackSubtitle,
                color = colors.labelSecondaryVariant,
                maxLines = 1,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
            )
        }
        Box(
            Modifier
                .size(32.dp)
                .clip(androidx.compose.foundation.shape.CircleShape)
                .background(badgeFill)
                .semantics { contentDescription = if (guessYouLike) "播放推荐歌曲" else "打开私人漫游" },
            contentAlignment = Alignment.Center,
        ) {
            Icon(MusicIcons.Play, null, Modifier.size(16.dp), tint = ink)
        }
    }
}


@Composable internal fun RecommendationPager(
    tracks: List<Song>, contentWidth: androidx.compose.ui.unit.Dp, horizontalPad: androidx.compose.ui.unit.Dp,
    vm: LibraryViewModel, play: (List<Song>, Int) -> Unit, navigate: (String) -> Unit, prefix: String = "",
) {
    val pager = rememberPagerState { (tracks.size + 2) / 3 }
    val width = ((contentWidth - horizontalPad * 2) * .85f).coerceAtMost(388.dp)
    HorizontalPager(pager, Modifier.fillMaxWidth().testTag("${prefix}for_you_pager"),
        pageSize = PageSize.Fixed(width), pageSpacing = 14.dp,
        verticalAlignment = Alignment.Top) { page ->
        Column(Modifier.fillMaxWidth().heightIn(min = 180.dp)) {
            repeat(3) { offset ->
                val index = page * 3 + offset
                val song = tracks.getOrNull(index) ?: return@repeat
                if (offset > 0) Box(Modifier.padding(start = 60.dp).fillMaxWidth()
                    .height(.5.dp).background(COUITheme.colorScheme.labelPrimary.copy(alpha = .10f)))
                Box(Modifier.testTag("${prefix}home_recommendation_${song.id}")) {
                    SongRow(SongRowUi(song, subtitle = song.artists.ifBlank { song.album }, compact = true),
                        { play(tracks, index) }, { vm.container.playerController.add(song, true) },
                        { vm.container.playerController.add(song) }) {
                        LibrarySongActions(vm, song, navigate)
                    }
                }
            }
        }
    }
}
