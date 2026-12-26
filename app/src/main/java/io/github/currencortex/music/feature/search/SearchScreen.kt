package io.github.currencortex.music.feature.search

import android.content.Context
import android.content.ContextWrapper
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import io.github.currencortex.music.CurrentMusicApplication
import io.github.currencortex.music.core.media.PlayerMode
import io.github.currencortex.music.data.bilibili.biliCreatorRoute
import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.platform.*
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.currentStateAsState
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.distinctUntilChanged
import io.github.currencortex.music.core.media.PlayerController
import io.github.currencortex.music.data.song.Song
import io.github.currencortex.music.data.settings.MusicPlatform
import io.github.currencortex.music.feature.library.LibraryViewModel
import io.github.currencortex.music.feature.library.SongMultiSelectHost
import io.github.currencortex.music.feature.library.resolveMultiSelectQueueCapabilities
import io.github.currencortex.music.feature.qqmusic.qqRoute
import io.github.currencortex.music.ui.component.*
import io.github.currencortex.music.ui.component.nativeui.*
import io.github.currencortex.music.ui.theme.MusicTextFormat
import io.github.currencortex.music.ui.theme.MusicTheme
import io.github.currencortex.music.ui.theme.MusicTypographySpacing
import io.github.currencortex.music.ui.util.viewModelFactory
import io.github.suqi8.coui.kmp.basic.Icon
import io.github.suqi8.coui.kmp.basic.Text
import io.github.suqi8.coui.kmp.icon.COUIIcons
import io.github.suqi8.coui.kmp.icon.extended.SelectAll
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
    val context = LocalContext.current
    val appContainer = remember(context) {
        runCatching { (context.applicationContext as? CurrentMusicApplication)?.container }.getOrNull()
    }
    val viewModelStoreOwner = remember(context) { context.findViewModelStoreOwner() }
        ?: LocalViewModelStoreOwner.current
    val libraryVm: LibraryViewModel? = if (appContainer != null && viewModelStoreOwner != null) {
        viewModel<LibraryViewModel>(
            viewModelStoreOwner = viewModelStoreOwner,
            factory = viewModelFactory { LibraryViewModel(appContainer) },
        )
    } else null
    val isRoom = roomName != null
    DisposableEffect(isRoom) {
        vm.setNeteaseRoomMode(isRoom)
        onDispose { if (isRoom) vm.setNeteaseRoomMode(false) }
    }
    val categories = searchCategoriesFor(platform, isRoom)
    val category = state.category.takeIf { it in categories } ?: categories.first()
    val page = state.pages[category] ?: SearchCategoryPage()
    val activePlatform = when {
        isRoom -> MusicPlatform.NETEASE
        kugouMusic -> MusicPlatform.KUGOU
        qqMusic -> MusicPlatform.QQ_MUSIC
        qishuiMusic -> MusicPlatform.QISHUI
        bilibiliMusic -> MusicPlatform.BILIBILI
        else -> MusicPlatform.NETEASE
    }
    val visibleSongs = page.songs
    val rowKeys = remember(visibleSongs) { buildSongSelectionKeys(visibleSongs) }
    val selection = rememberMultiSelectState(isRoom, activePlatform, ownerRevision, category, state.submitted)
    val batch = if (libraryVm != null) libraryVm.batchFavorites.collectAsStateWithLifecycle().value else null
    val selectionBusy = selection.busy || batch?.running == true
    val parentPageActive = LocalMusicPageActive.current
    val lifecycleState by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    val searchPageActive = if (sheet != null) {
        sheet.isOpen && lifecycleState.isAtLeast(Lifecycle.State.RESUMED)
    } else {
        parentPageActive
    }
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
    val targetBounds = remember { object { var rect: Rect? = null } }
    var bodyReady by remember(sheet != null) { mutableStateOf(sheet == null) }
    LaunchedEffect(rowKeys) {
        selection.retain(rowKeys.toSet())
    }
    LaunchedEffect(visibleSongs.isEmpty(), selectionBusy) {
        if (visibleSongs.isEmpty() && selection.active && !selectionBusy) selection.exit()
    }
    LaunchedEffect(sheet?.isOpen) {
        if (sheet != null && !sheet.isOpen && selection.active) selection.exit()
    }
    LaunchedEffect(selection.active) {
        if (selection.active) {
            focus.clearFocus()
            keyboard?.hide()
            inputFocused = false
        }
    }
    BackHandler(enabled = selection.active && searchPageActive) {
        if (!selectionBusy) selection.exit()
    }
    LaunchedEffect(sheet) {
        if (sheet != null && !bodyReady) {
            // Mount the search bar first so frame 0 stays light; compose landing cards once flight begins.
            withFrameNanos { }
            bodyReady = true
        }
    }
    LaunchedEffect(isRoom, ownerRevision, qqMusic, kugouMusic, qishuiMusic, bilibiliMusic) {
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
        if (!isRoom && expectedPlatform == platform) vm.loadLanding()
    }
    LaunchedEffect(autoFocus, sheet) {
        if (autoFocus && !selection.active) {
            if (sheet != null) {
                // Wait until the search bar is nearly settled at the top before launching IMM / soft
                // keyboard so IME window creation never stalls the search bar's upward flight.
                snapshotFlow { !sheet.isOpen || sheet.progress >= 0.78f }.first { it }
                if (!sheet.isOpen || selection.active) {
                    onFocused()
                    return@LaunchedEffect
                }
            } else {
                withFrameNanos { }
            }
            requester.requestFocus()
            keyboard?.show()
            onFocused()
        }
    }
    LaunchedEffect(state.submitted) { lyricScroll.scrollToItem(0); songScroll.scrollToItem(0); artistScroll.scrollToItem(0); albumScroll.scrollToItem(0); playlistScroll.scrollToItem(0) }
    fun enterMultiSelect(initialKey: String? = null) {
        if (selectionBusy || visibleSongs.isEmpty()) return
        focus.clearFocus()
        keyboard?.hide()
        inputFocused = false
        libraryVm?.clearBatchFavoriteResult()
        selection.enter(initialKey)
    }
    val categoryTabs = remember(categories, platform) { categories.map { it.route to it.labelFor(platform) } }
    val categoryStrip: @Composable () -> Unit = {
        MusicCategoryTabs(categoryTabs, category.route,
            { key ->
                if (!selectionBusy) {
                    focus.clearFocus(); keyboard?.hide()
                    vm.select(SearchCategory.entries.first { it.route == key })
                }
            },
            "search_category", Modifier.padding(vertical = 4.dp))
    }
    // Visible song and lyric rows request their own covers at the same size.
    if (category != SearchCategory.SONG && category != SearchCategory.LYRIC)
        PreloadMusicCovers(remember(page.entries) { page.entries.take(8).map { it.cover }.distinct() })
    LaunchedEffect(page.songs) { if (page.songs.isNotEmpty()) onResults(page.songs) }
    fun submit(keyword: String = state.query) { focus.clearFocus(); keyboard?.hide(); vm.search(keyword) }
    fun back() {
        if (selection.active) {
            if (!selectionBusy) selection.exit()
            return
        }
        focus.clearFocus()
        keyboard?.hide()
        onBack?.invoke()
    }
    val playSelected: (List<Song>, Int) -> Unit = { selectedSongs, index ->
        if (selectedSongs.isNotEmpty()) {
            val ordered = if (index in selectedSongs.indices && index > 0) {
                selectedSongs.drop(index) + selectedSongs.take(index)
            } else selectedSongs
            if (onPlayAll != null) onPlayAll(ordered)
            else if (ordered.size == 1) onPlay(ordered.first())
            else player.playList(ordered, 0)
        }
    }
    val colors = COUITheme.colorScheme
    val showSuggestions = !selection.active && inputFocused && state.query.isNotBlank() && state.query.trim() != state.submitted && suggestions.query == state.query.trim()
    val searchPlaceholder = when (activePlatform) {
        MusicPlatform.QQ_MUSIC -> "搜索 QQ 音乐歌曲、歌手、专辑、歌单"
        MusicPlatform.KUGOU -> "搜索酷狗音乐歌曲、歌手、专辑、歌单"
        MusicPlatform.QISHUI -> "搜索汽水音乐歌曲、歌单"
        MusicPlatform.BILIBILI -> "搜索视频、UP 主或 BV 号"
        MusicPlatform.NETEASE -> "搜索歌曲、歌手或歌词"
    }
    val searchLeading: (@Composable () -> Unit)? = if (sheet != null && roomName == null) {
        {
            // Match the Home search bar's 48dp platform icon slot pixel-for-pixel so opening and
            // closing the search sheet never snaps the leading icon or shifts the placeholder text.
            Box(
                Modifier
                    .size(48.dp)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        role = Role.Button,
                    ) {
                        if (state.query.isBlank()) {
                            requester.requestFocus()
                            keyboard?.show()
                        } else {
                            submit()
                        }
                    }
                    .testTag("submit_search")
                    .semantics { contentDescription = "搜索" },
                contentAlignment = Alignment.Center,
            ) {
                Image(
                    painter = painterResource(platformIcon(activePlatform)),
                    contentDescription = null,
                    modifier = Modifier.size(32.dp).clip(CircleShape),
                )
            }
        }
    } else null
    val windowLayout = LocalMusicWindowLayout.current
    val sheetExpansion: (() -> Float)? = remember(sheet) { sheet?.let { { it.progress } } }
    val imeInsets = WindowInsets.ime
    val frozenImeBottomPx = remember { mutableIntStateOf(0) }
    val bodyMotionModifier = Modifier.graphicsLayer {
        val p = sheet?.progress ?: 1f
        if (sheet != null) {
            val opening = sheet.isOpen
            translationY = (if (opening) 52.dp else 32.dp).toPx() * (1f - p)
            // Stagger body fade against SearchSheetHost's background alpha so Home and Search
            // content never double-expose on top of each other mid-transition.
            alpha = if (opening) {
                ((p - 0.38f) / 0.54f).coerceIn(0f, 1f)
            } else {
                ((p - 0.55f) / 0.45f).coerceIn(0f, 1f)
            }
        }
    }
    val multiSelectClearance = if (selection.active) MultiSelectBottomBarClearance else 0.dp
    val screenBody: @Composable () -> Unit = {
    Box(Modifier.fillMaxSize()) {
    BoxWithConstraints(Modifier.widthIn(max = windowLayout.contentMaxWidth).fillMaxSize().align(Alignment.TopCenter)) {
        val entryColumns = when {
            maxWidth >= 1060.dp -> 3
            maxWidth >= 680.dp -> 2
            else -> 1
        }
        val songColumns = if (category == SearchCategory.SONG && maxWidth >= 1000.dp) 2 else 1
        val entryRows = remember(page.entries, entryColumns) { page.entries.chunked(entryColumns) }
        val songRows = remember(page.songs, songColumns) { page.songs.chunked(songColumns) }
        val horizontalPad = if (maxWidth >= 820.dp) 20.dp else 16.dp
        SettingsScrollLayout(
            modifier = Modifier.fillMaxSize(),
            toolbarHeight = 72.dp,
            drawBackground = sheet == null,
            enableGlowBackdrop = sheet == null,
            headerScrimAlpha = { sheet?.progress ?: 1f },
            topBar = {
                Crossfade(
                    targetState = selection.active,
                    animationSpec = tween(200),
                    label = "search_top_bar_selection",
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
                        Column(Modifier.fillMaxWidth().statusBarsPadding().testTag("search_toolbar")) {
                            Row(Modifier.fillMaxWidth().padding(horizontal = horizontalPad, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                                if (onBack != null && sheet == null) {
                                    GlassIconButton(::back, "返回", Modifier.testTag(if (roomName != null) "room_search_back" else "search_back")) {
                                        Icon(MusicIcons.Back, null)
                                    }
                                    Spacer(Modifier.width(12.dp))
                                }
                                Box(Modifier.weight(1f).height(48.dp).onPlaced { targetBounds.rect = it.boundsInRoot() }) {
                                    MusicSearchBar(state.query, { if (state.query.isBlank()) { requester.requestFocus(); keyboard?.show() } else submit() },
                                        Modifier.fillMaxSize().graphicsLayer {
                                            val source = sheet?.source
                                            val end = targetBounds.rect
                                            val p = sheet?.progress ?: 1f
                                            if (source != null) {
                                                if (end != null && end.width > 0f && end.height > 0f) {
                                                    translationX = (source.left - end.left) * (1f - p)
                                                    translationY = (source.top - end.top) * (1f - p)
                                                } else if (p < 0.05f) {
                                                    alpha = 0f
                                                }
                                            }
                                        }.testTag("search_header_field"), onInput = vm::input, requester = requester,
                                        placeholder = searchPlaceholder,
                                        onInputFocus = { inputFocused = it }, onCancel = ::back,
                                        leadingContent = searchLeading,
                                        expansionOverride = sheetExpansion)
                                }
                            }
                        }
                    }
                }
            }) { topInset ->
            Box(
                Modifier
                    .fillMaxSize()
                    .then(
                        if (sheet != null) {
                            // Apply live IME inset in layout phase while open, and freeze it while
                            // closing so keyboard dismissal never re-measures the fading list.
                            Modifier.layout { measurable, constraints ->
                                val imePx = if (sheet.isOpen) {
                                    val bottom = imeInsets.getBottom(this)
                                    frozenImeBottomPx.intValue = bottom
                                    bottom
                                } else {
                                    frozenImeBottomPx.intValue
                                }
                                val height = (constraints.maxHeight - imePx).coerceAtLeast(0)
                                val placeable = measurable.measure(constraints.copy(minHeight = height, maxHeight = height))
                                layout(constraints.maxWidth, constraints.maxHeight) {
                                    placeable.place(0, 0)
                                }
                            }
                        } else Modifier,
                    ),
            ) {
            if (bodyReady && !showSuggestions) SpringLazyColumn(Modifier.fillMaxSize().testTag("search_screen").then(bodyMotionModifier),
                state = scroll, contentPadding = PaddingValues(start = horizontalPad, top = topInset + 8.dp, end = horizontalPad, bottom = 32.dp + bottomInset + multiSelectClearance),
                verticalArrangement = Arrangement.spacedBy(if (state.searched) 6.dp else 16.dp)) {
                item(key = "search_categories") {
                    categoryStrip()
                }
                if (roomName != null) item {
                    Text(
                        MusicTextFormat.joinMetadata(roomName, if (selection.active) "选择歌曲批量点歌" else "点击歌曲提交点歌"),
                        style = MusicTheme.typography.bodyCompact,
                        color = colors.labelSecondaryVariant,
                    )
                }
                if (!state.searched) item {
                    SearchLandingContent(history, landing, charts, recommendations, recent,
                        onSearch = ::submit, onClearHistory = { vm.clearHistory() }, onDeleteHistory = { vm.deleteHistory(it) },
                        onRetryHot = { vm.loadLanding(true) }, onRetryCharts = { vm.loadCharts(true) },
                        onLoadChart = { id, retry -> vm.loadChart(id, retry) },
                        roomSearch = roomName != null)
                }
        page.error?.let { error -> item {
            Text(error, style = MusicTheme.typography.bodySecondary, color = colors.labelSecondaryVariant)
            MusicTextAction("重试", vm::retry, Modifier.testTag("search_retry"), enabled = !page.loading)
        } }
        if (page.loading && page.count == 0) item { LoadingSongList(4, searchActions = quickActions != null) }
        if (state.searched && page.loaded) item(key = "search_results_header") {
            val count = when (category) {
                SearchCategory.SONG -> MusicTextFormat.valueWithUnit(page.total, "首歌曲")
                SearchCategory.LYRIC -> MusicTextFormat.valueWithUnit(page.total, "首歌词匹配歌曲")
                SearchCategory.ARTIST -> MusicTextFormat.valueWithUnit(page.total, "位${category.labelFor(platform)}")
                SearchCategory.ALBUM -> MusicTextFormat.valueWithUnit(page.total, "张专辑")
                SearchCategory.PLAYLIST -> MusicTextFormat.valueWithUnit(page.total, "个歌单")
            }
            if (roomName == null && page.songs.isNotEmpty() && onPlayAll != null) {
                AnimatedVisibility(
                    visible = !selection.active,
                    enter = expandVertically(tween(180)) + fadeIn(tween(160)),
                    exit = shrinkVertically(tween(160)) + fadeOut(tween(120)),
                ) {
                    SearchResultsToolbar(
                        count = page.songs.size,
                        total = page.total,
                        onPlayAll = { onPlayAll(page.songs) },
                        onQueueAll = { player.addAll(page.songs) },
                        onMultiSelect = { enterMultiSelect() },
                    )
                }
            } else if (page.songs.isNotEmpty()) {
                AnimatedVisibility(
                    visible = !selection.active,
                    enter = expandVertically(tween(180)) + fadeIn(tween(160)),
                    exit = shrinkVertically(tween(160)) + fadeOut(tween(120)),
                ) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            "找到 $count",
                            Modifier.weight(1f).padding(vertical = 12.dp),
                            style = MusicTheme.typography.numericCounter,
                            color = colors.labelSecondaryVariant,
                        )
                        GlassIconButton(
                            onClick = { enterMultiSelect() },
                            description = "多选",
                            modifier = Modifier.testTag("search_multi_select"),
                        ) {
                            Icon(
                                COUIIcons.SelectAll,
                                null,
                                Modifier.size(21.dp),
                                tint = colors.labelSecondaryVariant,
                            )
                        }
                    }
                }
            } else {
                Text("找到 $count", Modifier.padding(vertical = 12.dp), style = MusicTheme.typography.numericCounter, color = colors.labelSecondaryVariant)
            }
        }
        if (state.searched && page.loaded && !page.loading && page.error == null && page.count == 0) item {
            Text("没有找到${category.labelFor(platform)}，试试其他关键词", style = MusicTheme.typography.bodySecondary,
                color = colors.labelSecondaryVariant)
        }
        val renderCatalogEntry: @Composable (io.github.currencortex.music.data.library.CatalogEntry, Modifier) -> Unit = { entry, mod ->
            val entryId = entry.stableId
            val hasEntryId = entry.remoteId.isNotBlank() || entry.id > 0
            Row(mod.clickable(enabled = hasEntryId, role = Role.Button) {
                if (platform == MusicPlatform.BILIBILI) navigate("bili/creator/$entryId")
                else if (platform == MusicPlatform.KUGOU) navigate("kugou/${category.route}/$entryId")
                else if (platform == MusicPlatform.QQ_MUSIC) navigate(qqRoute(category.route, entryId))
                else if (platform == MusicPlatform.QISHUI) navigate(
                    "qishui/playlist/${java.net.URLEncoder.encode(entryId, Charsets.UTF_8.name())}")
                else navigate("lib/${if (category == SearchCategory.PLAYLIST) "ncmplaylist" else category.route}/$entryId")
            }.padding(horizontal = if (entryColumns > 1) 12.dp else 0.dp, vertical = 10.dp).testTag("search_${category.route}_$entryId"),
                verticalAlignment = Alignment.CenterVertically) {
                MusicCover(entry.cover, Modifier.size(52.dp), 160, cornerRadius = if (category == SearchCategory.ARTIST) 26.dp else 14.dp)
                Column(Modifier.weight(1f).padding(horizontal = 14.dp), verticalArrangement = Arrangement.spacedBy(MusicTypographySpacing.InnerGapDefault)) {
                    Text(searchMatchText(entry.name, state.submitted, colors.primary), style = MusicTheme.typography.trackTitle, color = colors.labelPrimary, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(entry.subtitle.ifBlank { when (category) {
                        SearchCategory.ARTIST -> category.labelFor(platform)
                        SearchCategory.PLAYLIST -> when (platform) {
                            MusicPlatform.KUGOU -> "酷狗歌单"
                            MusicPlatform.QQ_MUSIC -> "QQ 音乐歌单"
                            MusicPlatform.QISHUI -> "汽水歌单"
                            else -> "网易云歌单"
                        }
                        else -> "专辑"
                    } }, style = MusicTheme.typography.trackSubtitle,
                        color = colors.labelSecondaryVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Text("›", style = COUITheme.textStyles.headlineM.copy(fontWeight = FontWeight.Normal), color = colors.labelTertiary)
            }
        }
        if (entryColumns > 1 && page.entries.isNotEmpty()) {
            itemsIndexed(entryRows, key = { _, row -> "${category.route}-row-${row.first().stableId}" },
                contentType = { _, _ -> "catalog_row" }) { _, row ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    row.forEach { entry ->
                        Box(Modifier.weight(1f).background(colors.cardBackground, androidx.compose.foundation.shape.RoundedCornerShape(18.dp))) {
                            renderCatalogEntry(entry, Modifier.fillMaxWidth())
                        }
                    }
                    repeat(entryColumns - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        } else {
            itemsIndexed(page.entries, key = { _, entry -> "${category.route}-${entry.stableId}" },
                contentType = { _, _ -> "catalog" }) { _, entry ->
                renderCatalogEntry(entry, Modifier.fillMaxWidth())
            }
        }
        val renderSongEntry: @Composable (Song, String, Boolean, Boolean, Dp, Modifier) -> Unit =
            { song, rowKey, prevChecked, nextChecked, innerCorner, mod ->
            Column(mod.testTag("search_song_${song.id}")) {
                SearchResultSongRow(
                    song = song,
                    query = state.submitted,
                    active = playing.first == song.id && playing.second,
                    onPlay = { onPlay(song) },
                    onCreator = if (bilibiliMusic) ({ navigate(song.biliCreatorRoute()) }) else null,
                    onNext = { from -> if (player.add(song, next = true)) onQueuedNext(song, from) },
                    onQueue = { player.add(song) },
                    lyric = page.matchedLyrics[song.id].takeIf { category == SearchCategory.LYRIC },
                    quickActions = quickActions?.let { actions -> { playNext -> actions(song, category != SearchCategory.LYRIC, playNext) } },
                    extraActions = { actions?.invoke(song) },
                    compactActions = category == SearchCategory.LYRIC,
                    retryLyric = { vm.retryLyricContext(song.id) },
                    selectionMode = selection.active,
                    selectionChecked = selection.isSelected(rowKey),
                    selectionPrevChecked = prevChecked,
                    selectionNextChecked = nextChecked,
                    selectionInnerCorner = innerCorner,
                    selectionEnabled = !selectionBusy,
                    onSelect = { selection.toggle(rowKey) },
                    onMultiSelect = { enterMultiSelect(rowKey) },
                )
            }
        }
        if (songColumns > 1 && page.songs.isNotEmpty()) {
            itemsIndexed(songRows, key = { _, row -> "song-row-${row.first().id}" }, contentType = { _, _ -> "song_row" }) { rowIndex, row ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    row.forEachIndexed { colIndex, song ->
                        val flatIndex = rowIndex * songColumns + colIndex
                        Box(Modifier.weight(1f).background(colors.cardBackground, androidx.compose.foundation.shape.RoundedCornerShape(18.dp))
                            .padding(horizontal = 8.dp, vertical = 2.dp)) {
                            renderSongEntry(song, rowKeys[flatIndex], false, false, 0.dp, Modifier.fillMaxWidth())
                        }
                    }
                    repeat(songColumns - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        } else {
            itemsIndexed(page.songs, key = { _, song -> song.id }, contentType = { _, _ -> category }) { index, song ->
                renderSongEntry(
                    song,
                    rowKeys[index],
                    rowKeys.getOrNull(index - 1)?.let(selection::isSelected) == true,
                    rowKeys.getOrNull(index + 1)?.let(selection::isSelected) == true,
                    4.dp,
                    Modifier.fillMaxWidth(),
                )
            }
        }
        if (page.loading && page.count > 0) item { LoadingSongList(2, searchActions = quickActions != null) }
        if (page.more && page.error == null) item {
            MusicTextAction("加载更多", { vm.search(more = true) }, Modifier.fillMaxWidth().testTag("search_load_more"), enabled = !page.loading && !selectionBusy)
        }
            }
                if (bodyReady && showSuggestions) SearchSuggestionsContent(state.query.trim(), suggestions, ::submit,
                    Modifier.fillMaxSize().padding(top = topInset).background(colors.background).then(bodyMotionModifier),
                    header = categoryStrip)

            }
        }
    }
    }
    }
    SettingsUiScope {
        CompositionLocalProvider(LocalMusicPageActive provides searchPageActive) {
            if (libraryVm != null) {
                SongMultiSelectHost(
                    selection = selection,
                    songs = visibleSongs,
                    rowKeys = rowKeys,
                    library = libraryVm,
                    play = playSelected,
                    modifier = Modifier.fillMaxSize(),
                    isLikesCollection = false,
                    canRemove = false,
                    allowLike = !isRoom,
                    allowAddToPlaylist = !isRoom,
                    allowDownload = !isRoom,
                    scrimColor = colors.background,
                    content = screenBody,
                )
            } else {
                val selectedSongs = remember(visibleSongs, rowKeys, selection.selectedKeys) {
                    selection.selectedSongs(visibleSongs, rowKeys)
                }
                val roomRequest = LocalRoomSongRequest.current
                val playerState by player.state.collectAsStateWithLifecycle()
                val inRoom = isRoom || playerState.mode == PlayerMode.ROOM || roomRequest != null
                val roomAttached = playerState.mode == PlayerMode.ROOM && player.external != null
                val roomSupportsNext = roomAttached && player.supportsEnqueueNext
                val queueCaps = remember(selectedSongs, inRoom, roomAttached, roomSupportsNext) {
                    resolveMultiSelectQueueCapabilities(
                        selectedSongs = selectedSongs,
                        inRoom = inRoom,
                        roomAttached = roomAttached,
                        roomSupportsNext = roomSupportsNext,
                    )
                }
                val fallbackActions = listOf(
                    MultiSelectAction(
                        id = "play",
                        label = "播放",
                        icon = MusicIcons.Play,
                        enabled = queueCaps.playEnabled,
                        onClick = {
                            if (!inRoom && selectedSongs.isNotEmpty()) {
                                playSelected(selectedSongs, 0)
                                selection.exit()
                            }
                        },
                    ),
                    MultiSelectAction(
                        id = "play_next",
                        label = "下一首",
                        icon = MusicIcons.NextTrack,
                        enabled = queueCaps.playNextEnabled,
                        onClick = {
                            if (queueCaps.playNextEnabled && player.addAll(selectedSongs, next = true)) {
                                selection.exit()
                            }
                        },
                    ),
                    MultiSelectAction(
                        id = "enqueue",
                        label = "加入队列",
                        icon = MusicIcons.List,
                        enabled = queueCaps.enqueueEnabled,
                        onClick = {
                            if (queueCaps.enqueueEnabled && player.addAll(selectedSongs, next = false)) {
                                selection.exit()
                            }
                        },
                    ),
                )
                MultiSelectChromeEffect(
                    active = selection.active,
                    onBack = { if (!selection.busy) selection.exit() },
                )
                MultiSelectContainer(
                    active = selection.active,
                    actions = fallbackActions,
                    modifier = Modifier.fillMaxSize(),
                    busy = selection.busy,
                    busyMessage = selection.busyMessage,
                    scrimColor = colors.background,
                    content = screenBody,
                )
            }
        }
    }
}

private fun Context.findViewModelStoreOwner(): ViewModelStoreOwner? {
    var current: Context? = this
    while (current != null) {
        if (current is ViewModelStoreOwner) return current
        current = (current as? ContextWrapper)?.baseContext
    }
    return null
}
