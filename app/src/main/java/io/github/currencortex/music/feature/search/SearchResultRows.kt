package io.github.currencortex.music.feature.search

import io.github.currencortex.music.data.bilibili.biliLikeTarget
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import io.github.currencortex.music.ui.component.preloadOnPress
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.currencortex.music.data.song.MusicSource
import io.github.currencortex.music.data.song.SearchLyricContext
import io.github.currencortex.music.data.song.Song
import io.github.currencortex.music.feature.library.LibraryViewModel
import io.github.currencortex.music.ui.component.*
import io.github.currencortex.music.ui.component.nativeui.GlassIconButton
import io.github.currencortex.music.ui.component.nativeui.ElasticPress
import io.github.currencortex.music.ui.component.nativeui.GlassButtonGroup
import io.github.currencortex.music.ui.component.nativeui.GlassGroupIconButton
import io.github.currencortex.music.ui.theme.MusicTextFormat
import io.github.currencortex.music.ui.theme.MusicTheme
import io.github.currencortex.music.ui.theme.MusicTypographySpacing
import io.github.currencortex.music.ui.component.squircleDp
import io.github.suqi8.coui.kmp.basic.Icon
import io.github.suqi8.coui.kmp.basic.Text
import io.github.suqi8.coui.kmp.icon.COUIIcons
import io.github.suqi8.coui.kmp.icon.extended.SelectAll
import io.github.suqi8.coui.kmp.theme.COUITheme
import io.github.suqi8.coui.kmp.utils.CouiHapticEffect
import io.github.suqi8.coui.kmp.utils.rememberCouiHaptic

/** Only literal query matches receive accent ink; metadata stays readable in both themes. */
internal fun searchMatchText(text: String, query: String, accent: Color): AnnotatedString {
    val builder = AnnotatedString.Builder(text)
    val word = query.trim()
    if (word.isNotEmpty()) {
        var start = text.indexOf(word, ignoreCase = true)
        while (start >= 0) {
            builder.addStyle(SpanStyle(color = accent), start, start + word.length)
            start = text.indexOf(word, start + word.length, ignoreCase = true)
        }
    }
    return builder.toAnnotatedString()
}

/** Keeps the accent match inside the single-line viewport by windowing long hits around the query. */
internal fun lyricMatchWindow(text: String, query: String, limit: Int = 24): String {
    if (text.length <= limit) return text
    val word = query.trim()
    val hit = if (word.isEmpty()) -1 else text.indexOf(word, ignoreCase = true)
    if (hit < 0) return text.take(limit) + "…"
    // Keep the entire query so searchMatchText can still highlight it. Longer queries
    // use a larger window; shorter ones reserve only the available leading context.
    val width = maxOf(limit, word.length)
    val leading = minOf(4, width - word.length)
    val start = (hit - leading).coerceIn(0, (text.length - width).coerceAtLeast(0))
    val end = (start + width).coerceAtMost(text.length)
    return (if (start > 0) "…" else "") + text.substring(start, end) + (if (end < text.length) "…" else "")
}

@Composable internal fun SearchResultSongRow(
    song: Song,
    query: String,
    active: Boolean,
    onPlay: () -> Unit,
    onNext: (Rect) -> Unit,
    onQueue: () -> Unit,
    lyric: SearchLyricContext? = null,
    quickActions: (@Composable (playNext: () -> Unit) -> Unit)? = null,
    extraActions: (@Composable () -> Unit)? = null,
    compactActions: Boolean = false,
    onCreator: (() -> Unit)? = null,
    retryLyric: () -> Unit = {},
    selectionMode: Boolean = false,
    selectionChecked: Boolean = false,
    selectionPrevChecked: Boolean = false,
    selectionNextChecked: Boolean = false,
    selectionInnerCorner: Dp = 0.dp,
    selectionEnabled: Boolean = true,
    onSelect: (() -> Unit)? = null,
    onMultiSelect: (() -> Unit)? = null,
) {
    val colors = COUITheme.colorScheme
    val haptic = rememberCouiHaptic()
    val request = LocalRoomSongRequest.current
    val pending = request?.pending?.invoke(song.id) == true
    val playAction = { if (request != null) request.request(song) else onPlay() }
    val primary = {
        if (selectionMode) {
            if (selectionEnabled) {
                haptic(CouiHapticEffect.Switch)
                onSelect?.invoke()
            }
            Unit
        } else {
            playAction()
        }
    }
    val host = LocalSongMenu.current
    var coverBounds by remember(song.id) { mutableStateOf(Rect.Zero) }
    val density = LocalDensity.current
    var localMenu by remember(song.id) { mutableStateOf<SongMenu?>(null) }
    LaunchedEffect(selectionMode) { if (selectionMode) localMenu = null }
    val playNext = { onNext(coverBounds) }
    val openMenu = {
        val menu = SongMenu(
            song = song,
            play = playAction,
            next = playNext,
            queue = onQueue,
            roomRequest = request != null,
            extra = extraActions,
            previewAnchor = coverBounds,
            onMultiSelect = onMultiSelect,
            queueAsNext = true,
        )
        if (host == null) localMenu = menu else host(menu)
    }
    val rowEnabled = if (selectionMode) selectionEnabled else !pending
    val rowShape = rememberMultiSelectRowShape(
        checked = selectionMode && selectionChecked,
        prevChecked = selectionMode && selectionPrevChecked,
        nextChecked = selectionMode && selectionNextChecked,
        outerCorner = if (selectionMode) 16.dp else 14.dp,
        innerCorner = selectionInnerCorner,
    )
    val rowHighlight = multiSelectRowHighlightColor(selectionMode && selectionChecked)
    val horizontalPadding by animateDpAsState(
        targetValue = if (selectionMode) 12.dp else 0.dp,
        animationSpec = tween(180),
        label = "search_row_horizontal_padding",
    )
    val showConnectedDivider = selectionMode && selectionChecked && selectionNextChecked && selectionInnerCorner == 0.dp
    ElasticPress(
        Modifier
            .fillMaxWidth()
            .testTag("search_result_row_${song.id}")
            .onGloballyPositioned { coordinates ->
                val side = with(density) { 52.dp.toPx() }
                val top = if (compactActions) with(density) { 10.dp.toPx() } else (coordinates.size.height - side) / 2
                coverBounds = Rect(coordinates.localToWindow(Offset(0f, top)), Size(side, side))
            }
            .combinedClickable(
                enabled = rowEnabled,
                role = if (selectionMode) Role.Checkbox else Role.Button,
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = primary,
                onLongClickLabel = "预览歌曲与操作",
                onLongClick = if (selectionMode) null else ({ if (!coverBounds.isEmpty) openMenu() }),
            )
            .preloadOnPress(song, !selectionMode && request == null && !pending, reuseQueue = true)
            .semantics { if (selectionMode) toggleableState = ToggleableState(selectionChecked) },
        enabled = rowEnabled,
    ) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(rowShape)
            .background(rowHighlight)
            .multiSelectConnectedDivider(
                visible = showConnectedDivider,
                color = colors.labelPrimary.copy(alpha = 0.07f),
            )
            .heightIn(min = 72.dp)
            .padding(horizontal = horizontalPadding, vertical = 10.dp),
        verticalAlignment = if (compactActions) Alignment.Top else Alignment.CenterVertically,
    ) {
        Box(
            modifier = if (compactActions) Modifier.height(52.dp) else Modifier,
            contentAlignment = Alignment.Center,
        ) {
            MultiSelectCheckbox(
                visible = selectionMode,
                checked = selectionChecked,
                enabled = selectionEnabled,
            )
        }
        MusicCover(song.cover, Modifier.size(52.dp).testTag("search_result_cover_${song.id}"), cornerRadius = 10.dp)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f).padding(end = if (selectionMode) 4.dp else if (compactActions) 0.dp else 8.dp), verticalArrangement = Arrangement.spacedBy(MusicTypographySpacing.InnerGapTight)) {
            val subtitle = if (pending) "正在提交点歌…" else MusicTextFormat.joinMetadata(song.artists, song.album)
            val subtitleBlock = @Composable {
                if (subtitle.isNotBlank()) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    if (song.hasMv) Text("MV", style = MusicTheme.typography.badgeMicro, color = colors.primary,
                        modifier = Modifier.background(colors.primary.copy(alpha = .10f), squircleDp(4.dp)).padding(horizontal = 4.dp, vertical = 1.dp))
                    Text(searchMatchText(subtitle, query, colors.primary), style = MusicTheme.typography.trackSubtitle,
                        color = colors.labelSecondaryVariant, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.testTag("search_result_subtitle_${song.id}")
                            .then(if (selectionMode || onCreator == null) Modifier else Modifier.clickable(role = Role.Button, onClick = onCreator)))
                }
            }
            val lyricBlock = @Composable {
                lyric?.let { match ->
                    if (match.before != null || match.status == null) Text(match.before ?: "……", style = MusicTheme.typography.trackSubtitle, color = colors.labelSecondaryVariant,
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.testTag("search_lyric_before_${song.id}"))
                    Text(searchMatchText(lyricMatchWindow(match.matched, query), query, colors.primary), style = MusicTheme.typography.trackSubtitle,
                        color = colors.labelSecondaryVariant, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.testTag("search_lyric_${song.id}"))
                    if (match.after != null || match.status == null) Text(match.after ?: "……", style = MusicTheme.typography.trackSubtitle, color = colors.labelSecondaryVariant,
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.testTag("search_lyric_after_${song.id}"))
                    val status = when (match.status) {
                        "pending" -> "歌词前后文仍在补全"
                        "error" -> "歌词前后文加载失败"
                        "missing" -> "纯音乐或未收录歌词"
                        "unmatched" -> "未能定位命中片段的前后文"
                        "single_line" -> "完整歌词仅有一句"
                        else -> null
                    }
                    status?.let { Text(it, style = MusicTheme.typography.trackSubtitle, color = colors.labelTertiary) }
                    if (match.retryable) Text("重试前后文", style = MusicTheme.typography.actionLink, color = colors.primary,
                        modifier = Modifier
                            .then(if (selectionMode) Modifier else Modifier.clickable(role = Role.Button, onClick = retryLyric))
                            .testTag("retry_lyric_${song.id}").padding(vertical = 8.dp))
                }
            }
            if (compactActions) {
                // Header block: title and artist share the row with the actions on the right;
                // the lyric block sits below at full column width, independent of the buttons.
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(MusicTypographySpacing.InnerGapTight)) {
                        SearchSongTitles(song, query, active)
                        subtitleBlock()
                    }
                    if (!selectionMode) {
                        quickActions?.let { actions ->
                            GlassButtonGroup(Modifier.testTag("search_quick_actions_${song.id}")) { actions(playNext) }
                        }
                    }
                }
                lyricBlock()
            } else {
                SearchSongTitles(song, query, active)
                subtitleBlock()
                lyricBlock()
            }
        }
        if (!compactActions && !selectionMode) {
            quickActions?.let { actions ->
                GlassButtonGroup(Modifier.testTag("search_quick_actions_${song.id}")) { actions(playNext) }
            }
        }
    }
    }
    localMenu?.let { SongActionsSheet(it) { localMenu = null } }
}

/** Show the translated title when it explains a Chinese hit; retain the original for identification. */
@Composable private fun SearchSongTitles(song: Song, query: String, active: Boolean) {
    val colors = COUITheme.colorScheme
    val word = query.trim()
    val translated = song.alternateNames.firstOrNull { name ->
        word.isNotEmpty() && name.contains(word, ignoreCase = true)
    }
    Text(searchMatchText(translated ?: song.name, query, colors.primary), style = MusicTheme.typography.trackTitle,
        color = if (active) colors.primary else colors.labelPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis,
        modifier = Modifier.testTag("search_result_title_${song.id}"))
    if (translated != null) Text(song.name, style = MusicTheme.typography.trackSubtitle, color = colors.labelSecondaryVariant,
        maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.testTag("search_result_original_${song.id}"))
}

/** Reuses the selected heart destination; the list button queues the song to play next. */
@Composable internal fun SearchResultLibraryActions(vm: LibraryViewModel, song: Song, showLike: Boolean = true,
    onPlayNext: () -> Unit) {
    val statuses by vm.statuses.collectAsStateWithLifecycle()
    val nativeLikes by vm.container.neteaseSongActions.likedState.collectAsStateWithLifecycle()
    val qqLikes by vm.container.qqMusic.likedState.collectAsStateWithLifecycle()
    val qqKnownLikes by vm.container.qqMusic.knownLikeState.collectAsStateWithLifecycle()
    val qqAccount by vm.container.qqMusic.state.collectAsStateWithLifecycle()
    val kugouLikes by vm.container.kugou.likedState.collectAsStateWithLifecycle()
    val kugouKnownLikes by vm.container.kugou.knownLikeState.collectAsStateWithLifecycle()
    val kugouAccount by vm.container.kugou.state.collectAsStateWithLifecycle()
    val qishuiLikes by vm.container.qishui.likedState.collectAsStateWithLifecycle()
    val qishuiKnownLikes by vm.container.qishui.knownLikeState.collectAsStateWithLifecycle()
    val qishuiAccount by vm.container.qishui.state.collectAsStateWithLifecycle()
    val liking by vm.primaryLikeBusy.collectAsStateWithLifecycle()
    val biliLike = if (song.musicSource == MusicSource.BILIBILI) {
        val states by vm.container.bilibili.states.collectAsStateWithLifecycle()
        val revision by vm.container.biliSession.revision.collectAsStateWithLifecycle()
        val known = states[song.id]?.takeIf { vm.container.biliSession.isSameAuthSession(it.revision) }?.liked
        LaunchedEffect(song.id, revision, showLike) {
            if (showLike && known == null && vm.container.biliSession.loggedIn) {
                io.github.currencortex.music.core.network.appResult { vm.container.bilibili.refreshVideo(song, revision) }
            }
        }
        known
    } else null
    val liked = when {
        song.musicSource == MusicSource.BILIBILI -> biliLike == true
        song.musicSource == MusicSource.QQ_MUSIC -> song.id in qqLikes
        song.musicSource == MusicSource.KUGOU -> song.id in kugouLikes
        song.musicSource == MusicSource.QISHUI -> song.id in qishuiLikes
        song.musicSource == MusicSource.NETEASE ->
            io.github.currencortex.music.data.song.NeteaseSongActionsRepository.songId(song) in nativeLikes
        else -> statuses[song.id]?.liked == true
    }
    if (showLike) {
        val qqStateUnknown = song.musicSource == MusicSource.QQ_MUSIC && qqAccount.loggedIn &&
            song.id !in qqKnownLikes
        val kugouStateUnknown = song.musicSource == MusicSource.KUGOU && kugouAccount.loggedIn &&
            song.id !in kugouKnownLikes
        val qishuiStateUnknown = song.musicSource == MusicSource.QISHUI && qishuiAccount.hasAccountSession &&
            song.id !in qishuiKnownLikes
        val pending = song.musicSource !in setOf(MusicSource.QQ_MUSIC, MusicSource.KUGOU,
            MusicSource.QISHUI, MusicSource.BILIBILI, MusicSource.NETEASE) &&
            statuses[song.id]?.pending == true
        SearchResultIconAction(if (liked) MusicIcons.HeartFilled else MusicIcons.Heart,
            if (liked) "取消喜欢：${song.name}" else "喜欢：${song.name}",
            Modifier.testTag("search_like_${song.id}").semantics {
                stateDescription = when {
                    liked -> "已喜欢"
                    song.musicSource == MusicSource.BILIBILI && biliLike == null -> "喜欢状态未知"
                    else -> "未喜欢"
                }
            },
            enabled = !liking && !pending, accent = liked, grouped = true,
            onLongClick = if (song.emby == null) ({ vm.choosePlaylist(song) }) else null,
            onLongClickLabel = if (song.musicSource == MusicSource.BILIBILI) "选择收藏夹" else "收藏到歌单") {
                vm.togglePrimaryLike(song, desiredLiked = if (song.musicSource == MusicSource.BILIBILI) biliLikeTarget(biliLike) else true.takeIf {
                    qqStateUnknown || kugouStateUnknown || qishuiStateUnknown
                })
            }
    }
    SearchResultIconAction(playlistAddIcon, "下一首播放：${song.name}", Modifier.testTag("search_play_next_${song.id}"),
        grouped = true, onClick = onPlayNext)
}

@Composable internal fun SearchResultsToolbar(
    count: Int,
    total: Int,
    onPlayAll: () -> Unit,
    onQueueAll: () -> Unit,
    onMultiSelect: (() -> Unit)? = null,
) {
    val colors = COUITheme.colorScheme
    Row(Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Row(Modifier.weight(1f).heightIn(min = 48.dp).clickable(role = Role.Button, onClick = onPlayAll)
            .testTag("search_play_all"), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Box(Modifier.size(26.dp).background(colors.primary, CircleShape), contentAlignment = Alignment.Center) {
                Icon(MusicIcons.Play, null, Modifier.size(18.dp), tint = Color.White)
            }
            Column(verticalArrangement = Arrangement.spacedBy(MusicTypographySpacing.InnerGapTight)) {
                Text("播放全部", style = MusicTheme.typography.subsectionTitle, color = colors.labelPrimary)
                Text(
                    MusicTextFormat.joinMetadata(
                        "已加载 ${MusicTextFormat.valueWithUnit(count, "首")}",
                        "共 ${MusicTextFormat.valueWithUnit(total, "首")}",
                    ),
                    style = MusicTheme.typography.numericCounter,
                    color = colors.labelSecondaryVariant,
                )
            }
        }
        if (onMultiSelect != null) {
            GlassButtonGroup(Modifier.testTag("search_results_actions")) {
                SearchResultIconAction(
                    MusicIcons.List,
                    "将已加载的 $count 首歌曲加入队列",
                    Modifier.testTag("search_queue_all"),
                    grouped = true,
                    onClick = onQueueAll,
                )
                SearchResultIconAction(
                    COUIIcons.SelectAll,
                    "多选",
                    Modifier.testTag("search_multi_select"),
                    grouped = true,
                    onClick = onMultiSelect,
                )
            }
        } else {
            SearchResultIconAction(MusicIcons.List, "将已加载的 $count 首歌曲加入队列", Modifier.testTag("search_queue_all"), onClick = onQueueAll)
        }
    }
}

@Composable private fun SearchResultIconAction(icon: ImageVector, description: String, modifier: Modifier = Modifier,
    enabled: Boolean = true, accent: Boolean = false, grouped: Boolean = false,
    onLongClick: (() -> Unit)? = null, onLongClickLabel: String? = null, onClick: () -> Unit) {
    val colors = COUITheme.colorScheme
    val content: @Composable () -> Unit = {
        Icon(icon, null, Modifier.size(21.dp),
            tint = (if (accent) colors.primary else colors.labelSecondaryVariant).let { it.copy(alpha = it.alpha * if (enabled) 1f else .38f) })
    }
    if (grouped) GlassGroupIconButton(onClick, description, modifier, enabled = enabled,
        onLongClick = onLongClick, onLongClickLabel = onLongClickLabel, content = content)
    else GlassIconButton(onClick, description, modifier, enabled = enabled,
        onLongClick = onLongClick, onLongClickLabel = onLongClickLabel, content = content)
}

private val playlistAddIcon = ImageVector.Builder("SearchPlaylistAdd", 24.dp, 24.dp, 24f, 24f).apply {
    path(fill = null, stroke = SolidColor(Color.Black), strokeLineWidth = 1.7f,
        strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round) {
        moveTo(4f, 5f); lineTo(18f, 5f); moveTo(4f, 11f); lineTo(14f, 11f)
        moveTo(4f, 17f); lineTo(10f, 17f); moveTo(18f, 13f); lineTo(18f, 21f)
        moveTo(14f, 17f); lineTo(22f, 17f)
    }
}.build()
