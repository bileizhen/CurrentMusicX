package io.github.currencortex.music.feature.style

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.currencortex.music.core.media.PlayerMode
import io.github.currencortex.music.core.media.PlaybackMode
import io.github.currencortex.music.data.song.Song
import io.github.currencortex.music.data.style.MusicStyle
import io.github.currencortex.music.feature.library.LibrarySongActions
import io.github.currencortex.music.feature.library.LibraryViewModel
import io.github.currencortex.music.feature.library.SongMultiSelectHost
import io.github.currencortex.music.ui.component.*
import io.github.currencortex.music.ui.component.nativeui.GlassIconButton
import io.github.currencortex.music.ui.theme.MusicTextFormat
import io.github.currencortex.music.ui.theme.MusicTheme
import io.github.currencortex.music.ui.theme.MusicTypographySpacing
import io.github.currencortex.music.ui.util.collectAsPageState
import io.github.suqi8.coui.kmp.basic.Icon
import io.github.suqi8.coui.kmp.basic.Text
import io.github.suqi8.coui.kmp.icon.COUIIcons
import io.github.suqi8.coui.kmp.icon.extended.SelectAll
import io.github.suqi8.coui.kmp.theme.COUITheme

/** Quiet actions use text and a press response, without another filled button surface. */
@Composable private fun StyleAction(label: String, onClick: () -> Unit, modifier: Modifier = Modifier,
    enabled: Boolean = true, active: Boolean = false) {
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed) .96f else 1f, tween(180), label = "style action")
    val colors = COUITheme.colorScheme
    Column(modifier.graphicsLayer { scaleX = scale; scaleY = scale }
        .semantics { selected = active }.clickable(source, indication = null, enabled = enabled, role = Role.Button, onClick = onClick)
        .heightIn(min = 48.dp).padding(horizontal = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        Text(label, style = MusicTheme.typography.actionLink,
            color = when {
                !enabled -> colors.labelPrimary.copy(alpha = .35f)
                active -> colors.primary
                else -> colors.labelSecondaryVariant
            })
        Spacer(Modifier.height(5.dp))
        Box(Modifier.width(14.dp).height(2.dp).background(if (active) colors.primary else androidx.compose.ui.graphics.Color.Transparent, RoundedCornerShape(1.dp)))
    }
}

@Composable private fun StyleCard(style: MusicStyle, cover: String?, modifier: Modifier, onClick: () -> Unit) {
    val tint = rememberStyleTint(cover.orEmpty())
    val surface = styleSurface(tint.value)
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed) .97f else 1f, tween(180), label = "style card")
    Box(modifier.height(112.dp).graphicsLayer { scaleX = scale; scaleY = scale }.clip(RoundedCornerShape(24.dp))
        .background(surface).clickable(source, indication = null, role = Role.Button, onClick = onClick)
        .testTag("style_category_${style.tagId}")) {
        StyleArtwork(cover.orEmpty(), Modifier.align(Alignment.CenterEnd).offset(x = 20.dp, y = 8.dp).size(94.dp)
            .graphicsLayer { rotationZ = 12f }.shadow(6.dp, RoundedCornerShape(18.dp)).clip(RoundedCornerShape(18.dp)), tint, 280, pending = cover == null)
        Box(Modifier.matchParentSize().background(Brush.horizontalGradient(listOf(surface, surface.copy(alpha = .94f), surface.copy(alpha = 0f)))))
        Column(Modifier.align(Alignment.CenterStart).padding(start = 16.dp, end = 54.dp), verticalArrangement = Arrangement.spacedBy(MusicTypographySpacing.InnerGapDefault)) {
            Text(style.tagName, style = MusicTheme.typography.cardPosterTitle, color = COUITheme.colorScheme.labelPrimary, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (style.enName.isNotBlank()) Text(style.enName, style = MusicTheme.typography.overline,
                color = COUITheme.colorScheme.labelSecondaryVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable fun MusicStyleCategories(state: StyleCatalogState, retry: () -> Unit, navigate: (String) -> Unit,
    loadCover: (Long) -> Unit, listHeader: Boolean = false,
    routeFor: (MusicStyle) -> String = { "lib/style/${it.tagId}" },
    title: String = "曲风分类", emptyText: String = "暂无曲风分类") {
    var expanded by rememberSaveable { mutableStateOf(false) }
    BoxWithConstraints(Modifier.fillMaxWidth().testTag("style_categories")) {
        val columns = when {
            maxWidth >= 1020.dp -> 4
            maxWidth >= 660.dp -> 3
            else -> 2
        }
        val previewLimit = columns * 3
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (listHeader) io.github.currencortex.music.ui.component.nativeui.SettingsListHeader(title) {
                if (state.styles.size > previewLimit) StyleAction(if (expanded) "收起" else "全部 ${state.styles.size}",
                    { expanded = !expanded }, Modifier.testTag("style_catalog_expand"))
            }
            else Row(Modifier.fillMaxWidth().padding(top = MusicTypographySpacing.InnerGapLoose), verticalAlignment = Alignment.CenterVertically) {
                Text(title, Modifier.weight(1f), style = MusicTheme.typography.sectionTitle, color = COUITheme.colorScheme.labelPrimary)
                if (state.styles.size > previewLimit) StyleAction(if (expanded) "收起" else "全部 ${state.styles.size}",
                    { expanded = !expanded }, Modifier.testTag("style_catalog_expand"))
            }
            if (state.loading && state.styles.isEmpty()) repeat(2) {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    repeat(columns) { MusicPlaceholder(Modifier.weight(1f).height(112.dp)) }
                }
            }
            (if (expanded) state.styles else state.styles.take(previewLimit)).chunked(columns).forEach { row ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    row.forEachIndexed { index, style -> key(style.tagId) {
                        val cover = state.covers[style.tagId]
                        LaunchedEffect(style.tagId, cover == null, state.loading) {
                            if (cover == null && !state.loading) loadCover(style.tagId)
                        }
                        StyleCard(style, cover, Modifier.weight(1f).elasticRootComponent(index)) { navigate(routeFor(style)) }
                    } }
                    repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
            state.error?.let {
                Text(it, style = MusicTheme.typography.bodyCompact, color = COUITheme.colorScheme.labelSecondaryVariant)
                StyleAction("重试曲风分类", retry, Modifier.testTag("style_catalog_retry"), enabled = !state.loading)
            }
            if (!state.loading && state.styles.isEmpty() && state.error == null) Text(emptyText, style = MusicTheme.typography.bodyCompact, color = COUITheme.colorScheme.labelSecondaryVariant)
        }
    }
}

@Composable private fun StyleHero(state: StyleDetailState) {
    val tint = rememberStyleTint(state.heroCover)
    val surface = styleSurface(tint.value)
    val english = state.description?.enName ?: state.style?.enName.orEmpty()
    Box(Modifier.fillMaxWidth().height(180.dp).clip(RoundedCornerShape(28.dp)).background(surface).testTag("style_hero")) {
        StyleArtwork(state.heroCover, Modifier.align(Alignment.CenterEnd).offset(x = 12.dp, y = 8.dp).size(160.dp)
            .graphicsLayer { rotationZ = -8f }.shadow(12.dp, RoundedCornerShape(24.dp)).clip(RoundedCornerShape(24.dp))
            .testTag("style_hero_cover"), tint, 560, pending = state.loading && state.heroCover.isBlank())
        Box(Modifier.matchParentSize().background(Brush.horizontalGradient(0f to surface, .4f to surface.copy(alpha = .94f),
            .72f to surface.copy(alpha = .15f), 1f to surface.copy(alpha = 0f))))
        Column(Modifier.align(Alignment.CenterStart).padding(start = 22.dp, end = 142.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(state.title, style = MusicTheme.typography.heroDisplay, color = COUITheme.colorScheme.labelPrimary, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (english.isNotBlank()) Text(english, style = MusicTheme.typography.bodySecondary, maxLines = 1, overflow = TextOverflow.Ellipsis,
                color = COUITheme.colorScheme.labelSecondaryVariant)
            if (state.total > 0) Text(MusicTextFormat.valueWithUnit(state.total, "首歌曲"), style = MusicTheme.typography.numericCounter,
                color = COUITheme.colorScheme.labelTertiary)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable private fun StyleSubcategories(styles: List<MusicStyle>, navigate: (String) -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        styles.forEach { style -> key(style.tagId) {
            StyleAction("${style.tagName} ›", { navigate("lib/style/${style.tagId}") }, Modifier.testTag("style_category_${style.tagId}"))
        } }
    }
}

@Composable fun MusicStyleScreen(vm: MusicStyleViewModel, library: LibraryViewModel, onBack: () -> Unit,
    navigate: (String) -> Unit, play: (List<Song>, Int) -> Unit) {
    val state by vm.state.collectAsPageState()
    val playback by vm.container.playerController.state.collectAsPageState()
    val batch by library.batchFavorites.collectAsPageState()
    val room = LocalRoomSongRequest.current
    var allChildren by rememberSaveable(vm.id) { mutableStateOf(false) }
    var fullDescription by rememberSaveable(vm.id) { mutableStateOf(false) }
    val children = state.style?.childrenTags.orEmpty()
    val colors = COUITheme.colorScheme
    val selection = rememberMultiSelectState(vm.id)
    val selectionBusy = selection.busy || batch.running
    val rowKeys = remember(state.songs) { buildSongSelectionKeys(state.songs) }
    LaunchedEffect(state.songs) { library.refreshStatuses(state.songs) }
    LaunchedEffect(rowKeys) { selection.retain(rowKeys.toSet()) }
    LaunchedEffect(state.songs.isEmpty(), selectionBusy) {
        if (state.songs.isEmpty() && selection.active && !selectionBusy) selection.exit()
    }
    PreloadMusicCovers(state.songs.take(12).map(Song::cover))
    val bottomNavInset = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val multiSelectClearance = if (selection.active) MultiSelectBottomBarClearance else 0.dp
    SongMultiSelectHost(
        selection = selection,
        songs = state.songs,
        rowKeys = rowKeys,
        library = library,
        play = play,
        modifier = Modifier.fillMaxSize(),
        scrimColor = colors.background,
    ) {
        Column(
            Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .windowInsetsPadding(WindowInsets.navigationBars.only(WindowInsetsSides.Horizontal)),
        ) {
            Crossfade(
                targetState = selection.active,
                animationSpec = tween(200),
                label = "style_top_bar",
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
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .heightIn(min = 56.dp)
                            .padding(horizontal = 16.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Row(
                            Modifier
                                .clickable(role = Role.Button, onClick = onBack)
                                .heightIn(min = 48.dp)
                                .testTag("style_back"),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(MusicIcons.Back, contentDescription = null, modifier = Modifier.size(22.dp), tint = colors.labelPrimary)
                            Text("返回", Modifier.padding(horizontal = 10.dp), style = MusicTheme.typography.buttonSecondary, color = colors.labelPrimary)
                        }
                        Spacer(Modifier.weight(1f))
                        if (state.songs.isNotEmpty()) {
                            GlassIconButton(
                                onClick = {
                                    library.clearBatchFavoriteResult()
                                    selection.enter()
                                },
                                description = "多选",
                                modifier = Modifier.testTag("style_multi_select"),
                                enabled = !selectionBusy,
                            ) {
                                Icon(COUIIcons.SelectAll, null, Modifier.size(21.dp), tint = colors.labelPrimary)
                            }
                        }
                    }
                }
            }
            MusicPullToRefresh(state.loading, { vm.reload(fresh = true) }, Modifier.weight(1f).fillMaxWidth()) {
                SpringLazyColumn(Modifier.fillMaxSize().testTag("style_detail"),
                    contentPadding = musicScrollPadding(PaddingValues(20.dp, 8.dp, 20.dp, 20.dp + bottomNavInset + multiSelectClearance)),
                    verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    item {
                        StyleHero(state)
                    }
                    state.description?.desc?.takeIf(String::isNotBlank)?.let { description -> item {
                        Row(
                            Modifier.fillMaxWidth().padding(top = MusicTypographySpacing.InnerGapDefault),
                            verticalAlignment = Alignment.Top,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Text(
                                description,
                                Modifier.weight(1f).widthIn(max = MusicTypographySpacing.ProseMaxWidth),
                                style = MusicTheme.typography.bodyReading,
                                maxLines = if (fullDescription) Int.MAX_VALUE else 2,
                                overflow = TextOverflow.Ellipsis,
                                color = colors.labelSecondaryVariant,
                            )
                            StyleAction(if (fullDescription) "收起介绍" else "展开介绍", { fullDescription = !fullDescription })
                        }
                    } }
                    state.detailError?.let { error -> item {
                        Text("曲风介绍：$error", style = MusicTheme.typography.bodyCompact, color = colors.labelSecondaryVariant)
                        StyleAction("重试介绍", { vm.reload(fresh = true) })
                    } }
                    if (children.isNotEmpty()) item {
                        Column(Modifier.padding(top = MusicTypographySpacing.InnerGapLoose)) {
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Text("细分曲风", Modifier.weight(1f), style = MusicTheme.typography.subsectionTitle, color = colors.labelPrimary)
                                if (children.size > 3) StyleAction(if (allChildren) "收起分类" else "全部 ${children.size}", { allChildren = !allChildren })
                            }
                            StyleSubcategories(if (allChildren) children else children.take(3), navigate)
                        }
                    }
                    item {
                        Row(Modifier.fillMaxWidth().padding(top = MusicTypographySpacing.InnerGapLoose), verticalAlignment = Alignment.CenterVertically) {
                            val enabled = state.songs.isNotEmpty() && room == null && playback.mode == PlayerMode.LOCAL && !selection.active
                            Row(Modifier.weight(1f).heightIn(min = 48.dp).clickable(enabled = enabled, role = Role.Button) {
                                vm.container.playerController.setMode(PlaybackMode.LIST); play(state.songs, 0)
                            }.testTag("style_play_all"), verticalAlignment = Alignment.CenterVertically) {
                                Icon(MusicIcons.Play, contentDescription = null, modifier = Modifier.size(26.dp), tint = colors.primary.copy(alpha = if (enabled) 1f else .35f))
                                Text("播放全部", Modifier.padding(start = 4.dp), style = MusicTheme.typography.subsectionTitle,
                                    color = colors.labelPrimary.copy(alpha = if (enabled) 1f else .4f))
                            }
                            StyleAction(
                                "热门",
                                { if (!selectionBusy) { if (selection.active) selection.exit(); vm.sort(0) } },
                                Modifier.testTag("style_sort_hot"),
                                enabled = !selectionBusy,
                                active = state.sort == 0,
                            )
                            StyleAction(
                                "最新",
                                { if (!selectionBusy) { if (selection.active) selection.exit(); vm.sort(1) } },
                                Modifier.testTag("style_sort_new"),
                                enabled = !selectionBusy,
                                active = state.sort == 1,
                            )
                        }
                    }
                    if (room != null) item { Text("点击歌曲，为当前房间点歌", style = MusicTheme.typography.bodyCompact, color = colors.labelSecondaryVariant) }
                    if (state.loading && state.songs.isEmpty()) item { LoadingSongList(5) }
                    state.error?.let { error -> item {
                        Text(error, style = MusicTheme.typography.bodySecondary, color = colors.labelSecondaryVariant)
                        StyleAction("重试歌曲", { vm.reload(more = state.songs.isNotEmpty() && state.more, fresh = true) },
                            Modifier.testTag("style_songs_retry"), enabled = !state.loading)
                    } }
                    if (!state.loading && state.songs.isEmpty() && state.error == null) item { Text("这个曲风暂时没有歌曲", style = MusicTheme.typography.bodySecondary, color = colors.labelSecondaryVariant) }
                    itemsIndexed(state.songs, key = { _, song -> song.id }) { index, song ->
                        val rowKey = rowKeys[index]
                        Box(Modifier.testTag("style_song_${song.id}")) {
                            SongRow(
                                row = SongRowUi(song),
                                onPlay = { play(state.songs, index) },
                                onNext = { vm.container.playerController.add(song, true) },
                                onQueue = { vm.container.playerController.add(song) },
                                selectionMode = selection.active,
                                selectionChecked = selection.isSelected(rowKey),
                                selectionPrevChecked = rowKeys.getOrNull(index - 1)?.let(selection::isSelected) == true,
                                selectionNextChecked = rowKeys.getOrNull(index + 1)?.let(selection::isSelected) == true,
                                selectionInnerCorner = 4.dp,
                                selectionEnabled = !selectionBusy,
                                onSelect = { selection.toggle(rowKey) },
                                onMultiSelect = {
                                    library.clearBatchFavoriteResult()
                                    selection.enter(rowKey)
                                },
                            ) { LibrarySongActions(library, song, navigate) }
                        }
                    }
                    if (state.loading && state.songs.isNotEmpty()) item { LoadingSongList(2) }
                    if (state.more && state.error == null) item {
                        StyleAction("加载更多歌曲", { vm.reload(more = true) }, Modifier.fillMaxWidth().testTag("style_load_more"), enabled = !state.loading && !selectionBusy)
                    }
                }
            }
        }
    }
}
