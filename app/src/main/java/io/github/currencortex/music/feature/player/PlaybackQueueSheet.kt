package io.github.currencortex.music.feature.player

import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.*
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.*
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.currencortex.music.core.media.*
import io.github.currencortex.music.data.song.Song
import io.github.currencortex.music.data.song.NeteaseSongActionsRepository
import io.github.currencortex.music.ui.component.*
import io.github.currencortex.music.ui.theme.MusicInk
import io.github.currencortex.music.ui.theme.MusicTextFormat
import io.github.currencortex.music.ui.theme.MusicTheme
import io.github.currencortex.music.ui.theme.MusicTypographySpacing
import io.github.suqi8.coui.kmp.blur.Backdrop
import io.github.suqi8.coui.kmp.blur.isRuntimeShaderSupported
import io.github.suqi8.coui.kmp.blur.layerBackdrop
import io.github.suqi8.coui.kmp.blur.rememberLayerBackdrop
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import io.github.suqi8.coui.kmp.basic.Text
import io.github.suqi8.coui.kmp.basic.Icon
import io.github.suqi8.coui.kmp.theme.COUITheme
import kotlin.math.roundToInt

internal data class NativeQueueActions(val recommended: Boolean, val description: String,
    val onRecommendation: (Boolean) -> Unit, val onDownload: () -> Unit, val onCollect: () -> Unit,
    val onSongMenu: (Song) -> Unit)

internal class QueuePageMotion {
    val animation = Animatable(0f)
    var dragged by mutableStateOf<Float?>(null)
    val progress get() = dragged ?: animation.value
}
internal val QueuePageProgress = SemanticsPropertyKey<Float>("QueuePageProgress")

@Composable fun PlaybackQueueSheet(
    vm: PlayerViewModel,
    onDismiss: () -> Unit,
    actions: (@Composable (Song) -> Unit)? = null,
    originBounds: (() -> Rect?)? = null,
    onOpenPlayer: (() -> Unit)? = null,
    onTogglePlayback: (() -> Unit)? = null,
) {
    PlaybackQueuePage(
        vm = vm,
        motion = remember { QueuePageMotion() },
        backdrop = true,
        tag = "mini_queue_sheet",
        onDismiss = onDismiss,
        songActions = actions,
        originBounds = originBounds,
        onOpenPlayer = onOpenPlayer,
        onTogglePlayback = onTogglePlayback,
    )
}

@Composable internal fun PlaybackQueuePage(
    vm: PlayerViewModel,
    motion: QueuePageMotion,
    backdrop: Boolean,
    tag: String,
    onDismiss: () -> Unit,
    songActions: (@Composable (Song) -> Unit)? = null,
    originBounds: (() -> Rect?)? = null,
    onOpenPlayer: (() -> Unit)? = null,
    onTogglePlayback: (() -> Unit)? = null,
) {
    val queue by vm.queue.collectAsStateWithLifecycle()
    val player by vm.state.collectAsStateWithLifecycle()
    val loading by vm.heartLoading.collectAsStateWithLifecycle()
    val actions by vm.actions.collectAsStateWithLifecycle()
    val together by vm.together.state.collectAsStateWithLifecycle()
    val sharedQueue by vm.together.queue.collectAsStateWithLifecycle()
    val appearance by vm.container.settings.state.collectAsStateWithLifecycle()
    val background = remember(appearance.playerBackground) { vm.container.playerBackgrounds.file(appearance.playerBackground) }
    val shared = together.active
    val displayed = if (shared) sharedQueue else queue
    val openMenu = LocalSongMenu.current
    var downloading by remember { mutableStateOf(false) }
    var collecting by remember { mutableStateOf(false) }
    var batch by remember { mutableStateOf<List<Song>>(emptyList()) }
    val nativeActions = if (shared) NativeQueueActions(together.room?.openHeartRcmd == true,
        together.room?.playlistCopywriting.orEmpty().ifBlank { "根据双方口味，心动推荐" }, vm.together::setRecommendation,
        { batch = displayed.songs.toList(); downloading = true },
        { batch = displayed.songs.toList(); collecting = true },
        { song -> openMenu?.invoke(SongMenu(song, { vm.together.selectSong(song.id) },
            { vm.player.add(song, true) }, { vm.player.add(song) }, extra = { songActions?.invoke(song) })) }) else null
    CompositionLocalProvider(LocalPlayerPagerArtwork provides LocalPlayerPagerArtwork.current.takeIf {
        queue.current?.id == displayed.current?.id
    }) {
    PlaybackQueueContent(displayed, if (shared) !together.busy else player.mode == PlayerMode.LOCAL,
        if (shared) together.queueLoading else loading,
        !shared && NeteaseSongActionsRepository.songId(queue.current) != null,
        if (shared) together.error ?: together.queueError else actions.error,
        motion, backdrop, tag,
        onSelect = { index -> if (shared) displayed.songs.getOrNull(index)?.let { vm.together.selectSong(it.id) } else vm.player.select(index) },
        onRemove = { index -> if (shared) displayed.songs.getOrNull(index)?.let { vm.together.removeSong(it.id) } else vm.player.remove(index) },
        onClear = { if (shared) vm.together.clearQueue() else vm.player.clear() },
        onMode = vm::setPlaybackMode, onDismiss = onDismiss, shared = shared, nativeActions = nativeActions,
        customBackground = background, backgroundBlur = appearance.playerBackgroundBlur,
        onMove = if (shared) null else vm.player::move,
        originBounds = originBounds,
        sideControlBar = { progress, startRect, endRect, sheetBackdrop, onClose ->
            SideQueueMorphingControlBar(
                vm = vm,
                progress = progress,
                startRect = startRect,
                endRect = endRect,
                backdrop = sheetBackdrop,
                blur = appearance.blur,
                liquidGlass = appearance.liquidGlass,
                navigationGlow = appearance.navigationGlow,
                onOpenPlayer = { onOpenPlayer?.invoke() ?: onClose() },
                onToggle = { onTogglePlayback?.invoke() ?: vm.player.toggle() },
                onPrevious = { vm.player.previous(vm.state.value.showPause) },
                onNext = { vm.player.next(vm.state.value.showPause) },
                onCloseQueue = onClose,
            )
        })
    }
    NativeQueueCollectionDialog(vm, batch, collecting) { collecting = false }
    io.github.currencortex.music.feature.download.QueueDownloadDialog(vm.container, batch, downloading) { downloading = false }
}

/** One viewport and queue for both entry points; no separate dialog queue or audio restart on opening. */
@Composable internal fun PlaybackQueueContent(queue: QueueSnapshot, editable: Boolean, loading: Boolean,
    heartAvailable: Boolean, error: String?, motion: QueuePageMotion, backdrop: Boolean, tag: String,
    onSelect: (Int) -> Unit, onRemove: (Int) -> Unit, onClear: () -> Unit,
    onMode: (PlaybackMode) -> Unit, onDismiss: () -> Unit, shared: Boolean = false,
    nativeActions: NativeQueueActions? = null, customBackground: java.io.File? = null, backgroundBlur: Float = 35f,
    onMove: ((Int, Int, List<Song>) -> Unit)? = null,
    originBounds: (() -> Rect?)? = null,
    sideControlBar: (@Composable (progress: Float, startRect: Rect, endRect: Rect, backdrop: Backdrop?, onClose: () -> Unit) -> Unit)? = null) {
    val sideDrawer = backdrop && LocalMusicWindowLayout.current.isWide
    val transfer = LocalPlayerPagerArtwork.current.takeUnless { backdrop }
    val rawMiniTransfer = LocalMiniQueueTransition.current
    val miniTransfer = rawMiniTransfer.takeIf { backdrop && !sideDrawer }
    SideEffect {
        if (sideDrawer) rawMiniTransfer?.clear()
        miniTransfer?.motion = motion
        miniTransfer?.headerKey = queue.current?.let(io.github.currencortex.music.feature.lyrics.data.SongLyricsStore::identity)
    }
    DisposableEffect(miniTransfer) { onDispose { miniTransfer?.clear() } }
    val scope = rememberCoroutineScope()
    val dismiss by rememberUpdatedState(onDismiss)
    val list = rememberLazyListState((queue.index - 2).coerceAtLeast(0))
    val rowKeys = remember(queue.songs) {
        val occurrences = mutableMapOf<String, Int>()
        queue.songs.map { song ->
            val identity = "${song.musicSource}:${song.privateIdentity}:${song.id}:${song.video}:${song.localUri}"
            val occurrence = occurrences.getOrDefault(identity, 0)
            occurrences[identity] = occurrence + 1
            "$identity-$occurrence"
        }
    }
    val reorder = remember(queue.songs, list) { QueueReorderState(rowKeys, list) }
    val canReorder = editable && !shared && onMove != null && queue.songs.size > 1
    val horizontalInset = 24.dp
    val reorderGesture = queueReorderGesture(reorder, canReorder, horizontalInset) { from, to -> onMove?.invoke(from, to, queue.songs) }
    var modeOpen by remember { mutableStateOf(false) }
    var confirmClear by remember { mutableStateOf(false) }
    var settling by remember { mutableStateOf<Job?>(null) }
    var closing by remember { mutableStateOf(false) }
    var height by remember { mutableFloatStateOf(1f) }
    val fling = with(LocalDensity.current) { 700.dp.toPx() }
    fun settle(close: Boolean) {
        if (closing) return
        settling?.cancel()
        closing = close
        val start = motion.progress
        settling = scope.launch {
            motion.animation.snapTo(start)
            motion.dragged = null
            motion.animation.animateTo(
                if (close) 0f else 1f,
                if (sideDrawer) {
                    tween(
                        ((if (close) 300 else 380) * (if (close) start else 1f - start)).toInt().coerceAtLeast(120),
                        easing = if (close) CubicBezierEasing(.28f, 0f, .15f, 1f) else CubicBezierEasing(.18f, 0f, 0f, 1f),
                    )
                } else {
                    tween(
                        (280 * (if (close) start else 1 - start)).toInt().coerceAtLeast(120),
                        easing = CubicBezierEasing(.2f, 0f, .2f, 1f),
                    )
                },
            )
            if (close) dismiss()
        }
    }
    fun drag(delta: Float): Float {
        if (closing || modeOpen || confirmClear || reorder.active) return 0f
        if (motion.dragged == null) {
            settling?.cancel()
            motion.dragged = motion.progress
            scope.launch { motion.animation.stop() }
        }
        val before = motion.progress
        motion.dragged = (before - delta / height).coerceIn(0f, 1f)
        return (before - motion.progress) * height
    }
    fun release(velocity: Float) {
        if (motion.dragged != null) settle(if (kotlin.math.abs(velocity) > fling) velocity > 0 else motion.progress < .82f)
    }
    LaunchedEffect(motion) {
        // Opening from the player is driven by its existing pointer stream until release.
        if (motion.dragged == null) settling = scope.launch {
            motion.animation.animateTo(
                1f,
                if (sideDrawer) tween(380, easing = CubicBezierEasing(.18f, 0f, 0f, 1f))
                else tween(300, easing = CubicBezierEasing(.2f, 0f, .2f, 1f)),
            )
        }
    }
    LaunchedEffect(queue.current?.id) {
        reorder.cancel()
        if (queue.index >= 0) list.scrollToItem((queue.index - 2).coerceAtLeast(0))
    }
    DisposableEffect(motion) { onDispose { motion.dragged = null } }
    BackHandler { when {
        confirmClear -> confirmClear = false
        modeOpen -> modeOpen = false
        reorder.active -> reorder.cancel()
        else -> settle(true)
    } }
    val nested = object : NestedScrollConnection {
        override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
            if (reorder.active) return Offset.Zero
            if (source == NestedScrollSource.UserInput && (motion.dragged != null ||
                    (available.y > 0 && !list.canScrollBackward))) return Offset(0f, drag(available.y))
            return Offset.Zero
        }
        override suspend fun onPreFling(available: Velocity): Velocity {
            if (motion.dragged == null) return Velocity.Zero
            release(available.y)
            return available
        }
    }
    val dragHeader = if (sideDrawer) Modifier else Modifier.draggable(rememberDraggableState { drag(it) }, Orientation.Vertical,
        onDragStopped = { release(it) })
    val interactions = remember { MutableInteractionSource() }
    var viewportTopLeft by remember { mutableStateOf(Offset.Zero) }
    val density = LocalDensity.current
    val layoutDir = LocalLayoutDirection.current
    val safeDrawing = WindowInsets.safeDrawing
    val sheetBackdrop = if (sideDrawer && Build.VERSION.SDK_INT >= 33 && isRuntimeShaderSupported()) {
        rememberLayerBackdrop()
    } else null
    BoxWithConstraints(
        Modifier.fillMaxSize().testTag(tag)
            .onGloballyPositioned {
                val rootRect = it.boundsInRoot()
                viewportTopLeft = rootRect.topLeft
                miniTransfer?.viewport = rootRect
            }
            .semantics { this[QueuePageProgress] = motion.progress; isTraversalGroup = true }
            .pointerInput(Unit) { detectTapGestures {} },
    ) {
        val viewportW = constraints.maxWidth.toFloat().coerceAtLeast(1f)
        val viewportH = constraints.maxHeight.toFloat().coerceAtLeast(1f)
        val drawerWidth = (maxWidth * 0.36f).coerceIn(368.dp, 456.dp)
        val insetTopPx = safeDrawing.getTop(density).toFloat()
        val insetBottomPx = safeDrawing.getBottom(density).toFloat()
        val insetEndPx = safeDrawing.getRight(density, layoutDir).toFloat()
        val edgePadPx = with(density) { 12.dp.toPx() }
        val drawerW = with(density) { drawerWidth.toPx() }.coerceAtMost((viewportW - edgePadPx * 2f).coerceAtLeast(1f))
        val drawerRight = viewportW - insetEndPx - edgePadPx
        val drawerLeft = (drawerRight - drawerW).coerceAtLeast(edgePadPx)
        val drawerTop = insetTopPx + edgePadPx
        val drawerBottom = (viewportH - insetBottomPx - edgePadPx).coerceAtLeast(drawerTop + with(density) { 280.dp.toPx() })
        val drawerRect = Rect(drawerLeft, drawerTop, drawerRight, drawerBottom)

        val fallbackStartW = with(density) { SIDE_QUEUE_CONTROL_THICKNESS.toPx() }
        val fallbackStartH = with(density) { SIDE_QUEUE_CONTROL_LENGTH.toPx() }.coerceAtMost(drawerRect.height)
        val startRect = remember(originBounds?.invoke(), viewportTopLeft, drawerRect, fallbackStartW, fallbackStartH) {
            originBounds?.invoke()?.let { rootRect ->
                if (rootRect.width > 0f && rootRect.height > 0f) rootRect.translate(-viewportTopLeft) else null
            } ?: Rect(
                left = drawerRect.right - fallbackStartW,
                top = drawerRect.bottom - fallbackStartH,
                right = drawerRect.right,
                bottom = drawerRect.bottom,
            )
        }

        val controlW = with(density) { SIDE_QUEUE_CONTROL_LENGTH.toPx() }
            .coerceAtMost((drawerRect.width - with(density) { 32.dp.toPx() }).coerceAtLeast(1f))
        val controlH = with(density) { SIDE_QUEUE_CONTROL_THICKNESS.toPx() }
        val controlBottom = drawerRect.bottom - with(density) { SIDE_QUEUE_CONTROL_BOTTOM_MARGIN.toPx() }
        val controlCenterX = (drawerRect.left + drawerRect.right) * 0.5f
        val controlEndRect = Rect(
            left = controlCenterX - controlW * 0.5f,
            top = controlBottom - controlH,
            right = controlCenterX + controlW * 0.5f,
            bottom = controlBottom,
        )

        val p = motion.progress.coerceIn(0f, 1f)
        val curLeft = startRect.left + (drawerRect.left - startRect.left) * p
        val curTop = startRect.top + (drawerRect.top - startRect.top) * p
        val curRight = startRect.right + (drawerRect.right - startRect.right) * p
        val curBottom = startRect.bottom + (drawerRect.bottom - startRect.bottom) * p
        val curRadius = with(density) { 30.dp.toPx() } * (1f - p) + with(density) { 28.dp.toPx() } * p
        val localClip = Rect(
            left = curLeft - drawerRect.left,
            top = curTop - drawerRect.top,
            right = curRight - drawerRect.left,
            bottom = curBottom - drawerRect.top,
        )
        val cardAlpha = (p / 0.16f).coerceIn(0f, 1f)
        val cardContentAlpha = ((p - 0.36f) / 0.50f).coerceIn(0f, 1f)
        val cardContentScale = 0.96f + 0.04f * p

        height = viewportH
        Box(
            Modifier.fillMaxSize()
                .then(if (sheetBackdrop != null) Modifier.layerBackdrop(sheetBackdrop) else Modifier),
        ) {
        if (backdrop && !sideDrawer) PlayerBackdrop(queue.current?.cover.orEmpty(), Modifier.matchParentSize().graphicsLayer { alpha = motion.progress },
            customBackground, backgroundBlur)
        if (sideDrawer) {
            Box(Modifier.matchParentSize()
                .background(Color.Black.copy(alpha = .44f * p))
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { settle(true) })
        }
        Box(
            (if (sideDrawer) {
                Modifier
                    .offset { IntOffset(drawerRect.left.roundToInt(), drawerRect.top.roundToInt()) }
                    .layout { measurable, _ ->
                        val w = drawerRect.width.roundToInt().coerceAtLeast(1)
                        val h = drawerRect.height.roundToInt().coerceAtLeast(1)
                        val placeable = measurable.measure(Constraints.fixed(w, h))
                        layout(w, h) { placeable.place(0, 0) }
                    }
                    .pointerInput(Unit) { detectTapGestures {} }
                    .graphicsLayer {
                        alpha = cardAlpha
                        shape = MorphRectShape(localClip, curRadius)
                        clip = true
                    }
                    .drawWithContent {
                        drawContent()
                        val stroke = 1.dp.toPx()
                        drawRoundRect(
                            color = Color.White.copy(alpha = .12f * p),
                            topLeft = Offset(localClip.left + stroke / 2f, localClip.top + stroke / 2f),
                            size = Size(
                                (localClip.width - stroke).coerceAtLeast(0f),
                                (localClip.height - stroke).coerceAtLeast(0f),
                            ),
                            cornerRadius = CornerRadius(curRadius, curRadius),
                            style = Stroke(stroke),
                        )
                    }
            } else {
                Modifier.fillMaxSize().graphicsLayer { translationY = size.height * (1 - motion.progress) }
            })
            .onGloballyPositioned { transfer?.queuePage = it; transfer?.updateBounds(); miniTransfer?.page = it },
        ) {
            if (sideDrawer) {
                PlayerBackdrop(queue.current?.cover.orEmpty(), Modifier.matchParentSize(), customBackground, backgroundBlur)
            }
        Column(
            Modifier.fillMaxSize()
                .then(
                    if (sideDrawer) Modifier.graphicsLayer {
                        alpha = cardContentAlpha
                        translationX = localClip.left * 0.65f
                        translationY = localClip.top * 0.35f
                        scaleX = cardContentScale
                        scaleY = cardContentScale
                        transformOrigin = TransformOrigin(0f, 0f)
                    } else Modifier.statusBarsPadding().navigationBarsPadding(),
                )
                .align(Alignment.TopCenter),
        ) {
            Column(Modifier.fillMaxWidth().padding(horizontal = horizontalInset).then(if (sideDrawer) Modifier else dragHeader).testTag("queue_drag_handle")) {
                queue.current?.let { song ->
                    Row(Modifier.fillMaxWidth().testTag("queue_current_song")
                        .clickable(interactionSource = interactions, indication = null) { settle(true) }
                        .padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        if (transfer != null) PlayerArtwork(song.cover, Modifier.size(48.dp).testTag("queue_current_cover"),
                            transitionTarget = false, pagerRole = PlayerPagerArtworkRole.QUEUE)
                        else MusicCover(song.cover, Modifier.size(48.dp).testTag("queue_current_cover")
                            .onGloballyPositioned { miniTransfer?.cover = it }
                            .graphicsLayer { alpha = if (miniTransfer?.coverMoving == true) 0f else 1f }, cornerRadius = 8.dp)
                        Column(Modifier.weight(1f).padding(start = 12.dp),
                            verticalArrangement = Arrangement.spacedBy(MusicTypographySpacing.InnerGapTight)) {
                            if (miniTransfer != null) {
                                MiniQueueHeaderText(miniTransfer, song.name, Modifier.testTag("queue_current_title"))
                                MiniQueueHeaderText(miniTransfer, song.queueSummary(), Modifier.testTag("queue_current_subtitle"), subtitle = true)
                            } else {
                            PlayerSongText(song.name, Modifier.testTag("queue_current_title"), role = if (transfer != null) PlayerPagerArtworkRole.QUEUE else null,
                                color = MusicInk.MediaPrimary, style = MusicTheme.typography.sectionTitle, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            PlayerSongText(song.queueSummary(), Modifier.testTag("queue_current_subtitle"), role = if (transfer != null) PlayerPagerArtworkRole.QUEUE else null,
                                subtitle = true, color = MusicInk.MediaSecondary, style = MusicTheme.typography.playerHeaderArtist,
                                maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                        if (sideDrawer) {
                            QueueIconAction(MusicIcons.Close, "关闭队列", true, { settle(true) }, "queue_drawer_close")
                        }
                    }
                }
                Box(Modifier.fillMaxWidth().height(if (sideDrawer) 54.dp else 64.dp)) {
                    Text("${if (queue.index >= 0) queue.index + 1 else 0} / ${queue.songs.size}",
                        Modifier.align(Alignment.CenterStart).padding(start = 8.dp).testTag("queue_position"),
                        style = MusicTheme.typography.numericCounter, color = MusicInk.MediaTertiary)
                    Text(if (shared) "一起听歌单" else "播放队列", Modifier.align(Alignment.Center),
                        style = MusicTheme.typography.subsectionTitle, color = MusicInk.MediaPrimary)
                    QueueTextAction("清除", { confirmClear = true }, editable && queue.songs.isNotEmpty(),
                        Modifier.align(Alignment.CenterEnd).width(48.dp).testTag("queue_clear"))
                }
                Box(Modifier.fillMaxWidth().height(1.dp).background(Color.White.copy(alpha = .07f)))
                if (nativeActions != null) {
                    Row(Modifier.fillMaxWidth().padding(start = 8.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Row(Modifier.weight(1f).heightIn(min = 48.dp).testTag("queue_recommendation")
                            .toggleable(nativeActions.recommended, enabled = editable, role = Role.Checkbox,
                                onValueChange = nativeActions.onRecommendation), verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.size(20.dp), contentAlignment = Alignment.Center) {
                                if (nativeActions.recommended) Icon(MusicIcons.Check, null, Modifier.size(18.dp), tint = Color.White.copy(alpha = .8f))
                                else Box(Modifier.size(14.dp).border(1.dp, Color.White.copy(alpha = .5f), CircleShape))
                            }
                            Text(nativeActions.description, Modifier.padding(start = 8.dp, end = 8.dp),
                                style = MusicTheme.typography.bodyCompact,
                                maxLines = 2, overflow = TextOverflow.Ellipsis, color = MusicInk.MediaSecondary)
                        }
                        QueueIconAction(MusicIcons.Download, "下载全部", editable && queue.songs.isNotEmpty(), nativeActions.onDownload, "queue_download_all")
                        QueueIconAction(MusicIcons.Folder, "收藏全部到歌单", editable && queue.songs.isNotEmpty(), nativeActions.onCollect, "queue_collect_all")
                    }
                }
            }
            // Keep the viewport full-width so lifted rows can cast their shadows into
            // the side gutters. Content padding preserves the resting row alignment;
            // the viewport still clips vertically at the header and footer.
            if (queue.songs.isEmpty()) Box(Modifier.weight(1f).fillMaxWidth().then(dragHeader), contentAlignment = Alignment.Center) {
                Text("播放队列为空", color = MusicInk.MediaSecondary, style = MusicTheme.typography.bodyPrimary)
            } else LazyColumn(Modifier.weight(1f).fillMaxWidth().clipToBounds().testTag("queue_songs")
                .then(if (sideDrawer) Modifier else Modifier.nestedScroll(nested)).then(reorderGesture),
                state = list, contentPadding = PaddingValues(horizontal = horizontalInset, vertical = 8.dp)) {
                itemsIndexed(reorder.order, key = { _, source -> rowKeys[source] }) { index, source ->
                    val song = queue.songs[source]
                    val lifted = reorder.dragged == source || reorder.returning == source
                    val lift by animateFloatAsState(if (reorder.dragged == source) 1f else 0f,
                        spring(dampingRatio = .8f, stiffness = 500f), label = "queue row lift")
                    val rowBackground by animateColorAsState(
                        if (reorder.dragged == source) Color(0xFF383B43)
                        else if (source == queue.index) Color.White.copy(alpha = .11f) else Color.Transparent,
                        tween(180), label = "queue row background")
                    Row(Modifier.fillMaxWidth().zIndex(if (lifted) 1f else 0f)
                        .animateItem(placementSpec = if (lifted) null else spring(dampingRatio = .9f, stiffness = 450f))
                        .graphicsLayer {
                            translationY = reorder.translation(source)
                            scaleX = 1f - .025f * lift; scaleY = 1f + .025f * lift
                            shadowElevation = 12.dp.toPx() * lift
                            shape = RoundedCornerShape(14.dp); clip = true
                        }
                        .background(rowBackground, RoundedCornerShape(14.dp)).testTag("queue_row_$index"), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f).combinedClickable(enabled = editable && !reorder.active, interactionSource = remember { MutableInteractionSource() },
                            indication = null, onLongClick = nativeActions?.let { { it.onSongMenu(song) } },
                            onClick = { if (source != queue.index) onSelect(source) })
                            .semantics {
                                selected = source == queue.index
                                if (canReorder && !reorder.active) customActions = buildList {
                                    if (source > 0) add(CustomAccessibilityAction("上移") { onMove(source, source - 1, queue.songs); true })
                                    if (source < queue.songs.lastIndex) add(CustomAccessibilityAction("下移") { onMove(source, source + 1, queue.songs); true })
                                }
                            }.testTag("queue_song_$index")
                            .padding(horizontal = 8.dp, vertical = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(MusicTypographySpacing.InnerGapTight)) {
                            Text(song.name,
                                color = if (source == queue.index) MusicInk.MediaPrimary else MusicInk.MediaReadingPrimary,
                                style = MusicTheme.typography.trackTitle, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(song.queueSummary(), color = MusicInk.MediaTertiary,
                                style = MusicTheme.typography.trackSubtitle, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        Box(Modifier.size(48.dp).testTag("queue_remove_$index").clickable(enabled = editable && !reorder.active,
                            interactionSource = remember { MutableInteractionSource() }, indication = null) { onRemove(source) }
                            .semantics { contentDescription = "移除 ${song.name}" }, contentAlignment = Alignment.Center) {
                            Text("−", color = if (editable) MusicInk.MediaTertiary else MusicInk.MediaDisabled,
                                style = MusicTheme.typography.dialogTitle.copy(fontWeight = FontWeight.Normal))
                        }
                    }
                }
            }
            Column(Modifier.fillMaxWidth().padding(horizontal = horizontalInset).then(dragHeader).padding(bottom = if (sideDrawer) 0.dp else 12.dp)) {
                Box(Modifier.fillMaxWidth().height(1.dp).background(Color.White.copy(alpha = .07f)))
                error?.let { Text(it, color = MusicInk.MediaSecondary, style = MusicTheme.typography.bodyCompact,
                    modifier = Modifier.padding(start = 8.dp, end = 8.dp, top = 10.dp)) }
                if (!shared && !editable) Text("请先退出一起听，再编辑队列", color = MusicInk.MediaSecondary, style = MusicTheme.typography.bodyCompact,
                    modifier = Modifier.padding(start = 8.dp, end = 8.dp, top = 10.dp))
                Row(Modifier.fillMaxWidth().padding(top = if (sideDrawer) 6.dp else 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    QueueTextAction(queue.mode.label + if (loading) " · 加载中" else "", { modeOpen = true }, editable,
                        Modifier.testTag("open_player_mode"), pill = true, compact = sideDrawer)
                    Spacer(Modifier.width(12.dp))
                    Text(if (shared) { if (editable) "双方共享歌单" else "正在同步操作…" }
                        else if (sideDrawer) { if (canReorder) "长按拖动排序 · 点击外部关闭" else "点击外部关闭队列" }
                        else if (canReorder) "长按拖动排序 · 下滑返回"
                        else if (backdrop) "向下轻扫关闭队列" else "向下轻扫返回播放界面",
                        Modifier.weight(1f).padding(end = 8.dp), color = MusicInk.MediaTertiary, style = MusicTheme.typography.wideHeaderMeta,
                        maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = androidx.compose.ui.text.style.TextAlign.End)
                }
                if (sideDrawer && sideControlBar != null) {
                    Spacer(Modifier.height(SIDE_QUEUE_CONTROL_THICKNESS + SIDE_QUEUE_CONTROL_BOTTOM_MARGIN + 10.dp))
                }
            }
        }
        }
        }
        if (sideDrawer && sideControlBar != null) {
            sideControlBar(p, startRect, controlEndRect, sheetBackdrop) { settle(true) }
        }
        miniTransfer?.let { MiniQueueSharedElements(it) }
        MusicOverlayDialog(show = modeOpen, title = "播放模式", edgeToEdgeContent = true, onDismissRequest = { modeOpen = false }) {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            PlaybackMode.entries.filter { !shared || it != PlaybackMode.HEART }.forEach { mode ->
                MusicDialogChoiceRow(mode.label, mode == queue.mode,
                    { onMode(mode); modeOpen = false }, enabled = editable &&
                        (mode != PlaybackMode.HEART || heartAvailable),
                    modifier = Modifier.testTag("playback_mode_${mode.name}").semantics { selected = mode == queue.mode })
            }
            }
        }
        MusicOverlayDialog(show = confirmClear, title = "清除播放队列？", onDismissRequest = { confirmClear = false }) {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(if (shared) "会同步清空双方的歌单并暂停播放，一起听会话仍会保留。" else "清除后将停止当前播放。",
                style = MusicTheme.typography.bodySecondary, color = COUITheme.colorScheme.labelSecondaryVariant)
            MusicDialogButton("取消", { confirmClear = false }, modifier = Modifier.testTag("queue_clear_cancel"))
            MusicDialogButton("清除", { onClear(); confirmClear = false }, enabled = editable, modifier = Modifier.testTag("queue_clear_confirm"))
            }
        }
    }
}

private fun Song.queueSummary() = MusicTextFormat.joinMetadata(artists, album)

@Composable private fun QueueIconAction(icon: androidx.compose.ui.graphics.vector.ImageVector, description: String,
    enabled: Boolean, onClick: () -> Unit, tag: String) {
    Box(Modifier.size(48.dp).testTag(tag).clickable(enabled = enabled, role = Role.Button, onClick = onClick), contentAlignment = Alignment.Center) {
        Icon(icon, description, Modifier.size(22.dp), tint = if (enabled) MusicInk.MediaSecondary else MusicInk.MediaDisabled)
    }
}

@Composable private fun QueueTextAction(
    label: String,
    onClick: () -> Unit,
    enabled: Boolean,
    modifier: Modifier,
    pill: Boolean = false,
    compact: Boolean = false,
) {
    val interactions = remember { MutableInteractionSource() }
    val pressed by interactions.collectIsPressedAsState()
    val scale = animateFloatAsState(if (pressed) .94f else 1f, tween(120), label = "queue button press")
    Box(modifier.heightIn(min = if (compact) 38.dp else 48.dp).graphicsLayer { scaleX = scale.value; scaleY = scaleX }
        .clickable(enabled = enabled, role = Role.Button, interactionSource = interactions, indication = null, onClick = onClick)
        .padding(horizontal = 8.dp), contentAlignment = Alignment.Center) {
        Text(label, modifier = if (pill) Modifier.background(Color.White.copy(alpha = .1f), RoundedCornerShape(18.dp))
            .padding(horizontal = 12.dp, vertical = 6.dp) else Modifier,
            color = if (enabled) MusicInk.MediaSecondary else MusicInk.MediaDisabled,
            style = if (pill) MusicTheme.typography.chipLabel else MusicTheme.typography.actionLink)
    }
}
