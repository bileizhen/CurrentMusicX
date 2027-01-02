// SPDX-License-Identifier: AGPL-3.0-only
// Compose port of Folia's MonetLyricsRail / MonetRailLine / monetRailLayout, commit 26c57f9b.
// Copyright Folia contributors. Android adaptations: cached paragraphs, duet alignment and accessibility.
package io.github.currencortex.music.feature.lyrics.ui

import androidx.compose.animation.core.*
import androidx.compose.foundation.MutatePriority
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.rememberScrollableState
import androidx.compose.foundation.gestures.scrollable
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.zIndex
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.*
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.offset
import io.github.currencortex.music.feature.lyrics.model.LyricsDocument
import kotlinx.coroutines.delay
import kotlin.math.abs
import kotlin.math.roundToInt

private class MonetTrack(val entering: Boolean) {
    var target by mutableFloatStateOf(Float.NaN)
    var position: State<Float>? = null
    var height = 0f
}

/** A bounded window of keyed tracks. Only layers move while the current line advances. */
@Composable internal fun MonetLyricsRail(document: LyricsDocument, target: Int, active: Set<Int>,
    modifier: Modifier = Modifier, fontSize: Float, centered: Boolean, minimal: Boolean,
    perspective: Boolean, effects: Boolean, followRequest: Int, onBrowse: (Int?) -> Unit,
    expandWindow: Boolean = false, playbackTarget: Int = target,
    playbackActive: Set<Int> = emptySet(), instantFollowRequest: Int = 0,
    content: @Composable (index: Int, browsing: Boolean, scrubbing: Boolean, tone: MonetTone, focused: Boolean, focusIndex: Int) -> Unit) {
    val motionEnabled = (rememberCoroutineScope().coroutineContext[MotionDurationScale]?.scaleFactor ?: 1f) > 0f
    val unit = LocalDensity.current.density
    val fontScale = LocalDensity.current.fontScale
    val fontPx = fontSize * unit * fontScale
    val rowGap = fontPx * .38f
    var viewportHeight by remember { mutableFloatStateOf(0f) }
    var viewportWidth by remember { mutableFloatStateOf(0f) }
    val heights = remember(document, fontPx, viewportWidth, perspective) { mutableStateMapOf<Int, Float>() }
    val effectInset = (fontSize * fontScale * 2f + 6f).dp
    var manualAnchor by remember(document) { mutableStateOf<Int?>(null) }
    var scrollOffset by remember(document) { mutableFloatStateOf(0f) }
    var fingerDown by remember(document) { mutableStateOf(false) }
    var settling by remember(document) { mutableStateOf(false) }
    var bouncing by remember(document) { mutableStateOf(false) }
    var browseInputVersion by remember(document) { mutableIntStateOf(0) }
    val browsing = manualAnchor != null
    // Pixel-by-pixel viewport changes must not recompose every lyric track during a pager drag.
    val radius by remember(expandWindow, browsing, fontPx) { derivedStateOf {
        if (expandWindow || browsing) monetViewportRadius(viewportHeight, fontPx) else 4
    } }
    val anchor = (manualAnchor ?: target).coerceIn(0, document.lines.lastIndex.coerceAtLeast(0))
    val latestPlayback = rememberUpdatedState(playbackTarget)
    val latestFingerDown = rememberUpdatedState(fingerDown)
    val latestAnchor = rememberUpdatedState(anchor)
    val pitchFallback = fontPx * 1.3f * MONET_BROWSE_LAYOUT_SCALE
    fun browseRowHeight(index: Int): Float =
        (heights[index]?.times(MONET_BROWSE_LAYOUT_SCALE) ?: pitchFallback).coerceAtLeast(1f)
    val tracks = remember(document) { mutableMapOf<Int, MonetTrack>() }
    var retiring by remember(document) { mutableStateOf(emptyList<Int>()) }
    fun startBrowsing() {
        if (manualAnchor == null && document.lines.isNotEmpty()) {
            val from = latestAnchor.value.coerceIn(0, document.lines.lastIndex)
            val currentY = tracks[from]?.position?.value
            val restY = tracks[from]?.target
            scrollOffset = if (currentY != null && restY != null && currentY.isFinite() && restY.isFinite()) {
                (currentY - restY).coerceIn(-browseRowHeight(from), browseRowHeight(from))
            } else 0f
            manualAnchor = from
            retiring = emptyList()
        }
    }
    fun scrollPixels(delta: Float): Float {
        if (document.lines.isEmpty() || delta == 0f || (bouncing && !fingerDown)) return 0f
        startBrowsing()
        val step = advanceMonetBrowseScroll(
            anchor = manualAnchor ?: latestAnchor.value,
            offset = scrollOffset,
            delta = delta,
            lineCount = document.lines.size,
            viewportHeight = viewportHeight,
            rowGap = rowGap,
            allowOverscroll = fingerDown,
            rowHeight = ::browseRowHeight,
        )
        manualAnchor = step.anchor
        scrollOffset = step.offset
        return step.consumed
    }
    val scroll = rememberScrollableState { scrollPixels(it) }
    val flingBehavior = rememberLyricsFlingBehavior()
    val scrubbing = fingerDown || scroll.isScrollInProgress || bouncing
    // Selection means "inside an active interval" only — the silence fallback stays a tone/resting
    // concern so a gap never reports a selected row.
    fun isFocusActive(index: Int) = if (browsing) !scrubbing && index == anchor else index in active
    val focusIndex = if (browsing) anchor else target
    SideEffect { onBrowse(manualAnchor) }
    val start = (anchor - radius).coerceAtLeast(0)
    val desired = if (document.lines.isEmpty()) emptyList() else
        (start..minOf(anchor + radius, document.lines.lastIndex)).toList()
    var previousWindow by remember(document) { mutableStateOf(desired) }
    // Never keep retiring rows alive during manual browsing, dragging, flinging or bouncing:
    // their stale targets belong to an older anchor frame and would overlap active rows.
    val retainedRetiring = if (previousWindow != desired) {
        if (browsing || scrubbing || bouncing || !motionEnabled) emptyList()
        else previousWindow.filter { it !in desired }
    } else retiring
    SideEffect {
        if (previousWindow != desired) {
            retiring = retainedRetiring
            previousWindow = desired
        }
    }
    LaunchedEffect(retiring, browsing, scrubbing, bouncing) {
        if (retiring.isNotEmpty()) {
            if (browsing || scrubbing || bouncing) retiring = emptyList()
            else { delay(200); retiring = emptyList() }
        }
    }
    val indices = (desired + retainedRetiring).distinct().sorted()
    val firstWindow = remember(document) { desired.toSet() }
    // Retain only the virtual window; a long song cannot accumulate animation or raster objects.
    val keepKeys = (indices + previousWindow).toSet()
    SideEffect { tracks.keys.retainAll(keepKeys) }

    // Settle gently onto the focus band once both drag and fling finish, while preserving
    // interior reading offsets inside oversized multi-line paragraphs.
    LaunchedEffect(scroll.isScrollInProgress, fingerDown, browsing, bouncing, browseInputVersion, motionEnabled, viewportHeight) {
        if (!scroll.isScrollInProgress && !fingerDown && browsing && !bouncing) {
            val index = manualAnchor ?: return@LaunchedEffect
            val destination = monetBrowseSettleTarget(index, scrollOffset, document.lines.size, viewportHeight, ::browseRowHeight)
            if (!motionEnabled || abs(scrollOffset - destination) <= .25f) {
                scrollOffset = destination
            } else {
                settling = true
                try {
                    animate(
                        initialValue = scrollOffset,
                        targetValue = destination,
                        animationSpec = spring(
                            dampingRatio = .88f,
                            stiffness = 280f,
                            visibilityThreshold = .25f,
                        ),
                    ) { value, _ ->
                        if (manualAnchor != null && !fingerDown && !scroll.isScrollInProgress && !bouncing) {
                            scrollOffset = value
                        }
                    }
                } finally {
                    settling = false
                }
                if (manualAnchor != null && !fingerDown && !scroll.isScrollInProgress && !bouncing) {
                    scrollOffset = destination
                }
            }
        }
    }

    // Gliding return: sweeps smoothly back to the playing line when the user taps "回到当前歌词".
    suspend fun bounceToPlayback() {
        // Cancel any active fling coroutine before mutating browsing state so a trailing fling
        // frame cannot call scrollPixels() and immediately re-enter browsing.
        scroll.scroll(MutatePriority.PreventUserInput) {}
        val from = manualAnchor ?: return
        val maxIndex = document.lines.lastIndex.coerceAtLeast(0)
        val plan = planMonetBounce(from, scrollOffset, document.lines.size, rowGap, ::browseRowHeight)
        var to = latestPlayback.value.coerceIn(0, maxIndex)
        if (!motionEnabled || document.lines.isEmpty() ||
            (abs(to - plan.startPos) < .01f && abs(plan.initialExcessOffset) < 1f && abs(scrollOffset) < 1f)) {
            scrollOffset = 0f
            manualAnchor = null
            retiring = emptyList()
            return
        }
        bouncing = true
        try {
            val totalMs = (MONET_BOUNCE_BASE_MS + abs(to - plan.startPos).roundToInt() * 10L)
                .coerceAtMost(MONET_BOUNCE_MAX_MS)
            var startFrame = -1L
            while (true) {
                val frame = withFrameNanos { it }
                if (latestFingerDown.value) return
                if (startFrame < 0) startFrame = frame
                to = latestPlayback.value.coerceIn(0, maxIndex)
                val rawT = ((frame - startFrame) / 1_000_000f / totalMs).coerceIn(0f, 1f)
                val eased = FastOutSlowInEasing.transform(rawT)
                val (a, nextOffset) = plan.frameAt(to, eased, document.lines.size, rowGap, ::browseRowHeight)
                if (manualAnchor != a) manualAnchor = a
                scrollOffset = nextOffset
                if (rawT >= 1f) break
            }
            scrollOffset = 0f
            manualAnchor = null
            retiring = emptyList()
        } finally {
            bouncing = false
            if (manualAnchor == null) scrollOffset = 0f
        }
    }
    var handledFollow by remember(document) { mutableIntStateOf(followRequest) }
    var handledInstant by remember(document) { mutableIntStateOf(instantFollowRequest) }
    // Share one LaunchedEffect so an instant seek cancels any in-flight return glide before
    // clearing browsing state, preventing the old glide loop from reopening browsing on the next frame.
    LaunchedEffect(followRequest, instantFollowRequest) {
        if (instantFollowRequest != handledInstant) {
            handledInstant = instantFollowRequest
            handledFollow = followRequest
            scroll.scroll(MutatePriority.PreventUserInput) {}
            bouncing = false
            scrollOffset = 0f
            manualAnchor = null
            retiring = emptyList()
        } else if (followRequest != handledFollow) {
            handledFollow = followRequest
            if (followRequest > 0) bounceToPlayback()
        }
    }

    val focusPos = if (browsing) {
        monetBrowseFocusPosition(anchor, scrollOffset, document.lines.size, rowGap, ::browseRowHeight)
    } else target.toFloat()
    val playingSet = if (playbackActive.isNotEmpty()) playbackActive else setOf(playbackTarget)
    // Keep the existing far-line blur when extra tracks become visible in the larger area.
    val tones = indices.map {
        if (browsing) monetBrowseTone(it - focusPos, isPlayingLine = it in playingSet)
        else monetTone(it in active || active.isEmpty() && it == target,
            if (expandWindow) (it - target).coerceIn(-4, 4) else it - target)
    }
    Layout(modifier = modifier.testTag("lyrics_list").onSizeChanged {
        viewportHeight = it.height.toFloat()
        viewportWidth = it.width.toFloat()
    }
        .semantics {
            this[LyricsPerspectiveAngle] = if (perspective) LYRIC_PERSPECTIVE_ANGLE else 0f
            verticalScrollAxisRange = ScrollAxisRange({ anchor.toFloat() }, { document.lines.lastIndex.coerceAtLeast(0).toFloat() })
            scrollBy { _, y ->
                if (y == 0f || document.lines.isEmpty()) false else {
                    scrollPixels(-y)
                    browseInputVersion++
                    true
                }
            }
            scrollToIndex { index ->
                if (index !in document.lines.indices) false else {
                    startBrowsing()
                    manualAnchor = index
                    scrollOffset = 0f
                    browseInputVersion++
                    true
                }
            }
        }
        .pointerInput(document) {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                // Catching a fling, settling spring or return glide grabs the rail instead of seeking.
                if (settling || scroll.isScrollInProgress || bouncing) down.consume()
                fingerDown = true
                try {
                    do { val event = awaitPointerEvent(PointerEventPass.Final) }
                    while (event.changes.any { it.pressed })
                } finally {
                    fingerDown = false
                }
            }
        }
        .scrollable(scroll, Orientation.Vertical, flingBehavior = flingBehavior)
        .graphicsLayer {
            rotationY = if (perspective) LYRIC_PERSPECTIVE_ANGLE else 0f
            cameraDistance = (size.width / 48f).coerceAtLeast(1f)
            transformOrigin = TransformOrigin(0f, if (minimal) .5f else
                (.46f + fontSize * density * fontScale * .1f / size.height.coerceAtLeast(1f)).coerceIn(0f, 1f))
        }.graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }.drawWithCache {
            val verticalFade = Brush.verticalGradient(0f to Color.Transparent, .11f to Color.Black,
                .88f to Color.Black, 1f to Color.Transparent)
            // Fade only the existing gutter: glyph positions and wrapping stay unchanged.
            val edge = (8.dp.toPx() / size.width.coerceAtLeast(1f)).coerceAtMost(.49f)
            val horizontalFade = Brush.horizontalGradient(0f to Color.Transparent, edge to Color.Black,
                (1f - edge) to Color.Black, 1f to Color.Transparent)
            onDrawWithContent {
                drawContent()
                drawRect(verticalFade, blendMode = BlendMode.DstIn)
                drawRect(horizontalFade, blendMode = BlendMode.DstIn)
            }
        }, content = {
            indices.forEachIndexed { slot, index -> key(index, document.lines[index].startTimeMs) {
                val track = tracks.getOrPut(index) { MonetTrack(index !in firstWindow) }
                val exiting = index !in desired
                val targetY = track.target
                val y = if (targetY.isNaN()) null else {
                    val motion = remember { Animatable(targetY + if (track.entering && !browsing) (if (index >= anchor) 34f else -34f) * unit else 0f) }
                    LaunchedEffect(targetY, exiting, browsing, scrubbing) {
                        if (exiting) motion.animateTo(targetY + (if (index < anchor) -38f else 38f) * unit,
                            tween(200, easing = CubicBezierEasing(.32f, .72f, 0f, 1f)))
                        // Direct manipulation: during browsing placement is owned by scrollOffset.
                        else if (browsing || scrubbing || !motionEnabled) motion.snapTo(targetY)
                        else motion.animateTo(targetY, spring(MONET_SCROLL_DAMPING, MONET_SCROLL_STIFFNESS, .1f))
                    }
                    motion.asState()
                }
                track.position = y
                val tone = tones[slot]
                // The browse tone curve is already continuous; snapping avoids frame lag behind the finger.
                val scale = animateFloatAsState(tone.scale,
                    if (browsing || scrubbing || !motionEnabled) snap() else monetScaleSpring(), label = "Monet scale")
                val alpha = remember { Animatable(if (track.entering && !browsing) 0f else tone.opacity) }
                LaunchedEffect(tone.opacity, exiting, browsing, scrubbing, motionEnabled) {
                    if (exiting) alpha.animateTo(0f, tween(200, easing = CubicBezierEasing(.32f, .72f, 0f, 1f)))
                    else if (browsing || scrubbing || !motionEnabled) alpha.snapTo(tone.opacity)
                    else alpha.animateTo(tone.opacity, tween(280, easing = CubicBezierEasing(.32f, .72f, 0f, 1f)))
                }
                // Drop blur immediately on browse/scrub to avoid per-frame RenderEffect stalls.
                val blur = animateFloatAsState(if (effects && !browsing) { if (exiting) 6f else tone.blur } else 0f,
                    if (browsing || scrubbing || !motionEnabled) snap() else tween(320, easing = CubicBezierEasing(.32f, .72f, 0f, 1f)),
                    label = "Monet blur")
                val renderBlur = remember(blur, unit) { derivedStateOf {
                    if (android.os.Build.VERSION.SDK_INT >= 31 && blur.value > .01f)
                        BlurEffect(blur.value * unit, blur.value * unit, TileMode.Decal) else null
                } }
                Box(Modifier.fillMaxWidth().zIndex(if (isFocusActive(index)) 4f else -abs(index - focusPos))
                    .layout { measurable, constraints ->
                        // Expand only the layer's drawing space, then report the original paragraph size.
                        val inset = effectInset.roundToPx()
                        val child = measurable.measure(constraints.offset(inset * 2, inset * 2))
                        layout(child.width - inset * 2, child.height - inset * 2) { child.place(-inset, -inset) }
                    }.graphicsLayer {
                    val baseY = if (browsing || scrubbing) track.target.takeIf { it.isFinite() } ?: y?.value ?: 0f
                        else y?.value ?: 0f
                    translationY = if (browsing) {
                        baseY - (scale.value - MONET_BROWSE_LAYOUT_SCALE) * track.height * .5f
                    } else baseY
                    val right = document.lines[index].isDuet
                    val pivot = if (centered) .5f else if (right) 1f else 0f
                    // A top-edge pivot keeps y equal to the visual top of the scaled paragraph.
                    val inset = effectInset.roundToPx().toFloat()
                    transformOrigin = TransformOrigin((inset + (size.width - inset * 2) * pivot) / size.width,
                        inset / size.height)
                    scaleX = scale.value; scaleY = scale.value
                    this.alpha = if (y == null) 0f else alpha.value
                    // Alpha and RenderEffect create offscreen layers even with clip=false.
                    // Reserve the raster halo outside the paragraph instead of cutting at its box.
                    renderEffect = renderBlur.value
                }.padding(effectInset)) { content(index, browsing, scrubbing, tone, isFocusActive(index), focusIndex) }
            } }
        }) { measurables, constraints ->
        val inset = 8.dp.roundToPx()
        val extra = if (perspective) (constraints.maxWidth * .16f).toInt() else 0
        val rowWidth = (constraints.maxWidth - inset * 2 - extra).coerceAtLeast(1)
        val rows = measurables.map { it.measure(Constraints.fixedWidth(rowWidth)) }
        indices.forEachIndexed { slot, index ->
            val measuredHeight = rows[slot].height.toFloat()
            heights[index] = measuredHeight
            tracks.getValue(index).height = measuredHeight
        }
        val desiredSlots = desired.map { indices.indexOf(it) }
        val positions = monetTrackPositions(
            heights = desiredSlots.map { rows[it].height.toFloat() },
            scales = if (browsing) List(desired.size) { MONET_BROWSE_LAYOUT_SCALE } else desiredSlots.map { tones[it].scale },
            anchor = desired.indexOf(anchor),
            focusY = 0f,
            fontPx = fontPx,
            active = if (browsing) emptySet() else desired.mapIndexedNotNull { slot, i -> if (isFocusActive(i)) slot else null }.toSet(),
        )
        desired.forEachIndexed { slot, i -> tracks.getValue(i).target = positions[slot] }
        layout(constraints.maxWidth, constraints.maxHeight) {
            // Viewport movement is shared placement, not a new spring target for every line.
            val focus = ((constraints.maxHeight * if (minimal) .5f else .46f) + if (browsing) scrollOffset else 0f).roundToInt()
            val halo = effectInset.roundToPx()
            rows.forEachIndexed { slot, row ->
                val track = tracks.getValue(indices[slot])
                val y = if (browsing || scrubbing) track.target.takeIf { it.isFinite() } ?: track.position?.value
                    else track.position?.value
                // Expanded windows prewarm nearby rows. Do not raster/blur those outside the viewport.
                if (y == null || (focus + y < constraints.maxHeight + halo && focus + y + row.height > -halo))
                    row.placeRelative(inset, focus)
            }
        }
    }
}
