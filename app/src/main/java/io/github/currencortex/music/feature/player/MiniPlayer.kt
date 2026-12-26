package io.github.currencortex.music.feature.player

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.dropShadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.shadow.Shadow
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import io.github.currencortex.music.R
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.semantics.*
import io.github.currencortex.music.feature.lyrics.data.SongLyricsStore
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.currencortex.music.core.media.PlayerMode
import io.github.currencortex.music.core.media.PlayerState
import io.github.currencortex.music.core.media.ListenTogetherPair
import io.github.currencortex.music.data.song.Song
import io.github.currencortex.music.ui.component.*
import io.github.currencortex.music.ui.theme.MusicTextFormat
import io.github.currencortex.music.ui.theme.MusicTheme
import io.github.currencortex.music.ui.theme.MusicTypographySpacing
import io.github.suqi8.coui.kmp.theme.COUITheme
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlin.math.abs
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.withInfiniteAnimationFrameNanos
import androidx.compose.animation.core.*
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.DpOffset
import io.github.currencortex.music.ui.component.nativeui.DockedSearchHeight
import io.github.currencortex.music.ui.component.nativeui.ElasticPress
import io.github.currencortex.music.ui.component.nativeui.LocalGlassBackdrop
import io.github.currencortex.music.ui.component.nativeui.LocalLiquidGlassEnabled
import io.github.currencortex.music.ui.component.nativeui.glassSurface
import io.github.currencortex.music.ui.component.nativeui.rememberElasticPressState

internal val CoverRotation = SemanticsPropertyKey<Float>("CoverRotation")

internal val LocalPlayerArtworkRotation = staticCompositionLocalOf<State<Float>?> { null }

private data class MiniTransport(
    val song: Song?, val mode: PlayerMode, val canControlPlayback: Boolean,
    val playing: Boolean, val loading: Boolean, val showPause: Boolean, val listenTogether: ListenTogetherPair?,
)

private fun PlayerState.miniTransport() =
    MiniTransport(song, mode, canControlPlayback, playing, loading || resolving, showPause, listenTogether)

/** One low-frequency playback subscription and one angle for mini, full and moving artwork. */
@Composable internal fun rememberPlayerArtworkRotation(vm: PlayerViewModel, expanded: Boolean): State<Float> {
    val song by vm.currentSong.collectAsStateWithLifecycle()
    val playback = remember(vm) { vm.state.map { it.song?.id to it.playing }.distinctUntilChanged() }
    val status by playback.collectAsStateWithLifecycle(initialValue = null to false)
    return rememberCoverRotation(song?.id, status.second && status.first == song?.id && song?.video != true, compact = !expanded)
}

/** Frame clock animation retains its angle while paused, and resets on a new track. */
@Composable internal fun rememberCoverRotation(songId: Long?, playing: Boolean, compact: Boolean = false): State<Float> {
    val angle = remember(songId) { mutableFloatStateOf(0f) }
    LaunchedEffect(songId, playing, compact) {
        if (playing && songId != null) {
            var last = withInfiniteAnimationFrameNanos { it }
            while (true) {
                if (compact) kotlinx.coroutines.delay(64)
                val frame = withInfiniteAnimationFrameNanos { it }
                angle.floatValue = (angle.floatValue + (frame - last).coerceAtMost(250_000_000L) / 1_000_000_000f * 30f) % 360f
                last = frame
            }
        }
    }
    return angle
}

@Composable internal fun MiniPlayer(vm: PlayerViewModel, onOpen: () -> Unit, onToggle: () -> Unit, modifier: Modifier = Modifier,
    onNext: () -> Unit = { vm.player.next(vm.state.value.showPause) },
    onPrevious: () -> Unit = { vm.player.previous(vm.state.value.showPause) }, onQueue: () -> Unit = onOpen,
    onSurfaceBounds: (Rect) -> Unit = {}, active: Boolean = true,
    onSurfaceCoordinates: (androidx.compose.ui.layout.LayoutCoordinates) -> Unit = {},
    onArtworkOrigin: (() -> PlayerArtworkOrigin?) -> Unit = {}, artworkVisible: () -> Boolean = { true },
    onOpenBounds: (Rect) -> Unit = {}, glow: (@Composable (Modifier) -> Unit)? = null,
    onLocateCurrentSong: (() -> Unit)? = null, onQueueBounds: (() -> Rect?) -> Unit = {},
    expandedControls: Boolean = false) {
    val playback = vm.state.collectAsStateWithLifecycle()
    val queue = vm.queue.collectAsStateWithLifecycle()
    val state by remember(playback) { derivedStateOf(structuralEqualityPolicy()) { playback.value.miniTransport() } }
    val song by remember(queue) { derivedStateOf(structuralEqualityPolicy()) { queue.value.current } }
    if (song == null && state.mode == PlayerMode.LOCAL) return
    val enabled = state.canControlPlayback && song != null
    val next by rememberUpdatedState(onNext)
    val previous by rememberUpdatedState(onPrevious)
    val allowed by rememberUpdatedState(enabled)
    val threshold = with(LocalDensity.current) { 48.dp.toPx() }
    val songKey = remember(song) { song?.let(SongLyricsStore::identity) }
    val currentMatches = songKey != null && remember(state.song) { state.song?.let(SongLyricsStore::identity) } == songKey
    // Keep transport ticks out of the row's composition. Only the ring and its
    // accessible progress read these values, in drawing and semantics respectively.
    val duration by remember(playback, currentMatches, song) {
        derivedStateOf { (if (currentMatches) playback.value.durationMs.takeIf { it > 0 } else null) ?: song?.durationMs ?: 0L }
    }
    val progress by remember(playback, queue, currentMatches, song) {
        derivedStateOf(structuralEqualityPolicy()) {
            val position = if (currentMatches) playback.value.positionMs else queue.value.positionMs
            if (duration > 0) (position.toDouble() / duration).toFloat().coerceIn(0f, 1f) else 0f
        }
    }
    val pair = state.listenTogether
    val rotation = LocalPlayerArtworkRotation.current ?: rememberCoverRotation(song?.id, active && pair == null && state.playing && song?.video != true)
    val coverAngle by rememberUpdatedState(rotation)
    val coverBorder = COUITheme.colorScheme.labelPrimary.copy(alpha = .85f)
    val borderColor by rememberUpdatedState(coverBorder)
    val loading = state.loading
    val openAreas = remember { arrayOfNulls<Rect>(2) }
    val reportOpenBounds by rememberUpdatedState(onOpenBounds)
    val reportQueueBounds by rememberUpdatedState(onQueueBounds)
    fun reportOpenArea(index: Int, coordinates: androidx.compose.ui.layout.LayoutCoordinates) {
        openAreas[index] = coordinates.boundsInRoot()
        val cover = openAreas[0] ?: return
        val title = openAreas[1] ?: return
        reportOpenBounds(Rect(minOf(cover.left, title.left), minOf(cover.top, title.top),
            maxOf(cover.right, title.right), maxOf(cover.bottom, title.bottom)))
    }
    val loadingAngle = if (loading && active) {
        val transition = rememberInfiniteTransition(label = "mini audio loading")
        transition.animateFloat(0f, 360f, infiniteRepeatable(tween(900, easing = LinearEasing)), label = "loading ring")
    } else remember { mutableFloatStateOf(0f) }
    var dragged by remember { mutableFloatStateOf(0f) }
    val subtitle = when (state.mode) {
        PlayerMode.ROOM -> if (pair != null) "双人一起听" else if (state.canControlPlayback) "房间控制" else "跟随房间"
        else -> song?.artists.orEmpty()
    }
    val surface = LocalMusicGlassSurface.current
    val progressAccent = COUITheme.colorScheme.primary
    val progressTrack = COUITheme.colorScheme.labelPrimary.copy(alpha = .12f)
    surface(modifier.fillMaxWidth().testTag("mini_player")) {
        glow?.invoke(Modifier.matchParentSize().clip(CircleShape))
        if (expandedControls && (progress > 0f || loading)) {
            Canvas(Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(horizontal = 24.dp).height(2.5.dp)) {
                val trackY = size.height / 2f
                drawLine(progressTrack, Offset(0f, trackY), Offset(size.width, trackY),
                    strokeWidth = size.height, cap = androidx.compose.ui.graphics.StrokeCap.Round)
                if (progress > 0f) {
                    drawLine(progressAccent.copy(alpha = .85f), Offset(0f, trackY),
                        Offset(size.width * progress, trackY),
                        strokeWidth = size.height, cap = androidx.compose.ui.graphics.StrokeCap.Round)
                }
            }
        }
        Row(Modifier.heightIn(min = if (expandedControls) 56.dp else 52.dp).onGloballyPositioned { onSurfaceBounds(it.boundsInRoot()); onSurfaceCoordinates(it) }
            .playerSheetDrag(fromMini = true, enabled = song?.video != true)
            .padding(horizontal = if (expandedControls) 10.dp else 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.width(if (pair == null) 42.dp else 42.dp * listeningPairArtworkAspectRatio).height(42.dp).onGloballyPositioned { coordinates ->
                reportOpenArea(0, coordinates)
                onArtworkOrigin {
                    if (pair != null || !coordinates.isAttached) null else PlayerArtworkOrigin(
                        Rect(coordinates.localToRoot(androidx.compose.ui.geometry.Offset.Zero),
                            Size(coordinates.size.width.toFloat(), coordinates.size.height.toFloat())), coverAngle.value, borderColor)
                }
            }) {
            if (pair != null) ListeningPairArtwork(pair, Modifier.fillMaxSize().testTag("mini_pair_artwork")
                .combinedClickable(interactionSource = null, indication = null,
                    onClick = onOpen, onLongClick = onLocateCurrentSong,
                    onLongClickLabel = if (onLocateCurrentSong != null) "定位当前歌曲" else null))
            else MusicCover(song?.cover.orEmpty(), Modifier.size(42.dp).testTag("mini_cover")
                .playerMotionDiagnostics { this[CoverRotation] = rotation.value }
                .graphicsLayer { rotationZ = rotation.value; alpha = if (artworkVisible()) 1f else 0f }.clip(CircleShape)
                .border(2.dp, coverBorder, CircleShape).combinedClickable(interactionSource = null, indication = null,
                    onClick = onOpen, onLongClick = onLocateCurrentSong,
                    onLongClickLabel = if (onLocateCurrentSong != null) "定位当前歌曲" else null))
            }
            Column(Modifier.weight(1f).heightIn(min = 48.dp).padding(horizontal = if (expandedControls) 12.dp else 8.dp).clip(androidx.compose.foundation.shape.RoundedCornerShape(8.dp))
                .onGloballyPositioned { reportOpenArea(1, it) }
                .testTag("mini_song_gesture")
                .pointerInput(enabled, threshold) {
                    detectHorizontalDragGestures(onDragStart = { dragged = 0f },
                        onHorizontalDrag = { change, dx -> change.consume(); if (allowed) dragged += dx },
                        onDragCancel = { dragged = 0f }, onDragEnd = {
                            val offset = dragged; dragged = 0f
                            if (allowed && abs(offset) >= threshold) { if (offset < 0f) next() else previous() }
                        })
                }.combinedClickable(interactionSource = null, indication = null,
                    onClick = onOpen, onLongClick = onLocateCurrentSong,
                    onLongClickLabel = if (onLocateCurrentSong != null) "定位当前歌曲" else null).semantics {
                    if (enabled) customActions = listOf(CustomAccessibilityAction("上一首") { previous(); true }, CustomAccessibilityAction("下一首") { next(); true })
                }, verticalArrangement = Arrangement.spacedBy(MusicTypographySpacing.InnerGapTight, Alignment.CenterVertically)) {
                val artistColor = COUITheme.colorScheme.labelSecondaryVariant
                MiniPlayerSongText(song?.name ?: "等待房间点歌", Modifier.fillMaxWidth().testTag("mini_title")
                    .then(if (active) Modifier else Modifier.clearAndSetSemantics {}).graphicsLayer {
                    translationX = dragged.coerceIn(-threshold * 2, threshold * 2) * .15f
                }, color = COUITheme.colorScheme.labelPrimary, style = MusicTheme.typography.miniPlayerTitle)
                val lyric = if (currentMatches) miniPlayerLyric(vm, songKey, song?.id, state.mode, active) else ""
                MiniPlayerSongText(lyric.ifBlank { subtitle }, Modifier.fillMaxWidth().testTag("mini_lyric")
                    .then(if (active) Modifier else Modifier.clearAndSetSemantics {}).graphicsLayer {
                    translationX = dragged.coerceIn(-threshold * 2, threshold * 2) * .15f
                }, subtitle = true, color = artistColor, style = MusicTheme.typography.miniPlayerSubtitle,
                    lyricTrackKey = songKey.takeIf { active && currentMatches })
            }
            if (expandedControls) {
                MiniControl("上一首", onPrevious, Modifier.testTag("mini_previous"), enabled, size = 42.dp) { ink ->
                    Image(painterResource(R.drawable.player_symbol_skip_previous_fill1), null,
                        Modifier.size(20.dp), colorFilter = ColorFilter.tint(ink))
                }
            }
            MiniControl(if (state.showPause) "暂停" else "播放", onToggle, Modifier.testTag("mini_toggle").semantics {
                progressBarRangeInfo = if (loading) ProgressBarRangeInfo.Indeterminate else ProgressBarRangeInfo(progress, 0f..1f)
                stateDescription = if (loading) "正在加载音乐" else "播放进度"
            }, enabled, size = if (expandedControls) 44.dp else 48.dp) { ink ->
                Canvas(Modifier.size(if (expandedControls) 28.dp else 25.dp)) {
                    val stroke = Stroke(1.6.dp.toPx())
                    drawCircle(ink.copy(alpha = .2f), radius = size.minDimension * .45f, style = stroke)
                    val buffered = if (currentMatches) playback.value.bufferedProgress(duration) else 0f
                    if (buffered > 0f) drawArc(ink.copy(alpha = .42f), startAngle = -90f,
                        sweepAngle = 360f * buffered, useCenter = false,
                        topLeft = Offset(size.width * .05f, size.height * .05f), size = Size(size.width * .9f, size.height * .9f),
                        style = stroke)
                    if (loading || progress > 0f) drawArc(ink, startAngle = if (loading) loadingAngle.value - 90f else -90f,
                        sweepAngle = if (loading) 100f else 360f * progress, useCenter = false,
                        topLeft = Offset(size.width * .05f, size.height * .05f), size = Size(size.width * .9f, size.height * .9f),
                        style = Stroke(1.6.dp.toPx(), cap = androidx.compose.ui.graphics.StrokeCap.Round))
                }
                PlayerSharedControlIcon(PlayerSharedControl.TOGGLE, ink, Modifier.size(18.dp),
                    playing = state.showPause, mini = true)
            }
            if (expandedControls) {
                MiniControl("下一首", onNext, Modifier.testTag("mini_next"), enabled, size = 42.dp) { ink ->
                    Image(painterResource(R.drawable.player_symbol_skip_next_fill1), null,
                        Modifier.size(20.dp), colorFilter = ColorFilter.tint(ink))
                }
            }
            MiniControl("播放队列", onQueue, Modifier.testTag("mini_queue").onGloballyPositioned { coordinates ->
                reportQueueBounds { coordinates.takeIf { it.isAttached }?.boundsInWindow() }
            }, size = if (expandedControls) 44.dp else 48.dp) { ink ->
                PlayerSharedControlIcon(PlayerSharedControl.QUEUE, ink, Modifier.size(24.dp), mini = true)
            }
        }
    }
}

@Composable internal fun SideMiniPlayer(
    vm: PlayerViewModel,
    onOpen: () -> Unit,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
    onNext: () -> Unit = { vm.player.next(vm.state.value.showPause) },
    onPrevious: () -> Unit = { vm.player.previous(vm.state.value.showPause) },
    onQueue: () -> Unit = onOpen,
    onSurfaceBounds: (Rect) -> Unit = {},
    active: Boolean = true,
    onSurfaceCoordinates: (androidx.compose.ui.layout.LayoutCoordinates) -> Unit = {},
    onArtworkOrigin: (() -> PlayerArtworkOrigin?) -> Unit = {},
    artworkVisible: () -> Boolean = { true },
    onOpenBounds: (Rect) -> Unit = {},
    glow: (@Composable (Modifier) -> Unit)? = null,
    onLocateCurrentSong: (() -> Unit)? = null,
    onQueueBounds: (() -> Rect?) -> Unit = {},
    compact: Boolean = false,
    dense: Boolean = false,
) {
    val playback = vm.state.collectAsStateWithLifecycle()
    val queue = vm.queue.collectAsStateWithLifecycle()
    val state by remember(playback) { derivedStateOf(structuralEqualityPolicy()) { playback.value.miniTransport() } }
    val song by remember(queue) { derivedStateOf(structuralEqualityPolicy()) { queue.value.current } }
    if (song == null && state.mode == PlayerMode.LOCAL) return
    val enabled = state.canControlPlayback && song != null
    val next by rememberUpdatedState(onNext)
    val previous by rememberUpdatedState(onPrevious)
    val allowed by rememberUpdatedState(enabled)
    val threshold = with(LocalDensity.current) { 40.dp.toPx() }
    val songKey = remember(song) { song?.let(SongLyricsStore::identity) }
    val currentMatches = songKey != null && remember(state.song) { state.song?.let(SongLyricsStore::identity) } == songKey
    val duration by remember(playback, currentMatches, song) {
        derivedStateOf { (if (currentMatches) playback.value.durationMs.takeIf { it > 0 } else null) ?: song?.durationMs ?: 0L }
    }
    val progress by remember(playback, queue, currentMatches, song) {
        derivedStateOf(structuralEqualityPolicy()) {
            val position = if (currentMatches) playback.value.positionMs else queue.value.positionMs
            if (duration > 0) (position.toDouble() / duration).toFloat().coerceIn(0f, 1f) else 0f
        }
    }
    val pair = state.listenTogether
    val rotation = LocalPlayerArtworkRotation.current ?: rememberCoverRotation(song?.id, active && pair == null && state.playing && song?.video != true)
    val coverAngle by rememberUpdatedState(rotation)
    val coverBorder = COUITheme.colorScheme.labelPrimary.copy(alpha = .85f)
    val borderColor by rememberUpdatedState(coverBorder)
    val loading = state.loading
    val reportOpenBounds by rememberUpdatedState(onOpenBounds)
    val reportQueueBounds by rememberUpdatedState(onQueueBounds)
    val loadingAngle = if (loading && active) {
        val transition = rememberInfiniteTransition(label = "side mini audio loading")
        transition.animateFloat(0f, 360f, infiniteRepeatable(tween(900, easing = LinearEasing)), label = "side loading ring")
    } else remember { mutableFloatStateOf(0f) }
    var dragged by remember { mutableFloatStateOf(0f) }
    val surface = LocalMusicDockSurface.current
    val dark = io.github.currencortex.music.ui.theme.isInDarkTheme()
    val railWidth = if (dense) 52.dp else 60.dp
    val shape = remember(railWidth) { RoundedCornerShape(railWidth / 2) }
    val coverSize = when {
        dense -> 36.dp
        compact -> 40.dp
        else -> 44.dp
    }
    // Exact concentric inset so left == right == bottom around the circular bottom cover.
    val coverInset = (railWidth - coverSize) / 2
    val topInset = when {
        dense -> 6.dp
        compact -> 10.dp
        else -> 12.dp
    }
    val controlGap = if (dense) 4.dp else 8.dp
    val titleSummary = MusicTextFormat.joinMetadata(song?.name, song?.artists).ifBlank { "等待房间点歌" }
    surface(
        modifier.width(railWidth)
            .dropShadow(shape, Shadow(radius = 8.dp, color = Color.Black, alpha = if (dark) .18f else .07f))
            .testTag("mini_player")
            .onGloballyPositioned { onSurfaceBounds(it.boundsInRoot()); onSurfaceCoordinates(it) },
        { shape },
    ) {
        Box(Modifier.fillMaxWidth().clip(shape)) {
            glow?.invoke(Modifier.matchParentSize())
            Column(
                modifier = Modifier.fillMaxWidth()
                    .pointerInput(enabled, threshold) {
                        detectVerticalDragGestures(
                            onDragStart = { dragged = 0f },
                            onVerticalDrag = { change, dy -> change.consume(); if (allowed) dragged += dy },
                            onDragCancel = { dragged = 0f },
                            onDragEnd = {
                                val offset = dragged; dragged = 0f
                                if (allowed && abs(offset) >= threshold) {
                                    if (offset < 0f) next() else previous()
                                }
                            },
                        )
                    }
                    .padding(top = topInset, bottom = coverInset),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(controlGap),
            ) {
                MiniControl("播放队列", onQueue, Modifier.testTag("mini_queue").onGloballyPositioned { coordinates ->
                    reportQueueBounds { coordinates.takeIf { it.isAttached }?.boundsInWindow() }
                }, size = when { dense -> 30.dp; compact -> 34.dp; else -> 36.dp }) { ink ->
                    PlayerSharedControlIcon(PlayerSharedControl.QUEUE, ink, Modifier.size(if (dense) 18.dp else 20.dp), mini = true)
                }
                if (!compact) {
                    MiniControl("上一首", onPrevious, Modifier.testTag("mini_previous"), enabled, size = 34.dp) { ink ->
                        Image(painterResource(R.drawable.player_symbol_skip_previous_fill1), null,
                            Modifier.size(19.dp).graphicsLayer { rotationZ = 90f },
                            colorFilter = ColorFilter.tint(ink))
                    }
                }
                MiniControl(if (state.showPause) "暂停" else "播放", onToggle, Modifier.testTag("mini_toggle").semantics {
                    progressBarRangeInfo = if (loading) ProgressBarRangeInfo.Indeterminate else ProgressBarRangeInfo(progress, 0f..1f)
                    stateDescription = if (loading) "正在加载音乐" else "播放进度"
                }, enabled, size = when { dense -> 36.dp; compact -> 38.dp; else -> 40.dp }) { ink ->
                    Canvas(Modifier.size(when { dense -> 26.dp; compact -> 28.dp; else -> 30.dp })) {
                        val stroke = Stroke(1.8.dp.toPx())
                        drawCircle(ink.copy(alpha = .2f), radius = size.minDimension * .45f, style = stroke)
                        val buffered = if (currentMatches) playback.value.bufferedProgress(duration) else 0f
                        if (buffered > 0f) drawArc(ink.copy(alpha = .42f), startAngle = -90f,
                            sweepAngle = 360f * buffered, useCenter = false,
                            topLeft = Offset(size.width * .05f, size.height * .05f), size = Size(size.width * .9f, size.height * .9f),
                            style = stroke)
                        if (loading || progress > 0f) drawArc(ink, startAngle = if (loading) loadingAngle.value - 90f else -90f,
                            sweepAngle = if (loading) 100f else 360f * progress, useCenter = false,
                            topLeft = Offset(size.width * .05f, size.height * .05f), size = Size(size.width * .9f, size.height * .9f),
                            style = Stroke(1.8.dp.toPx(), cap = androidx.compose.ui.graphics.StrokeCap.Round))
                    }
                    PlayerSharedControlIcon(PlayerSharedControl.TOGGLE, ink, Modifier.size(if (dense) 15.dp else 16.dp),
                        playing = state.showPause, mini = true)
                }
                if (!compact) {
                    MiniControl("下一首", onNext, Modifier.testTag("mini_next"), enabled, size = 34.dp) { ink ->
                        Image(painterResource(R.drawable.player_symbol_skip_next_fill1), null,
                            Modifier.size(19.dp).graphicsLayer { rotationZ = 90f },
                            colorFilter = ColorFilter.tint(ink))
                    }
                }
                Box(Modifier.padding(top = if (dense) 0.dp else 2.dp)) {
                    Box(
                        Modifier.size(coverSize)
                            .graphicsLayer { translationY = dragged.coerceIn(-threshold * 1.5f, threshold * 1.5f) * .12f }
                            .onGloballyPositioned { coordinates ->
                                reportOpenBounds(coordinates.boundsInRoot())
                                onArtworkOrigin {
                                    if (pair != null || !coordinates.isAttached) null else PlayerArtworkOrigin(
                                        Rect(coordinates.localToRoot(Offset.Zero),
                                            Size(coordinates.size.width.toFloat(), coordinates.size.height.toFloat())),
                                        coverAngle.value, borderColor,
                                    )
                                }
                            }
                            .semantics {
                                contentDescription = "$titleSummary，打开播放页"
                                if (enabled) customActions = listOf(
                                    CustomAccessibilityAction("上一首") { previous(); true },
                                    CustomAccessibilityAction("下一首") { next(); true },
                                )
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        if (pair != null) {
                            ListeningPairArtwork(
                                pair,
                                Modifier.fillMaxSize().clip(CircleShape).testTag("mini_pair_artwork")
                                    .combinedClickable(
                                        interactionSource = null, indication = null,
                                        onClick = onOpen, onLongClick = onLocateCurrentSong,
                                        onLongClickLabel = if (onLocateCurrentSong != null) "定位当前歌曲" else null,
                                    ),
                            )
                        } else {
                            MusicCover(
                                song?.cover.orEmpty(),
                                Modifier.size(coverSize).testTag("mini_cover")
                                    .playerMotionDiagnostics { this[CoverRotation] = rotation.value }
                                    .graphicsLayer { rotationZ = rotation.value; alpha = if (artworkVisible()) 1f else 0f }
                                    .clip(CircleShape)
                                    .border(2.dp, coverBorder, CircleShape)
                                    .combinedClickable(
                                        interactionSource = null, indication = null,
                                        onClick = onOpen, onLongClick = onLocateCurrentSong,
                                        onLongClickLabel = if (onLocateCurrentSong != null) "定位当前歌曲" else null,
                                    ),
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * Compact live synced lyrics pill for the wide Home top bar (paired with the search capsule once
 * the profile avatar moves to the center of the right DuoSideRail).
 */
@Composable internal fun WideHeaderLyricsPill(
    vm: PlayerViewModel,
    onOpen: () -> Unit,
    active: Boolean = true,
    modifier: Modifier = Modifier,
) {
    val playback = vm.state.collectAsStateWithLifecycle()
    val queue = vm.queue.collectAsStateWithLifecycle()
    val state by remember(playback) { derivedStateOf(structuralEqualityPolicy()) { playback.value.miniTransport() } }
    val song by remember(queue) { derivedStateOf(structuralEqualityPolicy()) { queue.value.current } }
    if (song == null && state.mode == PlayerMode.LOCAL) return
    val songKey = remember(song) { song?.let(SongLyricsStore::identity) }
    val currentMatches = songKey != null && remember(state.song) { state.song?.let(SongLyricsStore::identity) } == songKey
    val lyric = if (currentMatches) miniPlayerLyric(vm, songKey, song?.id, state.mode, active) else ""
    val primaryLine = lyric.ifBlank { song?.name ?: "等待房间点歌" }
    val secondaryLine = if (lyric.isNotBlank()) {
        MusicTextFormat.joinMetadata(song?.name, song?.artists)
    } else {
        song?.artists.orEmpty()
    }
    val colors = COUITheme.colorScheme
    val shape = CircleShape
    val press = rememberElasticPressState()
    val glass = LocalLiquidGlassEnabled.current && android.os.Build.VERSION.SDK_INT >= 33
    val dark = colors.labelPrimary.luminance() > .5f
    val backdrop = LocalGlassBackdrop.current
    val surface = if (glass) {
        Modifier.glassSurface(backdrop, shape, glow = { press.amount })
    } else {
        Modifier
            .dropShadow(shape, Shadow(24.dp, Color.Black.copy(alpha = if (dark) .24f else .08f), offset = DpOffset(0.dp, 8.dp)))
            .dropShadow(shape, Shadow(3.dp, Color.Black.copy(alpha = if (dark) .12f else .04f), offset = DpOffset(0.dp, 1.dp)))
            .clip(shape)
            .background(if (dark) colors.cardPressed else colors.cardBackground)
    }
    val playing = active && state.playing && currentMatches
    val wavePhase = if (playing) {
        val transition = rememberInfiniteTransition(label = "header lyrics wave")
        transition.animateFloat(
            initialValue = 0f,
            targetValue = (2.0 * kotlin.math.PI).toFloat(),
            animationSpec = infiniteRepeatable(tween(1200, easing = LinearEasing)),
            label = "header lyrics wave phase",
        )
    } else remember { mutableFloatStateOf(0f) }
    ElasticPress(
        modifier = modifier
            .height(DockedSearchHeight.dp)
            .widthIn(min = 180.dp, max = 320.dp)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                role = Role.Button,
                onClick = onOpen,
            )
            .testTag("wide_header_lyrics")
            .semantics { contentDescription = "当前歌词：$primaryLine，打开播放页" },
        state = press,
    ) {
        Row(
            modifier = Modifier
                .fillMaxHeight()
                .widthIn(min = 180.dp, max = 320.dp)
                .then(surface)
                .padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            val barColor = if (playing) colors.primary else colors.labelPrimary.copy(alpha = .45f)
            Canvas(Modifier.size(14.dp, 14.dp)) {
                val barWidth = 2.2.dp.toPx()
                val gap = (size.width - barWidth * 3f) / 2f
                val baseHeights = floatArrayOf(0.45f, 0.85f, 0.6f)
                val offsets = floatArrayOf(0f, 1.9f, 3.7f)
                for (i in 0 until 3) {
                    val fraction = if (playing) {
                        (0.32f + 0.64f * ((kotlin.math.sin((wavePhase.value + offsets[i]).toDouble()).toFloat() + 1f) * 0.5f))
                    } else {
                        baseHeights[i]
                    }
                    val h = size.height * fraction
                    val x = i * (barWidth + gap) + barWidth / 2f
                    drawLine(
                        color = barColor,
                        start = Offset(x, size.height - (size.height - h) / 2f),
                        end = Offset(x, (size.height - h) / 2f),
                        strokeWidth = barWidth,
                        cap = androidx.compose.ui.graphics.StrokeCap.Round,
                    )
                }
            }
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(MusicTypographySpacing.InnerGapTight, Alignment.CenterVertically),
            ) {
                AnimatedContent(
                    targetState = primaryLine,
                    transitionSpec = {
                        (fadeIn(tween(220)) + slideInVertically(tween(220)) { it / 3 }) togetherWith
                            (fadeOut(tween(160)) + slideOutVertically(tween(160)) { -it / 3 })
                    },
                    label = "wide header lyric line",
                ) { line ->
                    io.github.suqi8.coui.kmp.basic.Text(
                        text = line,
                        style = MusicTheme.typography.wideHeaderLyric,
                        color = colors.labelPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (secondaryLine.isNotBlank()) {
                    io.github.suqi8.coui.kmp.basic.Text(
                        text = secondaryLine,
                        style = MusicTheme.typography.wideHeaderMeta,
                        color = colors.labelSecondaryVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Composable private fun MiniControl(label: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true,
    size: androidx.compose.ui.unit.Dp = 48.dp,
    content: @Composable BoxScope.(androidx.compose.ui.graphics.Color) -> Unit) {
    val ink = COUITheme.colorScheme.labelPrimary.copy(alpha = if (enabled) .9f else .3f)
    Box(modifier.size(size).clip(CircleShape).clickable(enabled = enabled, role = Role.Button,
        interactionSource = null, indication = null, onClick = onClick)
        .semantics { contentDescription = label; if (!enabled) disabled() }, contentAlignment = Alignment.Center) {
        content(ink)
    }
}
