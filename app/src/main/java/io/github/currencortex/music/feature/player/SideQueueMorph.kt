package io.github.currencortex.music.feature.player

import android.os.Build
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.structuralEqualityPolicy
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.dropShadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.shadow.Shadow
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.currencortex.music.R
import io.github.currencortex.music.core.media.PlayerMode
import io.github.currencortex.music.feature.lyrics.data.SongLyricsStore
import io.github.currencortex.music.ui.component.ListeningPairArtwork
import io.github.currencortex.music.ui.component.MusicCover
import io.github.currencortex.music.ui.component.NavigationGlow
import io.github.currencortex.music.ui.component.iosIndicatorSpecular
import io.github.currencortex.music.ui.component.musicGlassMaterial
import io.github.currencortex.music.ui.component.rememberGravityRotatedHighlight
import io.github.currencortex.music.ui.theme.isInDarkTheme
import io.github.suqi8.coui.kmp.blur.Backdrop
import io.github.suqi8.coui.kmp.blur.isRuntimeShaderSupported
import io.github.suqi8.coui.kmp.theme.COUITheme
import kotlin.math.abs
import kotlin.math.roundToInt

internal val SIDE_QUEUE_CONTROL_LENGTH = 242.dp
internal val SIDE_QUEUE_CONTROL_THICKNESS = 60.dp
internal val SIDE_QUEUE_CONTROL_BOTTOM_MARGIN = 14.dp

/** Clips a full-size container to an arbitrary animated rounded rectangle for container transforms. */
internal data class MorphRectShape(val rect: Rect, val radius: Float) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline =
        Outline.Rounded(RoundRect(rect, CornerRadius(radius, radius)))
}

private fun lerpFloat(start: Float, end: Float, fraction: Float): Float =
    start + (end - start) * fraction

/**
 * Container-transforming control bar shared between the right-rail vertical [SideMiniPlayer]
 * (`60×242dp`) and the wide queue sheet's horizontal bottom dock (`242×60dp`).
 *
 * Every element smoothly glides and re-orients inside the morphing glass capsule:
 * - Cover: bottom -> left (continuous rotation, exact 8dp concentric margin at both ends)
 * - Previous: ▲ (+90°) -> |< (0°)
 * - Play/Pause progress ring: stays upright through the center
 * - Next: ▼ (+90°) -> >| (0°)
 * - Queue icon: top -> right (tapping reverses both container transforms)
 */
@Composable
internal fun SideQueueMorphingControlBar(
    vm: PlayerViewModel,
    progress: Float,
    startRect: Rect,
    endRect: Rect,
    backdrop: Backdrop?,
    blur: Boolean,
    liquidGlass: Boolean,
    navigationGlow: Boolean,
    onOpenPlayer: () -> Unit,
    onToggle: () -> Unit,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onCloseQueue: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val playback = vm.state.collectAsStateWithLifecycle()
    val queue = vm.queue.collectAsStateWithLifecycle()
    val song by remember(queue) { derivedStateOf(structuralEqualityPolicy()) { queue.value.current } }
    val mode by remember(playback) { derivedStateOf { playback.value.mode } }
    if (song == null && mode == PlayerMode.LOCAL) return

    val canControl by remember(playback, queue) {
        derivedStateOf { playback.value.canControlPlayback && queue.value.current != null }
    }
    val playing by remember(playback) { derivedStateOf { playback.value.playing } }
    val showPause by remember(playback) { derivedStateOf { playback.value.showPause } }
    val loading by remember(playback) { derivedStateOf { playback.value.loading || playback.value.resolving } }
    val pair by remember(playback) { derivedStateOf { playback.value.listenTogether } }

    val songKey = remember(song) { song?.let(SongLyricsStore::identity) }
    val currentMatches = songKey != null && remember(playback.value.song) {
        playback.value.song?.let(SongLyricsStore::identity)
    } == songKey
    val duration by remember(playback, currentMatches, song) {
        derivedStateOf {
            (if (currentMatches) playback.value.durationMs.takeIf { it > 0 } else null) ?: song?.durationMs ?: 0L
        }
    }
    val trackProgress by remember(playback, queue, currentMatches, song) {
        derivedStateOf(structuralEqualityPolicy()) {
            val position = if (currentMatches) playback.value.positionMs else queue.value.positionMs
            if (duration > 0) (position.toDouble() / duration).toFloat().coerceIn(0f, 1f) else 0f
        }
    }

    val p = progress.coerceIn(0f, 1f)
    val interactive = p >= 0.90f
    val density = LocalDensity.current
    val dark = isInDarkTheme()
    val view = LocalView.current
    val useHighApiGlass = Build.VERSION.SDK_INT >= 33 && backdrop != null &&
        isRuntimeShaderSupported() && view.isHardwareAccelerated
    val pillShape = remember { RoundedCornerShape(30.dp) }

    val curLeft = lerpFloat(startRect.left, endRect.left, p)
    val curTop = lerpFloat(startRect.top, endRect.top, p)
    val curRight = lerpFloat(startRect.right, endRect.right, p)
    val curBottom = lerpFloat(startRect.bottom, endRect.bottom, p)
    val curW = (curRight - curLeft).coerceAtLeast(1f)
    val curH = (curBottom - curTop).coerceAtLeast(1f)

    val rotation = LocalPlayerArtworkRotation.current ?: rememberCoverRotation(
        song?.id,
        pair == null && playing && song?.video != true,
    )
    val loadingAngle = if (loading) {
        val transition = rememberInfiniteTransition(label = "queue morph loading")
        transition.animateFloat(0f, 360f, infiniteRepeatable(tween(900, easing = LinearEasing)), label = "queue loading ring")
    } else remember { mutableFloatStateOf(0f) }

    val startInk = COUITheme.colorScheme.labelPrimary
    val baseInk = lerp(startInk, Color.White, p)
    val activeInk = baseInk.copy(alpha = if (canControl) .92f else .32f)
    val queueInk = baseInk.copy(alpha = .92f)
    val coverBorder = baseInk.copy(alpha = .85f)
    val startSurfaceColor = if (dark) COUITheme.colorScheme.cardBackground else Color.White
    val morphedSurfaceColor = lerp(startSurfaceColor, Color(0xFF1A1C21), p)

    var draggedX by remember { mutableFloatStateOf(0f) }
    val swipeThreshold = with(density) { 40.dp.toPx() }
    val nextLatest by rememberUpdatedState(onNext)
    val prevLatest by rememberUpdatedState(onPrevious)
    val allowedLatest by rememberUpdatedState(canControl && interactive)

    // Measure exact start (vertical) and end (horizontal) element centers in bar-local coordinates.
    val sourceCompact = startRect.height < with(density) { 196.dp.toPx() }
    val sourceDense = startRect.height < with(density) { 136.dp.toPx() }
    val startW = startRect.width
    val startH = startRect.height
    val endW = endRect.width
    val endH = endRect.height
    val endFit = (endW / with(density) { SIDE_QUEUE_CONTROL_LENGTH.toPx() }).coerceIn(0.76f, 1f)

    val startCenterX = startW * 0.5f
    val endCenterY = endH * 0.5f

    val queueStartY = with(density) { (when { sourceDense -> 21.dp; sourceCompact -> 27.dp; else -> 30.dp }).toPx() }
    val prevStartY = with(density) { (when { sourceDense -> 58.dp; sourceCompact -> 71.dp; else -> 73.dp }).toPx() }
    val playStartY = with(density) { (when { sourceDense -> 58.dp; sourceCompact -> 71.dp; else -> 118.dp }).toPx() }
    val nextStartY = with(density) { (when { sourceDense -> 58.dp; sourceCompact -> 71.dp; else -> 163.dp }).toPx() }
    val coverStartY = startH - with(density) { (if (sourceDense) 26.dp else 30.dp).toPx() }

    val coverEndX = with(density) { 30.dp.toPx() } * endFit
    val prevEndX = with(density) { 79.dp.toPx() } * endFit
    val playEndX = with(density) { 124.dp.toPx() } * endFit
    val nextEndX = with(density) { 169.dp.toPx() } * endFit
    val queueEndX = endW - with(density) { 30.dp.toPx() } * endFit

    val coverCx = lerpFloat(startCenterX, coverEndX, p)
    val coverCy = lerpFloat(coverStartY, endCenterY, p)
    val prevCx = lerpFloat(startCenterX, prevEndX, p)
    val prevCy = lerpFloat(prevStartY, endCenterY, p)
    val playCx = lerpFloat(startCenterX, playEndX, p)
    val playCy = lerpFloat(playStartY, endCenterY, p)
    val nextCx = lerpFloat(startCenterX, nextEndX, p)
    val nextCy = lerpFloat(nextStartY, endCenterY, p)
    val queueCx = lerpFloat(startCenterX, queueEndX, p)
    val queueCy = lerpFloat(queueStartY, endCenterY, p)

    val skipRotation = 90f * (1f - p)
    val skipAlpha = if (sourceCompact) p else 1f
    val coverScale = when {
        sourceDense -> lerpFloat(36f / 44f, 1f, p)
        sourceCompact -> lerpFloat(40f / 44f, 1f, p)
        else -> 1f
    }

    val glassSurfaceModifier = if (useHighApiGlass && Build.VERSION.SDK_INT >= 33) {
        val highlight = if (blur && liquidGlass) {
            rememberGravityRotatedHighlight(iosIndicatorSpecular, -45f)
        } else iosIndicatorSpecular
        Modifier.musicGlassMaterial(
            backdrop = backdrop,
            blurEnabled = blur,
            glassEnabled = liquidGlass,
            highlight = highlight,
            shape = { pillShape },
            surfaceOverride = morphedSurfaceColor,
        )
    } else {
        Modifier
            .background(morphedSurfaceColor.copy(alpha = 0.88f), pillShape)
            .border(1.dp, Color.White.copy(alpha = 0.14f), pillShape)
    }

    Box(
        modifier = modifier
            .offset { IntOffset(curLeft.roundToInt(), curTop.roundToInt()) }
            .layout { measurable, _ ->
                val w = curW.roundToInt().coerceAtLeast(1)
                val h = curH.roundToInt().coerceAtLeast(1)
                val placeable = measurable.measure(Constraints.fixed(w, h))
                layout(w, h) { placeable.place(0, 0) }
            }
            .dropShadow(pillShape, Shadow(radius = 10.dp, color = Color.Black, alpha = if (dark) .28f else .14f))
            .then(glassSurfaceModifier)
            .clip(pillShape)
            .testTag("queue_control_bar")
            .pointerInput(swipeThreshold) {
                detectHorizontalDragGestures(
                    onDragStart = { draggedX = 0f },
                    onHorizontalDrag = { change, dx ->
                        if (allowedLatest) {
                            change.consume()
                            draggedX += dx
                        }
                    },
                    onDragCancel = { draggedX = 0f },
                    onDragEnd = {
                        val offset = draggedX
                        draggedX = 0f
                        if (allowedLatest && abs(offset) >= swipeThreshold) {
                            if (offset < 0f) nextLatest() else prevLatest()
                        }
                    },
                )
            },
    ) {
        if (navigationGlow && song != null) {
            NavigationGlow(
                cover = song?.cover.orEmpty(),
                playback = vm.state,
                meter = vm.container.dockAudioLevel,
                modifier = Modifier.matchParentSize(),
                active = true,
            )
        }

        // 1. Queue toggle icon (top -> far right)
        MorphControlSlot(
            cx = queueCx,
            cy = queueCy,
            size = 36.dp,
            label = "关闭播放队列",
            enabled = interactive,
            tag = "queue_control_close",
            onClick = onCloseQueue,
        ) {
            PlayerSharedControlIcon(PlayerSharedControl.QUEUE, queueInk, Modifier.size(20.dp), mini = true)
        }

        // 2. Previous track (▲ +90° -> |< 0°)
        if (skipAlpha > 0.01f) {
            MorphControlSlot(
                cx = prevCx,
                cy = prevCy,
                size = 34.dp,
                label = "上一首",
                enabled = interactive && canControl,
                tag = "queue_control_previous",
                alpha = skipAlpha,
                onClick = onPrevious,
            ) {
                Image(
                    painter = painterResource(R.drawable.player_symbol_skip_previous_fill1),
                    contentDescription = null,
                    modifier = Modifier.size(19.dp).graphicsLayer { rotationZ = skipRotation },
                    colorFilter = ColorFilter.tint(activeInk),
                )
            }
        }

        // 3. Play/Pause with circular progress ring (upright through center)
        MorphControlSlot(
            cx = playCx,
            cy = playCy,
            size = 40.dp,
            label = if (showPause) "暂停" else "播放",
            enabled = interactive && canControl,
            tag = "queue_control_toggle",
            extraSemantics = {
                progressBarRangeInfo = if (loading) {
                    ProgressBarRangeInfo.Indeterminate
                } else {
                    ProgressBarRangeInfo(trackProgress, 0f..1f)
                }
                stateDescription = if (loading) "正在加载音乐" else "播放进度"
            },
            onClick = onToggle,
        ) {
            Canvas(Modifier.size(30.dp)) {
                val stroke = Stroke(1.8.dp.toPx())
                drawCircle(activeInk.copy(alpha = .2f), radius = size.minDimension * .45f, style = stroke)
                val buffered = if (currentMatches) playback.value.bufferedProgress(duration) else 0f
                if (buffered > 0f) {
                    drawArc(
                        activeInk.copy(alpha = .42f),
                        startAngle = -90f,
                        sweepAngle = 360f * buffered,
                        useCenter = false,
                        topLeft = Offset(size.width * .05f, size.height * .05f),
                        size = Size(size.width * .9f, size.height * .9f),
                        style = stroke,
                    )
                }
                if (loading || trackProgress > 0f) {
                    drawArc(
                        activeInk,
                        startAngle = if (loading) loadingAngle.value - 90f else -90f,
                        sweepAngle = if (loading) 100f else 360f * trackProgress,
                        useCenter = false,
                        topLeft = Offset(size.width * .05f, size.height * .05f),
                        size = Size(size.width * .9f, size.height * .9f),
                        style = Stroke(1.8.dp.toPx(), cap = StrokeCap.Round),
                    )
                }
            }
            PlayerSharedControlIcon(
                PlayerSharedControl.TOGGLE,
                activeInk,
                Modifier.size(16.dp),
                playing = showPause,
                mini = true,
            )
        }

        // 4. Next track (▼ +90° -> >| 0°)
        if (skipAlpha > 0.01f) {
            MorphControlSlot(
                cx = nextCx,
                cy = nextCy,
                size = 34.dp,
                label = "下一首",
                enabled = interactive && canControl,
                tag = "queue_control_next",
                alpha = skipAlpha,
                onClick = onNext,
            ) {
                Image(
                    painter = painterResource(R.drawable.player_symbol_skip_next_fill1),
                    contentDescription = null,
                    modifier = Modifier.size(19.dp).graphicsLayer { rotationZ = skipRotation },
                    colorFilter = ColorFilter.tint(activeInk),
                )
            }
        }

        // 5. Spinning circular album cover (bottom -> far left, 8dp concentric margin at both ends)
        val coverSize = 44.dp
        val coverSizePx = with(density) { coverSize.toPx() }
        Box(
            modifier = Modifier
                .offset {
                    IntOffset(
                        (coverCx - coverSizePx * 0.5f).roundToInt(),
                        (coverCy - coverSizePx * 0.5f).roundToInt(),
                    )
                }
                .size(coverSize)
                .graphicsLayer {
                    scaleX = coverScale
                    scaleY = coverScale
                    translationX = draggedX.coerceIn(-swipeThreshold * 1.5f, swipeThreshold * 1.5f) * .12f
                }
                .clip(CircleShape)
                .clickable(
                    enabled = interactive,
                    interactionSource = null,
                    indication = null,
                    role = Role.Button,
                    onClick = onOpenPlayer,
                )
                .testTag("queue_control_cover")
                .semantics { contentDescription = "${song?.name.orEmpty().ifBlank { "当前播放" }}，打开播放页" },
            contentAlignment = Alignment.Center,
        ) {
            if (pair != null) {
                ListeningPairArtwork(
                    pair!!,
                    Modifier.fillMaxSize().clip(CircleShape),
                )
            } else {
                MusicCover(
                    song?.cover.orEmpty(),
                    Modifier
                        .size(coverSize)
                        .graphicsLayer { rotationZ = rotation.value }
                        .clip(CircleShape)
                        .border(2.dp, coverBorder, CircleShape),
                )
            }
        }
    }
}

@Composable
private fun MorphControlSlot(
    cx: Float,
    cy: Float,
    size: Dp,
    label: String,
    enabled: Boolean,
    tag: String,
    alpha: Float = 1f,
    extraSemantics: (androidx.compose.ui.semantics.SemanticsPropertyReceiver.() -> Unit)? = null,
    onClick: () -> Unit,
    content: @Composable () -> Unit,
) {
    val sizePx = with(LocalDensity.current) { size.toPx() }
    Box(
        modifier = Modifier
            .offset { IntOffset((cx - sizePx * 0.5f).roundToInt(), (cy - sizePx * 0.5f).roundToInt()) }
            .size(size)
            .graphicsLayer { this.alpha = alpha }
            .clip(CircleShape)
            .clickable(
                enabled = enabled,
                role = Role.Button,
                interactionSource = null,
                indication = null,
                onClick = onClick,
            )
            .testTag(tag)
            .semantics {
                contentDescription = label
                if (!enabled) disabled()
                extraSemantics?.invoke(this)
            },
        contentAlignment = Alignment.Center,
    ) {
        content()
    }
}
