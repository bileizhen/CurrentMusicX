package io.github.currencortex.music.feature.search

import io.github.currencortex.music.data.bilibili.biliCreatorRoute
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.*
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.distinctUntilChanged
import io.github.currencortex.music.core.media.PlayerController
import io.github.currencortex.music.data.song.Song
import io.github.currencortex.music.data.settings.MusicPlatform
import io.github.currencortex.music.feature.qqmusic.qqRoute
import io.github.currencortex.music.ui.component.*
import io.github.currencortex.music.ui.component.nativeui.*
import io.github.suqi8.coui.kmp.basic.Icon
import io.github.suqi8.coui.kmp.basic.Text
import io.github.suqi8.coui.kmp.theme.COUITheme

@Composable internal fun SearchScreen(vm: SearchViewModel, player: PlayerController,
    actions: (@Composable (Song) -> Unit)? = null, roomName: String? = null, onBack: (() -> Unit)? = null,
    navigate: (String) -> Unit = {}, sheet: SearchSheetState? = null, autoFocus: Boolean = false, onFocused: () -> Unit = {},
    recommendations: List<Song> = emptyList(), recent: List<Song> = emptyList(),
    quickActions: (@Composable (Song, Boolean, () -> Unit) -> Unit)? = null,
    onQueuedNext: (Song, Rect) -> Unit = { _, _ -> }, onResults: (List<Song>) -> Unit = {},
    onPlayAll: ((List<Song>) -> Unit)? = null,
    qqMusic: Boolean = false,
    kugouMusic: Boolean = false,
    qishuiMusic: Boolean = false,
    bilibiliMusic: Boolean = false,
    onPlay: (Song) -> Unit) {
    val state by vm.state.collectAsStateWithLifecycle()
    val platform by vm.platform.collectAsStateWithLifecycle()
    val ownerRevision by vm.ownerRevision.collectAsStateWithLifecycle()
    val suggestions by vm.suggestions.collectAsStateWithLifecycle()
    val history by vm.history.collectAsStateWithLifecycle()
    val landing by vm.landing.collectAsStateWithLifecycle()
    val charts by vm.charts.collectAsStateWithLifecycle()
    val playing by remember(player) { player.state.map { it.song?.id to it.playing }.distinctUntilChanged() }
        .collectAsStateWithLifecycle(initialValue = null to false)
    val focus = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    val requester = remember { FocusRequester() }
    val bottomInset = LocalMusicBottomInset.current
    DisposableEffect(roomName != null) {
        vm.setNeteaseRoomMode(roomName != null)
        onDispose { if (roomName != null) vm.setNeteaseRoomMode(false) }
    }
    val categories = searchCategoriesFor(platform, roomName != null)
    val category = state.category.takeIf { it in categories } ?: categories.first()
    val page = state.pages[category] ?: SearchCategoryPage()
    val lyricScroll = rememberLazyListState()
    val songScroll = rememberLazyListState()
    val artistScroll = rememberLazyListState()
    val albumScroll = rememberLazyListState()
    val playlistScroll = rememberLazyListState()
    val scroll = when (category) {
        SearchCategory.LYRIC -> lyricScroll
        SearchCategory.SONG -> songScroll
        SearchCategory.ARTIST -> artistScroll
        SearchCategory.ALBUM -> albumScroll
        SearchCategory.PLAYLIST -> playlistScroll
    }
    var inputFocused by remember { mutableStateOf(false) }
    var target by remember { mutableStateOf<Rect?>(null) }
    LaunchedEffect(roomName != null, ownerRevision, qqMusic, kugouMusic, qishuiMusic, bilibiliMusic) {
        if (state.category !in categories) vm.select(categories.first())
        // The app's platform flag can update before the ViewModel has cleared the previous
        // owner's results. Wait for the matching owner revision before starting landing work.
        val expectedPlatform = when {
            kugouMusic -> MusicPlatform.KUGOU
            qqMusic -> MusicPlatform.QQ_MUSIC
            qishuiMusic -> MusicPlatform.QISHUI
            bilibiliMusic -> MusicPlatform.BILIBILI
            else -> MusicPlatform.NETEASE
        }
        if (roomName == null && expectedPlatform == platform) vm.loadLanding()
    }
    LaunchedEffect(autoFocus) {
        if (autoFocus) { withFrameNanos { }; requester.requestFocus(); keyboard?.show(); onFocused() }
    }
    LaunchedEffect(state.submitted) { lyricScroll.scrollToItem(0); songScroll.scrollToItem(0); artistScroll.scrollToItem(0); albumScroll.scrollToItem(0); playlistScroll.scrollToItem(0) }
    val categoryTabs = remember(categories, platform) { categories.map { it.route to it.labelFor(platform) } }
    val categoryStrip: @Composable () -> Unit = {
        MusicCategoryTabs(categoryTabs, category.route,
            { key -> focus.clearFocus(); keyboard?.hide(); vm.select(SearchCategory.entries.first { it.route == key }) },
            "search_category", Modifier.padding(vertical = 4.dp))
    }
    // Visible song and lyric rows request their own covers at the same size.
    if (category != SearchCategory.SONG && category != SearchCategory.LYRIC)
        PreloadMusicCovers(remember(page.entries) { page.entries.take(8).map { it.cover }.distinct() })
    LaunchedEffect(page.songs) { if (page.songs.isNotEmpty()) onResults(page.songs) }
    fun submit(keyword: String = state.query) { focus.clearFocus(); keyboard?.hide(); vm.search(keyword) }
    fun back() { focus.clearFocus(); keyboard?.hide(); onBack?.invoke() }
    val colors = COUITheme.colorScheme
    val showSuggestions = inputFocused && state.query.isNotBlank() && state.query.trim() != state.submitted && suggestions.query == state.query.trim()
    var headerHeight by remember { mutableIntStateOf(0) }
    val density = LocalDensity.current
    val status = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val toolbarHeight = with(density) { if (headerHeight > 0) headerHeight.toDp() - status else 72.dp }
    SettingsUiScope {
    Box(Modifier.fillMaxSize()) {
    BoxWithConstraints(Modifier.widthIn(max = 840.dp).fillMaxSize().align(Alignment.TopCenter)) {
        val height = with(density) { maxHeight.toPx() }
        SettingsScrollLayout(Modifier.fillMaxSize().then(if (sheet != null) Modifier.imePadding() else Modifier),
            toolbarHeight = toolbarHeight, topBar = {
            Column(Modifier.fillMaxWidth().onSizeChanged { headerHeight = it.height }.statusBarsPadding().testTag("search_toolbar")) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                if (onBack != null && sheet == null) {
                    GlassIconButton(::back, "返回", Modifier.testTag(if (roomName != null) "room_search_back" else "search_back")) {
                        Icon(MusicIcons.Back, null)
                    }
                    Spacer(Modifier.width(12.dp))
                }
                Box(Modifier.weight(1f).height(48.dp).onGloballyPositioned { target = it.boundsInRoot() }) {
                    MusicSearchBar(state.query, { if (state.query.isBlank()) { requester.requestFocus(); keyboard?.show() } else submit() },
                        Modifier.fillMaxSize().graphicsLayer {
                            val source = sheet?.source; val end = target; val p = sheet?.progress ?: 1f
                            if (source != null && end != null && end.width > 0 && end.height > 0) {
                                translationX = (source.left - end.left) * (1f - p)
                                translationY = (source.top - end.top) * (1f - p)
                            }
                        }.testTag("search_header_field"), onInput = vm::input, requester = requester,
                        placeholder = if (bilibiliMusic) "搜索视频、UP 主或 BV 号" else "搜索歌曲、歌手或歌词",
                        onInputFocus = { inputFocused = it }, onCancel = ::back)
                }
            }

            }
        }) { topInset ->
            Box(Modifier.fillMaxSize()) {
            if (!showSuggestions) SpringLazyColumn(Modifier.fillMaxSize().testTag("search_screen").graphicsLayer {
                val p = sheet?.progress ?: 1f
                translationY = height * (1f - p); alpha = (p / .65f).coerceIn(0f, 1f)
            }, state = scroll, contentPadding = PaddingValues(start = 16.dp, top = topInset + 8.dp, end = 16.dp, bottom = 32.dp + bottomInset),
                verticalArrangement = Arrangement.spacedBy(if (state.searched) 2.dp else 16.dp)) {
                item(key = "search_categories") {
                    categoryStrip()
                }
                if (roomName != null) item { Text("$roomName · 点击歌曲提交点歌", fontSize = 13.sp) }
                if (!state.searched) item {
                    SearchLandingContent(history, landing, charts, recommendations, recent,
                        onSearch = ::submit, onClearHistory = { vm.clearHistory() }, onDeleteHistory = { vm.deleteHistory(it) },
                        onRetryHot = { vm.loadLanding(true) }, onRetryCharts = { vm.loadCharts(true) },
                        onLoadChart = { id, retry -> vm.loadChart(id, retry) },
                        roomSearch = roomName != null)
                }
        page.error?.let { error -> item {
            Text(error)
            MusicTextAction("重试", vm::retry, Modifier.testTag("search_retry"), enabled = !page.loading)
        } }
        if (page.loading && page.count == 0) item { LoadingSongList(4, searchActions = quickActions != null) }
        if (state.searched && page.loaded) item {
            val count = when (category) {
                SearchCategory.SONG -> "${page.total} 首歌曲"
                SearchCategory.LYRIC -> "${page.total} 首歌词匹配歌曲"
                SearchCategory.ARTIST -> "${page.total} 位${category.labelFor(platform)}"
                SearchCategory.ALBUM -> "${page.total} 张专辑"
                SearchCategory.PLAYLIST -> "${page.total} 个歌单"
            }
            if (roomName == null && page.songs.isNotEmpty() && onPlayAll != null)
                SearchResultsToolbar(page.songs.size, page.total, { onPlayAll(page.songs) }, { page.songs.forEach { player.add(it) } })
            else Text("找到 $count", Modifier.padding(vertical = 12.dp), fontSize = 13.sp, color = colors.labelPrimary.copy(alpha = .45f))
        }
        if (state.searched && page.loaded && !page.loading && page.error == null && page.count == 0) item {
            Text("没有找到${category.labelFor(platform)}，试试其他关键词", fontSize = 14.sp,
                color = COUITheme.colorScheme.labelPrimary.copy(alpha = .6f))
        }
        itemsIndexed(page.entries, key = { _, entry -> "${category.route}-${entry.stableId}" },
            contentType = { _, _ -> "catalog" }) { _, entry ->
            val entryId = entry.stableId
            val hasEntryId = entry.remoteId.isNotBlank() || entry.id > 0
            Row(Modifier.fillMaxWidth().clickable(enabled = hasEntryId, role = Role.Button) {
                if (platform == MusicPlatform.BILIBILI) navigate("bili/creator/$entryId")
                else if (platform == MusicPlatform.KUGOU) navigate("kugou/${category.route}/$entryId")
                else if (platform == MusicPlatform.QQ_MUSIC) navigate(qqRoute(category.route, entryId))
                else if (platform == MusicPlatform.QISHUI) navigate(
                    "qishui/playlist/${java.net.URLEncoder.encode(entryId, Charsets.UTF_8.name())}")
                else navigate("lib/${if (category == SearchCategory.PLAYLIST) "ncmplaylist" else category.route}/$entryId")
            }.padding(vertical = 8.dp).testTag("search_${category.route}_$entryId"),
                verticalAlignment = Alignment.CenterVertically) {
                MusicCover(entry.cover, Modifier.size(52.dp), 160, cornerRadius = if (category == SearchCategory.ARTIST) 26.dp else 14.dp)
                Column(Modifier.weight(1f).padding(horizontal = 14.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    Text(searchMatchText(entry.name, state.submitted, colors.primary), fontSize = 16.sp, fontWeight = FontWeight.Medium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(entry.subtitle.ifBlank { when (category) {
                        SearchCategory.ARTIST -> category.labelFor(platform)
                        SearchCategory.PLAYLIST -> when (platform) {
                            MusicPlatform.KUGOU -> "酷狗歌单"
                            MusicPlatform.QQ_MUSIC -> "QQ 音乐歌单"
                            MusicPlatform.QISHUI -> "汽水歌单"
                            else -> "网易云歌单"
                        }
                        else -> "专辑"
                    } }, fontSize = 12.sp,
                        color = COUITheme.colorScheme.labelPrimary.copy(alpha = .6f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Text("›", fontSize = 22.sp, color = COUITheme.colorScheme.labelPrimary.copy(alpha = .35f))
            }
        }
        itemsIndexed(page.songs, key = { _, song -> song.id }, contentType = { _, _ -> category }) { _, song ->
            Column(Modifier.testTag("search_song_${song.id}")) {
                SearchResultSongRow(song, state.submitted, playing.first == song.id && playing.second,
                    onPlay = { onPlay(song) },
                    onCreator = if (bilibiliMusic) ({ navigate(song.biliCreatorRoute()) }) else null,
                    onNext = { from -> if (player.add(song, next = true)) onQueuedNext(song, from) },
                    onQueue = { player.add(song) },
                    lyric = page.matchedLyrics[song.id].takeIf { category == SearchCategory.LYRIC },
                    quickActions = quickActions?.let { actions -> { playNext -> actions(song, category != SearchCategory.LYRIC, playNext) } },
                    extraActions = { actions?.invoke(song) },
                    compactActions = category == SearchCategory.LYRIC, retryLyric = { vm.retryLyricContext(song.id) })
            }
        }
        if (page.loading && page.count > 0) item { LoadingSongList(2, searchActions = quickActions != null) }
        if (page.more && page.error == null) item {
            MusicTextAction("加载更多", { vm.search(more = true) }, Modifier.fillMaxWidth().testTag("search_load_more"), enabled = !page.loading)
        }
            }
                if (showSuggestions) SearchSuggestionsContent(state.query.trim(), suggestions, ::submit,
                    Modifier.fillMaxSize().padding(top = topInset).background(colors.background).graphicsLayer {
                        val p = sheet?.progress ?: 1f
                        translationY = height * (1f - p); alpha = (p / .65f).coerceIn(0f, 1f)
                    }, header = categoryStrip)

            }
        }
    }
    }
    }
}
